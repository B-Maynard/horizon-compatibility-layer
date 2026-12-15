import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from pyramid import declaration, poi_contents, registry_remap, saved_field_matches
from boards import piece_origins


class PyramidTest(unittest.TestCase):
    def setUp(self):
        self.states = [{"raw": 780000 + i, "properties": {"facing": facing, "lit": lit}}
                       for i, (facing, lit) in enumerate((("south", "true"), ("north", "true"),
                                                         ("south", "false"), ("north", "false")))]

    def test_only_empty_storage_defaults_may_be_omitted(self):
        self.assertTrue(saved_field_matches({}, "components", {}))
        self.assertTrue(saved_field_matches({}, "Items", []))
        self.assertFalse(saved_field_matches({}, "Items", [{"count": 2}]))
        self.assertFalse(saved_field_matches({"Items": [{"count": 2}]}, "Items", []))
        self.assertFalse(saved_field_matches({}, "core_offset", []))

    def test_rebinds_by_semantic_key_and_rejects_conflicting_ids(self):
        old = {"blocks": {"x:block": {"defaultId": 780001, "states": self.states}}, "types": {}}
        moved = [state | {"raw": state["raw"] + 1280} for state in reversed(self.states)]
        new = {"blocks": {"x:block": {"defaultId": 781281, "states": moved}}, "types": {}}
        self.assertEqual(registry_remap(old, new)[780000], 781280)
        new["blocks"]["x:block"]["defaultId"] = 781280
        with self.assertRaises(ValueError):
            registry_remap(old, new)
        new["blocks"]["x:block"]["defaultId"] = 781281
        moved[0]["raw"] = moved[1]["raw"]
        with self.assertRaises(ValueError):
            registry_remap(old, new)

    def test_poi_versions_and_order_are_distinct_from_saved_values(self):
        a = {"pos": [2, 280, 31], "type": "minecraft:fisherman", "free_tickets": 1}
        b = a | {"pos": [2, 281, 30]}

        def data(version, records):
            chunk = {"DataVersion": version, "Sections": {"17": {"Valid": 1, "Records": records}}}
            return poi_contents({(0, 1): chunk}, {5023, 4790})

        self.assertEqual(data(5023, [b, a]), data(4790, [a, b]))
        self.assertNotEqual(data(5023, [a]), data(4790, [a | {"free_tickets": 0}]))
        with self.assertRaises(ValueError):
            data(111, [a])

    def test_full_state_product(self):
        spec = declaration({"defaultId": 780001, "states": self.states})
        self.assertEqual(spec["state_properties"], {"lit": {"type": "boolean"},
                                                   "facing": {"type": "enum", "values": ["north", "south"]}})
        self.assertEqual(spec["default_state"], {"lit": "true", "facing": "north"})

    def test_rejects_missing_default_duplicate_or_partial_states(self):
        for states in (self.states[:-1], self.states + self.states[:1], self.states[:1]):
            with self.assertRaises(ValueError):
                declaration({"defaultId": 780001, "states": states})

    def test_piece_offsets_only_for_unrotated_rigid_pieces(self):
        parts = ["foundation", "terrace", "body", "spire"]
        pieces = [{"rotation": "NONE", "PosX": -62, "PosY": i, "PosZ": -65,
                   "pool_element": {"location": "ftb:spawn_pyramid/" + name, "projection": "rigid",
                                    "processors": "minecraft:empty"}} for i, name in enumerate(parts)]
        start = {"id": "ftb:spawn_pyramid", "ChunkX": -4, "ChunkZ": -4, "Children": pieces}
        self.assertEqual(piece_origins(start)["body"], (-62, 2, -65))
        pieces[2]["rotation"] = "CLOCKWISE_90"
        with self.assertRaises(ValueError):
            piece_origins(start)
