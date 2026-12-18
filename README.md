# Horizon Java compatibility layer

Run an unmodified NeoForge modpack under [Horizon](https://github.com/horizon-rust/horizon)
without changing what players install. For multiplayer, **NeoForge still runs
the Java mods, world and tick loop**. Horizon supervises the server. The
separate experiment that runs a Rust simulation is not a replacement for
NeoForge.

**Not an official Minecraft product. Not approved by or associated with
Mojang or Microsoft.** This is an independent project, not an official FTB
or Horizon release.

## What works and what doesn't

| Feature | What works today | Current limits |
| --- | --- | --- |
| [Managed multiplayer](#automated-setup-linux-and-windows) | Install, start, check status and stop a server. Players join with the matching modpack, without Horizon. | The installer targets Minecraft **26.1.2** and NeoForge **26.1.2.130**. Supervision alone does not speed up ticks or terrain generation. |
| [Other packs](#use-another-neoforge-server-pack) | Import a trusted server ZIP containing the mod JARs. The installer leaves those JARs unchanged. | Not a CurseForge client export or a universal pack installer. Packs that rely on custom launch scripts may need additional setup. |
| [Existing worlds](#already-playing-on-an-evolution-2-server) | Back up a stopped server, migrate a copy to Horizon, or export current progress back to stock NeoForge. | Migration requires online mode and a matching loader. No live migration, version upgrades or save merging. Check for custom mod data outside the copied paths. |
| [Native terrain](docs/native-terrain.md) | Optional Rust calculations and parallel Java generation can improve exploration speed. | Experimental and off by default. Generation order and decoration can differ. Use disposable worlds; reverting does not undo generated chunks. |
| [Rust simulation via JNI](#experimental-rust-simulation-with-jni) | Tests cover selected Java callbacks, block breaking, FTB claims and modded block storage. | Not full-pack gameplay. General player interactions, live modded player ticks and full registry sync are not supported. |

**Tested packs:** [FTB Evolution 2 1.12.0](docs/compatibility.md) is the
primary target. Tests include a real client join, selected machines and
recipes, and reopening a save on stock NeoForge after playing on Horizon.
[All the Mods 11 0.17.0-beta](docs/atm11.md) passed Linux server checks;
a client join was not tested for that pack. These checks do not cover every
mod feature.

## Run FTB Evolution 2 multiplayer

For a new server, follow [automated setup](#automated-setup-linux-and-windows).
To try the [terrain experiment](docs/native-terrain.md), install with
`--native-terrain` and use `start-fast.bat` (Windows) or `start-fast.sh`
(Linux) in the new server directory. See the
[flight benchmark](docs/native-terrain.md#moving-frontier-benchmark)
for results and limitations.

### Already playing on an Evolution 2 server?

**Stop the server and make a full backup first.** To migrate a stock
online-mode server on Minecraft 26.1.2 / NeoForge 26.1.2.130, point
`--migrate` at its **server root**, not the world folder. Use a new
destination outside that directory. Keep backups outside Git checkouts;
they can include credentials, player data and the entire modpack.

```sh
# Linux: stop the old server first, then run from the Horizon checkout.
./install.sh --backup /srv/evolution2 --dir /mnt/backups/evolution2-before
./install.sh --migrate /srv/evolution2 --dir /srv/horizon-evo
/srv/horizon-evo/start.sh
```

```powershell
.\install.bat --migrate "D:\Servers\Evolution2" --dir "D:\Servers\HorizonEvo"
& "D:\Servers\HorizonEvo\start.bat"
```

The installer copies the save and existing pack files instead of downloading
a replacement modpack. Test locally first; the original stays in place.

**Want stock Java back with your latest progress?** Stop Horizon completely,
then export a separate NeoForge server. This is different from going back
to the pre-migration backup.

```sh
./install.sh --revert /srv/horizon-evo --dir /srv/evolution2-return
/srv/evolution2-return/run.sh
```

See [migration checks](docs/managed-server.md#migrate-an-existing-server)
and [backup and rollback](docs/managed-server.md#backup-and-rollback).

### Automated setup (Linux and Windows)

Extract the repository ZIP or open your checkout. Run the installer from
the folder containing `install.bat` and `install.sh`, **not** from `scripts/`.
You don't need to install Python, Git, Rust, Visual Studio, Java or
Minecraft 26.3 first. The installer downloads private tools under `.work/`.
See [supported platforms and setup](docs/managed-server.md#automated-install).

| Action | Linux | Windows (PowerShell) |
| --- | --- | --- |
| Install once | `./install.sh` | `.\install.bat` |
| Start | `./start.sh` | `.\start.bat` |
| Check status from another terminal | `./start.sh status` | `.\start.bat status` |

The installer asks about the Minecraft EULA, builds Horizon's supervisor,
downloads the pinned server pack and NeoForge, and installs the bridge.
It reuses a detected JDK 25 or puts a verified private copy under
`Evolution2/runtime/`. Pass `--private-java` to force the local copy.

Wait for `[Horizon/INFO]: Done (NeoForge control ready)`, then enter
`whitelist add YourMinecraftName` in the server console. Launch **FTB
Evolution 2 1.12.0** and choose **Multiplayer → Direct Connection**.
Use `127.0.0.1:25565` on the server machine. For other computers,
[configure the LAN address](docs/managed-server.md#run-and-invite-players)
before starting. Type `stop` in the console to save and shut down.

**Existing Linux installation in `.work/evolution-server`?** Keep using
`scripts/evolution run`. The automated installer creates a separate world;
it does not migrate or replace the old one.

### Use another NeoForge server pack

Supply a **trusted local server ZIP** containing the actual mods, not a
CurseForge client export. Currently limited to Minecraft **26.1.2** /
NeoForge **26.1.2.130**. For example, with [All the Mods 11 0.17.0-beta](docs/atm11.md#install-atm11):

```powershell
.\install.bat --pack "$HOME\Downloads\ServerFiles-0.17.0-beta.zip" --native-terrain --dir ATM11
.\ATM11\start-fast.bat
```

Linux uses `./install.sh` with the same options and `./ATM11/start-fast.sh`.
Use a **new** directory and start from that installation, not the repository's
Evolution 2 shortcut. See [what gets imported](docs/managed-server.md#local-server-zips).
Without `--pack`, the installer still downloads Evolution 2.

## Experimental Rust simulation with JNI

The unmodified **FTB Chunks, Teams and Library** JARs from FTB Evolution 2
1.12.0 now enforce personal overworld claims in an isolated Horizon test.
An owner could mine inside the claim. A visitor could mine only outside it
until the owner unclaimed the chunk. The test repeats after a server restart.
A real 26.1.2 NeoForge client also joined, received the FTB configs and world
ID, and confirmed claim and unclaim in chat. The same client placed a Chisel
Futura Matrix block on Horizon and saw the server remove and restore it.
The [compatibility matrix](docs/ftb-evolution-2.md) distinguishes this profile
from the smaller [OreGuard](tests/oreguard/OreGuard.java) event fixture.

**The Rust simulation does not support full-pack gameplay.** In an isolated Horizon server,
the embedded pack planned the spawn pyramid, and Horizon saved and reloaded
21,793 custom blocks and 336 modded block entities. This test uses storage-only
block declarations with placeholder geometry. The server also restored all
30,625 cells of the spawn biome. An isolated replay of one player event used
the saved world to find the structure and apply the pack's slow-falling
effect. Block interactions, live player ticks and full client registry sync
remain unsupported. The full client reached the title screen in a separate
test. Use disposable worlds only.
The adapter covers a small part of player and level access, and a successful
mining test says nothing about protection for other actions or dimensions.

## Pack target

[FTB Evolution 2 1.12.0](docs/ftb-evolution-2.md) is the primary compatibility
target. NeoForge tests default to **Minecraft 26.1.2 and NeoForge 26.1.2.130**.
The Rust engine still simulates 26.3. The local harness enables Horizon's
older-client adapter for protocol 775. The mining harness uses a vanilla
protocol client. A separate Linux test uses the real NeoForge client.

After preparing the engine and resources, run the following from the repo root.

```sh
export JAVA_HOME="$PWD/.work/jdk25"
scripts/neoforge
scripts/test-neo
python3 scripts/smoke.py --compare
scripts/test-ftb
scripts/test-recipes
```

For the real client comparison on Linux, use JDK 25, Xvfb, xauth, xdotool and
software OpenGL. Each command runs on a fresh local test world.

```sh
scripts/prepare-client
scripts/test-client --stock --chisel
scripts/test-client --chisel --commands
scripts/test-client --registry --commands
```

Run `scripts/test-ftb --only chunks` for live mining with the real mods,
`--only sessions` for personal and party membership changes through JNI,
`--only registry` for Auroral, `--only chisel` for Chisel and CTM, and
`--only guards` for negative
tests. The ordinary `neo` listener still rejects Chunks. The `context` listener
accepts the pinned FTB group and its server adapter. The `registry` listener
also requires the pinned Auroral JAR. The [pack notes](docs/ftb-evolution-2.md) cover the
test setup, separate client test and limitations. Use `HORIZON_TARGET=26.3`
for the earlier NeoForge regression with `scripts/neoforge`, `scripts/test-neo`
and `python3 scripts/smoke.py --compare`.

The recipe test runs two unmodified vanilla-only JSON recipes from the pack’s
Auroral JAR through a crafter on each server. Both restored eight ice, one
bucket and one snow block from the saved chests. Only stock executes Auroral
code in that comparison. A separate experiment checks one Auroral item using a real 26.1.2 client.
The [full-pack tests](docs/ftb-evolution-2.md#full-server-pack) use Bubblewrap
and disposable copies of the release files. They exercise stock server startup,
embedded registration and spawn compatibility separately.

## Tested versions

[versions.env](versions.env) pins the engine. [The loader profile](scripts/neo_profile.py)
selects the Java target. Tests ran on Linux aarch64 with
Rust 1.100.1 and Temurin HotSpot 25.0.5.1+2.

| Component | Version |
| --- | --- |
| [Horizon](https://github.com/horizon-rust/horizon/tree/0e83be024f6e44dc83ef86eb53c0f97baada063b) | `0e83be024f6e44dc83ef86eb53c0f97baada063b` |
| Horizon simulation | Minecraft 26.3, protocol 777, official unobfuscated names |
| Default Java target | Minecraft 26.1.2, protocol 775, NeoForge 26.1.2.130, NeoForm 26.1.2-1 |
| Default loader and bus | FML 11.0.15 and bus 8.0.5 |
| Regression target [NeoForge](https://maven.neoforged.net/releases/net/neoforged/neoforge/26.3.0.119/neoforge-26.3.0.119.pom) | 26.3.0.119, [NeoForm 26.3-1](https://maven.neoforged.net/releases/net/neoforged/neoform/26.3-1/) |
| Regression loader and bus | 12.0.17 and 8.0.5 |
| JNI | jni-rs 0.21.1, invocation enabled |

## Results on December 14, 2026

A loopback protocol client mined diamond ore and then stone using a fresh
diamond pickaxe. Each Horizon demo case began on a copy of one saved flat
world. The NeoForge comparison used separate flat worlds with the same seed.
The table describes the **ore**. In every case stone became air, dropped one
cobblestone and cost one durability point.

| Server | Ore position on reconnect | Drops | XP orbs | Tool damage |
| --- | --- | --- | --- | ---: |
| Upstream Horizon | Air | 1 diamond | Yes | 1 |
| Patched Horizon, Java disabled | Air | 1 diamond | Yes | 1 |
| Patched Horizon, demo listener | Diamond ore | None | None | 0 |
| Patched Horizon, throwing listener | Diamond ore | None | None | 0 |
| Stock NeoForge, OreGuard | Diamond ore | None | None | 0 |
| Patched Horizon, embedded NeoForge and OreGuard | Diamond ore | None | None | 0 |

The protocol test checks server state and inventory, spawn packets, action
acknowledgements and the actual chunk sent on reconnect. A separate offscreen
test drove an unmodified Horizon client through mouse input against the demo
listener. It read back diamond ore in the client world after cancellation,
air after the stone break and the ore still present at the end. This checks
settled client state. It does not measure transient visual artifacts.

The [NeoForge notes](docs/neoforge.md) record the SHA-256, API descriptors,
loader lifecycle, registry checks and unsupported features. The [measurement
notes](docs/measurements.md) describe the test workloads and local evidence.

## Run in this workspace

The private JDK, prepared resources, server directory, engine builds and
NeoForge installation are under `.work/`. Tests launch isolated processes.
Run the load tests separately from builds and other heavy workloads.

```sh
export JAVA_HOME="$PWD/.work/jdk25"
cargo test --locked --release -- --nocapture --test-threads=1
cargo clippy --locked --all-targets -- -D warnings
cargo fmt --check
python3 -m unittest discover -s tests
python3 scripts/generate.py --check

scripts/test-neo
python3 scripts/smoke.py --compare
python3 scripts/smoke.py
xvfb-run -a python3 scripts/smoke.py --client
python3 scripts/smoke.py --load
python3 scripts/smoke.py --embedded --load
```

The ignored Rust child runs once per parent test because HotSpot cannot
restart inside a process. The ignored FML cases run via `scripts/test-neo` and `scripts/test-ftb`.
Exceptions are expected in the failing listener, wrong state, missing method
and unsupported player tests. The offscreen test needs a working graphics
backend. Here it used Xvfb and Mesa software rendering. `--stock` additionally
checks the protocol client against the unmodified Minecraft server JAR.

The smoke tests use a temporary loopback port with offline login, compression
off and no whitelist. Keep those settings local. Each run saves logs and worlds
under the printed `.work/smoke-*/` directory and stops the servers.

## Prepare a new checkout

Use Bash, Git, Python 3.11+, Rust with rustfmt, JDK 25, curl and the Linux build
dependencies for Horizon. Set `JAVA_HOME` to that JDK. Use your own local
Minecraft 26.3 launcher install and matching server JAR. Review the
[Minecraft EULA](https://www.minecraft.net/en-us/eula) and supply
`.work/server/eula.txt` if you agree. The scripts copy it into the local test
directories. Keep game files, generated resources, worlds, downloads and JDK
in the ignored `.work/` tree.

```sh
scripts/checkout
HORIZON_MINECRAFT_DIR="$HOME/.minecraft" HORIZON_SERVER_JAR="/path/to/server.jar" scripts/prepare
scripts/build
scripts/neoforge
```

Preparation validates the game files against Horizon's research lock. Its
default paths here are `.work/mc` and `.work/mc/server.jar`. Set
`HORIZON_SERVER_JAR` for `--stock` if it lives elsewhere. The build shares a
dev target directory between the clean upstream baseline and the second
worktree with [the engine patch](patches/horizon.patch). The patch assumes
that layout. After changing Rust code run `scripts/build engine`.
`scripts/neoforge` is needed only for the FML cases.

## Manual demo

Use an isolated server directory with an accepted EULA and local-only
`server.properties`. The following command runs the dedicated executable
directly. Use `stop` to save and shut down the VM.

```sh
root=$PWD
export HORIZON_JAVA_LISTENER="$(scripts/listener)"
export HORIZON_JAVA_TRACE=1
cd .work/server
scratch=$(mktemp -d)
export HORIZON_HOME="$scratch/home" HORIZON_LAUNCHER_HOME="$scratch/launcher"
export XDG_DATA_HOME="$scratch/data" XDG_CONFIG_HOME="$scratch/config"
export HORIZON_LAUNCHER_NO_SELF_UPDATE=1 HORIZON_NO_AUDIO=1
"$root/.work/engine-bin/horizon-engine" --resources "$root/.work/resources" --dedicated --nogui
```

Leave `HORIZON_JAVA_LISTENER` unset to disable Java. The disabled path skips
JVM discovery and loading. Only use trusted code with this bridge. The simulation
thread waits for each callback. In the FTB profiles a single NeoForge server
thread owns the Java objects. Opt-in network registration uses a connection
thread. Startup errors abort an enabled server.

## Where the callbacks run

`horizon-server/src/engine.rs` is the supervisor. The dedicated role in
`horizon-client/src/game/runtime/loading_window.rs` calls `Game::run_dedicated`.
The bridge starts one JVM there, verifies its methods and a ping result of
42, and keeps that thread attached until the server lifecycle ends. Each
callback has a bounded JNI local frame. No Rust pointers cross into Java.

| Horizon hook | Java method | Contract |
| --- | --- | --- |
| `break_block` | `cancelBreak(String block, int state, int x, int y, int z, Bindings.Actor actor)` | Boolean veto after native listeners and before removal |
| `player_destroyed_block` | `afterBreak(String block, int state, int x, int y, int z)` | Void notification after successful removal, before drops |

Guest actions reach `game.rs::break_block_as_player` through the LAN packet
and mining handlers. Existing vetoes skip Java. An exception during the first
callback cancels that attempt. An observer exception is logged after removal.
Either exception is cleared so subsequent calls can run. Horizon handles
prediction acknowledgements, inventory, statistics, drops and XP. Dig-start
effects, native callbacks and initial XP calculations can precede the veto.

The patch reads the acting connection during the guest's turn. JNI transfers
the UUID as two 64-bit values, plus the name, dimension key, game mode and position. Java receives
an immutable snapshot. Missing or synthetic actors yield `null`. Listeners
that need identity must handle that case explicitly. A snapshot can outlive
a session and cannot establish whether the player is currently connected.
Offline UUIDs in these tests identify local profiles only.

[The generator](scripts/generate.py) checks the [reviewed mapping](bindings/blocks.json)
against the upstream server hooks, native argument types and typed event
fields produced by `horizon-mod-api-gen`. It writes [Rust JNI calls](src/bindings.rs)
and [Java declarations](java/bridge/Bindings.java). Run `python3 scripts/generate.py`
to regenerate after an upstream build, or pass `--api PATH` to select one
`mod_api_generated.rs` if several builds exist. Rebuild custom demo listeners
for the new `cancelBreak` signature. The startup check rejects stale JARs.
NeoForge mods do not implement that interface.

Horizon’s mod host loads native and Wasm code. Its runtime handles registrations
and subscriptions within that model. The integration reuses Horizon's vocabulary,
native dispatch order and cancellation path, with FML owning Java discovery
and subscriptions. The post-removal event is specific to Horizon.

## License

Original work in this repository is licensed under the **GNU Lesser General
Public License, version 3 or (at your option) any later version**
(`LGPL-3.0-or-later`), matching the pinned Horizon project. See the
[LGPL text](LICENSE) and the [GPL v3 terms it incorporates](LICENSES/GPL-3.0.txt).
Upstream code, game files and mods retain their own terms. See
[component origins and licensing](THIRD_PARTY.md).

For development and testing, see [CONTRIBUTING.md](CONTRIBUTING.md).
For private vulnerability reports, see [SECURITY.md](SECURITY.md).
