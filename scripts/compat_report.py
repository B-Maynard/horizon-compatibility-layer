"""Compare reports from the isolated Evolution 2 compatibility runs."""
import argparse
from collections import Counter
from copy import deepcopy
import csv
from io import BytesIO
import json
from pathlib import Path
import re
import runpy
import tomllib
import uuid
from zipfile import ZipFile

PHASES = ("stock", "control", "fast", "return")
MOBS = {"twilightforest:deer", "animalgarden_seaotter:seaotter", "goblintraders:goblin_trader",
        "the_bumblezone:beehemoth"}
SCENARIOS = MOBS | {"ae2:autocraft", "refinedstorage:network", "pipez:items", "pipez:fluids", "pipez:power"}
MACHINES = {"ironfurnaces:iron_furnace", "functionalstorage:oak_1", "enderio:fluid_tank", "ae2:energy_cell"}
ADAPTERS = {"horizonmanaged", "horizonterrain"}
# Early FML plugins are discovered but are not part of the game's ModList.
PLUGINS = {"configureddefaults", "klf"}
FIXTURES = {"stock": ("placed0", "verified0"), "return": ("verified0", "verified2"),
            "fast": ("verified0", "placed2", "verified2"), "control": ("verified0", "placed2", "verified2")}


def mod_ids(jar):
    """Read release metadata, including the pack's two Jar-in-Jar wrappers."""
    metadata = "META-INF/neoforge.mods.toml"
    with ZipFile(jar) as z:
        if metadata in z.namelist():
            return {m["modId"] for m in tomllib.loads(z.read(metadata).decode())["mods"]}
        return {mod for name in z.namelist() if name.startswith("META-INF/jarjar/") and name.endswith(".jar")
                for mod in mod_ids(BytesIO(z.read(name)))}


def discovered(text):
    """The FML discovery list includes loader plugins but not every runtime sub-mod."""
    return {mod: version for version, mod in
            re.findall(r"^\t\t.*? (\S+) \(([a-z0-9_]+)\)$", text, re.M)}


def check_log(text, phase, *, pipeline=True, parallel=True):
    failures = []
    for kind, count in (("startup", 15), ("server", 54)):
        if not re.search(rf"Loaded {count}/{count} KubeJS {kind} scripts .* with 0 errors", text):
            failures.append(f"{phase}: KubeJS {kind} scripts did not load cleanly")
    if "Loaded 6 chapter groups, 46 chapters, 1889 quests, 35 reward tables" not in text:
        failures.append(f"{phase}: incomplete FTB Quests load")
    marker = ("claimed 90/90 chunks for team Spawn" if phase == "stock"
              else "boot check: state done, claimed true")
    if f"[spawn_pyramid] {marker}" not in text:
        failures.append(f"{phase}: missing spawn claim confirmation")
    if phase == "fast":
        # On an existing world the startup counts can still be zero. Require
        # positive work at shutdown, not just the launcher's request banner.
        mode = f"pipeline={str(pipeline).lower()} parallel={str(parallel).lower()}"
        dispatched = r"dispatched=[1-9]\d*\b" if pipeline else r"dispatched=0\b"
        if (f"[Horizon terrain] mode=on {mode}" not in text
                or "[Horizon terrain] Java fallback" in text or "enabled=false columnPlans=" in text
                or not re.search(r"\[Horizon terrain\] checked=\d+ accelerated=[1-9]\d* enabled=true .*"
                                 + dispatched, text)):
            failures.append(f"fast: missing native generation or expected {mode}")
    elif "[Horizon terrain]" in text:
        failures.append(f"{phase}: unexpected terrain adapter")
    return failures


def placement_trace(text, dimensions):
    """Accept only complete, non-overlapping passes for the single fresh ticket."""
    expected = {f"{x},{z}" for x in range(70, 73) for z in range(40, 43)}
    events = {dim: [] for dim in dimensions}
    for dim, pos, kind, value in re.findall(r"\[placement-trace\] (\S+) (\S+) (before|after) (-?\d+)", text):
        if dim not in events:
            raise ValueError(f"Unexpected feature pass in {dim}")
        events[dim].append((pos, kind, value))
    result = {}
    for dim, rows in events.items():
        order = [pos for pos, kind, _ in rows if kind == "before"]
        pairs = [(pos, kind) for pos in order for kind in ("before", "after")]
        if len(order) != 9 or set(order) != expected or [(p, k) for p, k, _ in rows] != pairs:
            raise ValueError(f"Incomplete, duplicated or overlapping feature passes in {dim}")
        result[dim] = {"order": order, "initial": rows[0][2]}
    return result


def check_light_replay(text, dimension, writers):
    """Only for a fast replay: all nine writers were submitted by the test barrier."""
    dim = re.escape(dimension)
    lights = list(re.finditer(rf"\[light-trace\] {dim} (\S+)", text))
    if sorted(m[1] for m in lights) != sorted(writers):
        raise ValueError(f"Missing or duplicate light initialization in {dimension}")
    last = f"[placement-trace] {dimension} {writers[-1]} after "
    if last not in text[:lights[0].start()]:
        raise ValueError(f"Light initialization overtook submitted features in {dimension}")


def feature_calls(text):
    """Keep call order within each writer, not across independently scheduled writers."""
    calls = {}
    for dim, pos, name in re.findall(r"\[feature-trace\] (\S+) (\S+) (\S+) (?:true|false)", text):
        if ":" not in name:
            raise ValueError(f"Unidentified placed feature in {dim} {pos}")
        calls.setdefault(dim, {}).setdefault(pos, []).append(name)
    return calls


def bumblezone_trace(text, preferred, writers):
    """Verify the sorter inputs and the actual seed arguments, not just JVM flags."""
    lists = re.findall(r"\[bz-fixed\] \[([^\]]+)\]", text)
    if not lists:
        raise ValueError("Bumblezone sorter was not observed")
    biomes = lists[0].split(", ")
    if (len(set(biomes)) != len(biomes) or len(biomes) != 9 or biomes[0] != preferred
            or biomes[1:] != sorted(biomes[1:]) or len(set(lists)) != 1):
        raise ValueError(f"Unexpected Bumblezone biome order: {lists}")
    calls = {}
    for pos, name, seed, index, step in re.findall(
            r"\[bz-seed\] (\d+,\d+) (\S+) (-?\d+) (\d+) (\d+)", text):
        if ":" not in name:
            raise ValueError(f"Unidentified Bumblezone feature at {pos}")
        calls.setdefault(pos, []).append((name, int(seed), int(index), int(step)))
    indices = set()
    if calls.keys() != set(writers):
        raise ValueError("Missing Bumblezone writers")
    for pos, features in calls.items():
        crystals = [index for name, _, index, step in features
                    if name == "the_bumblezone:giant_honey_crystals" and step == 6]
        if len(crystals) != 1:
            raise ValueError(f"Expected one giant crystal feature pass at {pos}")
        indices.update(crystals)
    if len(indices) != 1:
        raise ValueError("Inconsistent giant crystal feature index")
    return biomes, calls, indices.pop()


def log_errors(text):
    # Strip the logger header and unstable Java identity hashes, not resource IDs.
    errors = Counter()
    for line in text.splitlines():
        match = re.search(r"/ERROR\] (.*)", line)
        if match:
            errors[re.sub(r"@[0-9a-fA-F]+\b", "@...", match[1])] += 1
    return errors


def differences(reports):
    stock = reports["stock"]
    failures = []
    for phase, report in reports.items():
        expected = set(stock["mods"]) | (ADAPTERS if phase == "fast" else set())
        actual = set(report["mods"])
        if expected != actual:
            failures.append(f"{phase} mod inventory mismatch: {sorted(expected ^ actual)}")
        for mod, version in stock["mods"].items():
            if report["mods"].get(mod) != version:
                failures.append(f"{phase} version mismatch: {mod}")
        for key, error in report.get("errors", {}).items():
            failures.append(f"{phase} {key}: {error}")
        if not any(k.startswith("registry ") and v for k, v in report.items()):
            failures.append(f"{phase} missing registry snapshot")
        if report.get("scenarios") != dict.fromkeys(SCENARIOS, "ok"):
            failures.append(f"{phase} incomplete automation or entity checks")
        for key in FIXTURES[phase]:
            if report.get(key) != dict.fromkeys(MACHINES, "ok"):
                failures.append(f"{phase} incomplete machine checks: {key}")
        for key in ("items", "blocks", "recipes", "crafted", "dimensions"):
            if not report.get(key):
                failures.append(f"{phase} empty {key}")
        if phase == "stock":
            continue
        for group in sorted(stock.keys() | report.keys()):
            if group in ("mods", "errors", "scenarios", "placed0", "placed2", "verified0", "verified2"):
                continue
            before, after = stock.get(group, {}), report.get(group, {})
            if before != after:
                diff = sorted(k for k in before.keys() | after.keys() if before.get(k) != after.get(k))
                failures.append(f"{phase} {group}: {len(diff)} differences, first: {diff[:10]}")
    return failures


def check_claims(folder):
    """This server-only run has a single server team and no players."""
    teams = list((folder / "stock/world/ftbteams/server").glob("*.json5"))
    if len(teams) != 1 or '"ftbteams:display_name": "Spawn"' not in teams[0].read_text():
        return ["Expected one Spawn team in the stock world"]
    failures = []
    for directory in ("ftbteams/server", "ftbchunks"):
        path = Path("world") / directory / teams[0].name
        stock = folder / "stock" / path
        if not stock.is_file() or not stock.stat().st_size:
            failures.append(f"Missing stock team data: {path}")
            continue
        for phase in PHASES[1:]:
            saved = folder / phase / path
            if not saved.is_file() or saved.read_bytes() != stock.read_bytes():
                failures.append(f"{phase}: changed or missing {path}")
    return failures


def add_nested(owners, text, mods):
    # Map nested libraries to the JAR selected by the loader. This can differ
    # between sides: e.g. Athena is embedded on the server, standalone on client.
    for mod, jar in re.findall(r"^ - (\w+) \(jar\(mods/(.+?\.jar) >", text, re.M):
        if mod in mods:
            owners.setdefault(mod, jar)


def check_player_quests(world, player_id):
    """Read only the two flat numeric maps in the pinned pack's FTB Quests save."""
    name = f"{player_id}.json5"
    if not (world / "ftbteams/player" / name).is_file():
        raise RuntimeError(f"Missing personal team: {name}")
    text = (world / "ftbquests" / name).read_text()

    def values(section):
        match = re.search(rf"(?m)^  {section}: \{{([^{{}}]*)\}}", text)
        if not match:
            raise RuntimeError(f"Missing {section}: {name}")
        return {int(k): int(v) for k, v in re.findall(r'"(\d+)":\s*(\d+)', match[1])}

    progress, completed = values("task_progress"), values("completed")
    # IDs are hex in the chapter definitions and decimal in the player save.
    for label, quest, task in (("spawn pyramid", 0x6FFB8100C9A1B5AF, 0x60545860C0A81AB6),
                               ("backpack", 0x05CEF45909A11F60, 0x78D3693D14169634)):
        if progress.get(task) != 1 or not completed.get(task) or not completed.get(quest):
            raise RuntimeError(f"Missing saved {label} task or quest completion: {name}")


def reload_errors(text):
    return Counter(re.findall(r"/ERROR\] .*?ModConfigEvent\$Reloading@\w+ dispatch for modid (\w+)", text))


def check_client(client, text, owners, failures):
    from pack_files import digest
    release = runpy.run_path(str(Path(__file__).with_name("stage-pack")))["files"](True)
    if ("[item-probe] managed block and inventory synced" not in text
            or "Loading FTB Chunks client data from world " not in text
            or not re.search(r"Loaded 3/3 KubeJS client scripts .* with 0 errors", text)):
        failures.append("client: missing join, KubeJS or sync evidence")
    ids = discovered(text)
    for file in release:
        if Path(file["path"]) != Path("mods") or not file["name"].endswith(".jar"):
            continue
        jar = client / "mods" / file["name"]
        if digest(jar) != file["hashes"]["sha256"]:
            failures.append(f"client: changed JAR {jar.name}")
        declared = mod_ids(jar)
        if not declared.intersection(ids):
            failures.append(f"client: no declared ID discovered for {jar.name}")
        for mod in declared:
            owners.setdefault(mod, jar.name)
    add_nested(owners, text, ids)
    return ids


def player_snapshot(data, advancements, stats):
    """Compare data from independent joins, not timestamps or randomly generated IDs."""
    attributes = {entry["id"]: entry for entry in data["attributes"]}
    if not attributes or len(attributes) != len(data["attributes"]):
        raise RuntimeError("Missing or duplicate player attributes")
    if stats["stats"]["minecraft:dropped"].get("ftb:blaze_block") != 1:
        raise RuntimeError("Expected exactly one recorded blaze block drop")
    attachments = deepcopy(data["neoforge:attachments"])
    # The sessions are different lengths. Keep the counters' presence and type,
    # and all actual buff/belt state. Only the Chisel palette UUIDs are random.
    for mod, name in (("witchery:bark_belt", "tickCounter"), ("rftoolsutility:buff_properties", "buffTimeout")):
        if not isinstance(attachments[mod].pop(name), int):
            raise RuntimeError(f"Invalid {mod} {name}")
    palettes = attachments["chisel:player_palettes"]["palettes"]
    if len({uuid.UUID(p.pop("id")) for p in palettes}) != len(palettes):
        raise RuntimeError("Duplicate Chisel palette IDs")
    progress = {k: (v["done"], sorted(v["criteria"])) for k, v in advancements.items() if k != "DataVersion"}
    if not progress.get("ftb:evolution/home_base", (False,))[0]:
        raise RuntimeError("Missing Evolution home base advancement")
    return {"player_attributes": attributes, "player_attachments": attachments, "advancements": progress}


def compare_joins(client, control, errors, failures):
    # The smoke harness sets up the pinned upstream world reader's import path.
    import smoke  # noqa: F401
    from mining import offline_id
    from world_compare import read_dat
    owner = offline_id("Owner")

    def saved(folder):
        world = folder.parent / "server/world"
        check_player_quests(world, owner)
        players = world / "players"
        return player_snapshot(read_dat(players / f"data/{owner}.dat"),
                               json.loads((players / f"advancements/{owner}.json").read_text()),
                               json.loads((players / f"stats/{owner}.json").read_text()))

    before, after = saved(control), saved(client)
    for group, rows in before.items():
        changes = sorted(k for k in rows.keys() | after[group].keys() if rows.get(k) != after[group].get(k))
        if changes:
            failures.append(f"{group}: {len(changes)} player differences, first: {changes[:10]}")
    stock_text = (control / "join.log").read_text(errors="replace")
    check_client(control, stock_text, {}, failures)
    errors["stock_client"] = log_errors(stock_text)
    for name, path, filename in (("stock_join", control, "control.log"), ("managed_join", client, "first.log")):
        text = (path.parent / "server" / filename).read_text(errors="replace")
        if ("Owner joined the game" not in text or ("[Horizon terrain]" in text) != (name == "managed_join")
                or ("[Horizon/INFO]: Done (NeoForge control ready)" in text) != (name == "managed_join")):
            failures.append(f"{name}: wrong server or missing player")
        errors[name] = log_errors(text)
    for run, baseline in (("managed_join", "stock_join"), ("client", "stock_client")):
        for line in errors[run] - errors[baseline]:
            if run == "client" and "PluginCallerTimerRunnable/]" in line and " seconds so far" in line:
                print("Client timing difference:", line)
            else:
                failures.append(f"{run}: additional error: {line}")
    return after


def compare(folder, client=None, stock_client=None):
    reports = {p: json.loads((folder / p / "compat.json").read_text()) for p in PHASES}
    failures = differences(reports) + check_claims(folder)
    jars = json.loads((folder / "jars.json").read_text())
    owners = {}
    logs = {p: (folder / f"{p}.log").read_text(errors="replace") for p in PHASES}
    plugins = {}
    for phase, text in logs.items():
        failures.extend(check_log(text, phase))
        ids = discovered(text)
        plugins[phase] = {mod: ids[mod] for mod in PLUGINS if mod in ids}
        if plugins[phase].keys() != PLUGINS or plugins[phase] != plugins["stock"]:
            failures.append(f"{phase}: loader plugin mismatch")
    for name in jars:
        ids = mod_ids(folder / "pack/mods" / name)
        if not ids:
            failures.append(f"No mod metadata: {name}")
        for mod in ids:
            owners[mod] = name
            if mod in PLUGINS:
                for phase, text in logs.items():
                    if f" - mods/{name}\n" not in text:
                        failures.append(f"{phase}: missing loader plugin {name}")
            elif mod not in reports["stock"]["mods"]:
                failures.append(f"Missing in stock: {mod} ({name})")
    errors = {p: log_errors(text) for p, text in logs.items()}
    client_log = (client / "join.log").read_text(errors="replace") if client else ""
    reloads = reload_errors(client_log)
    if client:
        errors["client"] = log_errors(client_log)
        if reloads:
            print("Client config reload exceptions (not server comparisons):", dict(reloads))
    player = compare_joins(client, stock_client, errors, failures) if stock_client else {}
    (folder / "errors.json").write_text(json.dumps(errors, indent=2, sort_keys=True))
    # Compare the accelerated run to the identical saved input on stock, not
    # the initial spawn. The final stock run reopens the accelerated output.
    for phase in ("fast", "return"):
        extra = errors[phase] - errors["control"]
        if extra:
            failures.append(f"{phase}: additional errors (see errors.json): {list(extra)[:3]}")
    server_ids = len(owners)
    client_owners = {}
    clients = check_client(client, client_log, client_owners, failures) if client else {}
    fast = reports["fast"]
    add_nested(owners, logs["stock"], reports["stock"]["mods"])
    counts = {"registry_keys": Counter(key.partition(":")[0] for group, rows in fast.items()
                                       if group.startswith("registry ") for key in rows)}
    for group in ("items", "blocks", "recipes", "crafted", "skipped", "dimensions", "verified2"):
        label = "machines_verified" if group == "verified2" else group
        counts[label] = Counter(key.partition(":")[0] for key in fast.get(group, {}))
    # Attribute connected tests to both ends of a transfer, not just the pipe.
    participants = {
        "ae2:autocraft": ("ae2",),
        "refinedstorage:network": ("refinedstorage", "oritech"),
        "pipez:items": ("pipez", "ae2", "functionalstorage"),
        "pipez:fluids": ("pipez", "enderio"),
        "pipez:power": ("pipez", "powah"),
    }
    counts["connected_tests"] = Counter(
        ns for test, mods in participants.items() if fast.get("scenarios", {}).get(test) == "ok" for ns in mods)
    counts["mob_saves"] = Counter(key.partition(":")[0] for key in MOBS if fast.get("scenarios", {}).get(key) == "ok")
    for group, rows in player.items():
        counts[group] = Counter(key.partition(":")[0] for key in rows)
    with (folder / "coverage.csv").open("w", newline="") as out:
        writer = csv.writer(out, lineterminator="\n")
        writer.writerow(["namespace", "server_jar", "server_evidence", *PHASES,
                         "client_jar", "client_discovery", "client_config_exceptions", *counts])
        namespaces = set(owners).union(client_owners, clients, *(r["mods"] for r in reports.values()), *counts.values())
        for ns in sorted(namespaces - {"horizoncompatprobe", "itemprobe"}):
            source = "plugin" if ns in PLUGINS else ("runtime" if ns in fast["mods"] else "")
            versions = [reports[p]["mods"].get(ns, plugins[p].get(ns, "")) for p in PHASES]
            writer.writerow([ns, owners.get(ns, ""), source, *versions, client_owners.get(ns, ""), clients.get(ns, ""),
                             reloads[ns] if ns in clients else "", *(group[ns] for group in counts.values())])
    print(f"{len(jars)} pack JARs; {server_ids} declared mod IDs; "
          f"{len(reports['stock']['mods']) - 1} runtime IDs excluding probe")
    print("Coverage by namespace:", folder / "coverage.csv")
    if failures:
        (folder / "failures.txt").write_text("\n".join(failures) + "\n")
        raise RuntimeError(f"{len(failures)} compatibility failures: {failures[:4]}; see failures.txt")
    (folder / "failures.txt").unlink(missing_ok=True)
    print("Stock control and stock -> fast -> stock compatibility checks passed")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("folder", type=Path)
    parser.add_argument("--client", type=Path, help="client directory from test-managed")
    parser.add_argument("--stock-client", type=Path, help="also compare Owner's stock control join and save")
    args = parser.parse_args()
    if args.stock_client and not args.client:
        parser.error("--stock-client requires --client")
    compare(args.folder, args.client, args.stock_client)
