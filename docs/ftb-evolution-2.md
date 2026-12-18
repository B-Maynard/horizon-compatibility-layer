# Target pack assessment

[FTB Evolution 2 version 1.12.0](https://feed-the-beast.com/modpacks/135-ftb-evolution-2/versions) is the working target, assuming "1.12" means this release. Check the installed profile before testing a real save. The [official release manifest](https://api.feed-the-beast.com/v1/modpacks/public/modpack/135/100663) pins Minecraft 26.1.2, NeoForge 26.1.2.130 and Java 25.0.2+10-LTS. The [target file](../targets/ftb-evolution-2.json) pins the three FTB test JARs by SHA-256. The tests used the local Temurin 25.0.5.1+2 JDK. The working 26.3 engine and 26.3 regression target remain pinned separately in versions.env.

For a dedicated server with Horizon supervision and NeoForge simulation, use
the [managed multiplayer profile](managed-server.md). The limitations below
apply to the separate native simulation and JNI experiments.

## Reproduce the audit

Use Python 3.11+, curl and JDK 25. The first command reads the release manifest. The second downloads around 716 MB into the ignored workspace cache on the first run. It verifies the SHA-256 of each candidate, parses metadata and reads Java class constant pools without loading mod code.

```sh
scripts/audit-pack
JAVA_HOME="$PWD/.work/jdk25" scripts/audit-pack --scan
```

The CSV in exports lists every server candidate, identified by file name and SHA-256. The JSON under .work/ftb/100663 contains the same inventory. Required dependencies are taken from top-level NeoForge descriptors, with client-only entries excluded. KotlinForForge and mezz_config lack that descriptor at the top level. Dependency IDs alone do not establish a load order or version compatibility.

## Findings

The manifest lists 438 mod files. Excluding the 34 marked client-only leaves 404 non-optional server candidates. This is a packaging count. The audit neither executes these JARs nor determines which could be removed safely.

| Top-level JARs | Finding |
| ---: | --- |
| 61 | Reference a method or constructor on BreakBlockEvent |
| 49 | Reference getPlayer or getLevel directly, triggering the current bridge's startup check |
| 6 | Reference setNotifyClient, also unsupported and overlapping with the 49 |
| 259 | Declare at least one Mixin config in NeoForge metadata |

A blank field means no matching declaration or direct reference was found. It cannot prove compatibility. The scan omits nested JARs, reflection and dynamic registration. References can occur in unused or client-side code. A Mixin config can also contain client-only transformations. Each server-side target needs behavioral review.

The manifest also includes 15 KubeJS startup scripts and 54 server scripts. Inspecting these files found custom item, block and fluid registrations, recipes, tags, player ticks, commands and progression events. Vanilla packet translation alone cannot synchronize these additions.

## Runtime checkpoint

The default NeoForge profile now loads Minecraft 26.1.2 and FML 11.0.15. The engine remains Horizon 26.3. Its [older-client adapter](https://github.com/horizon-rust/horizon/blob/0e83be024f6e44dc83ef86eb53c0f97baada063b/crates/horizon-protocol/src/adapter.rs) handles vanilla protocol 775. Exact 26.1.2 simulation parity remains open.

| Case | Observed result |
| --- | --- |
| OreGuard on stock NeoForge and Horizon | Byte-identical mod, ore protected, no XP, drops or tool wear for ore, stone allowed once. Reconnect returned state 5307 on both. |
| FTB Library 26.1.2.12 | Loaded alone through the embedded JVM, handled a stone event and shut down. |
| FTB Teams 26.1.2.5 with Library | Both appeared in the loaded mod list. The separate live Horizon test with both mods and OreGuard passed mining and reconnect. The context tests below also exercise team commands. |
| FTB Chunks 26.1.2.11 with Library and Teams on stock | Created a server team, claimed overworld chunk (0, 0), saved, restarted and verified the same owner UUID. This server rejected a vanilla protocol client at configuration and requested NeoForge 26.1.2.130. |
| FTB Chunks in the ordinary event profile | Startup refused the direct call to `BreakBlockEvent.getLevel()` in `NeoEventListeners`. No world started. This deliberate rejection prevents a false claim-protection result. |
| FTB Chunks in the pinned context profile | Matched the stock owner and visitor decisions across restart. The party test also checked invite, join and leave. |

Three-mod cases stage the two [pinned pack configs](../targets/ftb-evolution-2.json). Other pack scripts and mods are absent. All worlds are disposable.

### Repeat the tests

After preparing the engine and 26.3 resources as described in the [README](../README.md), use the following commands. Fetching the full pack is unnecessary. The FTB test uses the cached JARs or retrieves just the three matching files from the release manifest.

```sh
export JAVA_HOME="$PWD/.work/jdk25"
export HORIZON_TARGET=26.1.2
scripts/neoforge
scripts/test-neo
python3 scripts/smoke.py --compare
scripts/test-ftb
```

Run a subset with `scripts/test-ftb --only stock`, `--only embedded`, `--only live` or `--only actors`. The stock case verifies persistence and the expected vanilla login rejection. The embedded case exercises the bridge in test processes, checks loaded mod IDs and expects the Chunks diagnostic. The live case starts a dedicated Horizon server with Library, Teams and OreGuard. FTB code runs in the same process as its host. Use trusted artifacts and isolated worlds.

### Live claims with the FTB JARs

`scripts/test-ftb --only chunks` runs the stock event probe, then starts Horizon twice per case in separate worlds. One case sends commands. The other uses a stock-generated channel offer and sends FTB Teams and Chunks payloads over protocol 775. The owner claims a chunk, disconnects, and returns. The visitor is denied at x=15 and succeeds at x=16. After restart, the saved claim still applies until the owner unclaims it. The test checks block changes, item and XP spawns, tool wear, event delivery, removal callbacks and FTB's own data files. The December 15 run in `.work/ftb-tfoh024i` matched all 12 mining decisions, all 63 network registrations and 10 outbound FTB message types. Encoding alone does not establish delivery.

`scripts/test-ftb --only sessions` tests the embedded JVM directly. The cases cover claiming, unclaiming, reclaiming, restart, rejecting a logged-out actor, creating a party, inviting a visitor, joining by owner name and leaving. An invitation alone grants no access. Joining permits the break and leaving revokes it. `--only guards` exercises registration failures, per-player queue cleanup and rejection of an unreviewed extra mod.

[HorizonContext](../java/context/HorizonContext.java) creates server metadata, a player list, a single overworld view and live player objects. Horizon supplies the UUID, name, position, mode and dimension at login, command and break time. The view exposes the block being broken during that callback. Missing players, other dimensions, unrelated block reads, chunk reads and writes fail closed for the tested break event. Only selected claim and party commands reach Java Brigadier. No second game loop, terrain generator or Java server port runs. The tests reject Java terrain files under `.horizon-neo/level`. Keep this directory with its matching test world. Java can also write player-list and configuration files in the server working directory.

### NeoForge client test

On Linux with JDK 25, Xvfb, xauth, xdotool and software OpenGL, run the following after the server setup above.

```sh
scripts/prepare-client
scripts/test-client --stock
scripts/test-client
scripts/test-client --commands
```

The setup verifies the 26.1.2 client, libraries and non-audio assets. On the arm64 Ubuntu host it also extracts a hash-verified OpenAL library under the private client directory to avoid a native crash at VM shutdown. Linux arm64 uses pinned LWJGL native libraries. The test launches the client on a private display with a local offline profile. It expects the Chunks and Teams configs and Chunks world ID, then watches for disconnection. Offline identity is suitable only for isolated local tests. The opt-in `HORIZON_NEOFORGE_NETWORK=1` path requires a loopback bind and protocol 775. NeoForge negotiates channel versions on the configuration thread. The server thread in Java encodes player payloads into bounded per-UUID queues that Horizon drains synchronously. The bridge accepts the Teams screen request and single-chunk claim and unclaim requests for the player's own team. It ignores unsupported inbound messages, including admin and force-load requests. Full registry sync, arbitrary serverbound messages and the pack's other mods are outside this test.

### Earlier snapshot comparison

`scripts/test-ftb --only actors` uses two separate worlds. The [stock probe](../tests/claimprobe/ClaimProbe.java) creates two server-side player profiles, registers them with FTB Teams and claims overworld chunk (0, 0) for the owner's personal team. It posts stone break events to the NeoForge event bus, reads the resulting cancellation flags, and repeats after restart. Outbound player packets are discarded. This checks FTB's event listener and saved claim data without testing the modded client handshake.

The [Horizon fixture](../tests/claims/BreakListener.java) receives only the restored team UUID, dimension and chunk coordinates. It uses a single private chunk rule. The [test harness](../scripts/claim_test.py) keeps stock cancellation results separately for comparison. Two offline profiles mine over protocol 775. Tests check their exact identities, block outcomes, item and XP spawns, tool damage and removal callbacks, including reconnect and restart.

| Stone position | Owner | Visitor |
| --- | --- | --- |
| (15, −60, 7) in the claim | Allowed | Denied |
| (16, −60, 7) outside | Allowed | Allowed |

This fixture omits parties, permissions, dynamic claims, payloads and FTB's other rules. It must never be used to protect a playable world. Use the separate context profile above to test the real Chunks implementation.

### Evidence from December 14, 2026

The actor comparison matched all ten attempts, six before the Horizon restart and four after. All three canceled breaks preserved the stone and tool, with no drops. Each allowed break produced one cobblestone and one point of tool wear. The client drains login traffic before counting item spawns so a saved item arriving on reconnect cannot count as a new drop. See `.work/actor-results-final.log` and `.work/ftb-xqamuz9q/`. The OreGuard comparison with that client is in `.work/actor-compare.log` and `.work/smoke-qz4kchea/`.

The local summaries under `.work/` are `ftb-comparison.log`, `ftb-claims.log`, `ftb-probes-final.log`, `ftb-live.log` and `ftb-regression.log`. Server logs and worlds are in `smoke-whlyt1r_/`, `ftb-umuxlmwt/`, `ftb-q49tv9qm/`, `ftb-wfoub2l7/` and `smoke-na77k5wa/` respectively. New runs print their own paths. The pinned pack release requests an earlier patch of Java 25 than the JDK installed here.

## Next compatibility boundary

Continue comparing the real NeoForge client against stock for configuration, play, interactive commands, map actions and reconnect. Protection against placement, explosions, automation and other world actions requires separate hooks and tests. Inspect each required server-side Mixin before expanding the pinned set.

FTB Ultimine, Evolution Companion and KubeJS also read player and level on break. Additional work includes repeated mining, skill XP, custom registries and scripted behavior. Machine storage and networking for Applied Energistics 2 and Ender IO need separate tests.

### Required transformations in the three-mod group

The two pinned common Mixin configs are required. The Chunks config lists its piston Mixin twice. This inventory counts it once. Teams has no separate common config in this group. The classification comes from the annotations on the classes in those JARs. FML transforms Java classes. A transformed Java method cannot intercept an action that Horizon performs entirely in Rust.

| Target | Injection or change | Coverage |
| --- | --- | --- |
| Library `Identifier` | Modify returns from path and namespace character and string validation | Java calls only |
| Library `TextColor.parseColor` | Intercept map lookup | Java calls only |
| Chunks `Biome`, `BlockState` | Add biome color index and water lookup interfaces | Java objects only |
| `ArmorStand.interact` | Inject at method entry | Rust action unsupported |
| `ChunkMap.anyPlayerCloseEnoughForSpawning` | Modify return | Rust spawning unsupported |
| `Entity.hurtOrSimulate` | Intercept `hurtServer` | Rust damage unsupported |
| `FireBlock.tick` | Wrap `getIgniteOdds` | Rust fire spread unsupported |
| `FlowingFluid.getSpread` | Inject at return | Rust fluid spread unsupported |
| `PistonBaseBlock.moveBlocks` | Intercept `getToPush` | Rust piston moves unsupported |
| `NetherPortalBlock.getExitPortal`, `PortalForcer` | Wrap `createPortal` and expose the level | Rust portal creation unsupported |

The mining case uses the NeoForge break event. Passing it cannot establish the protections above. The ordinary event listener keeps its startup checks. The context profile is an explicit test exception tied to the three reviewed hashes and adapter build.

### Recipe experiment

`scripts/test-recipes` compares the pinned Auroral 26.1.2-1.5.12 JAR on stock NeoForge with its two vanilla-only snowball recipes on Horizon. `scripts/recipes.py` validates the selected shaped recipes before copying their resources into a new test world's data pack. It checks actual Horizon item names and rejects conditions, custom types, tag inputs, components, duplicate identifiers and shadowing of base recipes. The fixture uses a redstone-powered crafter aimed at a chest. It checks empty input slots, eight ice and one returned bucket, one snow block, saved outputs and another craft after restart. The December 15 run in `.work/recipes-g6kfu31j` passed creation and restart on both servers. This path handles selected data resources. It does not run Auroral's Java code on Horizon or register its custom items.

### NeoForge play and registry evidence

The real 26.1.2 client with the three FTB mods received both server configs and its Chunks world UUID on stock (`.work/real-7tl0mneq`) and Horizon (`.work/real-1plicln_`). The latter negotiated 52 play channels. Both commands in `scripts/test-client --commands` produced the expected in-game chat feedback. The client test uses a private X server and dummy local identity. Account, Realms and unavailable narrator warnings are expected. The client and server must both exit cleanly.

The separate protocol comparison in `.work/comparison-pxpijptr` matched 12 mining decisions through commands and another 12 through FTB packets. All six network connections received the Teams screen response. The test verifies 63 registrations and observed 12 distinct outgoing FTB payload types during the network runs. The stock probe supplies the offer and expected cancellation flags. It never supplies Horizon's saved team or claim data.

Two failures led to specific changes in the network profile.

* The older-client adapter can emit an empty stonecutter ingredient for a new 26.3 item. NeoForge 26.1.2 rejected the entire recipe packet. Horizon now sends an empty item tag in this case to keep the stonecutter index without matching any usable input.
* A client can receive FTB configs yet crash during its first entity ticks if NeoForge's own server config is missing. The bridge queues only the reviewed FML SERVER config files on the registered play-phase reload channel ahead of FTB login data. This timing differs from stock's configuration phase.

### Auroral item experiment

Use the following after preparing the server and client. These runs add the pinned Auroral JAR. A read-only [client observer](../tests/itemprobe/ItemProbe.java) logs the selected stack. It has no network channels.

```sh
scripts/test-ftb --only registry
scripts/test-client --stock --registry
scripts/test-client --registry --commands
```

The Auroral profile loads the original JAR into FML and checks that the shard resolves to a plain item with stack limit 64. A local Horizon content package supplies just that item using the amethyst shard template and the mod's original recipe resources. Horizon loads native content before the JVM starts. Its ordered item table gives the shard 1658. NeoForge assigns it 1522. The unextended protocol 775 tables end at 1657 and 1505 respectively. These numbers are meaningful only with the pinned registries.

The first Horizon run (`.work/real-qxqf8cop`) crafted a pearl from the shards but refused the official client for a missing Horizon mod list despite both sides loading Auroral. The adapter requires the one reviewed Horizon package, the required Auroral play channel, NeoForge's frozen registry streams and an acknowledgment. It extends the protocol's immutable item mappings for the dedicated process only. It refuses conflicting mappings or additional both-side packages. The repeat run in `.work/real-hqbfh25h` confirmed the held count changed from two to one on both sides. The client also confirmed claim and unclaim. This tests a single item. It does not establish equivalence for the rest of Auroral, including custom blocks, fluids, entity behaviors or machines. Never reuse the generated package as a general Auroral replacement.

The client also needs the original Shimmersteel trim material before the first world tick. The server package now includes that JSON. In the stock run in `.work/real-8l1cdbg9` the observer saw two shards and then one after pressing the drop key. The server confirmed one in the main hand. A client can predict the drop before the server receives it. The harness waits for the simulation to advance and checks the server's independent count.

### Full server pack

On Linux, use JDK 25, Python 3.11+, curl or wget, Bubblewrap and enabled unprivileged user namespaces. Prepare the pinned runtime, resources and test EULA first. These commands download or reuse release files in the ignored local cache. Each launch copies its own server tree, mounts the JDK and NeoForge libraries read-only and uses a private network namespace. Keep the test outputs local. The full pack takes several minutes to start and needs substantially more memory than the three-mod tests.

```sh
export JAVA_HOME="$PWD/.work/jdk25"
export HORIZON_TARGET=26.1.2
scripts/stage-pack --cache-only
scripts/test-pack
scripts/test-pack --embedded
scripts/test-pack --host
scripts/test-pack --player
scripts/test-pack --block
scripts/check-spawn
```

The pinned selection contains 16,087 file paths and 15,184 distinct SHA-256 values, including 404 top-level mod JARs. It excludes optional files, client-only files, resource packs and shaders. The staging tool checks the complete path, name and hash list before using any file. Without `--cache-only` it prints an extra disposable game directory.

The first stock run in `.work/full-1x5z1ohw` reached `Done`, saved and stopped. It loaded 15 startup scripts and 54 server scripts without script loading errors. Stock logs also contain missing recipe tag and loot-table errors. The pack's Default Server Properties mod overwrote the requested flat-world settings on first boot. This run generated normal terrain inside the isolated namespace. The harness now overrides both property files in the scratch copy and verifies the effective settings. The default heap cap is 4608 MiB and can be changed with `--heap`.

The [test-only listener](../tests/pack/BreakListener.java) runs FML inside the Rust integration test process, writes registry tables inside the sandbox and refuses all gameplay callbacks. It does not whitelist the pack for the ordinary listeners. The optional host test adds the context adapter and attempts setup and teardown of the server metadata. Neither embedded run is allowed to produce Java terrain files.

The host run in `.work/full-q1dkjb86` loaded 433 mod IDs including the test adapter. It completed both sets of scripts, loaded 46 chapters and 1,889 quests, reached the ready event and shut down normally with zero Java region or level files. The original challenge board classes saved and reloaded all ten boards and 240 auxiliary offsets. The FTB listing index matched 35 original recipe files twice and cleared on close. The test starts no player session and advances no world ticks. It cannot establish progression or terrain parity.

The separate player test in `.work/full-f9nwgp1e` completed login and logout for an offline owner through the same 433-ID host. Spark timed out waiting for world statistics. This test calls the server callbacks directly, with no client, chunks or game ticks. The smaller live reruns in `.work/ftb-pj1i2f8k` and `.work/real-91j2ojde` matched all 24 stock claim decisions and confirmed the Auroral item count change and both claim commands.

Use `scripts/stage-pack --client --cache-only` for the complete release. This includes 17,773 paths and 16,372 distinct verified files. After `scripts/prepare-client`, `scripts/test-pack --client` launches the pack on its own private X server in a network namespace and looks for the title screen. The isolated run in `.work/full-83mqi9zn` loaded all three client scripts, reached the title screen and exited successfully with a 3,600 MiB heap cap. Resident memory reached about 5.5 GiB. This excludes memory for a concurrent server. The stock multiplayer comparison uses `scripts/test-client --stock --chisel`. The corresponding Horizon command is `scripts/test-client --chisel --commands`. Run heavy tests and engine compilation separately on memory-constrained systems.

### Spawn pyramid

The pack requires `ftbevolutioncompanion:spawn_pyramid`. Stock uses a Java structure implementation, forced jigsaw rotation and a custom biome, plus scripts for claims, player effects and waystones. The four original templates contain 832,636 records including air. Matching keys and properties directly against the pinned Horizon facts leaves 489 unmapped states across 28,857 records. Of these, 209 states have Minecraft keys with an extra `essentia_logged=false` property. The remaining 280 template property combinations cover 32 modded block keys. NeoForge decodes them to 238 unique runtime states. Some of the modded blocks also have redundant properties in the original templates. Fourteen kinds of block entity occur in the templates, including the companion mod's challenge boards.

`scripts/check-spawn` reads all four templates and writes a local mapping under `.work/ftb/100663/spawn.json`. Use `scripts/check-spawn --embedded .work/full-XXXX` with a registration run to compare against the game's own decoded states. The checker exits unsuccessfully if any used state is unmapped. It never replaces unknown blocks with air. Mapping a palette does not implement the structures, block entities or event callbacks.

The embedded run in `.work/full-4b093rbz` loaded 432 mod IDs and completed JVM teardown. It identified 29,873 exact shared states among Horizon's 35,723 built-in states. The Java pack registered 802,806 states in total. Its largest state ID was 802,805. The following counts exclude entries under the Minecraft namespace.

| Registry | Entries |
| --- | ---: |
| Items | 40,006 |
| Blocks | 32,414 |
| Fluids | 498 |
| Block entity types | 1,524 |
| Entity types | 637 |
| Menu types | 1,023 |
| Recipe serializers | 442 |
| Data component types | 1,672 |

The combined check below uses the stock save as an independent reference. On this machine all ten 5×5 boards were present in fully generated chunks. The saved ranks ran from 1 to 10 and all 240 offsets pointed to the expected cores. The Java decoder resolved all 209 extra-property cases to known states. The remaining 280 unmapped states account for 21,793 template records. This count includes every template record, even if a worldgen processor would later replace it.

```sh
scripts/check-spawn --stock .work/full-1x5z1ohw --embedded .work/full-4b093rbz
```

### Testing the pyramid on Horizon

`scripts/test-spawn` is a negative control. It installs twelve pinned data files including the structure, fixed placement, pools, templates, biome and biome tag in an isolated flat world with a Horizon-compatible pack header. In `.work/spawn-j5lojyro` the server enabled the data pack, reported an unresolved `ftb:pyramid` biome and placed a vanilla swamp hut successfully. The `place structure ftb:spawn_pyramid` command returned `Failed to place structure`. The test checks for both failures. This rules out direct placement with those files alone.

Use the seed from the stock world's `data/minecraft/world_gen_settings.dat` with the planner. The first normal-terrain stock run used the seed below. Keep the stock and registration runs separate. Replace the example paths with the corresponding local outputs.

```sh
scripts/test-pack --structure 3039744532556605841 --player
scripts/check-spawn --stock .work/full-1x5z1ohw --embedded .work/full-peqo92nw
scripts/test-spawn --embedded .work/full-peqo92nw
```

The planning run in `.work/full-peqo92nw` loaded 433 mod IDs, checked all nine candidate chunks around (-4, -4) through the registered structure set, and called the original `SpawnPyramidStructure` through `Structure.generate`. The FTB Mixin forced the rolled 180° rotation to NONE, matching stock. The complete serialized start matched the stock save, including the four bounding boxes and junctions. Projecting the template coordinates through those pieces matched all ten saved board positions, ranks and 240 offsets. The embedded JVM wrote no terrain. The first attempt exposed a seed override by Default Server Properties. The test now sets both copies and checks the live seed.

`check-spawn` still reports 280 missing states against the **base** registry and exits with a diagnostic. The separate storage test uses the planner's canonical templates and declarations for 32 custom blocks. The Java codec checks the registered block key before writing each palette entry. The exporter enumerates 4,273 possible states across those blocks. The test validates that each state set forms a complete product of its properties, then creates disposable local content packages. The packages use invisible stone templates solely to test names, properties and storage. They have no block items or custom behavior. Do not use them for play.

`HORIZON_JAVA_BLOCK_ENTITIES` optionally binds declared content blocks to block entity types before the engine finalizes its registries. The test derives these bindings from the templates and NeoForge's registry. The adapter refuses unknown blocks, duplicate memberships, cross-namespace bindings and vanilla overrides. Horizon validates and stores the merged declarations. Placement follows the pack's recovery script using `place template` at the coordinates from the Java plan. Normal terrain integration, claim setup, teleportation and interactive behavior remain separate requirements.

After building the patched engine, add `--live` to the storage test to load the complete server pack inside Horizon. This path runs in a private network namespace. The preflight export supplies the declarations because Horizon constructs its registry before booting the JVM. The Java planner runs again on each boot. The harness checks the start, block definitions, original template bytes after canonicalization and decoded palette entries against the preflight output. A name or property change stops the test. The numeric Java IDs may change.

```sh
scripts/test-spawn --embedded .work/full-peqo92nw --live
```

A first live run in `.work/spawn-pks3ng1v` caught 160 changed IDs for `waystones:prismarine_waystone`. Its default ID moved from 597823 to 599103 while the registered properties stayed identical. The harness now rebuilds a one-to-one table from the names and property values and checks the defaults independently. This table validates storage and does not provide full-pack packet mapping.

The save comparison expands bare default states using the registry that Horizon actually built. It allows omitted empty `components` and `Items` fields. Missing nonempty data, different ranks or offsets, duplicate entities and unmatched custom state records fail the check. No modded client can play with these storage declarations. In particular the placeholder geometry, lighting and rendering are unsuitable for play.

The live run in `.work/spawn-zw8zfi4l` completed creation and restart. Both processes loaded the server pack, reran the planner, remapped 160 IDs and shut down without Java terrain files. Horizon's registry reached 39,996 states. The test compared all 21,793 custom block records and 336 modded block entities after each shutdown. The latter included ten challenge boards, 240 links, 80 trapdoors, two waystones, two blood stains and two dig spots. The server reported 19,907 ms behind during placement. This is a bulk import on a disposable flat world. It does not establish playable performance or vanilla block parity.

### Spawn biome and player events

The initial live save reported plains at spawn. In the stock save FTB Companion used `ftb:pyramid`. A separate Horizon content package now registers the original biome JSON before the engine loads its registries. The storage harness reads the FTB Companion spawn configuration, computes the inclusive bounds in four-block biome cells and issues one `fillbiome` command per layer. It also sets world spawn to (0, 266, 47). This is an explicit import, while the original Java mod alters the biome source during generation. The harness verifies all 30,625 cells in the stock reference and checks the same coordinates in Horizon after creation and after restart.

The storage run in `.work/spawn-b3fouw3e` confirmed the full biome box, seed, spawn point, blocks and block entities on both saves. The final `--live` run in `.work/spawn-9b0o6kln` also passed all these checks after creation and restart with 68 biomes in the engine registry. Using `place template` leaves the Rust chunks without the stock structure start and references. The importer keeps the Java-generated start under `.horizon-neo/pyramid-start.nbt` alongside the matching world after checking the save.

```sh
scripts/test-pack --player-tick
scripts/test-pack --snapshot .work/spawn-b3fouw3e
```

The first command is a negative control. Without any authoritative world information, Auroral's Shimmerweave handler requested the block at the player's feet. Supplying just that block revealed another read directly below it. The next attempt supplied a cube of 4,913 cells, which reached FTB Quests and failed in `StructureTask.canSubmit`. Quests uses Minecraft's structure manager to check whether the player is inside a particular structure.

The second command posts a single NeoForge player post-tick event at tick 200 for an offline player on the server thread. The block view covers a 17×17×17 cube around the saved spawn. Every block in the palette must round-trip through Java without a change. Nautec's fishing zone handler also asks for the height and biome as far as 32 blocks away. The test exports the four saved heightmaps and full biome palettes from 182 generated columns. It uses the original Java biome sampler with the matching seed. The harness checks that the biome at the player agrees with the saved spawn area. The structure query uses the saved plan and two temporary metadata chunks at the structure-start and structure-reference stages. The test rejects additional structures and does not register terrain with Java. This replay cannot supply a live player inventory, advance the server tick loop or apply changes back to Horizon.

The replay in `.work/full-0zg_ls4e` loaded 433 mod IDs. The game found the player inside the saved pyramid, completed the event, and reported a slow-falling effect with duration 1,200 and amplifier 4. The event is a snapshot of tick 200. There were no 199 preceding Java ticks or connected clients. Spark timed out requesting statistics during some isolated host tests.

A previous run created four empty POI files because Java did not have Horizon's index. The replay now gives Java detached copies of the four point-of-interest regions. Java rewrites the version from 5023 to 4790 and can reorder records. The harness compares every section and record after sorting by position, including the types and available tickets. All 88 farmer and 24 fisherman records matched. It also requires identical SHA-256 values for the source files and rejects extra regions, external chunk streams and Java level files. Never mount the original world in the Java process.

### Limits of the combined run

The final combined test ran the original server pack in Horizon with a 4,000 MiB JVM heap cap. The storage harness used an offline flat world with no connected players. The engine reported 18,027 ms behind during bulk placement. Readiness is the dedicated server's own startup measurement. Memory figures come from Linux process status and MemAvailable at that instant. They are not peak requirements for gameplay.

| Phase | Ready after | Resident at ready | System memory available |
| --- | ---: | ---: | ---: |
| Create | 255.165 s | 4,381,388 KiB | 2,342,784 KiB |
| Restart | 208.206 s | 4,288,484 KiB | 2,379,364 KiB |

The full client alone reached 5,797,796 KiB resident during the separate title-screen run. The host had no swap. Running the full client and server together exceeded the available memory budget. No full-pack join was attempted. A larger host or separate client would address that testing constraint. The combined profile still needs live player and world callbacks, interactive blocks, registry and network synchronization, and coverage of the remaining required transformations. Never point these tests at a player save.

### Blaze block and inventory persistence

`scripts/test-block` uses the pack cache from `scripts/stage-pack --cache-only`. It builds a private Horizon package for `ftb:blaze_block` based on the pinned KubeJS definition, using the pack's original forward and reverse recipes. The embedded test verified the registered block's hardness 2, blast resistance 6, light level 10, tool requirement and stone sound. The full Java pack assigned state 802802. The isolated Horizon test assigned 35723. This is a manual mapping and uses a local placeholder model for the packet test. Horizon does not execute KubeJS in this case.

In `.work/block-9qwms3x7`, nine blaze rods yielded one block. A protocol 777 client placed it in survival. The server saved with a second crafted block in a chest. After restart the client checked the placed state in a fresh chunk packet. The server checked the chest contents. Mining produced one matching item and cost one durability. Transferring the saved block to a crafter yielded nine rods. An earlier run started mining immediately after teleport and failed to break the block. The test now verifies the pickaxe and drains the pending player updates first.

The full stock pack comparison in `.work/full-u2tnc78u` used `scripts/test-pack --block` with an isolated flat world. The same crafter consumed nine rods and produced one block. Moving that block back to the crafter yielded nine rods. The harness verified both effective server settings and world save.

### Observed Mixin coverage

After `scripts/audit-pack --scan`, compare two local run directories with `scripts/audit-mixins .work/full-1x5z1ohw .work/full-3u03lp0l`. The second run reached the ready event and encountered the AE2 shutdown problem described in the [threading notes](neoforge.md#thread-ownership-in-the-ftb-profiles). The tool reads the actual Mixin debug logs, finds active nested libraries using FML's loader output and inspects method annotations with the JDK class-file API. Its `mixins.json` stays in the comparison directory. Four records used partially parsed config metadata.

The first comparison resolved 1,600 unique stock class and target pairs and 2,401 method annotations. The embedded run contained 1,538 of those pairs. Of the 62 seen only on stock, 57 came from required configs. A config's required flag does not imply every injection runs during play. Loading a target class also does not establish that Horizon called its transformed method.

* FTB Evolution Companion injects a cached directory listing into Java's `FilePackResources`. The host test checks recipe bytes, cache reuse and release on close.
* Its pyramid rotation Mixin redirects the random rotation inside `JigsawPlacement.addPieces`. Stock world generation and the explicit Java planner both ran the redirect. Horizon's Rust generator never enters that Java method by itself.
* Chisel transforms Java's `CloneCommands`. Seeing this Mixin in both logs does not verify cloning with Horizon's command implementation.

### Chisel block profile

`scripts/test-ftb --only chisel` loads the Chisel and CTM JARs alongside the three FTB JARs. The FML test in `.work/ftb-k1x0lxqi` confirmed a break event for `chisel:futura_matrix`, checked claim actions and rejected malformed channel offers. The block uses hardness 5, resistance 6, light 0 and requires a tool. Its IDs depend on the exact registry set.

| Profile | Item | Block state |
| --- | ---: | ---: |
| Horizon with the single matrix declaration | 1658 | 35723 |
| NeoForge with the small Chisel group | 9776 | 40924 |
| Full Java pack | 30150 | 783193 |

`scripts/test-remap` links to the protocol library from the development build and runs separate processes for the Auroral and Chisel mappings. The large-ID test checks bidirectional translation, a 20-bit Java state palette, preservation of vanilla tables, and refusal of conflicting mappings. The two small content profiles are mutually exclusive. Chisel palette synchronization, custom tools, machines and general connected-block behavior remain unsupported.


The client comparison passed on stock in `.work/real-ayueublw` and on Horizon in `.work/real-2u410th6`. The original Chisel JAR uses version `26.1.2.21`. Horizon requires a semantic version, so the private one-block content package uses `26.1.2+21`. The adapter verifies the reviewed package and the Java item, block and state IDs. Horizon negotiated 67 play channels and sent a 1,539,860-byte frozen registry snapshot. The test gave the player two items and used a real right click. Both servers confirmed the block and a remaining count of one. To distinguish server updates from prediction, each server cleared and restored the block. The client observer saw the expected sequence of state IDs 40924, 0 and 40924. The Horizon session then confirmed both FTB commands. The original Chisel and CTM JARs handle client rendering. Custom player palette attachments are outside this profile.
