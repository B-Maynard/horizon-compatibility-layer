# Evolution 2 multiplayer with Horizon (Linux and Windows)

Use this profile for FTB Evolution 2 **1.12.0** (Minecraft 26.1.2,
NeoForge 26.1.2.130). It runs the actual Rust `horizon-server` supervisor.
The [managed supervisor patch](../patches/managed-server.patch) starts
Java directly with NeoForge's platform-specific launch arguments. It
doesn't require Horizon's vanilla client resources.
A [server-only compatibility mod](../java/managed/HorizonManaged.java)
connects the supervisor to that JVM. No pack JAR edits, client-side Horizon
installation, or manual block mappings are needed.

**There is one world and one simulation.** NeoForge owns the player port,
authentication, registries, chunk generation, game ticks, saves and mod
packets. This profile doesn't run the Rust 26.3 simulation, the JNI experiment
or the older-client translator. Do not open this world in those profiles.
Horizon manages the process, configuration, console, status and shutdown.
The bridge supports live mod inventory, player stats, join/leave events and
commands on the Minecraft server thread. It's not a general implementation of
all Horizon control methods. Leave proxy, transfers, RCON, query, management
protocol, automated backups and chunk pruning off.

## Automated install

Use a private, writable directory and a normal user account. Keep the server
out of shared folders: its control credentials live under `.horizon/`.
Use trusted files only. The real server runs outside the test sandbox.

### What you need

* **Windows x64:** Windows 10 (1803+) or 11 with the built-in Windows
  PowerShell, `tar.exe` and `curl.exe`. Extract the project ZIP first, preferably
  under a short path such as `C:\Horizon`. There is no dependency on
  `python`, `py`, Visual Studio, Git or a system Rust installation.
* **Linux x86-64 or ARM64:** a distribution with glibc 2.31+, a POSIX shell,
  standard utilities (`tar`, `gzip`, `sha256sum`, coreutils) and `curl` or
  `wget`. If the ZIP didn't preserve executable bits, run
  `chmod +x install.sh start.sh`.
* Use an internet connection and allow several GB of temporary disk space
  for downloads and compilation. The first build can take several minutes.

The launchers fetch a checksum-verified private Python on Windows and when
needed on Linux. Windows uses a private GNU Rust toolchain and WinLibs GCC.
Linux can reuse Rust/Cargo 1.95+ and native build tools; otherwise setup
fetches Rust and/or Zig. The installer verifies the pinned Horizon source
archive and applies the bridge patch without Git. It keeps bootstrap tools
and build caches under `.work/` and doesn't modify your system PATH.
Pack staging can reuse an existing Python `requests` installation for
connection pooling, or use curl/wget. It does not install packages with pip.
The installed server does not need the build tools to start.

### Install once

From the repository root run **one** of the following:

```sh
# Linux
./install.sh
```

```powershell
# Windows PowerShell
.\install.bat
```

For example, to use a private Java runtime even on a PC with Java installed,
run `.\install.bat --private-java` in PowerShell. If an earlier version
stopped with “python is not recognized”, update the **whole checkout**
(including `scripts/`) and run that command again. Don't delete an existing
server folder. Use `--dir` to install another copy.

Review the [Minecraft EULA](https://www.minecraft.net/en-us/eula) and type
`yes` only if you agree. For noninteractive installation, supply
`--eula-file PATH` pointing to your accepted `eula.txt`, or `--accept-eula`
if you agree. No agreement is assumed.

The installer builds the pinned Rust supervisor, verifies and stages the
1.12.0 server files, runs the pinned NeoForge installer if not cached, and
compiles the Horizon bridge into `mods/horizon-managed.jar`. No modpack
files need to be copied manually. The default server directory is
`Evolution2/`. Use `--dir "PATH"` for a different **new** directory. Existing installations are never overwritten. If interrupted,
rerun setup; verified downloads in `.work/` can be reused.

**Java selection:** the installer checks `JAVA_HOME`, PATH and common JDK
locations for matching `java`, `javac` and `jar` tools (major version 25).
If none qualify, it downloads a SHA-256-verified Temurin JDK into
`Evolution2/runtime/`. Use `--private-java` to force this even with a matching
system JDK. The selected Java executable is recorded in `server.toml`
under `[engine].path`. The local path is relative to the server folder.
The installer doesn't change the system Java, PATH or registry. Keep a
selected system JDK installed or update that setting if you move it.

### Migrate an existing server

Use `--migrate` for a **stock, already played** dedicated server. This is a
copy, not a conversion, upgrade or in-place patch. The source must be a
trusted, self-contained, online-mode Minecraft 26.1.2 installation with one
NeoForge build (26.1.2.130) in `libraries/net/neoforged/neoforge/`. The
installer checks the loader argument files, not the modpack release number.
It refuses offline mode rather than changing player identities. Do not
switch an offline server to online mode just to pass this check.

1. Schedule downtime. Run `save-all flush` and `stop` on the old server,
   wait for Java to exit and disable automatic restarts. Make an independent
   full backup. Keep the server stopped while copying. Use a local drive
   with space for the save, pack and fresh runtime/libraries.
2. Keep the checkout and new directory **outside** the old server. From
   the repo root, use the folder containing `server.properties`, `mods/`,
   `libraries/` and the world as the source. For example:

   ```powershell
   .\install.bat --migrate "D:\Servers\Evolution2" --dir "D:\Servers\HorizonEvo"
   ```

   ```sh
   ./install.sh --migrate /srv/evolution2 --dir /srv/horizon-evo
   ```

   Accept the EULA only if you agree. The command doesn't start the server.
   It copies the folder named by `level-name` (default `world`), including
   dimensions, player data, inventories, advancements, server configs,
   FTB teams, claims and quest progress. It checks `level.dat`, tries the
   existing Minecraft session lock, skips `session.lock`, verifies copied
   file hashes and checks for changes during the copy. These checks are
   **not** a substitute for shutting down. The destination must not exist.
3. Review the printed world name, skipped items and `server.toml` in the new
   directory. The installer copies the [pack data directories](#local-server-zips)
   directly from your server, plus `data`, `easy_npc`, `iska_lib`,
   `codeofconduct`, player caches, ops, bans and whitelist. It does not
   modify pack JARs. Backups, logs, other worlds, startup scripts, JVM flags,
   bundled tools and unknown top-level files are not carried over. Check
   for custom mod storage outside these paths and set up backups separately.
   Linked files in copied data are not supported.
4. Horizon imports game settings from `server.properties` (including port,
   seed and difficulty) into `server.toml`. It starts **localhost only**
   with the whitelist enforced, even if the original was public. RCON,
   query, management, transfers and the old server's control secrets are
   not imported. Horizon regenerates both properties files at startup.
   Compare custom overrides from `default-server.properties` manually.
5. Start **the copy** with `& "D:\Servers\HorizonEvo\start.bat"` or
   `/srv/horizon-evo/start.sh`. Confirm the log names the expected world.
   Use `whitelist add YourMinecraftName`, join locally on the printed port
   with your existing client and account, and check your base, inventory,
   machines, dimensions, quests and claims. Stop and restart to verify
   persistence before [reopening access](#run-and-invite-players).

For the first migration, omit `--native-terrain`. Test accelerated
generation only on a separate disposable copy; it can change new terrain.

### Backup and rollback

**Stop first.** Run `save-all flush` and `stop`, wait for the JVM and
supervisor to exit and disable service restarts. Run these commands from
the checkout as the server owner. Each destination must be new and outside
the source. Nothing is started automatically. Neither command installs
mods, downloads a replacement pack or needs to rebuild Horizon.

**Save a point-in-time backup.** For example, before migration, and again
after playing on Horizon, use separate destinations on a backup volume:

```sh
./install.sh --backup /srv/evolution2 --dir /mnt/backups/evolution2-before
./install.sh --backup /srv/horizon-evo --dir /mnt/backups/horizon-before-revert
```

The backup is a private, uncompressed directory copy, **not** a world-only
ZIP. It includes the server's mods, worlds, launchers, configuration, logs,
credentials and any existing backup archives. Allow enough free space and
restrict access. `--backup` refuses destinations inside Git checkouts,
even for a restore. It preserves files such as the original `.gitignore`
rather than injecting ignore rules. Session and supervisor lock files are omitted. Symlinks
are rejected except for internal JDK license links, copied as files. The
installer compares SHA-256 hashes and checks for changes while copying,
but can't protect against every concurrent writer. Keep the server stopped.

**Roll back to the old point in time:** Start the untouched original if
it is still available. Alternatively, copy the saved directory into a
fresh working folder and run its original launcher there, for example:

```sh
./install.sh --backup /mnt/backups/evolution2-before --dir /srv/evolution2-restored
```

Check any absolute paths in launchers, service units, Java settings and
mod configs before starting. A backup retains the original network settings.
Keep the backup itself offline. This option does **not** include play
after the backup.

**Go back to stock NeoForge with the latest progress:** use `--revert`
on the stopped, previously launched Horizon installation or its backup:

```sh
./install.sh --revert /srv/horizon-evo --dir /srv/evolution2-return
/srv/evolution2-return/run.sh
```

The export copies the active world, pack mods, the same server data paths
as migration, libraries, EULA and any local runtime. It leaves out Horizon's
adapter, terrain add-on, native library, supervisor and control state.
Review the skipped top-level files for custom mod data. Both properties
files use the last generated `server.properties`, not pending `server.toml`
edits. The world name must match. Only generated, single-line `key=value`
settings with unique, unescaped keys are accepted. If you hand-edited the
file, check the settings in `server.toml` and let Horizon regenerate it
before stopping the server and retrying. The new server starts localhost-only
with whitelist enforcement. Review the properties and `user_jvm_args.txt`
(default maximum heap 8 GiB) before going live. `run.sh` runs Java directly
using the copied runtime, then `JAVA_HOME` or `java` on PATH (Java 25).
On Windows use `.\install.bat` with the same options and start `run.bat`.

Check inventory, claims, quests, dimensions and machines before redirecting
players or a systemd unit. Do not run both copies as live servers. Export
doesn't undo already-generated chunks, merge divergent saves or remove the
source. For a remote Linux test with the default port, you can keep the
server bound to loopback and use `ssh -L 25566:127.0.0.1:25565 user@host`
from your client machine, then join `127.0.0.1:25566`.

### Local server ZIPs

Instead of downloading Evolution 2, pass `--pack "path/to/server.zip" --dir NewServer`
to `install.bat` or `install.sh`. Use a **new directory** and the start
scripts inside it. The usual EULA, `--private-java` and optional
`--native-terrain` flags apply. See the [ATM11 example](atm11.md#install-atm11).

* Supply a **trusted, complete server distribution** with `mods/*.jar`
  at the root or inside one enclosing folder. Horizon does not resolve
  CurseForge file IDs, download omitted mods, or run the pack's setup scripts.
  The ZIP and mod contents are **not** authenticated by Horizon. Only use
  sources you trust: mods and scripting frameworks execute code at launch.
* The loader must be **NeoForge 26.1.2.130** (Minecraft **26.1.2**).
  The installer checks a bundled `neoforge-VERSION-installer.jar` against
  the pinned hash, or reads the loader from `manifest.json`, a
  `NEOFORGE_VERSION` assignment in `variables.txt` or a start/run script,
  or a literal NeoForge launch argument path. Missing or conflicting pins
  fail installation. Horizon uses its own verified loader, never the ZIP's.
  Matching the version is not a guarantee that every mod works.
* The installer copies `mods`, `config`, `defaultconfigs`, `configureddefaults`,
  `local`, `kubejs`, `kubegroovy`, `scripts`, `datapacks`, `global_packs`,
  `resourcepacks`, `patchouli_books` and `server-icon.png` unchanged. It
  lists skipped top-level items. Check that list before starting: packs
  requiring other files or custom bootstrap logic may not work. Links,
  unsafe paths, more than 100,000 entries or over 8 GiB uncompressed
  are rejected.
* This is not a world migration. Existing saves, operators, server properties,
  JVM arguments and bundled runtimes aren't imported. External packs start
  with a generic MOTD, view/simulation distances 8/5, online mode, localhost
  binding and enforced whitelist. Review `NewServer/server.toml` before launch.

## Run and invite players

1. Review `server.toml` inside the server directory. The default bind is
   **127.0.0.1** (local only), TCP port 25565. For LAN play, set
   `[server].bind` to the host's LAN IP. Keep online mode and the whitelist
   enabled. Edit `server.toml`, not the two properties files; Horizon generates
   the effective settings and the adapter mirrors them for the pack's
   Default Server Properties mod. For example, if the server's LAN address is
   `192.168.1.50`, edit the existing keys in the **server** section, not
   `[panel]`:

   ```toml
   [server]
   bind = "192.168.1.50"
   port = 25565
   online_mode = true
   whitelist = true
   ```

2. Run `./start.sh` on Linux or `.\start.bat` on Windows. For a custom
   `--dir`, use the start script **inside** the installed server directory.
   The scripts also work from the checkout for the default installation. The
   default JVM heap cap is 8192 MiB; set `HORIZON_PACK_HEAP_MIB` before
   launch to change it. Allow extra RAM for native allocations and the OS.
   World generation can take several minutes. Wait for
   `[Horizon/INFO]: Done (NeoForge control ready)`.
3. In the server console enter `whitelist add PlayerName` for each player.
   Have each player install and launch **FTB Evolution 2 1.12.0** in the FTB
   App. Select **Multiplayer → Add Server**, enter a name and the server
   address (e.g. `192.168.1.50:25565` for the example above), then join.
   For the default local setup use `127.0.0.1:25565` on the same computer.
   Do not copy `horizon-managed.jar` to the client.
4. Run commands from another terminal in the checkout:

   ```sh
   # Windows: replace ./start.sh with .\start.bat
   ./start.sh status
   ./start.sh cmd list
   ./start.sh cmd save-all flush
   ./start.sh stop
   ```

   Typing `stop` directly into the running console also shuts down both
   processes. Wait for shutdown before copying or moving files. Keep a
   backup of the **entire stopped directory**, not just `world/`. The
   directory includes private control credentials while running. Start again
   with the same start script. **Do not rerun the installer.**

### Installer test coverage

On Linux x86-64, the installer built Horizon and installed the pack with
no Python, Git, Java, Rust or C compiler on `PATH`. This run reused cached
pack and NeoForge files. System JDK detection and a private Temurin download
were also tested. The private installation started with an invalid `JAVA_HOME`,
loaded the server pack with online mode and the whitelist enabled, answered
`list`, saved the world and stopped.

The Windows Python and compiler downloads were verified, and the Windows
supervisor was cross-compiled on Linux. The batch installer and server launch
still need an end-to-end test on Windows.

## Fresh terrain performance

In the full-pack profile the Rust supervisor starts Java and handles server
management. It is not on the path from requesting a chunk to generating its
terrain. Switching supervisor build modes won't move that work to Rust.
For faster exploration, see [experimental native terrain](native-terrain.md).
Use a fresh, disposable `--native-terrain` install and verify first.
Its `start-fast.bat` or `start-fast.sh` requests `HORIZON_TERRAIN=on`,
`HORIZON_TERRAIN_PIPELINE=on` and `HORIZON_TERRAIN_PARALLEL=on`.
Check for `[Horizon terrain] mode=on pipeline=true parallel=true` at startup.
Standard launchers do not set those variables. The
[flight benchmark](native-terrain.md#moving-frontier-benchmark) checks saved
chunks and measures exploration separately from cold startup.

If exploration outpaces generation, try changing the existing `view_distance`
in `[server]` in `Evolution2/server.toml` from 10 to 8 and restart. This
requests less terrain around each player at the cost of a shorter view. It
does **not** make each chunk generate faster. Generating chunks ahead of
time also won't improve generation speed beyond the prepared area.

### Fresh terrain baseline (Evolution 2 1.12.0)

On a disposable Linux x86-64 server, the bundled Chunky mod requested a
square of 289 overworld chunks in **30.1 seconds** (9.6 requested chunks/s
including initial latency). This was a single cold run with no players,
Temurin 25, a 6144 MiB heap, six processors visible to Java, and view and
simulation distances of 10. The generator can also work on neighboring
chunks outside the requested area. This is a profiling workload, not a
player latency measurement or a comparison against stock NeoForge.

For the same workload use a new test world, `seed = "420042"` in `[world]`
and `pause-when-empty-seconds = -1` in `[properties]`. After startup, enter
these commands in the server console:

```text
chunky world minecraft:overworld
chunky center 10000 10000
chunky shape square
chunky radius 128
chunky start
```

Time from Chunky's task-start to task-finished log messages. Use a fresh
world for each run; reusing generated chunks tests a different workload.

In a Java Flight Recorder recording with the `profile` settings, 2,713 of
5,452 worker-thread execution samples in that interval included
`NoiseBasedChunkGenerator.doFill` (terrain density and block filling).
872 included `ChunkStatusTasks.generateFeatures`. These are sampled stacks,
not shares of elapsed time. A native optimization should first compare
same-seed terrain, biomes and structures against NeoForge, then measure
both generation throughput and time to deliver fresh chunks to a moving
player. The experimental 26.3 generator is not a drop-in replacement for
this modded 26.1.2 world.

## Legacy Linux developer setup

Use a dedicated, unprivileged account, JDK 25, Python 3.11+,
Bash, curl and the [Horizon prerequisites](../README.md#prepare-a-new-checkout).
Use trusted files only. A real server runs **outside** the test sandbox.
Leave room for pack downloads, the installation, world generation and backups.

This is for the older JNI test checkout, not the automated installer. Run these commands from the repository root. If you already have
`.work/evolution-server/server.toml`, skip to [running the server](#run-and-invite-players).

1. Prepare Horizon using your local **Minecraft 26.3** launcher installation
   and matching vanilla server JAR. Replace the example paths below. These
   files satisfy Horizon's startup checks; players do **not** use 26.3.

   ```sh
   export JAVA_HOME=/path/to/jdk-25
   "$JAVA_HOME/bin/javac" -version
   scripts/checkout
   HORIZON_MINECRAFT_DIR="$HOME/.minecraft" \
     HORIZON_SERVER_JAR=/path/to/26.3/server.jar scripts/prepare
   scripts/build engine
   ```

2. Install the pack's **Minecraft 26.1.2** NeoForge runtime. Review the
   [Minecraft EULA](https://www.minecraft.net/en-us/eula). If you agree,
   create `.work/server/eula.txt` containing `eula=true` or copy your existing
   accepted file there.

   ```sh
   HORIZON_TARGET=26.1.2 scripts/neoforge
   mkdir -p .work/server
   cp /path/to/your/accepted/eula.txt .work/server/eula.txt
   ```

3. Install the pack and compatibility layer together. No manual mod downloads
   or separate listener configuration are needed.

   ```sh
   scripts/evolution init
   ```

`init` verifies and stages the pinned release with `scripts/stage-pack`, builds
the adapter and installs a private copy of the NeoForge libraries. It refuses
an existing destination. Default: `.work/evolution-server`. Use
`scripts/evolution --dir /path/to/new-server init` on the same filesystem as
`.work` for a different directory. Repeat that `--dir` before every command.
Keep the checkout and prepared resources in place: Horizon preflights those
resources even for this engine. Do **not** rerun init to start or restart.
The launcher and adapter JAR are copied at installation, not hot-reloaded.

Start this older installation with `scripts/evolution run`, not the new
start scripts. Substitute `scripts/evolution` for `./start.sh` in the CLI
examples above. The automated installer does not modify this world.

## Mod compatibility

The [Evolution 2 compatibility suite](compatibility.md) tests the installed
fast launcher against stock NeoForge, including opening a copy of a stock
save, exercising machines and returning the save to stock. It also covers
the client sync test below.

## Integration test (legacy Linux harness)

After `scripts/prepare-client`, run `scripts/test-managed` with Bubblewrap,
user namespaces, Xvfb, xauth and software OpenGL available. It stages fresh
server and client copies, uses a private network namespace and display,
and runs offline only inside that namespace. The test settings are not for
hosting. See the printed directory for `server/first.log`, `client/join.log`
and `server/restart.log`. Check available memory before running the full
server and client together.

The default test uses one real full-pack client and the Horizon CLI. It
checks the runtime mod list via the supervisor API, joins at the pyramid,
sends a KubeJS block, four modded machines and several item stacks,
requests a drop through the client, and inspects the world blocks, block
entities and saved inventory after restarting. Pass `--terrain TerrainTest`
to include the terrain add-on from a native Linux installation and require
an active parallel pipeline. Pass `--stock` instead for a plain NeoForge
control join without the supervisor or restart. Both runs check two saved
quest completions. The test has no account credentials. It does not prove
authenticated Internet access, long-running stability, complete progression
or compatibility of every machine and dimension.

Use `scripts/test-managed --two-clients` on a larger machine to keep Owner
connected while Visitor joins. This requires a second full client JVM and
software renderer in addition to the server and first client. The test
requires both names in the same live player list, then checks the shared
block update and each player's inventory separately. Client logs are
under `client/` and `visitor/`.

### Observed results and limits

On Linux x86-64 with OpenJDK 25, a fresh normal world at seed 420042
loaded 433 mod IDs through Horizon, including the adapter. KubeJS loaded
15 startup and 54 server scripts and claimed 90 spawn chunks. FTB Quests
loaded 1,889 quests. The full client joined at (0.5, 266, 47.5), received
FTB Chunks world data, and decoded the placed `ftb:blaze_block` as state
802802. The client saw the stack go from two to one after a drop; the
saved player inventory contained one. Numeric IDs are observations, not
assumptions in the adapter.

This was a single concurrent client on a private, offline network with
view and simulation distance 3. Startup took about three minutes, with
lag during spawn generation and login. The run isn't error-free: the
stock and supervised servers both logged recipe and data-loading errors.
CyclopsCore also reported an invalid Integrated Dynamics recipe request
during the join. Requests to external services fail in the network sandbox.
These observations don't establish performance under load.
