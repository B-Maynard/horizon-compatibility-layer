"""Shared launch inputs for isolated, offline NeoForge client tests."""
import json
import os
from pathlib import Path
import subprocess

from neo_profile import profile
from pack_files import ROOT
from mining import offline_id

PINS = profile("26.1.2")
CLIENT = ROOT / ".work/neo-client-26.1.2"
JAVA = Path(os.environ["JAVA_HOME"]) / "bin/java"


def item_observer(game):
    """Read the held stack after the client has decoded and applied inventory packets."""
    version = PINS["NEOFORGE"]
    libraries = CLIENT / "libraries/net/neoforged"
    cp = os.pathsep.join([(CLIENT / "cp").read_text(),
                          str(libraries / f"minecraft-client-patched/{version}/minecraft-client-patched-{version}.jar"),
                          str(libraries / f"neoforge/{version}/neoforge-{version}-universal.jar")])
    source = ROOT / "tests/itemprobe"
    classes = game / "observer"
    subprocess.run([JAVA.parent / "javac", "-proc:none", "--release", "25", "-cp", cp, "-d", classes,
                    source / "ItemProbe.java"], check=True)
    subprocess.run([JAVA.parent / "jar", "--create", "--file", game / "mods/itemprobe.jar",
                    "-C", classes, "test", "-C", source, "META-INF"], check=True)


def client_command(game, heap, optimized=False, name="Owner"):
    (game / "options.txt").write_text(
        "version:4790\nlang:en_us\nrenderDistance:3\nsimulationDistance:5\nmaxFps:20\n"
        "mipmapLevels:0\nsoundCategory_master:0.0\nskipMultiplayerWarning:true\nonboardAccessibility:false\n")
    version = "neoforge-" + PINS["NEOFORGE"]
    neo = json.loads((CLIENT / "versions" / version / (version + ".json")).read_text())
    jvm = [a.replace("${library_directory}", str(CLIENT / "libraries")) for a in neo["arguments"]["jvm"]]
    # The bundled LWJGL arm64 OpenAL build faults on VM shutdown here.
    local_audio = CLIENT / "openal/usr/lib/aarch64-linux-gnu/libopenal.so.1"
    if local_audio.exists():
        jvm.append(f"-Dorg.lwjgl.openal.libname={local_audio}")
    args = [JAVA, f"-Xmx{heap}m", "-XX:TieredStopAtLevel=4" if optimized else "-XX:TieredStopAtLevel=1", "-XX:ActiveProcessorCount=2",
            f"-Duser.home={game}", *jvm, "-cp", (CLIENT / "cp").read_text(), neo["mainClass"],
            *neo["arguments"]["game"], "--username", name, "--version", version, "--gameDir", game,
            "--assetsDir", CLIENT / "assets", "--assetIndex", "30", "--uuid", offline_id(name).hex,
            "--accessToken", "0", "--versionType", "release", "--width", "860", "--height", "540",
            ]
    return args
