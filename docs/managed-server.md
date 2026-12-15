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

### Prerequisites

* **Linux x86-64 or ARM64:** Python 3.12+ with venv, curl, Git, Rust/Cargo
  1.95+ and a C/C++ build toolchain. On Debian/Ubuntu the non-Rust packages
  include `python3`, `python3-venv`, `curl`, `git` and `build-essential`.
* **Windows x64:** Python 3.12+ with the Python launcher or `python` on PATH,
  Git, curl, Rust/Cargo 1.95+ (MSVC) and Visual Studio Build Tools with
  **Desktop development with C++** and the Windows SDK. Use a short checkout
  path such as `C:\Horizon` to avoid long file paths.
* The [Rust installer](https://rustup.rs/) provides Cargo. Open a new
  terminal after installing tools. Check `cargo --version`, `git --version`
  and `python3 --version` (Windows: `py -3 --version`).
* Allow time and disk space for the first build, downloads and the world.
  Installation needs internet access. Missing Python `requests` is installed
  in a private virtual environment under `.work/`, not system-wide.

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

On Linux x86-64 both system JDK detection and a private Temurin download
were tested. The private installation started with an invalid `JAVA_HOME`,
loaded the server pack with online mode and the whitelist enabled, answered
`list`, saved the world and stopped. Windows archive handling has a fixture
test; the Windows build and launch still need a native end-to-end run.

## Legacy Linux developer setup

Use a dedicated, unprivileged account, JDK 25, Python 3.11+ with `requests`,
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
   python3 -c 'import requests'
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
sends a KubeJS block and item stack from the server, requests a drop
through the client, and inspects the world block and saved player slot
after restarting. The test has no account credentials. It does not prove
authenticated Internet access, long-running stability, quest completion,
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
