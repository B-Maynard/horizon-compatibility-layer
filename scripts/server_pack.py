"""Stage data from a local, already populated NeoForge server distribution."""
import hashlib
import json
from pathlib import Path
import re
import shutil
import stat
import tempfile
import zipfile
import zlib

# Import data, not a second launcher, Java installation, operator list or save.
DATA_DIRS = {"mods", "config", "defaultconfigs", "configureddefaults", "local", "kubejs",
             "kubegroovy", "scripts", "datapacks", "global_packs", "resourcepacks", "patchouli_books"}
LAUNCHERS = {"startserver.sh", "startserver.bat", "start.sh", "start.bat", "run.sh", "run.bat",
             "variables.txt"}
ASSIGNMENT = re.compile(
    r'''(?im)^\s*(?:@?set\s+|export\s+)?["']?(neoforge_version|minecraft_version|mc_version)\s*=\s*["']?([^\s"';#]+)''')
LOADER_ARGS = re.compile(r"libraries/net/neoforged/neoforge/(\d[\w.-]*)/(?:unix|win)_args\.txt")
DEVICE = re.compile(r"(?i)(con|prn|aux|nul|com[1-9¹²³]|lpt[1-9¹²³])")


def checked_files(archive):
    """Check names on both platforms, including entries we won't extract."""
    members = archive.infolist()
    if len(members) > 100_000 or sum(i.file_size for i in members) > 8 * 1024**3:
        raise ValueError("server ZIP exceeds 100,000 entries or 8 GiB uncompressed")
    entries = {}
    seen = {}
    for info in members:
        name = info.orig_filename
        parts = name.removesuffix("/").split("/")
        if (len(parts) > 64 or re.search(r'[\\:*?"<>|\x00-\x1f]', name)
                or any(not p or p.endswith((" ", ".")) or DEVICE.fullmatch(p.split(".")[0].rstrip())
                       for p in parts)):
            raise ValueError(f"unsafe ZIP path: {name!r}")
        kind = stat.S_IFMT(info.external_attr >> 16)
        if kind not in (0, stat.S_IFDIR if info.is_dir() else stat.S_IFREG) or info.flag_bits & 1:
            raise ValueError(f"special or encrypted ZIP entry: {name!r}")
        for end in range(1, len(parts) + 1):
            path = "/".join(parts[:end])
            directory = end < len(parts) or info.is_dir()
            key = path.casefold()
            if key in seen and (not directory or seen[key] != (path, True)):
                raise ValueError(f"conflicting ZIP path: {name!r}")
            seen[key] = (path, directory)
        if not info.is_dir():
            entries[name] = info
    roots = {name.partition("/")[0] for name in entries}
    if len(roots) == 1 and "mods" not in roots and all("/" in name for name in entries):
        entries = {name.split("/", 1)[1]: info for name, info in entries.items()}
    return entries


def check_versions(archive, entries, pins):
    mc, neo = pins["MINECRAFT"], pins["NEOFORGE"]
    loaders, minecraft = set(), set()
    for path, info in entries.items():
        name = path.lower()
        if args := LOADER_ARGS.fullmatch(name):
            loaders.add(args[1])
            continue
        installer = re.fullmatch(r"neoforge-([^/]+)-installer\.jar", name)
        if installer:
            loaders.add(installer[1])
            if installer[1] == neo:
                with archive.open(info) as jar:
                    if hashlib.file_digest(jar, "sha256").hexdigest() != pins["NEOFORGE_INSTALLER_SHA256"]:
                        raise ValueError(f"SHA-256 mismatch for bundled {path}")
            continue
        if name not in LAUNCHERS and name != "manifest.json":
            continue
        if info.file_size > 2 * 1024**2:
            raise ValueError(f"oversized metadata: {path}")
        data = archive.read(info).decode("utf-8-sig")
        if name == "manifest.json":
            try:
                target = json.loads(data)["minecraft"]
                minecraft.add(target["version"])
                ids = {loader["id"] for loader in target["modLoaders"]}
                if ids != {f"neoforge-{neo}"}:
                    raise ValueError(f"expected neoforge-{neo}, found {ids}")
                loaders.add(neo)
            except (KeyError, TypeError, json.JSONDecodeError) as exc:
                raise ValueError("invalid Minecraft manifest.json") from exc
            continue
        # Launcher help text can mention obsolete game versions (ATM11's
        # Windows Java check does). Read assignments and literal arg paths only.
        for key, value in ASSIGNMENT.findall(data):
            (loaders if key.lower() == "neoforge_version" else minecraft).add(value)
        loaders.update(LOADER_ARGS.findall(data.replace("\\", "/")))

    # One exact loader build implies one Minecraft version, even without a manifest.
    if loaders != {neo} or minecraft - {mc}:
        found_mc = ", ".join(sorted(map(str, minecraft))) or "unspecified"
        found_neo = ", ".join(sorted(loaders)) or "unknown"
        raise ValueError(f"expected Minecraft {mc} / NeoForge {neo}; "
                         f"found Minecraft {found_mc} / NeoForge {found_neo}")


def stage_pack(path, parent, pins):
    if not path.is_file():
        raise SystemExit(f"Expected a local server ZIP: {path}")
    try:
        with zipfile.ZipFile(path) as archive:
            entries = checked_files(archive)
            jars = [name for name in entries if re.fullmatch(r"mods/[^/]+\.jar", name)]
            if not jars or not any(entries[name].file_size for name in jars):
                raise ValueError("need a server ZIP containing mods/*.jar, not a client manifest or downloader")
            for name in entries:
                if name.casefold() in {"mods/horizon-managed.jar", "mods/horizon-terrain.jar"}:
                    raise ValueError(f"pack already contains {name}; use the original server ZIP")
            check_versions(archive, entries, pins)
            print(f"Server ZIP: {path.name}, {len(jars)} mod JARs, Minecraft {pins['MINECRAFT']}, "
                  f"NeoForge {pins['NEOFORGE']}", flush=True)
            parent.mkdir(parents=True, exist_ok=True)
            game = Path(tempfile.mkdtemp(prefix="pack-", dir=parent))
            try:
                extract_data(archive, entries, game)
            except BaseException:
                shutil.rmtree(game)
                raise
            return game
    except (ValueError, OSError, zipfile.BadZipFile, NotImplementedError, zlib.error, EOFError) as exc:
        raise SystemExit(f"Cannot install {path}: {exc}") from exc


def extract_data(archive, entries, game):
    skipped = set()
    for name, info in entries.items():
        root, sep, _ = name.partition("/")
        if name != "server-icon.png" and not (sep and root in DATA_DIRS):
            skipped.add(root)
            continue
        target = game / name
        target.parent.mkdir(parents=True, exist_ok=True)
        with archive.open(info) as source, target.open("xb") as dest:
            shutil.copyfileobj(source, dest)
    if skipped:
        print("Not imported:", ", ".join(sorted(skipped)), flush=True)
