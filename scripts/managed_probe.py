"""Runs inside test-managed's private namespace."""
from contextlib import contextmanager
import json
from pathlib import Path
import queue
import subprocess
from http.client import HTTPConnection
import threading

SUPERVISOR = "/horizon-server"


def cli(*args):
    reply = subprocess.check_output([SUPERVISOR, *args], text=True, timeout=60)
    print(*args, reply.strip())
    return reply


def check_bridge():
    endpoint = json.loads(Path(".horizon/api.json").read_text())
    api = HTTPConnection(endpoint["address"], timeout=30)
    try:
        api.request("GET", "/api/v1/mods", headers={"Authorization": "Bearer " + endpoint["token"]})
        mods = {mod["id"] for mod in json.load(api.getresponse())["mods"]}
        missing = {"horizonmanaged", "ftbquests", "ftbchunks", "ftbteams", "kubejs", "ae2"} - mods
        if missing:
            raise RuntimeError(f"Missing mods: {missing}")
        print(len(mods), "mod IDs reported by Horizon")
    finally:
        api.close()
    properties = Path("server.properties").read_text().splitlines()
    for setting in ("online-mode=false", "server-ip=127.0.0.1", "server-port=25565", "level-seed=420042"):
        if setting not in properties:
            raise RuntimeError(f"Unexpected effective setting: {setting}")


@contextmanager
def running(log):
    ready = queue.Queue()

    def collect():
        with open(log, "w") as out:
            for line in process.stdout:
                out.write(line)
                out.flush()
                if "[Horizon/INFO]: Done (NeoForge control ready)" in line:
                    ready.put(True)
        ready.put(False)

    process = subprocess.Popen([SUPERVISOR, "run"], text=True, errors="replace", stdin=subprocess.PIPE,
                               stdout=subprocess.PIPE, stderr=subprocess.STDOUT)
    thread = threading.Thread(target=collect)
    thread.start()
    try:
        if not ready.get(timeout=900):
            raise RuntimeError(f"Startup failed: see {log}")
        if "players online" not in cli("cmd", "list"):
            raise RuntimeError("No console feedback")
        if json.loads(cli("status", "--json"))["phase"] != "running":
            raise RuntimeError("Supervisor did not reach running phase")
        check_bridge()
        yield
    finally:
        if process.poll() is None:
            process.stdin.write("stop\n")
            process.stdin.flush()
        process.wait(timeout=180)
        thread.join()
    if process.returncode or Path(".horizon/engine.json").exists() or not Path("world/level.dat").is_file():
        raise RuntimeError("Server did not save and shut down cleanly")


def join():
    clients = json.loads(Path("clients.json").read_text())
    events = queue.Queue()

    def collect(name, process, folder):
        with open(Path(folder) / "join.log", "w") as out:
            joined = synced = False
            for line in process.stdout:
                out.write(line)
                out.flush()
                if not joined and "[item-probe] " in line:
                    events.put((name, "joined"))
                    joined = True
                if "[item-probe] managed block and inventory synced" in line:
                    synced = True
        events.put((name, "synced" if process.wait() == 0 and synced else "failed"))

    # Start displays sequentially, and don't change the world until all players
    # are connected. The client observer exits only after decoding both changes.
    for name, (folder, args) in clients.items():
        process = subprocess.Popen(args, cwd=folder, stdout=subprocess.PIPE,
                                   stderr=subprocess.STDOUT, text=True, errors="replace")
        threading.Thread(target=collect, args=(name, process, folder), daemon=True).start()
        result = events.get(timeout=1200)
        if result != (name, "joined"):
            raise RuntimeError(f"Unexpected client state {result}; see join.log")
    online = cli("cmd", "list")
    if any(name not in online for name in clients):
        raise RuntimeError("Player missing")
    cli("cmd", "setblock 0 270 47 ftb:blaze_block")
    for name in clients:
        cli("cmd", f"item replace entity {name} weapon.mainhand with ftb:blaze_block 2")
    for _ in clients:
        name, result = events.get(timeout=180)
        if result != "synced":
            raise RuntimeError(f"{name} failed: see join.log")


def verify():
    if "Test passed" not in cli("cmd", "execute if block 0 270 47 ftb:blaze_block"):
        raise RuntimeError("Missing block")


with running("first.log"):
    join()
    verify()
    cli("cmd", "save-all flush")
with running("restart.log"):
    verify()
print("Full-pack join, block and inventory sync, save and restart passed")
