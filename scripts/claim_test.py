"""Compare Horizon mining with a stock FTB Chunks event probe."""
import os
from pathlib import Path
import socket
import subprocess
from unittest.mock import patch

from smoke import Server, configure, free_port, wait_ticks, work
from mining import Miner, offline_id, prepare_player
from packets import varint
from pack_files import ROOT

NAMES = ("Owner", "Visitor")
POSITIONS = (15, 16)


def reference(game, pins, args):
    """Compile against the verified JARs already staged for this stock test."""
    jdk = Path(os.environ["JAVA_HOME"]) / "bin"
    options = (game / args).read_text().splitlines()
    libs = Path("libraries/net/neoforged")
    version = pins["NEOFORGE"]
    cp = os.pathsep.join([options[options.index("-classpath") + 1],
                          str(libs / f"minecraft-server-patched/{version}/minecraft-server-patched-{version}.jar"),
                          str(libs / f"neoforge/{version}/neoforge-{version}-universal.jar"), "mods/*"])
    source = ROOT / "tests/claimprobe"
    subprocess.run([jdk / "javac", "-proc:none", "--release", pins["JAVA_RELEASE"], "-cp", cp,
                    "-d", "classes", source / "ClaimProbe.java", ROOT / "java/context/Channels.java"], cwd=game, check=True)
    subprocess.run([jdk / "jar", "--create", "--file", "mods/claimprobe.jar",
                    "-C", "classes", "test", "-C", "classes", "horizon", "-C", source, "META-INF"], cwd=game, check=True)
    configure(game, free_port())
    command = [jdk / "java", "-XX:TieredStopAtLevel=1", "-Xmx1500m", f"@{args}", "--nogui"]
    decisions = {}
    for phase in ("create", "restart"):
        server = Server(command, game, f"{game.name}-{phase}")
        try:
            server.wait_for(r"\[probe\] complete", timeout=180)
            server.console("save-all flush")
            server.wait_for("Saved the game", timeout=60)
        finally:
            server.stop()
        assert server.process.returncode == 0, server.log_path
        output = [line for line in server.lines if line.startswith("[probe]")]
        assert output.count("[probe] claimed") == int(phase == "create"), output
        claim, = [line.removeprefix("[probe] claim=") for line in output if line.startswith("[probe] claim=")]
        assert claim == f"{offline_id('Owner')} minecraft:overworld 0 0", output
        for name in NAMES:
            for x in POSITIONS:
                key = f"[probe] {offline_id(name)} x={x} canceled="
                result, = [line.removeprefix(key) for line in output if line.startswith(key)]
                assert result in ("true", "false"), output
                denied = result == "true"
                assert denied == (name == "Visitor" and x == 15), output
                if phase == "restart":
                    assert decisions[name, x] == denied, output
                decisions[name, x] = denied
        print(f"Stock FTB Chunks {phase} canceled={decisions}", flush=True)
    return claim, decisions


def exercise_claim(server, port, name, visit, decisions, command=None, registration=None):
    def check(condition, label):
        marker = f"claim-{visit}-{label}"
        server.console(f"execute {condition} run say {marker}")
        server.wait_for(r"\[Server\] " + marker + "$", timeout=15)

    with socket.create_connection(("127.0.0.1", port), timeout=60) as sock, sock.makefile("rb") as stream:
        player = Miner(sock, stream, 775, name, registration)
        prepare_player(player, server, port, target=(15, -60, 4))
        player.until(lambda: (0, 0) in player.chunks and (1, 0) in player.chunks)
        if registration:
            player.until(lambda: "ftbchunks:login_data_packet" in player.payloads)
            assert player.payloads.count("ftblibrary:sync_config_from_server_packet") == 2
            assert "ftbteams:sync_teams" in player.payloads
            player.custom("ftbteams:open_gui")
            player.until(lambda: "ftbteams:open_my_team_gui" in player.payloads)
        if command and registration:
            # Chunks 26.1.2.11, one (0,0) entry, no admin override or explicit team.
            op = {"claim": 0, "unclaim": 1}[command]
            player.custom("ftbchunks:request_chunk_change_packet", bytes([op, 1]) + bytes(10))
            player.until(lambda: "ftbchunks:chunk_change_response_packet" in player.payloads)
        elif command:
            text = f"ftbchunks {command}".encode("ascii")
            player.send(7, varint(len(text)) + text)
            success = "Claimed" if command == "claim" else "Unclaimed"
            server.wait_for(r"\[context\] command " + str(offline_id(name))
                            + f" ftbchunks {command} {success} chunks: 1$", timeout=15)
        tool = f"if items entity {name} weapon.mainhand diamond_pickaxe"
        check(tool + "[damage=0]", "fresh")
        wear = 0
        for x in POSITIONS:
            at = f"{x} -60 7"
            server.console("kill @e[type=item]")
            server.console(f"setblock {at} air")
            wait_ticks(server, 5)
            server.console(f"setblock {at} stone")
            wait_ticks(server, 5)
            check(f"if block {at} stone", f"placed-{x}")
            check(f"positioned {at} unless entity @e[type=item,distance=..4]", f"clear-{x}")
            player.mine(server, x, -60, 7, 1)
            denied = decisions[name, x]
            block = "stone" if denied else "air"
            wear += int(not denied)
            check(f"if block {at} {block}", f"result-{x}")
            check(tool + f"[damage={wear}]", f"wear-{x}")
            assert player.spawns.count(72) == int(not denied) and 50 not in player.spawns, player.spawns
            if denied:
                check(f"positioned {at} unless entity @e[type=item,distance=..4]", f"no-drop-{x}")
            else:
                check(f'positioned {at} if entity @e[type=item,distance=..2,nbt={{Item:{{id:"minecraft:cobblestone"}}}}]',
                      f"drop-{x}")
            print(f"Horizon {name} x={x} block={block} wear={wear} items={player.spawns.count(72)}", flush=True)
    server.wait_for(f"{name} left the game", timeout=20)


def verify_callbacks(lines, visits, context):
    # A removal belongs to the immediately preceding decision. A total alone
    # could hide a duplicate callback paired with a missing one.
    tag = "[context]" if context else "[claims]"
    actual = [line for line in lines if line.startswith(("[java-bridge] removed=", tag + " Owner ",
              tag + " Visitor ", tag + " login ", tag + " logout "))]
    expected = []
    for name, _, decisions in visits:
        if context:
            expected.append(f"[context] login {offline_id(name)}")
        for x in POSITIONS:
            denied = decisions[name, x]
            expected.append(f"{tag} {name} {offline_id(name)} minecraft:overworld x={x} "
                            f"canceled={str(denied).lower()}")
            if not denied:
                expected.append(f"[java-bridge] removed=minecraft:stone state=1 pos=[{x}, -60, 7]")
        if context:
            expected.append(f"[context] logout {offline_id(name)}")
    assert actual == expected, (actual, expected)


def horizon(game, claim, decisions, context_env=None, registration=None):
    context = context_env is not None
    if context:
        # No data is imported from the reference. Claim through the real guest packet.
        env = context_env
        unclaimed = {key: False for key in decisions}
        cases = (
            ("create", [("Owner", "claim", decisions), ("Visitor", None, decisions),
                        ("Owner", None, decisions)]),
            ("restart", [("Visitor", None, decisions), ("Owner", "unclaim", unclaimed),
                         ("Visitor", None, unclaimed)]),
        )
    else:
        game.mkdir()
        listener = subprocess.check_output([ROOT / "scripts/listener", "claims"], text=True).strip()
        env = dict(HORIZON_JAVA_LISTENER=listener, TEST_CLAIM=claim)
        cases = tuple((phase, [(n, None, decisions) for n in names]) for phase, names in
                      (("join", ("Visitor", "Owner", "Visitor")), ("restart", NAMES)))
    if registration is not None:
        env = dict(env, HORIZON_NEOFORGE_NETWORK="1")
    port = free_port()
    configure(game, port)
    with (game / "server.properties").open("a") as config:
        config.write("horizon-accept-older-clients=true\n")
    command = [work / "engine-bin/horizon-engine", "--resources", work / "resources", "--dedicated", "--nogui"]
    prefix = "chunks" if context else "actors"
    if registration:
        prefix = "network"
    if context:
        java_options = [option for option in os.environ.get("JAVA_TOOL_OPTIONS", "").split()
                        if not option.startswith("-Dterminal.jline=")]
        java_options.append("-Dterminal.jline=false")
        env = dict(env, JAVA_TOOL_OPTIONS=" ".join(java_options))
    for phase, visits in cases:
        with patch.dict(os.environ, HORIZON_JAVA_TRACE="1", **env):
            if not context:
                os.environ.pop("HORIZON_NEOFORGE_CLASSPATH", None)
            server = Server(command, game, f"{prefix}-{phase}")
        try:
            server.wait_for(r"Done \(", timeout=300)
            wait_ticks(server, 60)
            for index, (name, action, expected) in enumerate(visits):
                exercise_claim(server, port, name, index, expected, action, registration)
            server.console("save-all flush")
            server.wait_for("Saved the game", timeout=90)
        finally:
            server.stop()
        assert server.process.returncode == 0, server.log_path
        verify_callbacks(server.lines, visits, context)
        assert server.lines.count("[java-bridge] stopped") == 1, server.log_path
        if context:
            if registration:
                assert server.lines.count("[network] negotiated play=52") == len(visits), server.log_path
                assert server.lines.count("[network] handled ftbteams:open_gui") == len(visits), server.log_path
                assert server.lines.count("[network] handled ftbchunks:request_chunk_change_packet") == 1
            verify_files(game, phase == "create")
            compare_channels(game.parent / f"chunks-reference-{phase}.log", server.lines)
            assert not any("[java-bridge] canceling break" in line for line in server.lines), server.log_path
            assert any("[neo-loader] loaded ftbchunks " in line for line in server.lines), server.log_path
        print(f"Horizon {prefix} {phase} passed {len(visits) * len(POSITIONS)} decisions", flush=True)


def verify_files(game, claimed):
    storage = game / ".horizon-neo/level"
    # No Java chunk simulation or independent terrain should exist.
    assert not list(storage.rglob("*.mca")) and not (storage / "level.dat").exists(), storage
    for name in NAMES:
        file = f"{offline_id(name)}.json5"
        assert (storage / "ftbteams/player" / file).is_file(), file
        data = (storage / "ftbchunks" / file).read_text()
        assert ('"minecraft:overworld"' in data) == (claimed and name == "Owner"), data


def compare_channels(reference_log, live_lines):
    stock_lines = reference_log.read_text().splitlines()

    def registrations(lines):
        return sorted(line for line in lines if line.startswith("[channel] "))

    stock = registrations(stock_lines)
    live = registrations(live_lines)
    assert stock and stock == live, set(stock) ^ set(live)

    def outbound(lines):
        return {line.split()[1] for line in lines if line.startswith("[payload] ftb")}

    encoded = outbound(stock_lines)
    observed = outbound(live_lines)
    assert encoded and encoded <= observed, (encoded, observed)
    print(f"Matched {len(stock)} channel registrations and encoded {len(observed)} FTB payload types",
          flush=True)
