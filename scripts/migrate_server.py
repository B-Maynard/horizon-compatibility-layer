"""Copy an existing, stopped NeoForge installation into a fresh managed server."""
from contextlib import contextmanager
import json
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import tomllib

from pack_files import digest
from server_pack import DATA_DIRS, DEVICE

# Additional mod state observed outside the world on a running Evolution 2 server.
STATE_DIRS = DATA_DIRS | {"data", "easy_npc", "iska_lib", "codeofconduct"}
STATE_FILES = {"server-icon.png", "ops.json", "whitelist.json", "banned-ips.json",
               "banned-players.json", "usercache.json", "usernamecache.json",
               "options.txt", "TrashSlotSaveState.default.json"}


def check_path(path):
    if path.is_symlink() or (hasattr(path, "is_junction") and path.is_junction()):
        raise SystemExit(f"Migration requires a self-contained copy, not a link: {path}")


def check_location(source, destination, work):
    if not source.is_dir():
        raise SystemExit(f"Expected an existing server folder: {source}")
    if destination.resolve().is_relative_to(source) or work.resolve().is_relative_to(source):
        raise SystemExit("Keep the new --dir and Horizon checkout outside the original server.")


def check_source(source, destination, work, pins):
    check_location(source, destination, work)
    for name in ("mods", "server.properties"):
        check_path(source / name)
    if not (source / "server.properties").is_file() or not any(p.is_file() for p in (source / "mods").glob("*.jar")):
        raise SystemExit("Point --migrate at the server root containing server.properties and mods/*.jar.")
    if any(p.name.lower() in {"horizon-managed.jar", "horizon-terrain.jar"} for p in (source / "mods").iterdir()):
        raise SystemExit("Use a stock NeoForge source, not an existing Horizon installation.")
    check_loader(source, pins)


def check_loader(source, pins):
    loader = source / "libraries/net/neoforged/neoforge"
    args = list(loader.glob("*/unix_args.txt")) + list(loader.glob("*/win_args.txt"))
    neo, mc = pins["NEOFORGE"], pins["MINECRAFT"]
    if not args or {p.parent.name for p in args} != {neo}:
        raise SystemExit(f"Expected a single NeoForge {neo} installation in {loader}. No automatic upgrades.")
    for path in args:
        check_path(path)
        lines = path.read_text(encoding="utf-8").splitlines()
        if f"--fml.neoForgeVersion {neo}" not in lines or f"--fml.mcVersion {mc}" not in lines:
            raise SystemExit(f"Expected Minecraft {mc} / NeoForge {neo} in {path}")


def import_settings(supervisor, properties, game):
    # Use Horizon's own Java-properties parser, including escaped Unicode, separators
    # and line continuations. Never run anything from the source installation.
    with tempfile.TemporaryDirectory(dir=game) as tmp:
        subprocess.run([supervisor, "import", properties], cwd=tmp, check=True)
        with (Path(tmp) / "server.toml").open("rb") as stream:
            config = tomllib.load(stream)
    server = config["server"]
    if not server["online_mode"]:
        raise SystemExit("Offline-mode servers cannot be migrated: online authentication changes player UUIDs.")
    server.update(bind="127.0.0.1", whitelist=True, enforce_whitelist=True, accept_older_clients=False)
    # Never bring remote control endpoints, their secrets or proxy settings across.
    properties = {k: v for k, v in config["properties"].items()
                  if not k.startswith(("rcon.", "query.", "management-server-", "horizon-"))
                  and k not in {"enable-rcon", "enable-query", "accepts-transfers", "enable-jmx-monitoring"}}
    return {"server": server, "world": config["world"], "properties": properties}


def render_settings(settings):
    def literal(value):
        return json.dumps(value, ensure_ascii=False).replace("\x7f", r"\u007f")

    # All imported vanilla values are scalar. Don't turn dotted keys into nested tables.
    lines = []
    for section, values in settings.items():
        lines.append(f"[{section}]")
        for key, value in values.items():
            if not re.fullmatch(r"[A-Za-z0-9_-]+", key):
                key = literal(key)
            lines.append(f"{key} = {literal(value)}")
        lines.append("")
    return "\n".join(lines) + "\n"


@contextmanager
def stopped_world(world, *, supervisor=False):
    # Minecraft keeps an exclusive Java FileChannel lock on session.lock. The
    # file normally survives shutdown; its mere existence doesn't imply a live JVM.
    path = world / ("lock" if supervisor else "session.lock")
    check_path(path)
    if not path.exists():
        yield
        if path.exists():
            raise SystemExit("A world lock appeared during migration. Stop the server and retry.")
        return
    if not path.is_file():
        raise SystemExit(f"Invalid world lock: {path}")
    with path.open("rb") as handle:
        try:
            if os.name == "nt":
                import msvcrt
                msvcrt.locking(handle.fileno(), msvcrt.LK_NBRLCK, 1)
            else:
                import fcntl
                # Rust's File::try_lock uses flock, unlike Java's POSIX record lock.
                lock = fcntl.flock if supervisor else fcntl.lockf
                lock(handle, fcntl.LOCK_SH | fcntl.LOCK_NB)
        except OSError as exc:
            raise SystemExit("Cannot lock world. Stop the original server and wait for Java to exit.") from exc
        yield


def snapshot(source, world, extra=()):
    entries = {}

    def visit(path):
        # Temurin links license files between modules. Only permit links to
        # regular files inside that legal directory, never to server data.
        relative = path.relative_to(source)
        if not (relative.parts[:2] == ("runtime", "legal") and path.is_symlink()
                and path.resolve().is_relative_to(source / "runtime/legal") and path.is_file()):
            check_path(path)
        info = path.stat()
        directory = path.is_dir()
        entries[relative] = (info.st_size, info.st_mtime_ns, info.st_ino, directory)
        if directory:
            for child in path.iterdir():
                visit(child)
        elif not path.is_file():
            raise SystemExit(f"Cannot migrate special file: {path}")

    selected = STATE_DIRS | STATE_FILES | set(extra)
    for path in source.iterdir():
        if world is None or path == world or path.name in selected:
            visit(path)
    return entries


def copy_verified(source, game, entries, skip):
    for relative, (_, _, _, directory) in entries.items():
        if relative in skip:
            continue
        target = game / relative
        if directory:
            target.mkdir()
            continue
        src = source / relative
        # Materialize the JDK's linked license files, so the copy is independent.
        shutil.copy2(src, target)
        if digest(src) != digest(target):
            raise SystemExit(f"Copy verification failed: {relative}")


def checked_world(source, name):
    reserved = {"run.sh", "run.bat", "user_jvm_args.txt", "runtime", "libraries", "backups", "logs", "ftbbackups3", "server.toml", "eula.txt",
                "horizon-server", "horizon-server.exe", "start.bat", "start.sh", "start-fast.bat", "start-fast.sh"}
    if (not name or name.startswith(".") or name.endswith((" ", ".")) or re.search(r'[\\/:*?"<>|\x00-\x1f]', name)
            or DEVICE.fullmatch(name.split(".")[0].rstrip())
            or name.casefold() in STATE_DIRS | reserved):
        raise SystemExit(f"Unsafe or reserved level-name: {name!r}")
    world = source / name
    check_path(world)
    level = world / "level.dat"
    check_path(level)
    if not level.is_file() or not level.stat().st_size:
        raise SystemExit(f"Missing or empty {level}. Refusing to create a new world.")
    return world


def migrate(source, game, supervisor):
    """Return imported settings after copying and verifying the selected source data."""
    props = source / "server.properties"
    original = digest(props)
    settings = import_settings(supervisor, props, game)
    name = settings["world"]["name"]
    world = checked_world(source, name)
    with stopped_world(world):
        print(f"Copying and verifying {world} and server data. Keep the original stopped.", flush=True)
        before = snapshot(source, world)
        copy_verified(source, game, before, {Path(name) / "session.lock"})
        if not (game / name / "level.dat").is_file() or not any((game / "mods").glob("*.jar")):
            raise SystemExit("Missing world or mods after copy. Stop the server and retry.")
        if original != digest(props) or before != snapshot(source, world):
            raise SystemExit("Source changed during migration. Stop the server and retry.")
    skipped = sorted(p.name for p in source.iterdir() if Path(p.name) not in before)
    print("Not copied (settings imported separately):", ", ".join(skipped), flush=True)
    return settings
