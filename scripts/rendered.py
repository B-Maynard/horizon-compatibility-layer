"""Mine through an unpatched Horizon client's real input and prediction code."""
import json
import os
from pathlib import Path
import socket
import subprocess
import tempfile
import time

from integration_env import game_environment
from test_dedicated_server_parity import wait_ticks


def exercise_client(server, port, work):
    client = server.log_path.parent / "client"
    client.mkdir()
    with tempfile.TemporaryDirectory(prefix="hz-control-") as scratch, (client / "game.log").open("w") as log:
        env = game_environment(os.environ, scratch)
        env.pop("HORIZON_JAVA_LISTENER", None)
        env.pop("HORIZON_NEOFORGE_CLASSPATH", None)
        env["HORIZON_NO_AUDIO"] = "1"
        env["XDG_RUNTIME_DIR"] = scratch
        endpoint = Path(scratch) / "game.sock"
        command = [work / "upstream-bin/horizon-engine", "--resources", work / "resources",
                   "--game-dir", client, "--name", "Miner", "--server", f"127.0.0.1:{port}",
                   "--offscreen", "--no-pause", "--width", "640", "--height", "360",
                   "--render-distance", "2", "--control-socket", endpoint]
        game = subprocess.Popen(command, cwd=client, env=env, stdout=log, stderr=subprocess.STDOUT)
        try:
            deadline = time.monotonic() + 240
            while not any("Miner joined the game" in line for line in server.lines):
                if game.poll() is not None or time.monotonic() > deadline:
                    raise RuntimeError(f"Client did not join, see {log.name}")
                time.sleep(0.25)
            with socket.socket(socket.AF_UNIX) as sock, sock.makefile("rb") as replies:
                sock.settimeout(60)
                sock.connect(str(endpoint))

                def ask(line):
                    sock.sendall((line + "\n").encode())
                    reply = json.loads(replies.readline())
                    if "error" in reply:
                        raise RuntimeError((line, reply))
                    return reply

                def expect(at, name):
                    deadline = time.monotonic() + 60
                    while True:
                        reply = ask(f"block {at}")
                        if reply.get("loaded") and reply.get("block") == f"minecraft:{name}":
                            print("client", reply, flush=True)
                            return
                        if time.monotonic() > deadline:
                            raise RuntimeError((at, name, reply))
                        time.sleep(0.25)

                wait_ticks(server, 30)
                server.console("tp Miner 4.5 -60 4.5 0 0")
                server.console("gamemode survival Miner")
                server.console("item replace entity Miner weapon.mainhand with diamond_pickaxe")
                server.console("setblock 4 -60 7 diamond_ore")
                server.console("setblock 5 -60 7 stone")
                for at, block, result in [("4 -60 7", "diamond_ore", "diamond_ore"),
                                          ("5 -60 7", "stone", "air")]:
                    expect(at, block)
                    ask(f"look-at block {at}")
                    ask("mouse left down")
                    try:
                        server.wait_for(r"\[java-bridge\] block=minecraft:" + block, timeout=30)
                    finally:
                        ask("mouse left up")
                    wait_ticks(server, 20)
                    expect(at, result)
                    server.console(f"execute if block {at} {result} run say verified-{result}")
                    server.wait_for(r"\[Server\] verified-" + result + "$", timeout=10)
                expect("4 -60 7", "diamond_ore")
                ask("quit")
                game.wait(timeout=60)
                assert game.returncode == 0, log.name
        finally:
            if game.poll() is None:
                game.kill()
                game.wait()
