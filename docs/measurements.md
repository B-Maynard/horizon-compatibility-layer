# Verification notes for 26.3

The observations below come from this Linux aarch64 workspace on December 14, 2026. The Horizon binaries are unoptimized development builds with debug info disabled. Each case uses a separate process. The upstream worktree is clean. The patched build uses the same dependency target directory. Only the enabled cases start HotSpot.

## Correctness

- The survival client used protocol 777 on loopback, a flat overworld, seed 420042, peaceful difficulty, view and simulation distances of three, and a fresh diamond pickaxe. It waited for the teleport to the test site and the target block update, sent dig start and stop with at least 72 server ticks between them, and drained packets through a ping barrier. The server checked the block and tool after each attempt. It also checked for drops and XP entities within three blocks of canceled ore.
- The client counted item and XP spawn packets. For allowed breaks the console checked the item type within two blocks. The test checks one item entity per allowed action. It checks for at least one orb from allowed diamond ore because the XP amount varies. A second connection read state 6863 for diamond ore or 0 for air directly from the received chunk.
- A separate unmodified Horizon client ran offscreen through Xvfb and Mesa llvmpipe. The script aimed the camera, pressed and released the attack button, and compared the client's loaded blocks with server queries after each decision. It checked the ore again after mining stone. That run used the Java demo listener.
- Rust tests verified the disabled path with no usable Java installation, an existing veto, rejection on the wrong thread, exact identifier matching, startup rejection for a missing JNI method and recovery after an exception. A separate FML test rejected a deliberate state/key mismatch, processed the next valid event, closed the loader and destroyed the VM without creating a world. Another test rejected a mod that calls the unmapped player getter at startup.

During an earlier concurrent run the upstream case acknowledged a dig without breaking the ore. The cause was not isolated. The harness now waits for the exact teleport destination and for the client to see the placed block. Treat a timeout or assertion failure as a failed run. No retries or dropped samples are built into the harness.

## Timing method

The release-mode standalone JNI test made 1,000 warmup calls then 10,000 timed alternating demo decisions. It measured a median of 2.16 µs and p95 of 2.32 µs including string creation, method lookup, invocation and result handling. It excludes simulation, mod loading and tracing.

In the server load test a single survival player repeatedly breaks stone in the same cell. The console raises the block break speed attribute to 1024, enabling one-click mining with the pickaxe. On every iteration the client waits for the placement to arrive, starts mining, then waits for air and the matching action acknowledgement before the next placement. The server verifies exactly 200 durability points of wear. Each enabled run must have 200 allowed decisions and 200 successful removal callbacks.

After the idle sample, the harness requests tick percentiles every 50 breaks. Each query summarizes the server's latest 100 ticks. The table reports the minimum and maximum of four separate window percentiles. The windows can overlap. These are not pooled percentiles. Java decision timings come from Rust's per-call trace and include the synchronous handler. They exclude the removal callback and the Rust trace write. The FML fixture logs every decision. These tests establish behavior for one player and a small number of events. They cannot establish production overhead or capacity.

## Single-player load results

| Server | 200 breaks | Tick p50 range | Tick p95 range | Decision median / p95 |
| --- | ---: | ---: | ---: | ---: |
| Upstream Horizon | 20.02 s | 17.3–19.8 ms | 21.1–23.0 ms | — |
| Patched, Java disabled | 20.01 s | 17.2–19.1 ms | 21.0–29.1 ms | — |
| Patched, demo | 20.07 s | 17.7–20.2 ms | 22.8–38.2 ms | 119.66 / 157.40 µs |
| Patched, embedded NeoForge and OreGuard | 20.01 s | 17.7–20.3 ms | 21.8–24.6 ms | 327.84 / 419.16 µs |

The enabled cases each logged 200 decisions and 200 removals. At roughly ten breaks per second the observed p95 decision times were below 0.5 ms. All four cases had window p95 tick times below the 50 ms target. That does not guarantee a 50 ms maximum. The highest window p99 was 56.4 ms with Java disabled and 68.2 ms with the demo. The embedded and demo runs used different fresh worlds of the same seed. The short samples and run-to-run variation preclude attributing the spikes to JNI.

An earlier embedded load run timed out waiting for the 58th placement after 57 successful removals. The server logged the placement. The previous client ignored grouped updates, so the decoder now supports both single-block and section updates. The successful rerun received zero section updates. The cause of the first timeout is unconfirmed.

A separate live check used a two-block `fill` for stone and then air. The client decoded one section update for each change and verified both cells. After reconnecting, a second embedded run completed 200 breaks in 20.01 s with 200 matching callbacks of each kind. The decision median was 323.50 µs, p95 was 417.84 µs, and tick p95 ranged from 20.5 to 28.8 ms.

## Local evidence

All paths below are relative to the ignored `.work/` directory in this workspace. Each new run prints its own path. Only the source and instructions are needed to repeat the tests with local game files.

| Check | Summary log | Run directory |
| --- | --- | --- |
| Standalone JNI | `v2-final-tests.log` | Separate Rust test processes |
| FML startup, registry mismatch and rejected player getter | `check-fixtures.log` | `loader-*/probe.log` |
| Stock NeoForge and Horizon | `comparison-final.log` | `smoke-3gfpcjjy/` |
| Horizon baseline, disabled, demo, throwing | `v2-smoke.log` | `smoke-5l0i3k7j/` |
| Offscreen Horizon client | `rendered.log` | `smoke-aewjcwfi/` |
| Horizon load cases | `v2-load.log` | `smoke-up0x1lzl/` |
| Embedded NeoForge load | `neo-load.log` | `smoke-1vb2nr9w/` |
| Live section updates and second embedded load | `live-section.log` | `smoke-jb0e1u7l/` |
| Earlier baseline failure | `contended.log` | `smoke-kobtwlky/` |
| Earlier load timeout | `neo-load-timeout.log` | `smoke-d420gtgr/` |
