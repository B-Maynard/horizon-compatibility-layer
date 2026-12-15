import json
from pathlib import Path
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from recipes import install, shaped_recipe


class RecipeTests(unittest.TestCase):
    def setUp(self):
        self.recipe = {"type": "minecraft:crafting_shaped", "pattern": ["S"],
                       "key": {"S": "minecraft:snowball"}, "result": {"id": "minecraft:ice"}}
        self.items = ["minecraft:snowball", "minecraft:ice"]

    def test_modded_ingredients_and_conditions_are_rejected(self):
        for change in ({"key": {"S": "auroral:shard"}}, {"neoforge:conditions": []},
                       {"result": {"id": "minecraft:ice", "count": True}},
                       {"type": "auroral:crafting_shaped"}, {"pattern": ["SSSS"]}):
            with self.subTest(change=change), self.assertRaises(ValueError):
                shaped_recipe(json.dumps(self.recipe | change), self.items)

    def test_preserves_bytes_and_prevents_collisions(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            (root / "items.json").write_text(json.dumps(self.items))
            (root / "horizon-resources.json").write_text('{"minecraft":"26.3"}')
            jar = root / "example.jar"
            path = "data/example/recipe/ice.json"
            data = json.dumps(self.recipe, indent=3).encode()
            with zipfile.ZipFile(jar, "w") as out:
                out.writestr(path, data)
            world = root / "world"
            for keys in (["example:ice"] * 2, ["example:ice", "example:absent"], ["example:../ice"]):
                with self.assertRaises(ValueError):
                    install(jar, keys, root, world)
                self.assertFalse(world.exists())
            pack = install(jar, ["example:ice"], root, world)
            self.assertEqual((pack / path).read_bytes(), data)
            with self.assertRaises(FileExistsError):
                install(jar, ["example:ice"], root, world)
