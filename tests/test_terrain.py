import contextlib
import io
from pathlib import Path
import runpy
import sys
import tempfile
import unittest
from unittest.mock import patch

SCRIPTS = Path(__file__).resolve().parents[1] / "scripts"
with patch.object(sys, "path", [str(SCRIPTS), *sys.path]):
    bench = runpy.run_path(str(SCRIPTS / "test-terrain"))


class TerrainBenchmarkTests(unittest.TestCase):
    def test_series_requires_every_fresh_launch_to_pass(self):
        series = bench["flight_series"]
        with tempfile.TemporaryDirectory() as tmp, contextlib.redirect_stdout(io.StringIO()), \
                patch.dict(series.__globals__) as env:
            folders = []
            checked = []
            times = iter((18., 20.160001, 19.))
            def launch(template, folder, mode, **kwargs):
                self.assertEqual(mode, "on")
                self.assertEqual(kwargs, dict(flight=True, processors=8, heap_mib=6144))
                folders.append(folder)
                return next(times)
            def saved(world, flight):
                self.assertTrue(flight)
                checked.append(world)
                return {"spawn"}
            env.update(run=launch, check_requested=saved)
            with self.assertRaisesRegex(SystemExit, "Below 50"):
                series("template", Path(tmp), 3, 8, 6144, 50)
            self.assertEqual(len(set(folders)), 3)
            self.assertEqual(checked, [folder / "on/world" for folder in folders])

    def test_cold_task_includes_initial_wait_and_handles_midnight(self):
        with tempfile.TemporaryDirectory() as folder:
            game = Path(folder)
            (game / "logs").mkdir()
            (game / "logs/latest.log").write_text(
                "[15Dec2026 23:59:59.001] [Server thread] [Chunky] Task started in minecraft:overworld\n"
                "[16Dec2026 00:00:04.123] [Server thread] [Chunky] Task running for minecraft:overworld\n"
                "[16Dec2026 00:00:08.501] [Server thread] [Chunky] Task finished for minecraft:overworld. "
                "Processed: 289 chunks (100.00%)\n"
            )
            self.assertEqual(bench["elapsed"](game), 9.5)

    def test_speed_gate_uses_unrounded_stock_over_accelerated_time(self):
        check = bench["check_speedup"]
        times = {"off": 30., "on": 10., "verify": 70.}
        with contextlib.redirect_stdout(io.StringIO()):
            check(times, 3)
            times["on"] = 10.001
            with self.assertRaisesRegex(SystemExit, "Below 3x"):
                check(times, 3)

    def test_new_kernels_and_scheduler_must_run_in_the_correct_mode(self):
        check = bench["check_kernels"]
        counts = "normalChecks=1 latticeHits=3 latticeChecks=3 cubicChecks=9 depthChecks=3 deferred=5 sampled=0 "
        counts += "liquidHits=1024 blendedChecks=129 dispatchChecks=100 cubeChecks=2 planarChecks=34 "
        serial = counts + "overlaps=0 extraCarvers=0 flushSchedules=0 fastStreams=0 placementWalks=0 biomeExclusions=0"
        serial += " structureCells=0 veinChecks=0 volumeChecks=0 stateChecks=0"
        parallel = counts.replace("sampled=0", "sampled=2") + (
            "overlaps=14 extraCarvers=2 flushSchedules=3 fastStreams=300 placementWalks=1 biomeExclusions=2"
            " structureCells=12 veinChecks=19 volumeChecks=33 stateChecks=1"
        )
        check(serial, "verify", False)
        check(parallel, "on", True)
        audit = parallel.replace("placementWalks=1 ", "placementWalks=128 ")
        with self.assertRaisesRegex(RuntimeError, "placement traversals"):
            check(audit, "on", True, flight=True)
        traversed = audit.replace("placementWalks=128 ", "placementWalks=129 ")
        with self.assertRaisesRegex(RuntimeError, "liquid table"):
            check(traversed.replace("liquidHits=1024", "liquidHits=3"), "on", True, flight=True)
        with self.assertRaisesRegex(RuntimeError, "planar noise"):
            check(traversed.replace("planarChecks=34", "planarChecks=32"), "on", True, flight=True)
        with self.assertRaisesRegex(RuntimeError, "volume noise"):
            check(traversed.replace("volumeChecks=33", "volumeChecks=32"), "on", True, flight=True)
        with self.assertRaisesRegex(RuntimeError, "blended noise"):
            check(traversed.replace("blendedChecks=129", "blendedChecks=128"), "on", True, flight=True)
        check(traversed, "on", True, flight=True)
        for field in ("placementWalks", "biomeExclusions", "liquidHits", "blendedChecks", "dispatchChecks",
                      "cubeChecks", "planarChecks", "structureCells", "veinChecks", "volumeChecks", "stateChecks", "flushSchedules", "fastStreams"):
            with self.assertRaisesRegex(RuntimeError, field):
                check(parallel.replace(field, "missing"), "on", True)
        for field in ("structureCells", "veinChecks", "volumeChecks", "stateChecks", "flushSchedules", "fastStreams"):
            with self.assertRaisesRegex(RuntimeError, field):
                check(serial.replace(field + "=0", field + "=1"), "verify", False)
        with self.assertRaisesRegex(RuntimeError, "edge-cache"):
            check(serial.replace("latticeChecks=3", "latticeChecks=1"), "verify", False)
        with self.assertRaisesRegex(RuntimeError, "extraCarvers"):
            check(parallel.replace("extraCarvers=2", "extraCarvers=0"), "on", True)
        with self.assertRaisesRegex(RuntimeError, "sampling"):
            check(parallel.replace("sampled=2", "sampled=5"), "on", True)
        with self.assertRaisesRegex(RuntimeError, "normalChecks"):
            check(serial.replace("normalChecks=1", "normalChecks=0"), "on", False)

    def test_reference_gate_cannot_pass_by_beating_stock_alone(self):
        times = {"off": 109., "reference": 54., "on": 35.}
        with contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(SystemExit, "Below 3x target .*18.000 s"):
                bench["check_speedup"](times, 3)
            times["on"] = 18.
            bench["check_speedup"](times, 3)

    def test_matching_intersection_cannot_hide_missing_or_partial_chunks(self):
        chunks = {(x, z): {"Status": "minecraft:full"} for x in range(617, 634) for z in range(617, 634)}
        tools = {"region_folder": lambda world, dimension: world, "read_chunks": lambda folder: chunks}
        with patch.object(runpy, "run_path", return_value=tools), contextlib.redirect_stdout(io.StringIO()):
            bench["check_requested"]("world")
            del chunks[617, 617]
            chunks[633, 633]["Status"] = "minecraft:features"
            with self.assertRaisesRegex(RuntimeError, "2 requested chunks not full"):
                bench["check_requested"]("world")

    def test_pyramid_must_survive_clipping(self):
        modes = ("off", "on", "verify")
        expected = {(1, 240, -1, "minecraft:chest")}
        check = bench["check_worlds"]
        with patch.dict(check.__globals__, {"check_requested": lambda world, flight: expected}):
            with contextlib.redirect_stdout(io.StringIO()):
                check(Path("runs"), modes)
        with patch.dict(check.__globals__, {"check_requested": lambda world, flight: set() if "on" in world.parts else expected}):
            with self.assertRaisesRegex(RuntimeError, "pyramid"):
                check(Path("runs"), modes)

    def test_flight_requires_every_strip_and_includes_wait_for_first(self):
        lines = [f"[Horizon flight] columns={i} elapsed_ms={9000 + 125*i:.3f}" for i in range(1, 49)]
        with contextlib.redirect_stdout(io.StringIO()) as out:
            self.assertEqual(bench["flight_elapsed"](lines), 15.)
        self.assertIn("p95 gap 125.0 ms, longest wait 9125.0 ms", out.getvalue())
        with self.assertRaisesRegex(RuntimeError, "Incomplete"):
            bench["flight_elapsed"](lines[1:])
        lines[1] = "[Horizon flight] columns=2 elapsed_ms=500"
        with self.assertRaisesRegex(RuntimeError, "monotonic"):
            bench["flight_elapsed"](lines)

    def test_flight_checks_warmup_and_entire_frontier(self):
        chunks = {(x, z): {"Status": "minecraft:full"} for x in range(615, 684) for z in range(615, 636)}
        tools = {"region_folder": lambda world, dimension: world, "read_chunks": lambda folder: chunks}
        with patch.object(runpy, "run_path", return_value=tools), contextlib.redirect_stdout(io.StringIO()):
            bench["check_requested"]("world", True)
            del chunks[615, 615]
            del chunks[683, 635]
            with self.assertRaisesRegex(RuntimeError, "2 requested chunks not full"):
                bench["check_requested"]("world", True)

    def test_benchmark_limits_apply_to_every_mode(self):
        calls = []
        def capture(template, folder, mode, flight, reference, processors, heap_mib):
            calls.append((mode, processors, heap_mib))
            return 21.
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "mods").mkdir()
            (root / bench["MOD"]).touch()
            args = ["test-terrain", tmp, "--flight", "--processors", "8", "--heap-mib", "8192"]
            with patch.dict(bench["main"].__globals__, {
                "WORK": root, "run": capture, "check_worlds": lambda *_: None, "parity": lambda *_: None,
            }), patch.object(sys, "argv", args), patch("subprocess.run"), patch.dict("os.environ"), \
                    contextlib.redirect_stdout(io.StringIO()):
                bench["main"]()
        self.assertEqual(calls, [(mode, 8, 8192) for mode in ("verify", "on", "off")])

    def test_flight_rate_uses_full_precision(self):
        bench["check_rate"](20.160, 50)
        with self.assertRaisesRegex(SystemExit, "Below 50"):
            bench["check_rate"](20.16001, 50)

    def test_overload_during_route_not_startup(self):
        lines = ["Can't keep up!", "[Horizon flight] started", "[Horizon flight] ticks=500",
                 "[Horizon flight] finished"]
        lines.extend(["Saving the game", "Can't keep up! Running 4447ms behind"])
        with contextlib.redirect_stdout(io.StringIO()) as output:
            bench["check_ticks"](lines)
            self.assertIn("Overload before warmup:", output.getvalue())
            self.assertIn("Overload after flight: Can't keep up! Running 4447ms behind", output.getvalue())
            lines.insert(1, "[Horizon flight] warmup")
            lines.insert(2, "Can't keep up!")
            with self.assertRaisesRegex(RuntimeError, "overload"):
                bench["check_ticks"](lines)

    def test_track_requires_hints_and_no_late_chunks(self):
        report = "arrivals=1 flightHints=47 paced=302"
        lines = ["[Horizon track] missing=0 longest_run=0 period_ticks=10"]
        bench["check_track"](lines, report)
        with self.assertRaisesRegex(RuntimeError, "period"):
            bench["check_track"](lines, report, 8)
        bench["check_track"](["[Horizon track] missing=0 period_ticks=8"], report, 8)
        for incomplete in ("arrivals=0 flightHints=47 paced=1", "arrivals=1 flightHints=46 paced=1",
                           "arrivals=1 flightHints=47 paced=0"):
            with self.assertRaisesRegex(RuntimeError, "hints missing"):
                bench["check_track"](lines, incomplete)
        with self.assertRaisesRegex(RuntimeError, "outran"):
            bench["check_track"](["[Horizon track] missing=4 longest_run=4"], report)

    def test_track_requires_every_center_chunk_on_disk(self):
        chunks = {(x, 625): {"Status": "minecraft:full"} for x in range(625, 674)}
        tools = {"region_folder": lambda world, dimension: world, "read_chunks": lambda folder: chunks}
        with patch.object(runpy, "run_path", return_value=tools), contextlib.redirect_stdout(io.StringIO()):
            bench["check_requested"]("world", track=True)
            del chunks[625, 625]
            del chunks[650, 625]
            chunks[673, 625]["Status"] = "minecraft:light"
            with self.assertRaisesRegex(RuntimeError, "3 requested chunks not full"):
                bench["check_requested"]("world", track=True)

    def test_diagonal_track_checks_both_axes(self):
        report = "arrivals=1 flightHints=79 paced=100"
        line = "[Horizon track] missing=0 period_ticks=6 diagonal=true missing_3x3=0"
        bench["check_track"]([line], report, 6, diagonal=True)
        with self.assertRaisesRegex(RuntimeError, "3x3"):
            bench["check_track"]([line.replace("3x3=0", "3x3=1")], report, 6, diagonal=True)
        with self.assertRaisesRegex(RuntimeError, "diagonal"):
            bench["check_track"]([line.replace("true", "false")], report, 6, diagonal=True)
        chunks = {(625 + 3*i + x, 625 + 2*i + z): {"Status": "minecraft:full"}
                  for i in range(16) for x, z in [(0, 0), (1, 0), (1, 1), (2, 1), (2, 2)]}
        tools = {"region_folder": lambda world, dimension: world, "read_chunks": lambda folder: chunks}
        with patch.object(runpy, "run_path", return_value=tools), contextlib.redirect_stdout(io.StringIO()):
            with self.assertRaisesRegex(RuntimeError, "1 requested chunks not full"):
                bench["check_requested"]("world", track=True, diagonal=True)
            chunks[673, 657] = {"Status": "minecraft:full"}
            bench["check_requested"]("world", track=True, diagonal=True)
