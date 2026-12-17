"""Offline backup or export of a played Horizon save to stock NeoForge."""
from contextlib import ExitStack
import os
from pathlib import Path
import re
import tempfile
import tomllib

from migrate_server import (check_loader, check_location, check_path, checked_world,
                            copy_verified, snapshot, stopped_world)

MANAGED = Path("mods/horizon-managed.jar")
TERRAIN = Path("mods/horizon-terrain.jar")


def stock_properties(game, world):
    # Work from the last settings actually used by NeoForge, not an unlaunched
    # edit of server.toml. Both properties files must select the same save.
    properties = game / "server.properties"
    lines = properties.read_text(encoding="utf-8").splitlines()
    names = [line.removeprefix("level-name=") for line in lines if line.startswith("level-name=")]
    if len(names) != 1 or re.sub(r"\\u([0-9a-fA-F]{4})", lambda m: chr(int(m[1], 16)), names[0]) != world:
        raise SystemExit("level-name doesn't match server.toml. Verify the active world before reverting.")
    if "online-mode=true" not in lines:
        raise SystemExit("Expected an online-mode Horizon server.")
    excluded = ("horizon-", "management-server-", "rcon.", "query.", "enable-rcon=", "enable-query=",
                "accepts-transfers=", "server-ip=", "white-list=", "enforce-whitelist=")
    kept = [line for line in lines if not line.startswith(excluded)]
    kept += ["server-ip=127.0.0.1", "white-list=true", "enforce-whitelist=true"]
    text = "\n".join(kept) + "\n"
    for name in ("server.properties", "default-server.properties"):
        (game / name).write_text(text, encoding="utf-8")


def stock_launcher(game, version):
    args = f"libraries/net/neoforged/neoforge/{version}"
    (game / "user_jvm_args.txt").write_text("-Xmx8192m\n", encoding="ascii")
    if os.name == "nt":
        script = game / "run.bat"
        script.write_text(rf'''@echo off
setlocal
cd /d "%~dp0"
set "JAVA=java"
if defined JAVA_HOME set "JAVA=%JAVA_HOME%\bin\java.exe"
if exist "runtime\bin\java.exe" set "JAVA=runtime\bin\java.exe"
"%JAVA%" @user_jvm_args.txt @{args}/win_args.txt nogui %*
''', encoding="ascii")
    else:
        script = game / "run.sh"
        script.write_text(f'''#!/bin/sh
set -eu
umask 077
cd -- "$(dirname -- "$0")"
java=java
if [ -n "${{JAVA_HOME:-}}" ]; then java="$JAVA_HOME/bin/java"; fi
if [ -x runtime/bin/java ]; then java=./runtime/bin/java; fi
exec "$java" @user_jvm_args.txt @{args}/unix_args.txt nogui "$@"
''', encoding="ascii")
        script.chmod(0o700)
    return script.name


def export_stock(source, game, pins):
    for relative in ("server.toml", MANAGED, "eula.txt", "server.properties"):
        path = source / relative
        check_path(path)
        if not path.is_file():
            raise SystemExit(f"Missing {path}. Use a Horizon server that has run and saved at least once.")
    check_loader(source, pins)
    with (source / "server.toml").open("rb") as stream:
        name = tomllib.load(stream).get("world", {}).get("name", "world")
    world = checked_world(source, name)
    extra = {"libraries", "runtime", "eula.txt", "server.properties", "server.toml"}
    with stopped_world(world):
        entries = snapshot(source, world, extra)
        skip = {MANAGED, TERRAIN, Path("server.toml"), Path(name) / "session.lock"}
        copy_verified(source, game, entries, skip)
        if entries != snapshot(source, world, extra):
            raise SystemExit("Source changed during export. Stop the server and retry.")
    check_loader(game, pins)
    checked_world(game, name)
    args = "win_args.txt" if os.name == "nt" else "unix_args.txt"
    if not (game / "libraries/net/neoforged/neoforge" / pins["NEOFORGE"] / args).is_file():
        raise SystemExit(f"Missing {args} for the current operating system.")
    if not any(p.is_file() for p in (game / "mods").glob("*.jar")):
        raise SystemExit("No pack mods left after removing Horizon.")
    stock_properties(game, name)
    skipped = sorted(p.name for p in source.iterdir() if Path(p.name) not in entries)
    print("Top-level items not exported:", ", ".join(skipped), flush=True)
    return stock_launcher(game, pins["NEOFORGE"])


def backup(source, game):
    # Include custom mod storage, scripts, other worlds and configuration. Lock
    # all top-level saves rather than guessing the active one from a properties file.
    with ExitStack() as locks:
        skip = {Path(".horizon/lock")}
        found_world = False
        for folder in source.iterdir():
            check_path(folder)
            if not folder.is_dir():
                continue
            has_level = (folder / "level.dat").is_file()
            if has_level or (folder / "session.lock").exists():
                locks.enter_context(stopped_world(folder))
                skip.add(Path(folder.name) / "session.lock")
                found_world |= has_level
        if not found_world or not (source / "mods").is_dir():
            raise SystemExit("Expected a played server root containing mods/ and a world.")
        entries = snapshot(source, None)
        copy_verified(source, game, entries, skip)
        if entries != snapshot(source, None):
            raise SystemExit("Source changed during backup. Stop the server and retry.")


def recover(source, destination, work, pins, *, revert):
    source = source.resolve()
    check_location(source, destination, work)
    check_path(source / ".horizon")
    destination.parent.mkdir(exist_ok=True, parents=True)
    print(f"Copying and verifying {source}. Keep the server stopped.", flush=True)
    with tempfile.TemporaryDirectory(dir=destination.parent, prefix="recovery-") as tmp:
        game = Path(tmp) / "server"
        game.mkdir()
        with stopped_world(source / ".horizon", supervisor=True):
            if revert:
                launcher = export_stock(source, game, pins)
            else:
                backup(source, game)
        if destination.exists() or destination.is_symlink():
            raise SystemExit(f"Refusing to replace {destination}")
        game.rename(destination)
    if revert:
        print("Stock NeoForge copy ready. Localhost only, whitelist enforced. Review server.properties.")
        print("Start with", destination / launcher)
    else:
        print("Verified server backup:", destination)
