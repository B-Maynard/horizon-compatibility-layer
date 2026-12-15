"""Private storage-only Horizon declarations from a NeoForge pyramid export."""
from collections import defaultdict
import json
from math import prod
import re
import zipfile

from boards import board_layout, piece_origins


def declaration(block):
    states = block["states"]
    unique = set()
    values = defaultdict(set)
    default = None
    for state in states:
        props = state["properties"]
        if state["raw"] == block["defaultId"]:
            default = props
        unique.add(tuple(sorted(props.items())))
        for key, value in props.items():
            values[key].add(value)
    if (default is None or any(s["properties"].keys() != values.keys() for s in states)
            or len(unique) != len(states) or len(unique) != prod(map(len, values.values()))):
        raise ValueError("Incomplete or ambiguous Java state definition")
    properties = {k: {"type": "boolean"} if vs == {"true", "false"} else {"type": "enum", "values": sorted(vs)}
                  for k, vs in values.items()}
    # This server never takes players. No invented drops, block items or models.
    return {"template": "minecraft:stone", "item": False, "properties": {"render_shape": "INVISIBLE"},
            "state_properties": properties, "default_state": default}


def install_blocks(game, exported):
    groups = defaultdict(dict)
    for key, block in exported["blocks"].items():
        if not re.fullmatch("[a-z0-9_]+:[a-z0-9_]+", key) or key.startswith("minecraft:"):
            raise ValueError(f"Unexpected custom block {key}")
        namespace, name = key.split(":")
        groups[namespace][name] = declaration(block)
    folder = game / "horizon-mods"
    folder.mkdir()
    for namespace, entries in groups.items():
        with zipfile.ZipFile(folder / (namespace + ".hmod"), "x", zipfile.ZIP_DEFLATED) as out:
            out.writestr("horizon-mod.toml", f'''id = "{namespace}"
name = "Storage test for {namespace}"
version = "1.12.0"
description = "Pyramid registry storage only"
side = "both"
api = "0.2"
capabilities = ["registries"]
''')
            for name, spec in entries.items():
                out.writestr(f"data/{namespace}/horizon/block/{name}.json", json.dumps(spec))
    (game / "horizon-mods.txt").write_text("".join(f"mod.{key}:true\n" for key in sorted(groups)))
    return ",".join(f"{k}={v}" for k, v in sorted(exported["types"].items()))


def load_plan(source, resources):
    from world_compare import entry, read_dat
    origins = piece_origins(read_dat(source / "pyramid-start.nbt"))
    facts = json.loads((resources / "facts.json").read_bytes())
    states = {(s[0], tuple(sorted(s[4].get("properties", {}).items()))) for s in facts["states"]}
    export = json.loads((source / "pyramid-blocks.json").read_bytes())
    ids = {}
    for line in (source / "spawn.tsv").read_text().splitlines():
        part, index, raw, _ = line.split("\t")
        ids[part, int(index)] = int(raw)
    known = {(name, tuple(sorted(s["properties"].items()))): s["raw"] for name, block in export["blocks"].items()
             for s in block["states"]}
    entities = {}
    records = {}
    for part, origin in origins.items():
        template = read_dat(source / (part + ".nbt"))
        palette = [entry(tag) for tag in template["palette"]]
        for i, state in enumerate(palette):
            if state not in states and known.get(state) != ids[part, i]:
                raise ValueError(f"Re-encoded palette differs from Java state ID at {part} {i}")
        for block in template["blocks"]:
            state = palette[block["state"]]
            if state in states:
                continue
            if state not in known:
                raise ValueError(f"Unmapped template state {state}")
            pos = tuple(a + b for a, b in zip(origin, block["pos"], strict=True))
            if pos in records:
                raise ValueError(f"Overlapping template at {pos}")
            records[pos] = state
            if "nbt" in block:
                tag = block["nbt"]
                if export["types"].get(state[0]) != tag["id"]:
                    raise ValueError(f"Unregistered block entity at {pos}")
                entities[pos] = tag | dict(zip("xyz", pos, strict=True))
        del template
    if (len(records), len(set(records.values())), len(export["blocks"])) != (21793, 238, 32):
        raise ValueError("Unexpected pyramid state counts")
    board_layout(entities.values())
    print(len(records), "custom block records and", len(entities), "block entities to verify", flush=True)
    return export, origins, records, entities


def saved_field_matches(saved, key, expected):
    # Horizon omits empty component maps and inventories. Keep absence
    # distinct for other fields and never waive a populated value.
    if key in saved:
        return saved[key] == expected
    return (key == "components" and expected == {}) or (key == "Items" and expected == [])


def verify(world, records, entities):
    from world_compare import container, region_folder, read_chunks
    # 26.3 can write a bare ID for the default state. Resolve it against
    # the actual merged engine registry, independently of the planned palette.
    path, = (world.parent / ".horizon-cache/mod-content").glob("*/facts.json")
    facts = json.loads(path.read_bytes())
    defaults = {name: tuple(sorted(facts["states"][idx][4].get("properties", {}).items()))
                for name, idx in facts["defaults"].items()}
    chunks = read_chunks(region_folder(world, "overworld"))
    verify_biome(chunks)
    sections = {}
    actual = {}
    for (x, z), chunk in chunks.items():
        for section in chunk.get("sections", []):
            if section["Y"] >= 13:
                sections[x, section["Y"], z] = section["block_states"]
        for entity in chunk.get("block_entities", []):
            pos = tuple(entity[k] for k in "xyz")
            if pos in entities:
                if pos in actual:
                    raise ValueError(f"Duplicate saved block entity at {pos}")
                actual[pos] = entity
    unpacked = {}
    errors = []
    for (x, y, z), state in records.items():
        key = (x >> 4, y >> 4, z >> 4)
        if key not in unpacked:
            unpacked[key] = container(sections.get(key), 4096, 4)
        values = unpacked[key]
        stored = values[(y & 15) * 256 + (z & 15) * 16 + (x & 15)] if values else None
        if stored and not stored[1]:
            stored = stored[0], defaults[stored[0]]
        if stored != state:
            errors.append(((x, y, z), state, stored))
    print(len(records) - len(errors), "matching modded blocks,", len(actual), "saved block entities", flush=True)
    if errors:
        raise ValueError(f"{len(errors)} changed custom blocks, first {errors[:2]}")
    if actual.keys() != entities.keys():
        raise ValueError(f"Missing block entities at {sorted(entities.keys() - actual.keys())[:5]}")
    for pos, expected in entities.items():
        for key, value in expected.items():
            if not saved_field_matches(actual[pos], key, value):
                raise ValueError(f"{expected['id']} lost or changed {key} at {pos}")
    if board_layout(actual.values()) != board_layout(entities.values()):
        raise ValueError("Stored board geometry differs from the plan")
    print("Block entity values and board links match after empty-field normalization", flush=True)


def registry_remap(before, after):
    """Numeric IDs are process-local. Defaults and all named state combinations must agree."""
    if before["types"] != after["types"] or before["blocks"].keys() != after["blocks"].keys():
        raise ValueError("Block names or block entity memberships changed")
    table = {}
    for key, previous in before["blocks"].items():
        current = after["blocks"][key]
        if declaration(previous) != declaration(current):
            raise ValueError(f"Changed properties or default for {key}")
        lookup = {tuple(sorted(state["properties"].items())): state["raw"] for state in current["states"]}
        for state in previous["states"]:
            if state["raw"] in table:
                raise ValueError("Ambiguous source state ID")
            table[state["raw"]] = lookup[tuple(sorted(state["properties"].items()))]
    if len(set(table.values())) != len(table):
        raise ValueError("Ambiguous target state ID")
    return table


def spawn_snapshot(world, radius=8):
    """Read a bounded cube around spawn. Only accept uniform biome zoom candidates."""
    from itertools import product
    from functools import lru_cache
    from world_compare import container, region_folder, read_chunks, unpack_bits
    chunks = read_chunks(region_folder(world, "overworld"))
    path, = (world.parent / ".horizon-cache/mod-content").glob("*/facts.json")
    facts = json.loads(path.read_bytes())

    @lru_cache(None)
    def section(cx, cy, cz, biome):
        chunk = chunks[cx, cz]
        if not chunk["Status"].endswith("full"):
            raise ValueError("Snapshot requires fully generated chunks")
        sec, = (s for s in chunk["sections"] if s["Y"] == cy)
        if biome:
            return container(sec["biomes"], 64, 1)
        return container(sec["block_states"], 4096, 4)

    def cell(x, y, z, biome):
        size = 4 if biome else 16
        values = section(x // size, y // size, z // size, biome)
        return values[(y % size * size + z % size) * size + x % size]

    pos = [0, 266, 47]
    if chunks[0, 2]["structures"]["References"] or chunks[-4, -4]["structures"]["starts"]:
        raise ValueError("Additional structures require a complete chunk provider")
    candidates = {cell(*q, True)[0] for q in product(
        *(range((n - radius - 2) // 4, (n + radius - 2) // 4 + 2) for n in pos))}
    if len(candidates) != 1:
        raise ValueError(f"Mixed biomes require exact zoom sampling: {candidates}")
    indices = {}
    cells = []
    for xyz in product(*(range(n - radius, n + radius + 1) for n in pos)):
        block, props = cell(*xyz, False)
        if not props:
            default = facts["states"][facts["defaults"][block]][4]
            props = tuple(sorted(default.get("properties", {}).items()))
        cells.append(indices.setdefault((block, props), len(indices)))
    palette = [{"block": block, "properties": dict(props)} for block, props in indices]
    # Preserve all full 26.1.2 overworld columns in this disposable world.
    # Heights encode the first free cell relative to minY with 9 bits per entry.
    biome_ids = {}
    columns = []
    for (x, z), chunk in chunks.items():
        if not chunk["Status"].endswith("full"):
            continue
        heights = {kind: [value - 64 for value in unpack_bits(data, 9, 256)]
                   for kind, data in chunk["Heightmaps"].items()}
        biomes = [biome_ids.setdefault(name, len(biome_ids))
                  for cy in range(-4, 20) for name, _ in section(x, cy, z, True)]
        columns.append({"x": x, "z": z, "heights": heights, "biomes": biomes})
    return {"pos": pos, "radius": radius, "biome": candidates.pop(), "palette": palette, "cells": cells,
            "columns": columns, "biomeIds": list(biome_ids)}


def biome_box():
    # FTB Companion 26.1.2.33 converts both inclusive config corners to quart positions.
    return ((-16, 18), (55, 79), (-17, 17))


def install_biome(source, game):
    import hashlib
    import tomllib
    config = tomllib.loads((source / "config/ftbevolutioncompanion-common.toml").read_text())["spawn"]
    bounds = tuple(tuple(config[f"pyramid_{end}_{axis}"] // 4 for end in ("min", "max")) for axis in "xyz")
    if (not config["pyramid_biome"] or bounds != biome_box() or
            [config["spawn_" + a] for a in "xyz"] != [0, 266, 47]):
        raise ValueError("Unexpected FTB pyramid settings")
    path = "data/ftb/worldgen/biome/pyramid.json"
    data = (source / "datapacks/ftb" / path).read_bytes()
    if hashlib.sha256(data).hexdigest() != "3dc12880500cff5b7183ab29f2beccd031542ac538271d467c02bbbc9bce4abf":
        raise ValueError("Unexpected FTB biome definition")
    with zipfile.ZipFile(game / "horizon-mods/ftb.hmod", "x", zipfile.ZIP_DEFLATED) as out:
        out.writestr("horizon-mod.toml", '''id = "ftb"
name = "Pyramid biome test"
version = "1.12.0"
description = "Spawn biome only"
side = "both"
api = "0.2"
capabilities = ["registries"]
''')
        out.writestr(path, data)
    with (game / "horizon-mods.txt").open("a") as out:
        out.write("mod.ftb:true\n")


def verify_biome(chunks):
    from world_compare import container
    from itertools import product
    found = set()
    for (x, z), chunk in chunks.items():
        for section in chunk.get("sections", []):
            for i, biome in enumerate(container(section.get("biomes"), 64, 1) or []):
                if biome[0] == "ftb:pyramid":
                    found.add((x * 4 + i % 4, section["Y"] * 4 + i // 16, z * 4 + i // 4 % 4))
    expected = set(product(*(range(a, b + 1) for a, b in biome_box())))
    if found != expected:
        raise ValueError(f"Pyramid biome missing {len(expected - found)} cells and has {len(found - expected)} extra")
    print("Verified", len(found), "pyramid biome cells", flush=True)


def poi_contents(chunks, versions):
    """Check complete section payloads independent of record order and the engine's data version."""
    result = {}
    for pos, chunk in chunks.items():
        if chunk.keys() != {"Sections", "DataVersion"} or chunk["DataVersion"] not in versions:
            raise ValueError(f"Unrecognized point of interest chunk {pos}")
        result[pos] = {key: section | {"Records": sorted(section["Records"], key=lambda item: item["pos"])}
                       for key, section in chunk["Sections"].items()}
    return result
