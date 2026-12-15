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
        counts = "normalChecks=1 latticeHits=3 latticeChecks=3 cubicChecks=9 "
        serial = counts + "overlaps=0 extraCarvers=0"
        parallel = counts + "overlaps=14 extraCarvers=2"
        check(serial, "verify", False)
        check(parallel, "on", True)
        with self.assertRaisesRegex(RuntimeError, "edge-cache"):
            check(serial.replace("latticeChecks=3", "latticeChecks=1"), "verify", False)
        with self.assertRaisesRegex(RuntimeError, "extraCarvers"):
            check(parallel.replace("extraCarvers=2", "extraCarvers=0"), "on", True)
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
