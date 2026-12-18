# BreakBlockEvent compatibility on 26.1.2 and 26.3

The reference mod is [OreGuard 1.0.0](../tests/oreguard/OreGuard.java), a server-only fixture written for this experiment. It uses the standard NeoForge API exclusively. It has no configuration, Mixins, extra dependencies, networking or custom registry entries. See the [FTB tests](ftb-evolution-2.md) for third-party loader coverage.

## Reproduction

From the prepared workspace with JDK 25 and both Horizon builds, run the following on Linux.

```sh
export JAVA_HOME="$PWD/.work/jdk25"
scripts/neoforge
scripts/test-neo
python3 scripts/smoke.py --compare
python3 scripts/smoke.py --embedded --load
```

`scripts/neoforge` verifies the pinned installer SHA-256 before installing the stock server under `.work/neo-26.1.2` by default. With `HORIZON_TARGET=26.3` the regression installation uses `.work/neo`. The listener and mod files are separate for each version. It compiles the two fixtures against the installed classpath, patched Minecraft server and NeoForge universal JAR. The compiler has no Horizon dependencies. The two fixtures are always tested separately. Only trusted code should be installed. Mods run inside the engine process and can block or terminate it.

`--compare` launches stock NeoForge first. It then launches the patched Horizon dedicated engine. Each runs on a fresh flat world with the same seed and a private loopback port. For 26.1.2 the Horizon test also sets `horizon-accept-older-clients=true`. Each receives a copy of the same mod file, and the command checks both copies against the original bytes. Use `--neoforge` or `--embedded` to run a single side. The server logs, installed copies and saved worlds stay in the printed directory under `.work`.

The original OreGuard measurement, before the manifest license changed, used SHA-256
`d2a99788990f14fafd19a01b6a205ab3120f14bfff7b40c19cd5d7b9403c2a14`.
Use the digest printed by `scripts/neoforge` for a fresh build.
Both servers logged one protected break and one allowed break at Y = −60. The protocol client checked acknowledgements, drops, XP, pickaxe damage and the ore state in the chunk sent after reconnect. See the [results](../README.md).

## What the adapter runs

The embedded JVM uses the classpath from NeoForge's installed `unix_args.txt` plus the bridge listener JAR. The harness sets `HORIZON_NEOFORGE_CLASSPATH` and `HORIZON_JAVA_LISTENER`, and puts a symlink to `libraries` and the mod in `mods/` in the isolated server folder. FML requires the working directory to match those relative paths. The embedded launcher mirrors the module options in this version of the installer. NeoForge tests cap HotSpot at 1500 MiB of heap and tier 1 compilation.

1. [The adapter](../java/neo/BreakListener.java) starts FML's production dedicated-server entrypoint. It uses FML's transforming class loader to resolve Minecraft and NeoForge game types. It detects the Minecraft version, bootstraps vanilla registries, invokes `ServerModLoader.load(false)` and checks for loading errors. FML discovers the mod and registers its subscriber.
2. The listener build embeds an ordered list of registry keys and complete block state descriptions from Horizon's local `.work/resources/facts.json`. Keep this JAR private and rebuild it whenever those resources change. At startup [StateMap](../java/neo/StateMap.java) indexes Java's block state registry by the exact description, including properties. It checks each match against the Java registry key and the Java ID round trip. The hook looks up the Horizon ID in that table and verifies the key again. A missing entry, invalid ID or key mismatch cancels the action. The mapping depends on the string format of the two pinned releases, so formatting changes can reduce coverage. Protocol substitutions are never used for server actions.
3. Java constructs the real `BreakBlockEvent(Level, BlockPos, BlockState, Player)` and posts it to `NeoForge.EVENT_BUS`. It reads `ICancellableEvent.isCanceled()` after dispatch. Horizon handles the simulation, packet responses and world persistence. The post-removal hook has no corresponding event here.
4. The adapter closes the FML session and restores the thread context class loader. The standalone loader test asserts shutdown without creating a world. No Java server main or Java simulation loop runs inside Horizon.

## Cross-version checks

The 26.1.2 profile matches 29,873 of Horizon's 35,723 states. The other 5,850 entries are unmapped. Diamond ore is 6863 in Horizon and 5307 in 26.1.2. The standalone test also covers poplar planks at Horizon ID 27, which has no 26.1.2 counterpart. Reusing that raw ID would yield bamboo planks. The test requires rejection for poplar and permits bamboo at Horizon ID 28. The 26.3 profile matches all 35,723 entries.

The protocol client uses 775 for the pack target and 777 for the regression target. The older path accounts for the known-packs request, packet numbers, split teleport acknowledgement and movement, dig action numbering and different entity and block state IDs. The server tests use only the narrow vanilla packet subset needed for mining.

## API inventory and limits

The mod uses the `javafml` loader and `@Mod`, `@EventBusSubscriber` and `@SubscribeEvent`. The lifecycle requirement is automatic subscriber registration during mod loading. The table records the game references from `javap -c -s -classpath .work/neo/oreguard.jar test.oreguard.OreGuard`.

| Member | JVM descriptor |
| --- | --- |
| `OreGuard.onBreak` | `(Lnet/neoforged/neoforge/event/level/block/BreakBlockEvent;)V` |
| `BreakBlockEvent.getState` | `()Lnet/minecraft/world/level/block/state/BlockState;` |
| `BlockState.getBlock` | `()Lnet/minecraft/world/level/block/Block;` |
| `Blocks.DIAMOND_ORE` | `Lnet/minecraft/world/level/block/Block;` |
| `BreakBlockEvent.setCanceled` | `(Z)V` |
| `BreakBlockEvent.getPos` | `()Lnet/minecraft/core/BlockPos;` |
| `BlockPos.getY` | `()I` |

**The ordinary event profile passes null for level and player.** [EventChecks](../java/neo/EventChecks.java) inspects direct method references to `BreakBlockEvent` and `BlockEvent` in discovered mod JARs. It reports the mod ID, class and method descriptor for unsupported player, level and client-notification calls or a missing event method. The separate [NeedsPlayer fixture](../tests/needsplayer/NeedsPlayer.java) verifies rejection before the Rust server starts. This conservative check can reject unused references. It cannot catch every indirect access, reflection, runtime transformation or unsupported symbol. It provides diagnostics only.

The opt-in [FTB context profile](ftb-evolution-2.md) supplies actual `ServerPlayer` and `ServerLevel` subclasses or instances for a pinned set of mods. Its Java metadata lifecycle permits FTB to save its own team and claim files. The bridge still lacks general world access, inventory synchronization, XP and notification overrides, full lifecycle support, and custom content synchronization. A Mixin targeting Java gameplay code does not automatically affect the Rust implementation.

### Thread ownership in the FTB profiles

[ServerCalls](../java/context/ServerCalls.java) dispatches startup, player operations, break events and shutdown to one Java thread in FML's `SidedThreadGroups.SERVER`. Horizon waits for each result before advancing. A caller interruption is restored after the callback completes. This thread never drives simulation ticks. A synchronous Java callback must not wait for work on the blocked Rust thread. Frozen registry snapshots and channel registration remain available to connection threads.

This matters for Applied Energistics 2. The first full lifecycle test reached the ready event on the original JNI thread, but AE2 rejected the server-stopped event because that thread belonged to the wrong group. The Java connection view also advertises only the reviewed FTB channels. It has no Netty socket or general translation for entity attachment targets.
