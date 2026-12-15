"""Validate saved challenge board geometry against the stock pack's persisted offsets."""
from collections import Counter

CORE = "ftbevolutioncompanion:challenge_board"
AUX = CORE + "_aux"


def boards(entities):
    taken = set()
    cores = {}
    links = Counter()
    for entry in entities:
        key = entry["id"]
        if key not in (CORE, AUX):
            continue
        pos = tuple(entry[k] for k in ("x", "y", "z"))
        if pos in taken:
            raise ValueError(f"Duplicate challenge board position {pos}")
        taken.add(pos)
        if key == CORE:
            if (entry["width"], entry["height"]) != (5, 5):
                raise ValueError(f"Unexpected dimensions for board at {pos}")
            cores[pos] = entry["rank"]
        else:
            offset = entry["core_offset"]
            if len(offset) != 3 or max(map(abs, offset)) > 4:
                raise ValueError(f"Invalid challenge board offset {offset}")
            links[tuple(a + b for a, b in zip(pos, offset))] += 1
    if not cores or links != Counter({pos: 24 for pos in cores}):
        raise ValueError(f"Missing or incomplete challenge boards: {links}")
    return cores


def piece_origins(start):
    """Read the four rigid unrotated templates from a serialized FTB structure start."""
    if (start["id"], start["ChunkX"], start["ChunkZ"]) != ("ftb:spawn_pyramid", -4, -4):
        raise ValueError("Unexpected pyramid start")
    origins = {}
    for piece in start["Children"]:
        pool = piece["pool_element"]
        name = pool["location"].removeprefix("ftb:spawn_pyramid/")
        if (pool["location"] != f"ftb:spawn_pyramid/{name}" or name in origins or
                pool["projection"] != "rigid" or pool["processors"] != "minecraft:empty" or
                piece["rotation"] != "NONE"):
            raise ValueError(f"Unsupported or duplicate pyramid piece {name}")
        origins[name] = tuple(piece["Pos" + axis] for axis in "XYZ")
    if set(origins) != {"foundation", "terrace", "body", "spire"}:
        raise ValueError("Unexpected pyramid pieces")
    return origins


def board_layout(entities):
    entries = [e for e in entities if e["id"] in (CORE, AUX)]
    cores = boards(entries)
    if sorted(cores.values()) != list(range(1, 11)):
        raise ValueError("Expected ten distinct pyramid board ranks")
    links = {tuple(e[k] for k in "xyz"): tuple(e["core_offset"]) for e in entries if e["id"] == AUX}
    return cores, links
