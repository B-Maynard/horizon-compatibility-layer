"""Shared pack staging and safe initial server defaults for both managed launches."""
import json
import os
from pathlib import Path
import subprocess
import sys

from neo_profile import ROOT

WORK = ROOT / ".work"


def stage_server(python=sys.executable, parent=WORK):
    parent = parent.resolve()
    line = ""
    with subprocess.Popen([python, ROOT / "scripts/stage-pack", "--stage-parent", parent],
                          stdout=subprocess.PIPE,
                          text=True, encoding="utf-8", env=dict(os.environ, PYTHONUTF8="1")) as stage:
        for line in stage.stdout:
            print(line, end="", flush=True)
        if stage.wait():
            sys.exit("Failed to stage the verified Evolution 2 release")
    source = Path(line.strip())
    if source.parent != parent or not source.name.startswith("evolution-") or not (source / "mods").is_dir():
        sys.exit("Unexpected staging directory")
    return source


def server_config(program, resources=None, *, external=False):
    return f'''[server]
motd = "{'NeoForge' if external else 'FTB Evolution 2'} • Horizon"
bind = "127.0.0.1"
port = 25565
online_mode = true
whitelist = true
enforce_whitelist = true
view_distance = {8 if external else 10}
simulation_distance = {5 if external else 10}
max_players = 20

[world]
difficulty = "normal"

[properties]
allow-flight = true
enable-command-block = true
max-tick-time = 180000
sync-chunk-writes = false
spawn-protection = 0

''' + engine_config(program, resources)


def engine_config(program, resources=None):
    extra = f"resources = {json.dumps(str(resources))}\n" if resources else ""
    return f'''[engine]
path = {json.dumps(program)}
{extra}restart_on_crash = false

[panel]
bind = ""

[discord]
enabled = false

[backups]
every = "0"
'''
