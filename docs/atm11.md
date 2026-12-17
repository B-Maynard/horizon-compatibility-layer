# All the Mods 11: testing a second server pack

Use Horizon's `--pack` option with a **server ZIP**, not a client export.
This creates a separate server without downloading Evolution 2 content.
NeoForge still runs the actual Java mods. The optional terrain layer
accelerates selected generation tasks.

[ATM11 0.17.0-beta server ZIP](https://www.curseforge.com/minecraft/modpacks/all-the-mods-11/files/10158395)
ships the same Minecraft 26.1.2 and NeoForge 26.1.2.130 that the supervisor
launches. Its bundled NeoForge installer matched the project's pinned
SHA-256. This matters more than the mod overlap: the supervisor looks up
the loader's argument file by exact version. A different NeoForge build
is not covered by these results.

## Install ATM11

Download the **server ZIP** above to Downloads. Use a short path and run
from a fresh checkout's root. Choose a **new, disposable** directory, not
an existing server or save. Accept the Minecraft EULA only if you agree.

```powershell
# Windows PowerShell
$zip = "$HOME\Downloads\ServerFiles-0.17.0-beta.zip"
if ((Get-FileHash -LiteralPath $zip -Algorithm SHA256).Hash -ne '239892bd3770efcee682f42e841f09f7a232d5238319cf774b24461020f8d2af') {
    throw 'Unexpected ATM11 ZIP; check the server release'
}
.\install.bat --pack "$zip" --native-terrain --dir ATM11
```

```sh
# Linux
./install.sh --pack "$HOME/Downloads/ServerFiles-0.17.0-beta.zip" --native-terrain --dir ATM11
```

1. Check the installer reports **310 mod JARs**. For this release the
   skipped files should be the NeoForge installer, two launchers and
   `user_jvm_args.txt`. Review `ATM11/server.toml`. The view and simulation
   distances default to 8 and 5, matching ATM11. Customize the MOTD if desired.
2. Stop other servers on port 25565. Run `.\ATM11\start-fast.bat`
   (Linux: `./ATM11/start-fast.sh`). Look for `Done (NeoForge control ready)`
   and `[Horizon terrain] mode=on pipeline=true parallel=true`.
3. Enter `whitelist add YourMinecraftName` in the server console.
   Connect to `127.0.0.1:25565` with the matching
   [ATM11 client](https://www.curseforge.com/minecraft/modpacks/all-the-mods-11/files/10158371)
   in Prism, without Horizon mods on the client. Use `stop` to save and exit.

For the managed server without experimental acceleration, omit
`--native-terrain` and use `.\ATM11\start.bat` or `./ATM11/start.sh`.
For a stock control, use a separate extraction of the original ZIP
without either Horizon JAR. See [other packs and limitations](managed-server.md#local-server-zips).

## Installer verification

On Linux x86-64 we installed the release ZIP both with and without
`--native-terrain`. All 1,764 imported files, including all 310 mod JARs,
matched the release byte for byte before launch. Only the managed adapter
and, when requested, the terrain JAR were added to `mods/`.

We booted the fast installation with its private JDK in an isolated test.
The supervisor reached control ready, the parallel pipeline was active,
and all 20 startup and 123 server KubeGroovy scripts loaded without errors.
We forced a new chunk at block (10000, 10000), placed and verified an
Allthemodium block, flushed the save and stopped cleanly. All mod JAR
hashes remained unchanged. We did not run Windows or join with a client.

## Mod overlap

[Per-ID comparison with Evolution 2 1.12.0](../exports/atm11-0.17.0-beta-overlap.csv)
from NeoForge's server discovery lists, excluding Minecraft, NeoForge,
Horizon and the Evolution test probe:

| ATM11 IDs | Compared with Evolution 2 |
| ---: | --- |
| 190 | Same ID and reported version |
| 39 | Same ID, different version |
| 103 | Only discovered in ATM11 |

Both ATM11 launches discovered the same 332 pack IDs and versions. These
are not counts of files or functional tests. One JAR can provide several
IDs, and some loader plugins don't report a mod ID. Comparing actual
files, 172 of ATM11's 310 server JARs matched an Evolution 2 server JAR
by SHA-256. The other 138 include new versions as well as different mods.

## What worked without a code change

We used the existing Horizon binaries from `5485b4b` on Linux x86-64,
Java 25, in network-isolated, disposable directories. No Evolution 2
content, test mod or extra dependency was installed. One copy used the
stock NeoForge command and ATM11's JVM argument file; the other used the
Horizon supervisor, managed adapter and terrain add-on via `start-fast.sh`.
Both used seed 420042, view 8, simulation 5, a maximum heap of 8 GiB and
six processors visible to Java. These were concurrent compatibility tests,
**not** a speed comparison.

- Both fresh boots loaded 20/20 KubeGroovy startup scripts and 123/123
  server scripts with zero script errors, 36 enabled data packs, 45,129
  recipes, 1,751 advancements and 5,110 quests. Counts do not verify every
  recipe, quest or interaction.
- Fast reported `pipeline=true parallel=true`, 498,046 accelerated calls
  and 8,408 dispatched tasks by shutdown. Seven extra mixin warnings
  referenced optional Better Caves and YUNG's API classes not present in
  ATM11. The second carver lane stayed off (`extraCarvers=0`); the rest
  of the pipeline ran.
- Both fresh logs contained the same 29 ERROR entries after normalizing
  object identities and the order of two criteria in one advancement
  message. Examples include Extended Crafting grid sizes, Undergarden's
  Jade integration and failed network requests in the sandbox. Both
  logged two overload warnings during forced generation.
- Both saved 49 FULL Overworld chunks (625–631 on each axis) plus chunk
  (625,625) in nine other dimensions: Nether, End, all three Allthemodium
  worlds, Aether II, Undergarden, Twilight Forest and Bumblezone. Biomes
  and structure starts matched in all 58. Comparing independently generated
  chunks, 4,652 of 5,636,096 block IDs differed: Bumblezone 2,265,
  Overworld 1,973, The Other 222, Undergarden 181 and Nether 11. This
  does not establish which differences were caused by Horizon.

### Reopening the saves

We stopped each server and copied its world into a separate, fresh
installation of the **other** configuration. Both stock → fast and
fast → stock passed these checks:

- Allthemodium, AllTheOres aluminum and AllTheCompressed iron blocks
  placed at (10000–10002, 250, 10000) survived. A barrel next to them
  still contained exactly seven Allthemodium ingots.
- After reopening, a vanilla furnace and an Iron Furnaces iron furnace
  each smelted one AllTheOres raw aluminum into one aluminum ingot.
  We checked the output slots live and on disk after shutdown.
- We requested nine more Overworld chunks (750–752 on each axis) and
  one in each remaining dimension. Both saves now had all **76 requested
  chunks FULL across 19 dimensions**, with matching biome samples and
  structure starts. All four boots shut down cleanly, retained the 310
  release JAR hashes and reported the same normalized ERROR entries.

The original 58 chunks were ticking, not frozen. Across reloads, 304
block IDs changed on stock → fast and 377 on fast → stock, including
the two placed furnaces, kelp growth and crimson nylium turning into
netherrack. The 18 **new** chunks differed at 23,729 positions between
runs, largely stone versus diorite. These worlds had different histories;
we did not run a second all-stock control to isolate the cause.

This is a dedicated server check, not a client login, progression test or
a guarantee for existing production saves. Use a backup and a disposable
copy. No Horizon or pack code changes were needed for these tests.
