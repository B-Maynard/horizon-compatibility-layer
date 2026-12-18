# FTB Evolution 2 compatibility

This tests **Evolution 2 1.12.0, Minecraft 26.1.2, NeoForge 26.1.2.130**
on Linux x86-64 with Java 25. The managed server uses the same Java mod
runtime as stock. The fast launcher adds Horizon's bridge, native terrain
and parallel generation. These results do **not** apply to the separate
26.3 Rust simulation / JNI experiment.

**Result:** The stock → fast → stock machine, network, entity and save
checks passed. No additional server errors were observed on fast. For
four fresh chunks, swapping the order in which adjacent chunks placed
features reproduced the first results [in both directions](#tracing-the-decoration-stage).
A [second experiment](#bumblezone-the-order-of-the-biome-list-matters-too)
reproduced the fast Bumblezone crystals on stock. A
[Horizon scheduling change](#twilight-forest-light-during-mushroom-placement)
removed eight mushroom differences in a controlled Twilight Forest replay.
This does not guarantee identical generation. Shared stock errors and
untested mod features remain.

[Coverage by namespace and release JAR](../exports/ftb-evolution-2-1.12.0-compatibility.csv)

## What was exercised

The server test uses four disposable installations, seed 420042. All
four include the same test-only observer. The first runs stock NeoForge
with no Horizon adapters. The stock control and the installed
`start-fast.sh` run the same checks on independent copies of that stopped
world. The final run opens a copy of the fast world's save on stock again.
Each run flushes, stops and checks mod file hashes. No pack JAR is patched,
repacked or removed. Neither test observer is included in the release.

| Check | Observations |
| --- | --- |
| Server inventory | 404 release JARs, 432 runtime IDs including Minecraft and NeoForge before the test observer. Fast adds only `horizonmanaged` and `horizonterrain`. Configured Defaults and KotlinLangForge are checked as early loader plugins. |
| Registry contents | 103,638 keys in 320 nonempty registries. Compare the actual keys, not just counts. |
| Serialization | 41,511 non-air default item stacks round-tripped through NBT and the NeoForge network codec; 33,582 default block states through NBT. Not every state or item component combination. |
| Recipes | Compared 34,808 loaded recipe IDs and types. Matched and assembled 13,198 ordinary shaped/shapeless recipes across 193 namespaces and compared output item IDs and counts. No matching default example for 114 recipes. Special recipes and machine recipes outside those classes are not covered by the crafting loop. |
| Scripts, teams and quests | 15 startup and 54 server KubeJS scripts; 1,889 quests loaded. The pack claimed 90 spawn chunks. The saved Spawn team and claim files stayed byte-identical across both transitions. |
| World generation | Requested one full chunk per dimension in all 17 dimensions on stock, then another location in each on both branches. All requested chunks were saved as full; their recorded biomes and structure starts survived the transitions. This is not a guarantee of terrain identity or a test of traveling through every portal. |

### Existing chunks versus new generation

The first 17 samples (chunk 41,41 in each dimension) retained all 1,368,064
block IDs across both branches and the return to stock. The 17 samples
created on fast (71,41) also retained their block IDs after reopening on stock.
These comparisons cover block IDs, not arbitrary block properties or NBT.
The fast shutdown report showed 147,618 accelerated calls and 5,373
dispatched tasks.

For **fresh** generation at 71,41, we compared the control to both fast
and a second stock boot, all starting from copies of the same save.
These measurements predate the light scheduling change.
Biomes and structure starts matched. We also ran two branches with the same Horizon adapter,
terrain add-on, JVM profile and native kernels as fast. **Native** leaves
scheduling to NeoForge. **Serial** enables the pipeline's separate stage
queues, without parallel decoration or the extra carving lane. It is
not equivalent to stock scheduling. All three Horizon branches reported
147,618 accelerated calls; native dispatched zero pipeline tasks and
the other two dispatched 5,373 each.

Each entry counts positions with a different block ID **relative to the
same stock control**. The remaining ten samples matched in every run.

| Dimension | Repeat stock | Native | Serial | Fast |
| --- | ---: | ---: | ---: | ---: |
| Overworld | 0 | 0 | 42 | 0 |
| Nether | 0 | 0 | 1,013 | 1,026 |
| Stellaris Moon | 1,568 | 0 | 0 | 1,568 |
| Bumblezone | 290 | 1,337 | 228 | 60 |
| Twilight Forest | 0 | 0 | 311 | 1,136 |
| Witchery dream | 0 | 0 | 41 | 3 |
| Witchery nightmare | 0 | 38 | 41 | 41 |
| **Total out of 1,368,064** | **1,858** | **1,375** | **1,676** | **3,834** |

These are counts from individual runs, not rates or a ranking of modes.
Examples include blackstone, basalt and netherrack in the Nether, dark
wood and leaves in Twilight Forest, redstone ore versus LTX Industries
peridotite in the dream world, and seagrass versus water in the nightmare
world. A zero in the repeat column does not prove deterministic generation.

### Tracing the decoration stage

In a separate diagnostic, a test-only observer recorded the order of the
nine feature passes in the 3×3 neighborhood of chunk (71,41). It hashed the
center's block IDs before and after each pass. Stock and fast had matching
initial fingerprints in all 17 dimensions. The order differed in 13.
Across the Nether, Twilight Forest and both Witchery worlds, the observer
recorded 3,750 `placeWithBiomeCheck` calls per server. The placed feature
IDs and their sequence **within each source chunk** matched, even where
the success of a placement differed. This is distinct from skipping a mod
or losing a registered feature.

To isolate the effect of order, we made two more copies of the same
stopped save. On each, we delayed the nine feature passes until all were
ready, then ran the original passes once each in the order recorded on
the **other** server. We verified the resulting order from the logs and
compared the actual block IDs on disk. No blocks were copied between
runs. These are separate runs from the uninstrumented table above; even
logging can change timing.

| Sample | Stock vs fast, traced | Stock in fast order vs fast | Fast in stock order vs stock |
| --- | ---: | ---: | ---: |
| Nether | 1,013 | 0 | 0 |
| Twilight Forest | 998 | 0 | 0 |
| Witchery dream | 41 | 0 | 0 |
| Witchery nightmare | 41 | 0 | 0 |
| Overworld | 42 | 0 | 0 |
| Stellaris Moon | 1,568 | 0 | 0 |
| Bumblezone | 1,566 | 1,337 | 0 |
| Other ten samples | 0 | 0 | 0 |

For the four target chunks the final blocks followed the decoration
order, not which server ran the code. Neighboring passes can place
blocks into the same chunk and see what previous passes left there.
Changing scheduling can therefore change new terrain even if the same
features run. This is not evidence of a native math error or damage
to saved chunks. It also does not prove that every possible order is
safe for every mod. The replay requires a completely fresh neighborhood
and is **not** a general solution for live worlds.

### Bumblezone: the order of the biome list matters too

Replaying only the order of the nine source chunks left a large difference
in Bumblezone. Five stock replays with the fast order varied by up to 288
positions from the first stock replay, but none matched the traced fast
chunk. The trace showed `BzChunkGenerator`, which
[does not enter Horizon's stage queues](../java/terrain/GenerationPipeline.java#L89).

There is a second ordering decision **within** a feature pass.
`BzBiomeSource.possibleBiomes()` collects biomes into a set with no fixed
iteration order. Minecraft copies those entries into a list for
`FeatureSorter`. Its output assigns indices to features. Minecraft uses
the index when it seeds the random number generator for each feature,
so even identical world seeds and identical saved biome maps need not
produce the same crystal formations.

To test that explanation, we held the nine source chunks in the original
fast order and changed only the list **entering Minecraft's sorter**.
A disposable probe put one biome first and sorted the other eight by ID.
We used the same starting save for each run. Within each pair the 503
recorded feature calls matched by source chunk, feature ID, decoration
seed, index and generation step.

| First biome | Giant honey crystal index (step 6) | Glistering honey crystal blocks, stock / fast | Different block IDs, stock vs fast |
| --- | ---: | ---: | ---: |
| `crystal_canyon` | 8 | 749 / 749 | 0 / 65,536 |
| `hive_wall` | 5 | 540 / 540 | 0 / 65,536 |

The two **stock** outputs differed at 1,347 positions. With Crystal Canyon
first, stock reproduced **all 65,536 block IDs** from the original traced
fast sample, including the entire crystal pattern. No change to Bumblezone
or the production scheduler was necessary. This reproduces the previously
unexplained result, not the original unrecorded biome list. Neither list
is a canonical order to impose on existing worlds.

### Twilight Forest: light during mushroom placement

Of the other 16 dimensions, Twilight Forest alone differed in both
controlled pairs. At Y=4 fast saved seven red mushrooms and one brown
mushroom where stock saved seven air blocks and one short grass. An
additional stock/fast pair with a temporary light observer reproduced
those eight differences. All 678 feature calls in the neighborhood
matched by ID and seed inputs. At **each of the eight positions**, the
probe sampled raw brightness when Minecraft's mushroom survival check
returned: 15 and rejected on stock, 0 and accepted on fast. For example,
both checked a red mushroom over a grass block at (1140, 4, 657).

The order of the nine decoration passes matched, but their timing
relative to light initialization did not. Stock started light setup
after all nine passes. Fast started it for (71,42) after the second pass,
before the later mushroom checks. An experiment delayed just the early
Twilight Forest light handoffs on fast until the last replayed writer
finished. With no changes to feature order or seed inputs, all eight
differences disappeared.

**Fix:** Horizon now defers light setup until already submitted feature
passes within two chunks finish. That covers a feature testing survival
one chunk from its center and a light handoff affecting an adjacent
section. The [fence](../java/terrain/FeatureFence.java) observes only
work in the generation cache. It does not wait for a fixed number of
neighbors, change light values, or override any mod's survival check.

With the test delay removed, the patched fast replay matched stock on
all 678 feature IDs and seed inputs, all 76 observed mushroom survival
checks and every saved block ID in the Twilight Forest sample. Across
17 dimensions the only remaining differences in that replay were 266
block IDs in Bumblezone, with biome order unconstrained.

The unforced runs show why the replay matters. Stock began light setup
after its first writer and saved one brown mushroom at the eight sites.
Both the previous and patched fast builds saved none. The two unforced
fast samples differed at one position (root versus liveroot), while
stock and patched fast differed at 1,135 of 73,728 positions, mostly
tree blocks. The three runs used different writer orders. The change
prevents lighting from overtaking submitted work; it does not impose a
single order on fresh terrain.

Six additional boots covered the delay experiment, the three unforced
runs and two patched replays (one with the temporary survival observer
and one using the regular replay probe). All retained the 404 release
JAR hashes, passed the nine automation/entity scenarios and matched the
36 normalized stock error lines. All 17 existing samples retained their
block IDs. Both patched replays matched all 73,728 Twilight Forest block
IDs in the same-order stock sample.

### Working machines and persistence

The server placed a set of machines on stock, checked them on fast and
placed a second set on fast. It then checked both sets on stock. The tests
run in a ticking overworld chunk and use actual mod block entities:

- Iron Furnaces: smelt one raw iron with coal and check the output slot.
- Functional Storage: insert 42 AE2 logic processors into an oak drawer.
- Ender IO: fill a fluid tank with 1,000 units of water.
- Applied Energistics 2: charge a cell with 1,000 AE through its public API.

The drawer and tank use NeoForge transfer transactions. Extraction requests
exceed the stored amount by one and roll back, so the next check must still
find the original contents. These checks are separate from the connected tests below.

### Connected systems and entities

The first stock server builds the fixtures. Subsequent boots use the saved
blocks without replacing them, check the previous contents, feed another
batch and check the result. The control and fast branches both run batch
two; the final stock boot runs batch three on the fast branch.

- AE2: insert nine iron ingots into an ME drive with a 1k cell. A real
  crafting CPU, encoded pattern, provider and molecular assembler must
  produce exactly one new iron block and leave no ingots.
- Refined Storage: use the controller's network to put 21 Oritech coal
  dust into a 1k storage block and take five back. Verify the 16-item
  increase and the link between the block UUID and its saved storage.
  Both storage networks use creative power; their UIs are not tested.
- Pipez crosses a chunk boundary between two pipes on each of three lines.
  It moves 13 AE2 logic processors from a barrel into a Functional Storage
  drawer, transfers 1,000 units of water between Ender IO tanks, and carries
  energy from a coal-fed Powah furnator to a Powah cell. The test checks
  empty item/fluid sources, exact destination amounts and increasing FE.
  Elapsed ticks vary. In the second batch, stock saved 89,472 FE and fast
  saved 71,168 FE. Adding the unspent fuel gave exactly 96,000 on each
  branch (two coal), so the difference was not missing energy.
- A Twilight Forest deer, Animal Garden sea otter, Goblin Trader and Bumblezone
  beehemoth are spawned, named and ticked. The checks follow their UUIDs,
  types, names and persistence flags across saves. AI and gravity are off;
  this does not test pathfinding, combat, trading or taming.

The final stock save contained three iron blocks, 48 coal dust, 39
processors and 3,000 units of water, with the same four mob identities.
These counts came from the saved files, not only the running server.

### Multiplayer

A real full-pack Linux client with all 438 release JARs and a test-only
observer joined a separate fresh server over isolated loopback. The test
uses the legacy Linux test supervisor to permit offline login in a private
namespace, with the managed bridge and the fast terrain add-on active.
The client loaded all three KubeJS client scripts and received FTB Chunks
world data. It saw an AE2 charger, Refined Storage controller, iron furnace
and oak drawer with block entities, the pack's blaze block, a Sophisticated
Backpacks backpack, an AE2 processor and Oritech coal dust. It dropped one
of two blaze blocks. The server verified the blocks and block entities
after restart and the harness checked saved player inventory.

The personal team and FTB Quests save from each of the managed and stock
client sessions recorded task progress and completion for both the spawn
pyramid and backpack quests. The managed save was read after restart.
The test gives the player a backpack; it does not test crafting it or
claiming quest rewards.

The saved player comparison matched 218 attributes (including modifiers),
68 NeoForge attachments and 32 advancement records (criteria and completion
flags, including partial progress). The comparison ignores attribute ordering,
advancement dates, two ticking counters and the random UUIDs of Chisel
palettes, but compares their contents. Both players recorded exactly one
`ftb:blaze_block` drop. These are first-login and synchronization checks,
not tests of each attached mod's mechanics.

This is one client, not a Windows/Prism, online authentication or load
test. It does not exercise every UI, automation network, progression path,
combat, or behavior under concurrent exploration. A successful round trip
on this small save does not certify an existing production world. Back up
and try a stopped copy first; the [terrain experiment](native-terrain.md)
can change generation order in new chunks.

### Errors and interpretation

The four server runs logged the same 36 error lines each after normalizing
logger headers and Java object identities. Stock already logs data errors for Wares loot tables (`minecraft:set_nbt`),
Selling Bin's quality foods processor, missing Replication tags, two Apothic
Compats affixes and a Twilight Forest stale bread mapping. External service
requests also fail in the network sandbox. The comparison counts extra
server `/ERROR]` messages by normalized text and frequency, not warnings or
every stack trace line. Shared errors are **not** evidence those features work.

A separate control join using the same full client and observer with a
stock server (no Horizon mods) reproduced these issues:

- Tool Belt reported `Components not bound yet` on client config reload.
- SG Economy tried to send a clientbound payload from the client on config
  reload. Both reload exceptions occurred while processing `neoforge:config_file`.
- CyclopsCore logged an invalid request for the Integrated Dynamics recipe
  `integrateddynamics:crafting/proto_chorus`.
- The client logged other issues including a missing SDRP KubeJS integration
  and Oracle Index's unavailable ONNX native runtime in this Linux environment.

Both clients still synced and dropped an item. The two join logs differed
in JEI slow-plugin timer messages, not in the other normalized client errors.
Both servers reported the same 38 normalized error lines during those
joins. Client JEI timing messages are printed separately, not counted as
compatibility regressions.

In the CSV, the four server columns are versions. `server_evidence` identifies
the runtime list or early plugin loading. Client discovery is recorded separately;
`client_config_exceptions` counts config reload errors by mod ID, not all
client errors. The server and client JAR columns can differ for nested mods.
`connected_tests` counts successful fast scenarios for each participant
(including the source of a transported item); `mob_saves` counts tested mob
types. `player_attributes`, `player_attachments` and `advancements` count
records compared across joins, not actions performed or rewards earned.
Counts use the resource namespace, **not** attribution to a JAR: e.g. pack
scripts add content under `ftb`. Registry keys include items and blocks;
do not sum these columns. Zeros mean no checks in that category, not a feature
pass. The test observers are excluded.

## Reproduce on Linux

From the repository root, use a [native terrain installation](native-terrain.md#try-it-without-touching-your-world)
with `--private-java`, its accepted EULA, the cached NeoForge libraries and
the pinned upstream checkout (`scripts/checkout`). The harness needs Python
3.11+, curl or wget, Bubblewrap, user namespaces and space for several pack
copies. It creates fresh directories under `.work` and does not open the
template's world.

```sh
scripts/test-compat TerrainTest --repeat-control
```

Replace `--repeat-control` with `--isolate-generation` to also run the
native-only and serial pipeline branches. Both options write
`generation.json` with counts and examples. To run the separate
six-boot decoration experiment:

```sh
scripts/test-compat TerrainTest --replay-decoration
```

This checks the feature sequences and orders, then writes
`decoration.json` with the source orders, initial fingerprints and saved
block comparisons. Counts are diagnostic, not fixed expectations.
The logs include `[placement-trace]`, `[feature-trace]` and `[light-trace]`
lines. The two extra boots are under `replay/`. On fast replays only,
the test requires all nine Twilight Forest light handoffs to start
after the last writer: the fixture submits all nine passes up front.

To run the separate eight-boot Bumblezone experiment:

```sh
scripts/test-compat TerrainTest --isolate-bumblezone
```

This reuses the newly recorded fast order for four extra boots under
`crystal_canyon/` and `hive_wall/`. It checks `[bz-fixed]` and `[bz-seed]`
logs and writes `bumblezone.json`. A difference between stock and fast
with both orders fixed fails the Bumblezone check. Other dimensions'
fresh block differences are reported separately. Only the two replay
options build trace mixins into the disposable probe. The biome-order
override is set only for the four controlled Bumblezone boots.

Omit all flags for just the four main boots. The printed directory
contains the four main console logs, per-run `compat.json`,
`jars.json`, `errors.json`, `coverage.csv` and, on comparison failure,
`failures.txt`. For multiplayer, first follow the
[legacy developer setup](managed-server.md#legacy-linux-developer-setup)
and [client prerequisites](managed-server.md#integration-test-legacy-linux-harness)
including the engine build and `scripts/prepare-client`. Run separately:

```sh
export JAVA_HOME="$PWD/TerrainTest/runtime"
scripts/test-managed --terrain TerrainTest
scripts/test-managed --stock
# Use the directories printed by test-compat, the managed join and the stock join:
python3 scripts/compat_report.py .work/compat-XXXX --client .work/multiplayer-YYYY/client \
    --stock-client .work/multiplayer-ZZZZ/client
```

The last command regenerates coverage including the client from completed
runs. It does not repeat the live tests or on-disk chunk checks. For a
regression, keep the failing world copy and logs, reproduce on stock with
the same pack, and fix Horizon rather than editing the release mods.
