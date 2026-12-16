import copy
from io import BytesIO
from pathlib import Path
import runpy
import tempfile
import unittest
from zipfile import ZipFile

compat = runpy.run_path(str(Path(__file__).resolve().parents[1] / "scripts/compat_report.py"))


class CompatibilityTests(unittest.TestCase):
    def setUp(self):
        machines = dict.fromkeys(compat["MACHINES"], "ok")
        stock = {"mods": {"pack": "1", "horizoncompatprobe": "1"},
                 "scenarios": dict.fromkeys(compat["SCENARIOS"], "ok"),
                 "verified0": machines, "placed0": machines,
                 "registry minecraft:entity_type": {"pack:mob": "present"},
                 "recipes": {"pack:craft": "minecraft:crafting"},
                 "crafted": {"pack:craft": "1 pack:item"},
                 "dimensions": {"pack:level": "full"},
                 "items": {"pack:item": "ok"}, "blocks": {"pack:block": "ok"}}
        fast = copy.deepcopy(stock)
        del fast["placed0"]
        fast.update(verified2=machines.copy(), placed2=machines.copy())
        control = copy.deepcopy(fast)
        back = copy.deepcopy(fast)
        del back["placed2"]
        fast["mods"].update(horizonmanaged="1", horizonterrain="1")
        self.runs = dict(stock=stock, control=control, fast=fast, **{"return": back})

    def test_only_adapter_additions_and_test_rows_are_expected(self):
        self.assertEqual(compat["differences"](self.runs), [])
        self.runs["fast"]["mods"]["pack"] = "2"
        self.runs["return"]["mods"]["horizonmanaged"] = "1"
        self.assertEqual(len(compat["differences"](self.runs)), 2)

    def test_equal_counts_do_not_mask_changed_content(self):
        self.runs["fast"]["crafted"]["pack:craft"] = "2 pack:item"
        self.runs["fast"]["registry minecraft:entity_type"] = {"pack:other": "present"}
        self.runs["return"]["dimensions"] = {"pack:level": "missing"}
        self.assertEqual(len(compat["differences"](self.runs)), 3)

    def test_machine_loss_or_shared_probe_exception_fails(self):
        del self.runs["return"]["verified2"]["ae2:energy_cell"]
        for run in self.runs.values():
            run["errors"] = {"item pack:bad": "codec"}
        self.assertEqual(len(compat["differences"](self.runs)), 5)

    def test_replay_requires_all_nine_distinct_ordered_passes(self):
        positions = [f"{x},{z}" for x in range(70, 73) for z in range(42, 39, -1)]
        rows = [f"[placement-trace] pack:level {pos} {kind} -123 Generator"
                for pos in positions for kind in ("before", "after")]
        parse = compat["placement_trace"]
        self.assertEqual(parse("\n".join(rows), ["pack:level"]),
                         {"pack:level": {"order": positions, "initial": "-123"}})
        for invalid in (rows[:-1], rows[:-2] + rows[:2], rows + rows[:2],
                        rows[:1] + rows[2:4] + rows[1:2] + rows[4:]):
            with self.assertRaises(ValueError):
                parse("\n".join(invalid), ["pack:level"])
        with self.assertRaises(ValueError):
            parse("\n".join(rows), ["pack:level", "pack:other"])

    def test_light_handoff_follows_last_replayed_writer(self):
        check = compat["check_light_replay"]
        writers = ["70,40", "72,42"]
        first, last = [f"[placement-trace] pack:level {pos} after 1" for pos in writers]
        a, b = [f"[light-trace] pack:level {pos}" for pos in writers]
        check("\n".join([first, a.replace("pack:level", "pack:other"), last, b, a]), "pack:level", writers)
        for rows in ([first, a, last, b], [first, last, a], [first, last, b, b]):
            with self.assertRaises(ValueError):
                check("\n".join(rows), "pack:level", writers)

    def test_feature_ids_compare_by_writer_not_placement_success(self):
        parse = compat["feature_calls"]
        left = "[feature-trace] pack:level 71,41 pack:tree true\n"
        right = "[feature-trace] pack:level 70,41 pack:ore false\n"
        self.assertEqual(parse(left + right), parse(right + left.replace("true", "false")))
        self.assertNotEqual(parse(left + right), parse(left + left + right))
        other = right.replace("70,41", "71,41")
        self.assertNotEqual(parse(left + other), parse(other + left))
        with self.assertRaises(ValueError):
            parse(left.replace("pack:tree", "null"))

    def test_bumblezone_requires_controlled_order_and_every_crystal_seed(self):
        parse = compat["bumblezone_trace"]
        biomes = ["the_bumblezone:crystal_canyon", *(f"the_bumblezone:b{i}" for i in range(8))]
        writers = ["70,41", "71,41"]
        fixed = "[bz-fixed] [" + ", ".join(biomes) + "]\n"
        rows = [f"[bz-seed] {pos} the_bumblezone:giant_honey_crystals -345 8 6\n" for pos in writers]
        log = fixed + "".join(rows)
        names, calls, index = parse(log, biomes[0], writers)
        self.assertEqual((names, index), (biomes, 8))
        self.assertEqual(calls["70,41"][0][1:], (-345, 8, 6))
        for invalid in (log.replace("b5", "b4"), log.replace("crystal_canyon", "hive_wall"),
                        log.replace(" 8 6", " 5 6", 1), log.replace(" 8 6", " 8 4"),
                        log + rows[0], fixed + rows[0], rows[0] + rows[1]):
            with self.assertRaises(ValueError):
                parse(invalid, biomes[0], writers)

    def test_log_errors_retain_resource_id_and_count(self):
        error = "[11:20:00] [main/ERROR] [loader/]: failed pack:item Thing@deadbeef\n"
        baseline = compat["log_errors"](error)
        self.assertEqual(compat["log_errors"](error.replace("deadbeef", "abc")) - baseline, {})
        self.assertTrue(compat["log_errors"](error.replace("pack:item", "pack:other")) - baseline)
        self.assertTrue(compat["log_errors"](error * 2) - baseline)

    def test_jar_in_jar_descriptor(self):
        inner, outer = BytesIO(), BytesIO()
        with ZipFile(inner, "w") as jar:
            jar.writestr("META-INF/neoforge.mods.toml", '[[mods]]\nmodId = "nested"')
        with ZipFile(outer, "w") as jar:
            jar.writestr("META-INF/jarjar/inner.jar", inner.getvalue())
        self.assertEqual(compat["mod_ids"](outer), {"nested"})

    def test_zero_startup_counters_need_real_work_before_shutdown(self):
        log = """Loaded 15/15 KubeJS startup scripts in 1s with 0 errors
Loaded 54/54 KubeJS server scripts in 1s with 0 errors
Loaded 6 chapter groups, 46 chapters, 1889 quests, 35 reward tables
[spawn_pyramid] boot check: state done, claimed true
[Horizon terrain] mode=on pipeline=true parallel=true nativeCalls=0 dispatched=0
[Horizon terrain] checked=40 accelerated=700 enabled=true columnPlans=10 dispatched=35"""
        check = compat["check_log"]
        self.assertEqual(check(log, "fast"), [])
        for before, after in [("accelerated=700", "accelerated=0"), ("dispatched=35", "dispatched=0"),
                              ("claimed true", "claimed false"), ("54/54", "53/54"), ("1889", "1849"),
                              ("0 errors", "2 errors")]:
            with self.subTest(field=before):
                self.assertTrue(check(log.replace(before, after), "fast"))
        self.assertTrue(check(log + "\n[Horizon terrain] Java fallback", "fast"))
        serial = log.replace("parallel=true", "parallel=false")
        self.assertEqual(check(serial, "fast", parallel=False), [])
        self.assertTrue(check(serial, "fast"))
        native = serial.replace("pipeline=true", "pipeline=false")
        self.assertTrue(check(native, "fast", pipeline=False, parallel=False))
        native = native.replace("dispatched=35", "dispatched=0")
        self.assertEqual(check(native, "fast", pipeline=False, parallel=False), [])
        self.assertTrue(check(native, "fast", parallel=False))

    def test_loader_plugin_discovery_is_separate_from_runtime(self):
        line = "\t\tConfigured Defaults 26.1.1 (configureddefaults)\n"
        self.assertEqual(compat["discovered"](line), {"configureddefaults": "26.1.1"})

    def test_missing_or_mutated_claim_data_is_a_failure(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = Path(tmp)
            for phase in self.runs:
                world = folder / phase / "world"
                (world / "ftbteams/server").mkdir(parents=True)
                (world / "ftbteams/server/team.json5").write_text('{"ftbteams:display_name": "Spawn"}')
                (world / "ftbchunks").mkdir()
                (world / "ftbchunks/team.json5").write_text("claims")
            self.assertEqual(compat["check_claims"](folder), [])
            (folder / "fast/world/ftbchunks/team.json5").unlink()
            (folder / "return/world/ftbchunks/team.json5").write_text("changed")
            self.assertEqual(len(compat["check_claims"](folder)), 2)

    def test_embedded_origin_does_not_override_standalone_release_jar(self):
        server, client = {}, {"athena": "athena.jar"}
        line = " - athena (jar(mods/bee.jar > athena.jar))"
        for owners in (server, client):
            compat["add_nested"](owners, line, {"athena"})
        self.assertEqual(server["athena"], "bee.jar")
        self.assertEqual(client["athena"], "athena.jar")

    def test_client_config_errors_are_not_silenced_by_successful_join(self):
        log = ("[Render thread/ERROR] [loader]: Caught exception during event "
               "net.neoforged.fml.event.config.ModConfigEvent$Reloading@ac12 dispatch for modid example\n"
               "[item-probe] managed block and inventory synced")
        self.assertEqual(compat["reload_errors"](log), {"example": 1})

    def test_omitted_or_shared_broken_scenarios_are_not_passes(self):
        for report in self.runs.values():
            del report["scenarios"]["ae2:autocraft"]
        self.assertEqual(len(compat["differences"](self.runs)), 4)

    def test_player_quest_needs_both_completed_task_and_quest(self):
        with tempfile.TemporaryDirectory() as tmp:
            world = Path(tmp)
            (world / "ftbteams/player").mkdir(parents=True)
            (world / "ftbteams/player/test.json5").touch()
            (world / "ftbquests").mkdir()
            path = world / "ftbquests/test.json5"
            data = """{
  task_progress: {"6941270098257124022": 1, "8706418215688246836": 1},
  completed: {"6941270098257124022": 2, "8706418215688246836": 3,
              "8069184997747176879": 4, "418540478642855776": 5},
}"""
            path.write_text(data)
            compat["check_player_quests"](world, "test")
            path.write_text(data.replace("418540478642855776", "999"))
            with self.assertRaisesRegex(RuntimeError, "backpack"):
                compat["check_player_quests"](world, "test")

    def test_player_comparison_preserves_actual_progress_and_contents(self):
        snapshot = compat["player_snapshot"]
        data = {"attributes": [{"id": "a", "base": 1}, {"id": "b", "base": 2}],
                "neoforge:attachments": {"witchery:bark_belt": {"tickCounter": 5, "currentBark": 2},
                                         "rftoolsutility:buff_properties": {"buffTimeout": 10},
                                         "chisel:player_palettes": {"palettes": [
                                             {"id": "5638858c-e04a-428a-9d0b-050403020100", "entries": []}]}}}
        progress = {"ftb:evolution/home_base": {"done": True, "criteria": {"visit": "2026-01-01"}}}
        stats = {"stats": {"minecraft:dropped": {"ftb:blaze_block": 1}}}
        before = snapshot(data, progress, stats)
        data["attributes"].reverse()
        belt = data["neoforge:attachments"]["witchery:bark_belt"]
        belt["tickCounter"] += 1
        progress["ftb:evolution/home_base"]["criteria"]["visit"] = "2026-01-02"
        self.assertEqual(before, snapshot(data, progress, stats))
        belt["currentBark"] = 0
        self.assertNotEqual(before, snapshot(data, progress, stats))
        progress["ftb:evolution/home_base"]["done"] = False
        with self.assertRaisesRegex(RuntimeError, "advancement"):
            snapshot(data, progress, stats)
