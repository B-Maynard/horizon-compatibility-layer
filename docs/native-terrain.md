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
2. To test **both** terrain acceleration and overlapping generation stages,
   start again with these settings. Explore **new** terrain, not the same
   area you used for verification.

   **Windows PowerShell**

   ```powershell
   $env:HORIZON_TERRAIN = "on"
   $env:HORIZON_TERRAIN_PIPELINE = "on"
   .\TerrainTest\start.bat
   ```

   **Linux**

   ```sh
   HORIZON_TERRAIN=on HORIZON_TERRAIN_PIPELINE=on ./TerrainTest/start.sh
   ```

3. Check the shutdown report for `enabled=true` and positive `accelerated`,
   `tailCells` and `dispatched` counts. These count operations across the
   whole run **including spawn**, not distinct chunks. The pipeline is a
   separate opt-in; omit it or use `HORIZON_TERRAIN_PIPELINE=off` to retain
   the original scheduling. It never runs in `verify` mode.
4. To disable both, set `HORIZON_TERRAIN=off` and restart. To remove the
   hooks altogether, stop and remove the two optional files. Neither action
   undoes saved changes. Environment variables set in PowerShell remain in
   that session; set both explicitly on each launch.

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
  rounding. The original noise sources, custom structures, ores and
  decoration are not replaced.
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
* For large, bounded, single-palette worldgen structures, `TemplateBounds`
  filters the placement view in the original order before copying NBT and
  processing blocks. Only the reviewed ignore-block and jigsaw replacement
  processors (or no processors) qualify. Rotation, mirror and pivot are
  included. The shared template is untouched. The add-on also reuses
  completed carver dependencies for a feature pass and avoids decoding
  thousands of identical zero indices when serializing uniform palettes.
* `GenerationPipeline` passes the original Minecraft tasks and completion
  futures through the existing worker pool. Structure starts, surfaces,
  carvers and features each have a serial queue; features and light
  initialization share one because neighboring features can write the
  same chunk. Different stages may overlap on different chunks. Minecraft
  retains dependency checks and status publication. Other generators
  and loading paths keep the original scheduling. The queues rely on
  the current tasks' synchronous mutation phases. Mods sharing mutable
  state across stages or changing the tasks can invalidate that assumption.

## Reproducing the checks

For a Linux developer checkout, use the same fresh install **before its first
start**. The quick check compiles a test against the installed libraries and
compares the Rust outputs and final cursor against a Java oracle using
Minecraft's `Mth.lerp3`. It covers both cell sizes, both expression variants,
range boundaries, signed zero, unsafe input sizes, extreme values and missing
library fallback, with scalar and automatic CPU dispatch. Additional checks
exercise spline tails, every rotation/mirror pair with a nonzero pivot and
separate noise samplers.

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

### Full-pack results (Linux x86-64)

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
