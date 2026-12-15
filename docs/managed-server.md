# Evolution 2 multiplayer with Horizon (Linux)

Use this profile for FTB Evolution 2 **1.12.0** (Minecraft 26.1.2,
NeoForge 26.1.2.130). It runs the actual Rust `horizon-server` supervisor.
The [engine adapter](../scripts/managed-engine) replaces the simulation
executable, not the supervisor. It execs NeoForge in Horizon's child process.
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

## Prepare once

Use a dedicated, unprivileged account, JDK 25, Python 3.11+ with `requests`,
Bash, curl and the [Horizon prerequisites](../README.md#prepare-a-new-checkout).
Use trusted files only. A real server runs **outside** the test sandbox.
Leave room for pack downloads, the installation, world generation and backups.

Run these commands from the repository root. If you already have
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

2. Run `scripts/evolution run` from the checkout with `JAVA_HOME` set. The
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
   scripts/evolution status
   scripts/evolution cmd list
   scripts/evolution cmd save-all flush
   scripts/evolution stop
   ```

   Typing `stop` directly into the running console also shuts down both
   processes. Wait for shutdown before copying or moving files. Keep a
   backup of the **entire stopped directory**, not just `world/`. The
   directory includes private control credentials while running. Start again
   with `scripts/evolution run`.

## Integration test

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
