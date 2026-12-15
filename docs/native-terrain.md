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
   checkout. Copying just the launcher won't update the add-on.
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
* `SliceMemo` shares the 4-block sampling grid on **edges** between
  unblended chunks, never completed blocks or decorated terrain. Each
  `RandomState` has its own bounded table. The ordered identities of
  the original interpolated expressions, vertical layout, X and Z must
  match. Unknown density functions and structure-dependent expressions
  are excluded. The cache restores the Java sampling cursor too. Compare
  `latticeChecks` with `latticeHits` in verification mode.
* Two optional adapters handle shared work in this pack. For YUNG's API
  6.1.3, `CubicMixin` reuses horizontal rows while moving up a cubic noise
  column. It calls the mod's own hash, floor and interpolation methods;
  `cubicChecks` counts comparisons against its full evaluation. The
  separate Better Caves 4.1.2 adapter is described below. Neither requires
  editing a mod JAR or adding client software.
* For large, bounded, single-palette worldgen structures, `TemplateBounds`
  filters the placement view in the original order before copying NBT and
  processing blocks. Only the reviewed ignore-block and jigsaw replacement
  processors (or no processors) qualify. Rotation, mirror and pivot are
  included. The shared template is untouched. The add-on also reuses
  completed carver dependencies for a feature pass and avoids decoding
  thousands of identical zero indices when serializing uniform palettes.
* The layer-placement search resolves one chunk per vertical scan, not
  once per block, for standard protochunks. Verification compares its
  answer with Minecraft's. The add-on also shortens common unchecked
  section writes and sculk vein searches during generation. The latter
  preserve face order, skip solid candidates and reuse a failed same-space
  test only until the next placement attempt. These shortcuts are off in
  verification mode.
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
  up to one feature/light setup job per two visible processors (minimum
  one, maximum five), plus two carving lanes. Idle workers time out.
  Features reserve a 3×3 area, light setup its center. Jobs whose areas
  overlap or whose structure references include the same origin chunk
  cannot run together. The oldest pending job also reserves its area.
* Structure starts remain serial. The second carving lane is enabled
  only after protecting Minecraft's shared biome initialization, making
  the reviewed Better Caves controller's visited set concurrent and
  completing its first carve. The layer checks the configured carvers
  for the dimension's possible biomes. Unsupported implementations retain
  serial carving. Look for `parallel carvers:` and a nonzero `extraCarvers`
  count. Distant jobs can still share mod state. None of these checks
  establish thread safety for arbitrary mods.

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
# To test another 3x over the previous accelerator instead of over stock:
scripts/test-terrain TerrainTest --flight --reference TerrainPrevious --min-speedup 3
```

For `TerrainPrevious`, keep an installation from commit `393c862`. Only
its terrain JAR and library are used. The optional fourth run enables the
previous accelerator and pipeline. The new run defaults to all three
settings. Use `--processors N` to repeat with a different number of
processors visible to Java. It applies to **all** modes; never compare
runs with different processor settings to calculate speedup.
The test-only ticket driver is compiled into disposable copies,
never distributed by the installer. It waits 200 ticks, warms up 21×21
chunks starting at chunk (615, 615), then advances east 48 columns, keeping
up to six upcoming columns in flight. Each column must be available at full
status before the frontier passes it. The clock includes waiting for the
first column. All 1,449 warmup and route chunks must also be full on disk.
This measures sustained generation, not player networking, rendering or
a multiplayer stress test. No chunks are pregenerated outside the run.

#### Flight results (Evolution 2 1.12.0, Linux x86-64)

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
in the comparison or enabled in either launcher.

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
