# Experimental native terrain for managed servers

This is a server-only experiment for **Minecraft 26.1.2 / NeoForge 26.1.2.130**.
It does not load Horizon's 26.3 world generator. The managed server still
has one world, one Java tick loop, the original mod JARs and ordinary pack
clients. It targets **new** chunks during exploration. No pregeneration,
view-distance reduction, client mod or alternate save format is needed.
This is **not** a general tick, networking or saved-chunk speedup.

## Try it without touching your world

Use a new, disposable installation. From the repository root on Windows:

```powershell
.\install.bat --native-terrain --private-java --dir TerrainTest
$env:HORIZON_TERRAIN = "verify"
.\TerrainTest\start.bat
```

Or on Linux:

```sh
./install.sh --native-terrain --private-java --dir TerrainTest
HORIZON_TERRAIN=verify ./TerrainTest/start.sh
```

The usual [EULA, multiplayer and whitelist instructions](managed-server.md#run-and-invite-players)
apply. Do not start two servers on the same port. The installer builds an
additional `mods/horizon-terrain.jar` and `horizon_terrain.dll` (Windows) or
`libhorizon_terrain.so` (Linux). Keep the library in the server directory.
Do not copy it or the mod to clients. The default installer without
`--native-terrain` does not include either file.

1. In `verify`, look for `[Horizon terrain] loaded mode=verify`. Travel into
   new terrain and type `stop`. Java outputs remain authoritative. Check the
   shutdown report for `checked` greater than zero, `accelerated=0`,
   `dispatched=0` and `enabled=true`. A native-access warning from Java 25
   alone doesn't mean the library failed.
2. Stop verification first. To try **all three** accelerators, launch the
   new installation's fast script. Explore **new** terrain, not the chunks
   used for verification.

   **Windows PowerShell**

   ```powershell
   .\TerrainTest\start-fast.bat
   ```

   **Linux**

   ```sh
   ./TerrainTest/start-fast.sh
   ```

   These launchers check for the terrain mod and native library and set
   `HORIZON_TERRAIN=on`, `HORIZON_TERRAIN_PIPELINE=on` and
   `HORIZON_TERRAIN_PARALLEL=on` for that launch. If you installed an older
   build, use a **new directory** and rerun the installer from the updated
   checkout. Update the terrain JAR and native library together. The
   current JAR needs the new `horizon_blended_v1` symbol; a library from
   an older build will cause Java fallback.
3. Look for **`[Horizon terrain] mode=on pipeline=true parallel=true`**
   after server startup. On shutdown, expect `enabled=true` and positive
   `accelerated`, `tailCells`, `dispatched` and `overlaps` counts after
   exploring. These measure operations across the whole run **including
   spawn**, not distinct chunks. Overlaps count jobs admitted while another
   was outstanding, not the number of threads running simultaneously.
4. To disable parallel decoration and surfaces, use the ordinary
   `start.bat` or `start.sh` with just the first two settings on and
   `HORIZON_TERRAIN_PARALLEL=off`. Set `HORIZON_TERRAIN_PIPELINE=off` too
   to retain Minecraft scheduling. Neither scheduler runs in `verify`.
   To disable all acceleration set `HORIZON_TERRAIN=off` and use the
   ordinary launcher. PowerShell retains variables set in that session.
   To remove the hooks altogether, stop and remove the two optional files.
   Neither action undoes saved changes.

On a fresh installation, `start-fast` also requests the HotSpot Java 25
terrain profile. With a heap cap of at least 6144 MiB it sets the **initial**
heap to 6144 MiB (the maximum is unchanged), enables compact object headers
and starts G1 marking at 60% occupancy rather than using adaptive IHOP.
On hosts where Horizon detects 8–16 logical processors the profile sets
six JIT compiler threads. This affects JVM compilation, **not** the number
of Minecraft workers. Other CPU counts retain HotSpot's default.
Leave enough memory for native code, Windows/Linux and any local client.
If memory is tight, you use another JVM/collector, or you want stock JVM
settings, set `HORIZON_TERRAIN_JVM=off` before using `start-fast`. This
doesn't disable the terrain add-on. The ordinary launcher doesn't request
the profile by default.

**Use disposable worlds.** Verification checks calculations, not whether
every mod is safe with overlapping stages. Scheduling can change decoration
order. Do not apply these settings to the only copy of a multiplayer world.
For an existing server, make a stopped backup and try a separate install.
Never run an automated benchmark against the live directory.

In `on` mode matched kernel calls are periodically checked (first and then
every 256th per plan). Some optimizations, including scheduling, have no
per-call oracle. A detected calculation mismatch disables acceleration for
subsequent calculations, not already published results or the pipeline.
Stop and investigate any `Java fallback` or `enabled=false` report. An absent
library, unsupported kernel inputs or unrecognized kernel shape leave the
calculation in Java. A native crash cannot be caught by a Java fallback.
Mixins and custom nodes can change the behavior of known classes. Recheck
each server, mod update and data-pack change.

## Integration boundary

* The Rust supervisor launches NeoForge as before. An optional server mod
  hooks `NoiseChunk.wrapNew` while Minecraft binds the dimension's active
  density functions to a new chunk. It matches the actual expression and
  its runtime constants, not the pack name, world seed or biome IDs. Other
  expressions remain Java. No native world, save format or global registry
  is introduced.
* `CavePlan` accepts a specific minimum of squeezed terrain and a gated
  cave expression with optional bias and scaling. Five interpolators
  belonging to **this** chunk supply eight corners each. A Java 25 foreign
  call passes those values and the expression's constants to
  `horizon_cave_cell_v1`. One call covers 4×4×4 or 4×8×4 blocks. The return
  value also preserves the last cell index visited by Java's short-circuit
  evaluation. Native code retains no pointers between calls.
* The pinned [Horizon SIMD crate](https://github.com/horizon-rust/horizon/tree/0e83be024f6e44dc83ef86eb53c0f97baada063b/crates/horizon-simd)
  dispatches the kernel for the current CPU. The **double-precision**
  interpolation and density arithmetic are new Rust code for 26.1.2.
  Substituting Horizon's 26.3 single-precision interpolation would change
  rounding. Java still owns the seed, sampler configuration, structure
  placement, ores and decoration.
* `ColumnPlan` is a separate Java optimization for the sum of a vertical
  gradient and a horizontal expression. It caches the latter by exact X/Z
  within one chunk. Only known pure arithmetic and the reviewed X/Z
  coordinate leaves from Lithostitched 1.8.1 qualify. Unknown functions,
  Y-dependent leaves and other versions do not. `columnPlans` counts such
  bindings, not native calls.

* `TailPlan` recognizes a residual interpolator, a flat-ended cubic
  spline and a second height cap surrounding a matched cave calculation.
  Java supplies the actual coefficients, six lattices across the two calls,
  and vertical and horizontal samples. Rust handles only the constant
  extrapolation intervals. Spline interiors, including float-rounded
  boundaries, discard the scratch result and use Minecraft's evaluator.
* When Minecraft adds the real structure density to that exact tail,
  `StructurePlan` reuses one chunk-local array for the right operand.
  It still calls the game's beardifier, including mod hooks, and adds
  each value in the original order. `structureCells` counts these fills.
  The cave and surface kernels reuse heap views of their private buffers;
  the native calls still pin the arrays only for the duration of the call.
* The Java side also defers scalar interpolation until it is read. It
  memoizes vanilla noise by sampler identity and exact double arguments
  per worker. Unblended preliminary height queries use a bounded cache
  owned by the seeded `RandomState`. This assumes the underlying surface
  expression is deterministic at each coordinate. The test pack exercises
  this assumption in `verify`; do not assume it for an arbitrary mod.
* `NormalPlan` takes the running game's two Perlin banks, including their
  actual permutation tables and octave weights. Rust evaluates all active
  octaves in one call on a noise-cache miss. Only vanilla samplers with
  recognized layouts qualify. The call preserves the order of the two
  sums and Java applies the final scale. `normalChecks` counts comparisons
  with the original sampler.
* For an exact vanilla noise leaf with zero vertical scale, `PlanarNoise`
  remembers the last result on its owning noise chunk. It distinguishes
  negative and nonnegative Y so it doesn't conflate signed zeros. It
  keeps the original array iteration and checks hits against the leaf
  (`planarChecks`). The flight audit also exercises negative zero,
  changing coordinates and a nonzero scale near zero.
* Nonzero vertical scales rarely repeat the same complete XYZ sample.
  `VolumeNoise` binds an exact vanilla noise leaf to the same Rust sampler
  used for cache misses. It shares only immutable octave data, not the
  verification cursor. Foreign contexts use the original leaf. The audit
  compares both bindings with Java, and the harness requires additional
  `volumeChecks` during generation. Verify mode skips the direct binding.
* `BlendedPlan` reads the control stack (8 octaves) and both limit
  stacks (16 each) from the running server's vanilla `BlendedNoise`.
  Rust evaluates a sample in one call, with the original vertical
  quantization and interpolation order. Missing octaves, custom classes
  and unsupported scales stay on Java. `blendedChecks` counts comparisons
  with the game. The disposable accelerated flight driver separately
  checks 32,768 points across four configurations, including negative
  heights and samples near the world border.
* `SliceMemo` shares the 4-block sampling grid on unblended chunk edges
  and at single-cell structure height probes, never completed blocks or
  decorated terrain. Each `RandomState` has its own bounded table.
  The ordered identities of
  the original interpolated expressions, vertical layout, X and Z must
  match. Unknown density functions and structure-dependent expressions
  are excluded. The cache restores the Java sampling cursor too. Check
  the first hit and every 32nd thereafter per seeded router, not per
  short-lived structure probe. In verification mode every hit is checked:
  `latticeChecks` must equal `latticeHits`.
* Two optional adapters handle shared work in this pack. For YUNG's API
  6.1.3, `CubicMixin` reuses horizontal rows while moving up a cubic noise
  column. It calls the mod's own hash, floor and interpolation methods;
  `cubicChecks` counts comparisons against its full evaluation. The
  separate Better Caves 4.1.2 adapter is described below. Neither requires
  editing a mod JAR or adding client software.
* For Better Caves 4.1.2, the layer's table now defers each 4×4 noise cube
  until its first read. The mod still samples all four corner columns.
  With the reviewed YUNG's API version, the adapter allocates only the
  remaining columns, preserving the original order and float weights.
  Each cube gets independent mutable arrays. `cubeChecks` counts whole
  cubes compared against the original interpolator. Compare `deferred`
  with `sampled` in accelerated mode. Verification generates eagerly.
  Adjacent columns of the same carver can also share its read-only
  height threshold table.
  During one noise fill the layer reuses the mod's own published liquid
  table for the **same** sampler map and chunk. It never shares that
  reference across fills or with structure probes. A miss still runs
  the original loader. `liquidHits` counts repeated table lookups.
* `DepthPlan` recognizes the vanilla sequence of a vertical gradient,
  an above-preliminary-surface test, an optional additional rule and
  another gradient. It checks the two upper limits independently, so one
  gradient can still be active when the other cannot match. It retains
  the original order and calls the extra rule if no earlier rule matched.
  Unknown sequences remain unchanged. `depthChecks` counts the calls that
  also evaluate excluded rules (every call in verification mode).
  The ModernFix 5.27.27+mc26.1.2 adapter also removes tests that use
  its constant-false biome predicate (`biomeExclusions`), not arbitrary
  predicates that happen to fail at a particular position.
  For TerraBlender 26.1.2.0.3 the layer checks the base and every
  namespaced rule before skipping a deep biome lookup. Each must reject
  the position by height or a recognized vanilla stone-depth condition.
  An unknown branch keeps the original dispatch. `dispatchChecks` counts
  comparisons with TerraBlender; verification checks every skipped lookup.
* For large, bounded, single-palette worldgen structures, `TemplateBounds`
  filters the placement view in the original order before copying NBT and
  processing blocks. Only the reviewed ignore-block and jigsaw replacement
  processors (or no processors) qualify. Rotation, mirror and pivot are
  included. The shared template is untouched. The add-on also reuses
  completed carver dependencies for a feature pass and avoids decoding
  thousands of identical zero indices when serializing uniform palettes.
  When packing ordinary local palettes of up to eight bits, it remaps
  each used ID once in encounter order. The full flight audit round-trips
  4,096 entries at seven palette sizes, including the global fallback.
* `PlacementWalk` avoids nested stream allocation for recognized vanilla
  placement modifiers during world generation. The walk remains lazy:
  each terminal feature runs before the next attempt draws randomness
  or reads the world. Modded or unknown steps retain the original chain.
  The disposable accelerated flight driver compares positions and final
  RNG state across 128 seeds, including draws in the terminal action, and
  requires additional `placementWalks` during generation. The verifier
  keeps the original stream and skips biome pruning.
* The holder lookup inside the default `TypedInstance.is` overloads has
  separate virtual call sites for block and fluid states in accelerated
  mode. This affects those checks outside world generation too. It still
  calls the original `typeHolder()` and uses the live holder, tag or set;
  it does not cache membership or replace a mod's override.
* `StatePlan` shares a single block read between tests in immutable vanilla
  placement predicates at the same position. It keeps short-circuit order
  and calls the game's leaf tests against the live state. Offset, unknown
  or mutable groups take the original path. `stateChecks` counts sampled
  comparisons with the complete predicate.
* The layer-placement search resolves one chunk per vertical scan, not
  once per block, for standard protochunks. Verification compares its
  answer with Minecraft's. The add-on shortens emptiness checks for
  known vanilla states on unchecked writes and during synchronous surface
  and feature writes. It does not remove locks. Sculk vein searches
  preserve face order and remember solid candidates and failed same-space
  tests only until the next placement attempt. Face masks are derived
  from the vein block's state definition. The possible direction pairs
  for each mask are precomputed in the original traversal order. The
  audit checks all 64 masks and the non-vein case. For air and vanilla vein
  targets the two support tests share a neighbor read. `veinChecks`
  counts sampled comparisons with both original predicates. These
  shortcuts are off in verification mode.
* `GenerationPipeline` passes the original Minecraft tasks and completion
  futures through the existing worker pool. Structure starts, surfaces,
  carvers and features each have a serial queue; features and light
  initialization share one because neighboring features can write the
  same chunk. Different stages may overlap on different chunks. Minecraft
  retains dependency checks and status publication. Other generators
  and loading paths keep the original scheduling. The queues rely on
  the current tasks' synchronous mutation phases. Mods sharing mutable
  state across stages or changing the tasks can invalidate that assumption.
* With `HORIZON_TERRAIN_PARALLEL=on` **and** the pipeline active, eligible
  surface work goes to Minecraft's worker pool. A separate pool allows
  up to one decoration job per two visible processors (minimum one,
  maximum five), one spare light handoff and two carving lanes. Idle workers time out.
  Features reserve a 3×3 area. A light handoff can affect a neighboring
  section, so it cannot run alongside a feature centered within two
  chunks (including diagonals). Separate light centers may still overlap.
  Two features sharing a structure origin cannot run together. The
  oldest pending job also reserves its area.
* In both pipeline modes, before queuing light setup, Horizon checks the
  generation cache for nearby feature passes already submitted to
  Minecraft, including passes deferred before reaching the write queue.
  It waits asynchronously for those passes without occupying a worker,
  requesting another chunk or waiting for later submissions. The shutdown
  counter `lightWaits` counts handoffs deferred this way. This addresses
  [light-sensitive placements](compatibility.md#twilight-forest-light-during-mushroom-placement),
  not every source of generation order differences.
* Structure starts remain serial. The second carving lane is enabled
  only after protecting Minecraft's shared biome initialization, making
  the reviewed Better Caves controller's visited set concurrent and
  completing its first carve. The layer checks the configured carvers
  for the dimension's possible biomes. Unsupported implementations retain
  serial carving. Look for `parallel carvers:` and a nonzero `extraCarvers`
  count. Distant jobs can still share mod state. None of these checks
  establish thread safety for arbitrary mods.
* In parallel mode the standard DEFLATE region writer uses compression
  level 1. Vanilla readers still use zlib, but allow more disk space:
  replaying 5,171 saved records took 1.04–1.28 s to compress versus
  2.77–3.22 s with default compression, using 10,847 instead of 9,811
  4 KiB sectors (about 11% more). This is an offline compression test,
  not the speedup of a running server. Other region codecs, network
  compression and the server's sync settings are unchanged.
* For synchronous saved-data flushes, the parallel pipeline lets
  Minecraft submit more independent files together to its existing I/O
  pool (up to four times the normal batch count, capped at 24 unless
  the normal limit is higher). It still joins the original save future.
  Ordinary background autosaves keep their usual batch size. The shutdown
  counters `fastStreams` and `flushSchedules` count streams and scheduled
  flushes, not completed chunks. Slow disks can still delay a forced save.
* The parallel pipeline observes player chunk transitions on the server
  thread. On arrival in unloaded terrain it can request the view plus a
  neighbor border (up to 23×23 chunks at FULL status), at most once per
  level per 300 ticks, to reduce synchronous neighbor reads. A loaded
  center alone doesn't skip this warmup: spawn selection can load the
  center before login. Four nearby chunks are also checked without
  blocking. A warm center and all four probes skip the burst. This costs
  additional work and memory if a player immediately leaves. During this
  period the manager can hold up to four completed player dispatcher
  slots until the next tick. It flushes before movement or changes to view
  distance. This spreads activation work out rather than increasing the
  number of concurrent player requests. `paced` counts held completions.
* For fast movement the server projects up to five recent chunk crossings
  onto a heading. A diagonal flight often alternates X and Z crossings;
  treating each one as a turn sent requests off the route. The server
  requests a 3×3 patch at sendable status ahead, not just a sendable
  center with FULL neighbors. These loading-only tickets expire after
  60 ticks, don't force entity simulation and can overlap on successive
  crossings. `flightHints` counts patches requested, not completed chunks.
  Extra work on turns is possible. Client delivery is not guaranteed.
* With Incendium 5.4.12 and its technical load function installed, parallel
  mode prepares overworld chunk (0, 0) before the first game tick. This
  moves the cost of its synchronous startup forceload into server startup;
  the original function still runs and owns that ticket.

## Reproducing the checks

For a Linux developer checkout, use the same fresh install **before its first
start**. The quick check compiles a test against the installed libraries and
compares the Rust outputs and final cursor against a Java oracle using
Minecraft's `Mth.lerp3`. It covers both cell sizes, both expression variants,
range boundaries, signed zero, unsafe input sizes, extreme values and missing
library fallback, with scalar and automatic CPU dispatch. Additional checks
exercise spline tails, every rotation/mirror pair with a nonzero pivot and
separate noise samplers, negative and wrapped noise coordinates, isolation
between seeded caches, and scheduling of conflicting writers.

```sh
scripts/test-terrain TerrainTest
```

The full test also needs the pinned upstream checkout (`scripts/checkout`),
Bubblewrap, the installer's cached NeoForge libraries and enough disk space
for three fresh server copies. It does not run against your live server.

```sh
HORIZON_TERRAIN_PIPELINE=on scripts/test-terrain TerrainTest --worlds --min-speedup 3
```

It runs verification, acceleration and an unmodified managed baseline in
separate network namespaces. Each starts with seed 420042 and uses the
[bundled Chunky workload](managed-server.md#fresh-terrain-performance).
It times the task from the server log, saves and shuts down, and runs
Horizon's `world_compare.py` against the saved worlds. All 289 requested
positions must be saved at full status in **each** run. The benchmark also
checks block entity types and positions in Evolution 2's spawn pyramid.
These pack-specific checks are in the harness, not the accelerator.
The optional
`--min-speedup 3` gate compares baseline seconds divided by accelerated
seconds and fails below 3, even if the saves pass. Omit it to just report
the observed ratio. The harness compares
biomes, structure starts and selected block overlap, **not** byte equality
of saves. Structure decoration order can change between independent runs.
Keep the printed run directory for logs, saves and Java Flight Recordings.

### Moving frontier benchmark

```sh
scripts/test-terrain TerrainTest --flight
scripts/test-terrain TerrainTest --flight --processors 8 --min-cps 50
# Rate and saved-chunk regression test only (no stock or verify worlds):
scripts/test-terrain TerrainTest --flight-series 3 --processors 8 --min-cps 50
scripts/test-terrain TerrainTest --track --processors 8
scripts/test-terrain TerrainTest --track --processors 8 --track-period 8
scripts/test-terrain TerrainTest --track --processors 8 --track-diagonal --track-period 6
# Repeat with the installed server's default maximum heap:
scripts/test-terrain TerrainTest --flight --processors 8 --heap-mib 8192 --min-cps 50
# To test another 3x over the previous accelerator instead of over stock:
scripts/test-terrain TerrainTest --flight --reference TerrainPrevious --min-speedup 3
```

For `TerrainPrevious`, keep an installation from commit `393c862`. Only
its terrain JAR and library are used. The optional fourth run enables the
previous accelerator and pipeline. The new run defaults to all three
settings. Use `--processors N` to repeat with a different number of
processors visible to Java (default six). `--heap-mib` sets the maximum
heap (default 6,144 MiB). Both apply to **all** modes; never compare
runs with different settings to calculate speedup.
The test-only ticket driver is compiled into disposable copies,
never distributed by the installer. It waits 200 ticks, warms up 21×21
chunks starting at chunk (615, 615), then advances east 48 columns, keeping
up to six upcoming columns in flight. Each column must be available at full
status before the frontier passes it. The clock includes waiting for the
first column. All 1,449 warmup and route chunks must also be full on disk.
This measures sustained generation, not player networking, rendering or
a multiplayer stress test. No chunks are pregenerated outside the run.

`--flight-series N` uses a new JVM and world for every accelerated run.
It checks all requested chunks in each save and compares the spawn pyramid
block entities between runs. It does **not** replace the separate stock
and verify comparisons in `--flight`. With `--min-cps`, every launch must
pass, not just the median or the best one.

The absolute throughput gate requires all 1,008 new chunks within
20.160 seconds for 50 chunks/s. The driver also reports tick intervals,
not just column delays. Both tests flag server overload warnings between
warmup and route completion. They report overload warnings before warmup
and after flight separately. The harness times the final `save-all flush`
from the console command to Minecraft's acknowledgement and prints it
separately from the generation rate. On current installations the flight
harness requests the same fast JVM profile across all modes;
set `HORIZON_TERRAIN_JVM=off` to reproduce the older JVM settings.

`--track` runs a separate accelerated test using the real player distance
manager and a synthetic player, not the direct tickets of `--flight`.
It advances one chunk every ten server ticks (32 blocks/s at 20 TPS)
even when terrain falls behind. Use `--track-period 8` to increase the
pace to 40 blocks/s at 20 TPS. This changes only the synthetic player's
movement, not server settings or the throughput test. Each of 48 center
chunks must be **ready to send** on arrival, and the whole centerline must be FULL on disk.
With `--track-diagonal`, just the origin is loaded before joining. The
probe starts moving as soon as the central 3×3 is send-ready instead of
waiting for 15×15. It crosses 80 boundaries (48 X, 32 Z) at the specified
interval, about 38 blocks/s net at six ticks per crossing and 20 TPS.
All 80 centers must be send-ready on arrival and all 81 positions FULL on
disk. Both routes also report `missing_3x3`, the number of unready samples
across each arrival's nine chunks, including repeated observations. The
diagonal test requires zero such misses. Both
wait for a 15×15 area at the end. This checks admission and send readiness,
not actual packet delivery, client rendering, mod login sync or backups.

#### Diagonal player route (Evolution 2 1.12.0, Linux x86-64)

In a before/after test using the **same 15×15 warmup** as the straight
route (not the earlier departure in the diagonal test above), seed 420042,
eight processors visible to Java, 6144 MiB heap and six ticks per crossing:

| Predictor | Late centers / 80 | Missing 3×3 samples / 720 | Longest tick interval |
| --- | ---: | ---: | ---: |
| Last crossing only | 10 | 116 | 130 ms |
| Recent heading + 3×3 | 0 | 0 | 139 ms |

One run each. Neither showed an overload warning during the route. This
is evidence of improved readiness, not reduced tick time. The comparison
doesn't reproduce the cost of a player logging into a Windows server.

The new diagonal test with the preloaded origin and 3×3 departure also
reported zero missing samples and no overload warning, but had a longest
tick interval of **869 ms**. A visible hitch is still possible.

#### Light handoff regression test (Evolution 2 1.12.0, Linux x86-64)

We ran one fresh straight flight per build, using seed 420042, eight
processors visible to Java 25, a 6,144 MiB heap, 441 warmup chunks and
1,008 timed chunks. Only the Horizon terrain JAR changed.

| Build | FULL chunks/s | p95 strip gap | Longest gap | p95 tick interval |
| --- | ---: | ---: | ---: | ---: |
| Previous fast | 50.91 | 1.11 s | 2.15 s | 61.9 ms |
| Fast with light fence | 51.55 | 1.19 s | 1.90 s | 59.8 ms |

The patched run deferred 1,338 light handoffs. Both saved all 1,449
requested chunks as FULL with no overload warnings. Both exceeded 50
chunks/s; one run each does not establish a speedup.

#### Earlier straight flight measurements (Evolution 2 1.12.0, Linux x86-64)

**Three consecutive fresh launches passed the 50 chunks/s rate gate.**
Median: **52.23 new FULL chunks/s**. Each run used the same terrain JAR,
native library and Horizon supervisor. The host was a Ryzen 7 5700U, with
eight processors visible to Java 25, the fast JVM profile, a 6,144 MiB
heap cap, JFR, seed 420042 and view/simulation distances of 10. Each
world had a 441-chunk warmup and 1,008 timed, newly generated chunks.

| Run | Seconds | Chunks/s | p95 strip gap | Longest gap | p95 tick interval | Longest tick interval |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 19.201 | 52.50 | 1.04 s | 1.95 s | 61.0 ms | 107.8 ms |
| 2 | 19.741 | 51.06 | 0.95 s | 1.94 s | 58.6 ms | 99.0 ms |
| 3 | 19.300 | 52.23 | 1.21 s | 2.05 s | 60.0 ms | 110.5 ms |

No overload warnings appeared during generation or the forced saves
(0.804, 1.810 and 0.804 s, outside the rate calculation). Completing
a 21-chunk strip still took up to 2.05 seconds between updates. These
results are not a guarantee of continuous rendering or similar performance
on Windows, on another seed or with several players moving independently.

All three worlds saved all 1,449 requested chunks as FULL. The 2,258
spawn pyramid block entities matched stock by position and type on each
run. The checks used the accelerated flight driver and compared the saves
to an existing unmodified managed run on the same route, not a new stock
timing.

On the separate player-ticket route at 40 blocks/s (eight ticks/chunk),
**all 48 center chunks were send-ready on arrival** and all 49 including
the origin were FULL on disk. The route with the final area wait took
23.943 s. The longest tick interval during movement was 110.1 ms and
there were no overload warnings during movement. The subsequent explicit
`save-all flush` took 2.412 s and **did** produce a 2,214 ms (44 tick)
backlog warning immediately after the save. A forced synchronous flush can
still stall the server. The harness reports this separately, not as
generation time.

The strict whole-world comparison for run 1 **failed** the unchanged
99% overlap floor: 98.4% for stone and 98.5% for deepslate. Two stock
worlds scored 98.5% and 98.6% respectively. All 3,371,520 common biome
cells and 144 structure starts matched. This does not establish
identical block placement or prove that all differences are harmless.

A separate 289-chunk verification run saved every requested chunk as FULL
and checked 1,780,400 density cells, 8,187,840 surface calls and all
5,712 lattice hits without a detected mismatch. This diagnostic run used
Java results, not accelerated generation, and logged a 10,012 ms backlog
at the start of the Chunky task.

Earlier candidate builds varied substantially. Before the last changes
to surface, support and registry checks, two series measured 50.54,
48.55, 50.52 and 45.59, 48.36, 51.45 chunks/s. With the surface and
support changes but before splitting the registry lookup call sites,
three more runs measured 49.04, 50.65 and 50.77. These timings do not
isolate the effect of one optimization.

#### Before the 3D noise binding and shared block reads

**One of three fresh launches passed 50 chunks/s.** The median was
47.33 chunks/s, down from 49.43 in the preceding set. This is the same
1,008-FULL-chunk frontier, seed 420042, 441-chunk
warmup, 6,144 MiB heap, Java 25, JFR, view and simulation distances 10
and eight processors visible to Java on the Ryzen 7 5700U. These tests
used fresh disposable worlds, not a networked Windows client.

| Run | Seconds | Chunks/s | p95 strip gap | Longest gap | p95 tick interval | Longest tick interval |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 21.299 | 47.33 | 0.95 s | 2.25 s | 60.9 ms | 114.1 ms |
| 2 | 19.251 | **52.36** | 1.14 s | 2.01 s | 58.5 ms | 110.5 ms |
| 3 | 22.702 | 44.40 | 1.20 s | 2.25 s | 59.3 ms | 95.8 ms |

All three runs used the same artifacts, saved all 1,449 requested chunks
as FULL and matched the stock pyramid’s 2,258 block entities by position
and type. None reported an overload
warning during generation or the final forced save. The third run
spent 0.805 s on the forced save, outside the generation interval.
Compared with run 2, JFR counted more worker samples in feature
generation (3,158 vs 2,348) and surface construction (1,164 vs 757).
Noise slice counts were similar (1,023 vs 1,026). Sampling doesn't
establish what caused the variation.

On the separate player route at 40 blocks/s (eight ticks/chunk), **all
48 center chunks were send-ready on arrival**. All 49 centerline chunks
including the origin were FULL on disk. The route and final-area wait
took 24.299 s, the longest tick interval was 110.6 ms and the forced
save took 1.005 s. There was no overload warning during movement or
after the flush. This does not measure whether a real client received
or rendered the entire view. Disk latency also varies between runs.

The strict comparison for run 2 **failed**. All 3,371,520 common biome
cells and 144 structure starts matched. Stone/deepslate overlap was
98.4%/98.5%, below the 99% floor. The two unmodified saves overlapped at
98.5%/98.6%. The gate remains unchanged.

In a separate 289-chunk `verify` run, all requested chunks were FULL
on disk. It checked 1,780,400 density cells, 4,122,319 planar noise hits,
35,008 entire cave cubes and all 5,698 lattice hits without reporting a
kernel mismatch. It used no accelerated save streams or parallel jobs.
Verification logged a 7,231 ms backlog at the start of the Chunky task.
It is not an accelerated play mode.

#### Before the palette, cave interpolation and save changes

**One of three fresh runs passed 50 chunks/s.** Median throughput was
49.43 chunks/s. These are separate server launches with identical terrain
JAR and native library, a Ryzen 7 5700U, eight processors visible to
Java 25, the fast JVM profile, a 6,144 MiB heap cap, JFR, seed 420042 and
view/simulation distances 10. Each row times 1,008 new FULL chunks after
the 441-chunk warmup. There was no player network traffic or Windows client.

| Run | Seconds | Chunks/s | p95 strip gap | Longest gap | p95 tick interval | Longest tick interval |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| 1 | 20.143 | **50.04** | 1.25 s | 1.94 s | 60.7 ms | 103.1 ms |
| 2 | 20.393 | 49.43 | 0.94 s | 1.84 s | 61.8 ms | 129.8 ms |
| 3 | 21.040 | 47.91 | 1.24 s | 2.19 s | 58.9 ms | 120.1 ms |

All three saved all 1,449 requested chunks and matched 2,258 spawn
pyramid block entities by type and position. None reported an overload
warning during generation. The first run beat the 20.160 s limit by
only 16.5 ms. The 50 chunks/s gate checks elapsed time, not just the
fastest strip. The overall benchmark also requires a passing world comparison.

Both `--track` runs had all 48 center chunks ready to send at their
scheduled arrivals, all 49 centerline chunks FULL on disk, 47 flight hints
and no overload warning during movement. Elapsed time after warmup
**includes** waiting for the final 15×15 area.

| Pace at 20 TPS | Ticks/chunk | Longest tick interval | Elapsed | Backlog after forced save |
| --- | ---: | ---: | ---: | ---: |
| 32 blocks/s | 10 | 102.4 ms | 28.070 s | 4,447 ms |
| 40 blocks/s | 8 | 122.1 ms | 24.604 s | 2,015 ms |

Both logged an overload warning immediately after `save-all flush`.
JFR recorded approximately 2.67 s waiting for saved data and 1.37 s
waiting for chunks during the first flush. Synchronous saves still wait
for writes to finish.

Against an unmodified save the first run matched all 144 shared structure
starts and 3,371,520 comparable biome cells. The strict block comparison
**failed**: stone/deepslate overlap was 98.3%/98.6% (99% required).
Two unmodified runs also fell short at 98.5%/98.6%. That does not
establish that the accelerated output is equivalent.

The separate 289-chunk `verify` run saved all requested chunks as FULL,
checked 1,780,400 density cells, 229,059 blended samples, 60,883
surface dispatches and all 5,677 lattice hits, and reported no kernel
mismatch. It logged a 7,347 ms backlog near the start of the task. That mode runs the Java comparisons, not the accelerated scheduler
or arrival pacing. Its result does not cover parallel decoration order
or replace the world comparison above.

#### Earlier flight results (Evolution 2 1.12.0, Linux x86-64)

Measured on a Ryzen 7 5700U, with six processors visible to Java 25, a
6,144 MiB heap, flight recording enabled, view/simulation distances 10
and seed 420042. The table shows individual fresh runs, not averages.
The gap columns measure the wait between completed 21-chunk strips,
including the initial wait. Several strips can finish on the same tick.

| Managed mode | 1,008 chunks | Chunks/s | 95th percentile gap | Longest gap |
| --- | ---: | ---: | ---: | ---: |
| No terrain add-on | 109.089 s | 9.24 | 13.90 s | 16.25 s |
| No terrain add-on, second run | 112.356 s | 8.97 | 14.40 s | 18.05 s |
| Previous add-on + pipeline (`393c862`) | 53.852 s | 18.72 | 4.70 s | 7.29 s |
| First parallel scheduler (development) | 35.300 s | 28.55 | 2.00 s | 3.37 s |
| New add-on + pipeline + parallel | 27.950 s | 36.06 | 1.35 s | 2.70 s |
| New add-on, clean install repeat | 27.298 s | 36.93 | 1.44 s | 2.60 s |

This is **1.93–1.97× over the previous accelerated build** and **3.90–4.00×
over the first unmodified run**. It does **not** meet the additional 3× goal
(17.951 seconds or less). The `--reference` example above is a target
check, not an expected pass. The 95th-percentile wait between frontiers
improved by 3.26–3.48×; that is **not** the throughput ratio.

The CPU and heap settings were unchanged between the runs in the table.
`-XX:ActiveProcessorCount=6` controls JVM ergonomics, **not CPU affinity**.
The host has 16 logical CPUs. The new build added up to five worker
threads for synchronous writers in addition to Minecraft's background
pool. On this run Java and GC threads together used about 277 CPU-seconds
over the 27.95-second interval. Don't extrapolate these results to a
machine limited to six hardware threads.

A separate trial of compact Java object headers with G1's adaptive
occupancy threshold disabled took 27.001 s. Its 95th-percentile gap
was worse (1.49 s). That trial changed JVM options and is not included
in this earlier comparison. See the current launcher profile above.

In the clean-install repeat, about 31% of recorded worker samples were
in density evaluation and block filling, 27% in feature generation, 10%
in surfaces and 9% in carvers. These are sampling shares, not wall times;
work overlaps. The remaining gap is 36.93 vs 56.15 chunks/s.

The first accelerated parallel run with the new kernels recorded 15,743 edge-cache hits, 251,968 native
sampler comparisons, 42,346 cubic comparisons and 952 tasks on the second
carving lane, including startup. Checks in accelerated mode are sampled.

The separate Java-output verification run checked 6,168,268 cave calls,
80,409,519 normal noise evaluations, 43,358,944 cubic samples and all
15,644 edge-cache hits without detecting a mismatch. It published no
native results and dispatched no parallel jobs. These checks do not
validate concurrent scheduling.

**The strict save comparison failed.** Both unmodified runs, the previous
accelerator, verification and both new accelerated runs saved the 1,449
requested chunks as full and matched 2,258 spawn pyramid block entities
by type and position. Comparing either accelerated run to the first
unmodified run matched spawn, all 3,371,520 comparable biome cells and
144 structure starts. In 1,475 shared full chunks, overlap for stone/deepslate/water was
98.4%/98.5%/99.9% in both comparisons. Comparing the two unmodified runs gave
98.5%/98.6%/99.9%. Sculk overlap was 39.6–39.9% vs 39.4% between unmodified runs.
Of 226,089 differing positions involving deepslate between unmodified
and the 27.950 s run, 193,199 had sculk in the other world. For the two
unmodified runs, those counts were 222,145 and 193,846 respectively.
The harness retains Horizon's 99% floor and returns a failure for these
saves. Similar variance without the add-on is not proof of equivalent
mod behavior. These are experimental timings, not a multiplayer safety
certification.

### Cold full-pack results (Linux x86-64)

The fixed workload is 289 requested chunks at (10000, 10000), a 128-block
square radius around that center. Timings are from Chunky's task start to
finish, with no players, Temurin 25, 6144 MiB heap, six processors visible
to Java, flight recording enabled and view/simulation distances of 10. They
include initial latency, work on neighboring chunks and any concurrent
spawn work but exclude process launch and the final save. This is a small
cold workload, not sustained multiplayer throughput or client latency.

The initial experiment with just the cave kernel and horizontal column
reuse took 28.580 s against 30.343 s without the add-on (1.06×). The
subsequent improvements combine Java work avoidance, scheduling and native
arithmetic. They cannot be attributed to Rust alone.

Fresh install of Evolution 2 1.12.0, one world per mode, verification
then acceleration then stock:

| Managed mode | Elapsed | Requested chunks/s |
| --- | ---: | ---: |
| No terrain add-on | 30.869 s | 9.36 |
| Verify (Java results, stock scheduling) | 32.961 s | 8.77 |
| On, including pipeline | 9.162 s | 31.54 |

That is **3.37×** the unmodified managed throughput on this workload,
also below the 10.114 s target from the earlier 30.343 s baseline.
Two development runs with the same stage queues timed 9.428 s and
9.396 s. These timings include concurrent spawn work: a server already
in use, another seed or other hardware may see different gains.

The clean-install verification run checked 1,780,400 cave calls and
836,721 matched spline-tail cells with no detected mismatch. Calls are
not unique cells: verification of an outer expression can revisit its
inner cave calculation. Verification left the pipeline off. The accelerated
run reported 4,711 dispatched tasks, 147,504 surface-cache hits and
38,766,377 template block visits avoided. Counters include world startup.

All three worlds saved all 289 requested chunks at full status. The 2,258
spawn pyramid block entities matched by type and position. Horizon's
comparison passed: same spawn, 1,073,664 matching biome cells, all 77
structure starts in common, and 100.0% overlap (rounded) for stone,
deepslate and water in 315 shared full chunks. Saves are **not byte-identical**.
For example, short grass overlapped 83.7% between stock and accelerated
and 87.0% between the two Java-output runs. The test does not establish
identical decorations, block entity contents or mod behavior under load.

Native Windows and ARM64 runs have not been verified.

For the standalone Rust tests, after `scripts/checkout`, run
`cargo test --release --manifest-path native/Cargo.toml --locked`.
