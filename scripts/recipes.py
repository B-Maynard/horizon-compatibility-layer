"""Stage reviewed, unconditioned crafting recipes into a fresh Horizon world."""
import json
from pathlib import Path
import re
import zipfile


def shaped_recipe(data, items):
    """Reject extensions rather than dropping their conditions or component data."""
    obj = json.loads(data)
    if not isinstance(obj, dict) or obj.get("type") != "minecraft:crafting_shaped":
        raise ValueError("Expected a vanilla shaped recipe")
    if set(obj) - {"type", "pattern", "category", "key", "result"}:
        raise ValueError("Unsupported recipe extension")
    if obj.get("category", "misc") not in {"misc", "building", "equipment", "redstone"}:
        raise ValueError("Unsupported recipe category")
    pattern = obj.get("pattern")
    if (not isinstance(pattern, list) or not 1 <= len(pattern) <= 3
            or not all(isinstance(row, str) and 1 <= len(row) <= 3 for row in pattern)
            or len({len(row) for row in pattern}) != 1):
        raise ValueError("Invalid recipe grid")
    key = obj.get("key")
    if not isinstance(key, dict) or not key or set(key) != set("".join(pattern)) - {" "}:
        raise ValueError("Recipe key differs from grid")
    result = obj.get("result")
    if not isinstance(result, dict) or set(result) - {"id", "count"}:
        raise ValueError("Unsupported recipe result")
    count = result.get("count", 1)
    if type(count) is not int or not 1 <= count <= 64:
        raise ValueError("Invalid recipe count")
    for item in [*key.values(), result.get("id")]:
        if not isinstance(item, str) or not item.startswith("minecraft:") or item not in items or item == "minecraft:air":
            raise ValueError(f"Unmapped item {item}")
    return obj


def install(jar, keys, resources, world):
    """Copy the original recipe resources verbatim, after validating the entire selection."""
    items = json.loads((resources / "items.json").read_bytes())
    if json.loads((resources / "horizon-resources.json").read_bytes())["minecraft"] != "26.3":
        raise ValueError("Review recipe format for this Horizon release")
    recipes = {}
    with zipfile.ZipFile(jar) as source:
        names = source.namelist()
        for key in keys:
            if not re.fullmatch(r"[a-z0-9_-]+:[a-z0-9_-]+(?:/[a-z0-9_-]+)*", key):
                raise ValueError(f"Invalid recipe identifier {key}")
            namespace, name = key.split(":")
            path = Path("data") / namespace / "recipe" / (name + ".json")
            if path in recipes or names.count(path.as_posix()) != 1 or (resources / path).exists():
                raise ValueError(f"Duplicate, missing or shadowed recipe {key}")
            data = source.read(path.as_posix())
            shaped_recipe(data, items)
            recipes[path] = data
    if not recipes:
        raise ValueError("No recipes selected")
    pack = world / "datapacks/horizon-java-recipes"
    pack.mkdir(parents=True)
    for path, data in recipes.items():
        (pack / path).parent.mkdir(parents=True, exist_ok=True)
        (pack / path).write_bytes(data)
    (pack / "pack.mcmeta").write_text(json.dumps({"pack": {
        "description": "Selected Java mod recipes", "pack_format": 121,
        "min_format": [121, 0], "max_format": [121, 0]}}))
    return pack


def install_shard(jar, game):
    """Local-only registry probe for one reviewed simple DeferredItem and its recipe."""
    from pack_files import PACK
    import hashlib
    if hashlib.sha256(jar.read_bytes()).hexdigest() != PACK["recipe_probe"]["sha256"]:
        raise ValueError("Unexpected Auroral version")
    folder = game / "horizon-mods"
    folder.mkdir()
    # ModItems registers this with registerSimpleItem, with no custom behavior.
    # Keep package data private to this temporary server. Clients use the original JAR.
    with zipfile.ZipFile(jar) as source, zipfile.ZipFile(folder / "auroral.hmod", "x", zipfile.ZIP_DEFLATED) as out:
        out.writestr("horizon-mod.toml", '''id = "auroral"
name = "Auroral registry test"
version = "1.5.12"
description = "A single item registry probe"
side = "both"
api = "0.2"
capabilities = ["registries"]
''')
        out.writestr("data/auroral/horizon/item/aurora_ender_shard.json",
                     json.dumps({"template": "minecraft:amethyst_shard", "max_stack_size": 64}))
        for path in ("assets/auroral/items/aurora_ender_shard.json",
                     "assets/auroral/models/item/aurora_ender_shard.json",
                     "assets/auroral/textures/item/aurora_ender_shard.png",
                     "data/auroral/trim_material/shimmersteel.json",
                     "data/auroral/recipe/ender_pearl_from_shards.json"):
            out.writestr(path, source.read(path))
    (game / "horizon-mods.txt").write_text("mod.auroral:true\n")


def install_matrix(jar, game):
    """One reviewed connected-texture block, with the original client handling CTM."""
    from pack_files import PACK
    import hashlib
    if hashlib.sha256(jar.read_bytes()).hexdigest() != PACK["block_probe"]["chisel"]["sha256"]:
        raise ValueError("Unexpected Chisel version")
    folder = game / "horizon-mods"
    folder.mkdir()
    key = "chisel:futura_matrix"
    with zipfile.ZipFile(jar) as source, zipfile.ZipFile(folder / "chisel.hmod", "x", zipfile.ZIP_DEFLATED) as out:
        out.writestr("horizon-mod.toml", '''id = "chisel"
name = "Chisel registry test"
version = "26.1.2+21"
description = "Futura matrix only"
side = "both"
api = "0.2"
capabilities = ["registries"]
''')
        out.writestr("data/chisel/horizon/block/futura_matrix.json",
                     json.dumps({"template": "minecraft:stone", "properties": {
                         "hardness": 5.0, "explosion_resistance": 6.0, "requires_tool": True}}))
        tag = "data/minecraft/tags/block/mineable/pickaxe.json"
        if key not in json.loads(source.read(tag))["values"]:
            raise ValueError("Missing Chisel pickaxe tag")
        out.writestr(tag, json.dumps({"values": [key]}))
        for path in ("assets/chisel/items/futura_matrix.json",
                     "assets/chisel/blockstates/futura_matrix.json",
                     "assets/chisel/models/block/futura_matrix.json",
                     "assets/chisel/textures/block/futura/futura_matrix.png",
                     "data/chisel/loot_table/blocks/futura_matrix.json"):
            out.writestr(path, source.read(path))
    (game / "horizon-mods.txt").write_text("mod.chisel:true\n")
