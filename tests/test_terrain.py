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
        with patch.dict(check.__globals__, {"check_requested": lambda world: expected}):
            with contextlib.redirect_stdout(io.StringIO()):
                check(Path("runs"), modes)
        with patch.dict(check.__globals__, {"check_requested": lambda world: set() if "on" in world.parts else expected}):
            with self.assertRaisesRegex(RuntimeError, "pyramid"):
                check(Path("runs"), modes)
