#!/usr/bin/env python3
"""Run the dedicated engines on fresh copies of one local, fixed-seed world."""
import argparse
import hashlib
import os
import re
import statistics
import subprocess
from pathlib import Path
import shutil
import sys
import tempfile

work = Path(__file__).resolve().parents[1] / ".work"
sys.path.insert(0, str(work / "upstream/tools"))
from test_dedicated_server_parity import Server, free_port, wait_ticks
from mining import exercise, sustained
from neo_profile import profile


def configure(folder, port):
    shutil.copyfile(work / "server/eula.txt", folder / "eula.txt")
    (folder / "server.properties").write_text(
        f"server-ip=127.0.0.1\nserver-port={port}\nlevel-seed=420042\n"
        "view-distance=3\nsimulation-distance=3\nspawn-protection=0\n"
        "level-type=minecraft:flat\npause-when-empty-seconds=-1\ndifficulty=peaceful\n"
        "online-mode=false\nnetwork-compression-threshold=-1\nwhite-list=false\n"
    )


def serve(folder, case, engine, listener=None, load=False, extra_mods=()):
    port = free_port()
    neo = case in ("neoforge", "embedded")
    pins = profile() if neo else None
    protocol = int(pins["PROTOCOL"]) if neo else 777
    if neo:
        neo_dir = work / pins["NEO_DIR"]
        print(f'{case}: NeoForge {pins["NEOFORGE"]}, wire protocol {protocol}', flush=True)
    configure(folder, port)
    if case == "embedded":
        # NeoForge's terminal appender starts `tty`; disable JLine for our piped
        # server harness so its embedded JVM does not wait on a reaper thread.
        options = [option for option in os.environ.get("JAVA_TOOL_OPTIONS", "").split()
                   if not option.startswith("-Dterminal.jline=")]
        options.append("-Dterminal.jline=false")
        os.environ["JAVA_TOOL_OPTIONS"] = " ".join(options)
    if case == "embedded" and protocol == 775:
        with (folder / "server.properties").open("a") as config:
            config.write("horizon-accept-older-clients=true\n")
    os.environ.pop("HORIZON_NEOFORGE_CLASSPATH", None)
    if listener:
        os.environ["HORIZON_JAVA_TRACE"] = "1"
        os.environ["HORIZON_JAVA_LISTENER"] = str(work / listener)
    else:
        os.environ.pop("HORIZON_JAVA_LISTENER", None)
    if neo:
        (folder / "libraries").symlink_to(neo_dir / "libraries", target_is_directory=True)
        if extra_mods:
            from pack_files import stage_claim_mods
            stage_claim_mods(folder / "mods", extra_mods)
        else:
            (folder / "mods").mkdir()
        mod = folder / "mods/oreguard.jar"
        shutil.copyfile(neo_dir / "oreguard.jar", mod)
        print(f"{case} {mod.name} SHA-256 {hashlib.sha256(mod.read_bytes()).hexdigest()}", flush=True)
        args = folder / "libraries/net/neoforged/neoforge" / pins["NEOFORGE"] / "unix_args.txt"
        if case == "embedded":
            options = args.read_text().splitlines()
            os.environ["HORIZON_NEOFORGE_CLASSPATH"] = options[options.index("-classpath") + 1]
    if engine == "neoforge":
        command = [Path(os.environ["JAVA_HOME"]) / "bin/java", "-XX:TieredStopAtLevel=1",
                   "-Xmx1500m", f"@{args}", "--nogui"]
    elif engine == "stock":
        command = [Path(os.environ["JAVA_HOME"]) / "bin/java", "-Xmx1G", "-jar",
                   os.environ.get("HORIZON_SERVER_JAR", work / "mc/server.jar"), "--nogui"]
    else:
        command = [work / f"{engine}-bin/horizon-engine", "--resources", work / "resources",
                   "--dedicated", "--nogui"]
    server = Server(command, folder, case)
    try:
        server.wait_for(r"Done \(", timeout=600)
        wait_ticks(server, 120)
        server.console("tick query")
        server.wait_for("Percentiles:", timeout=60)
        if load:
            sustained(server, port, protocol)
        elif case == "client":
            from rendered import exercise_client
            exercise_client(server, port, work)
        elif case != "seed":
            exercise(server, port, veto=neo or bool(listener), protocol=protocol)
        server.console("save-all flush")
        server.wait_for("Saved the game", timeout=120)
    finally:
        server.stop()
    assert server.process.returncode == 0, server.log_path
    assert (folder / "world/level.dat").is_file(), server.log_path
    lines = server.lines
    for mod_id in extra_mods:
        assert any(f"[neo-loader] loaded {mod_id} " in line for line in lines), server.log_path
    if neo:
        for protected, count in (("true", 0 if load else 1), ("false", 200 if load else 1)):
            marker = f"[oreguard] y=-60 protected={protected}"
            assert sum(marker in line for line in lines) == count, server.log_path
    trace = [line for line in lines if "[java-bridge]" in line]
    if listener:
        assert sum("ready ping=42" in line for line in trace) == 1, server.log_path
        assert trace.count("[java-bridge] stopped") == 1, server.log_path
    else:
        assert not trace, trace
    if load:
        samples = [line for line in lines if "Percentiles:" in line]
        assert len(samples) == 5, samples
        if listener:
            times = sorted(int(m[1]) for line in trace if
                           (m := re.search(r"block=minecraft:stone canceled=false elapsed_ns=(\d+)", line)))
            assert len(times) == 200, server.log_path
            assert sum("removed=minecraft:stone state=1 " in line for line in trace) == 200, server.log_path
            print(f"200 decisions, 200 removals, decision median={statistics.median(times)/1000:.2f}us "
                  f"p95={times[189]/1000:.2f}us", flush=True)
        print(case, *samples[1:], sep="\n", flush=True)
        return
    if listener:
        assert sum("block=minecraft:diamond_ore canceled=true" in line for line in trace) == 1, trace
        assert sum("block=minecraft:stone canceled=false" in line for line in trace) == 1, trace
        if case == "throwing":
            assert any("intentional post-removal failure" in line for line in lines)
            assert any("intentional first callback failure" in line for line in lines)
            assert sum("removal listener failed for minecraft:stone" in line for line in trace) == 1
        else:
            assert sum("removed=minecraft:stone state=1" in line for line in trace) == 1, trace
        assert not any("removed=minecraft:diamond_ore" in line for line in trace)
        if case == "on":
            assert sum("[demo] afterBreak minecraft:stone" in line for line in lines) == 1
    print(case, *trace, *(l for l in lines if "Percentiles:" in l), sep="\n", flush=True)


def main():
    if not __debug__:
        raise RuntimeError("Run without Python optimization so test assertions are active")
    parser = argparse.ArgumentParser()
    cases = parser.add_mutually_exclusive_group()
    cases.add_argument("--client", action="store_true", help="mine with the offscreen Horizon client")
    cases.add_argument("--compare", action="store_true", help="run the same JAR on stock NeoForge then Horizon")
    cases.add_argument("--embedded", action="store_true", help="test the same protection JAR on Horizon with FML")
    cases.add_argument("--neoforge", action="store_true", help="test the protection JAR on stock NeoForge")
    parser.add_argument("--load", action="store_true", help="compare continuous survival mining on Horizon")
    cases.add_argument("--stock", action="store_true", help="validate the client on vanilla alone")
    args = parser.parse_args()
    if args.load and (args.stock or args.neoforge or args.client or args.compare):
        parser.error("--load supports the Horizon protocol tests only")
    run = Path(tempfile.mkdtemp(prefix="smoke-", dir=work))
    print(f"World and logs saved under {run}", flush=True)
    if args.compare or args.embedded:
        neo_dir = work / profile()["NEO_DIR"]
        neo_jar = neo_dir.name + ".jar"
    if args.compare:
        expected = (neo_dir / "oreguard.jar").read_bytes()
        for case, engine, listener in [("neoforge", "neoforge", None), ("embedded", "engine", neo_jar)]:
            if listener:
                subprocess.run([work.parent / "scripts/listener", "neo"], check=True)
            folder = run / case
            folder.mkdir()
            serve(folder, case, engine, listener)
            assert (folder / "mods/oreguard.jar").read_bytes() == expected, f"{case} JAR changed"
        print("Both servers passed with byte-identical OreGuard JARs.")
        return
    seed = run / "seed"
    seed.mkdir()
    if args.client:
        subprocess.run([work.parent / "scripts/listener", "demo"], check=True)
        serve(seed, "client", "engine", "demo.jar")
        return
    if args.embedded:
        subprocess.run([work.parent / "scripts/listener", "neo"], check=True)
        serve(seed, "embedded", "engine", neo_jar, args.load)
        return
    if args.neoforge:
        serve(seed, "neoforge", "neoforge")
        return
    if args.stock:
        serve(seed, "stock", "stock")
        return
    for fixture in ("demo", "throwing"):
        subprocess.run([work.parent / "scripts/listener", fixture], check=True)
    serve(seed, "seed", "upstream")
    for case, engine, jar in [("baseline", "upstream", None), ("off", "engine", None),
                              ("on", "engine", "demo.jar"),
                              ("throwing", "engine", "throwing.jar")]:
        if args.load and case == "throwing":
            continue
        folder = run / case
        shutil.copytree(seed / "world", folder / "world")
        serve(folder, case, engine, jar, args.load)


if __name__ == "__main__":
    main()
