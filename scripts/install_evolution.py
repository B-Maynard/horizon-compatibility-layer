"""Install a self-contained Horizon + NeoForge Evolution 2 server on Linux or Windows."""
import argparse
import hashlib
import importlib.util
import os
from pathlib import Path
import platform
import re
import shutil
import subprocess
import sys
import tarfile
import tempfile
import zipfile

from build_supervisor import EXE, WORK, build
from managed_config import server_config, stage_server
from neo_profile import ROOT, profile
from pack_files import PACK

PINS = profile("26.1.2")
VERSION = PINS["NEOFORGE"]
JAVA = int(PACK["targets"]["java"].split(".")[0])
# Adoptium Temurin JDK 25.0.5.1+2, HotSpot archives (not system installers).
JDK = {
    ("linux", "x64"): "760f91b22c3efc9bd1b64ff950598231be82928cc807e30691a0e7a2995a62c0",
    ("linux", "aarch64"): "c37879e0d08eeb1baa69fcbb7758cd455b7b1c0ceab1e2a136ccb1713c530984",
    ("windows", "x64"): "849d380ab0a64d9098e7d3a2de28beb73841c3b255c8284f019ccd8748c5eb5b",
}


def digest(path):
    with path.open("rb") as stream:
        return hashlib.file_digest(stream, "sha256").hexdigest()


def verified(url, checksum, path):
    if path.is_file() and digest(path) == checksum:
        return path
    path.parent.mkdir(parents=True, exist_ok=True)
    print("Downloading", path.name, flush=True)
    with tempfile.TemporaryDirectory(dir=path.parent) as tmp:
        part = Path(tmp) / "download"
        subprocess.run(["curl", "--proto", "=https", "-fL", "--retry", "3", "--max-time", "900",
                        "-o", part, url], check=True)
        if digest(part) != checksum:
            raise SystemExit(f"SHA-256 mismatch for {path.name}")
        part.replace(path)
    return path


def is_jdk(home):
    tools = [home / "bin" / (tool + EXE) for tool in ("java", "javac", "jar")]
    if not all(tool.is_file() for tool in tools):
        return False
    for tool in tools:
        try:
            result = subprocess.run([tool, "--version"], stdout=subprocess.PIPE, stderr=subprocess.STDOUT,
                                    text=True, errors="replace", timeout=15)
        except (OSError, subprocess.TimeoutExpired):
            return False
        if result.returncode or not re.search(rf"(?m)^(?:openjdk|java|javac|jar) {JAVA}(?:[. +\-]|$)", result.stdout):
            return False
    return True


def installed_jdk():
    candidates = []
    if os.environ.get("JAVA_HOME"):
        candidates.append(Path(os.environ["JAVA_HOME"]))
    for tool in ("javac", "java"):
        if path := shutil.which(tool):
            candidates.append(Path(path).resolve().parents[1])
    if os.name == "nt":
        programs = Path(os.environ["ProgramFiles"])
        for vendor in ("Eclipse Adoptium", "Java", "Microsoft"):
            candidates.extend((programs / vendor).glob("jdk-25*"))
    else:
        candidates.extend(Path("/usr/lib/jvm").glob("*25*"))
    return next((p.resolve() for p in dict.fromkeys(candidates) if is_jdk(p)), None)


def private_jdk(game):
    system = platform.system().lower()
    machine = platform.machine().lower()
    arch = {"amd64": "x64", "x86_64": "x64", "arm64": "aarch64"}.get(machine, machine)
    checksum = JDK.get((system, arch))
    if JAVA != 25 or not checksum:
        raise SystemExit(f"No bundled JDK for {system}/{machine}. Set JAVA_HOME to JDK {JAVA}.")
    ext = "zip" if system == "windows" else "tar.gz"
    name = f"OpenJDK25U-jdk_{arch}_{system}_hotspot_25.0.5.1_2.{ext}"
    url = "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2/" + name
    archive = verified(url, checksum, WORK / "downloads" / name)
    runtime = game / "runtime"
    with tempfile.TemporaryDirectory(dir=game) as tmp:
        if ext == "zip":
            with zipfile.ZipFile(archive) as z:
                z.extractall(tmp)
        else:
            with tarfile.open(archive) as tar:
                tar.extractall(tmp, filter="data")
        home, = Path(tmp).iterdir()
        if not is_jdk(home):
            raise SystemExit(f"Downloaded archive does not contain a working JDK {JAVA}")
        home.rename(runtime)
    return runtime


def install_loader(game, home):
    neo = WORK / PINS["NEO_DIR"]
    url = f"https://maven.neoforged.net/releases/net/neoforged/neoforge/{VERSION}/neoforge-{VERSION}-installer.jar"
    installer = verified(url, PINS["NEOFORGE_INSTALLER_SHA256"], neo / "installer.jar")
    args = Path("libraries/net/neoforged/neoforge") / VERSION / ("win_args.txt" if EXE else "unix_args.txt")
    if not (neo / args).is_file():
        subprocess.run([home / "bin" / ("java" + EXE), "-jar", installer, "--installServer"],
                       cwd=neo, check=True)
    options = (neo / args).read_text(encoding="utf-8").splitlines()
    for flag, version in (("neoForgeVersion", VERSION), ("mcVersion", PINS["MINECRAFT"]),
                          ("neoFormVersion", PINS["NEOFORM"].split("-")[-1])):
        if f"--fml.{flag} {version}" not in options:
            raise SystemExit(f"Unexpected {flag} in {args}")
    shutil.copytree(neo / "libraries", game / "libraries")
    cp = options[options.index("-classpath") + 1]
    libs = "libraries/net/neoforged"
    cp = os.pathsep.join([cp, f"{libs}/minecraft-server-patched/{VERSION}/minecraft-server-patched-{VERSION}.jar",
                          f"{libs}/neoforge/{VERSION}/neoforge-{VERSION}-universal.jar"])
    source = ROOT / "java/managed"
    with tempfile.TemporaryDirectory(dir=game) as out:
        subprocess.run([home / "bin" / ("javac" + EXE), "-proc:none", "--release", str(JAVA),
                        "-cp", cp, "-d", out, source / "HorizonManaged.java"], cwd=game, check=True)
        subprocess.run([home / "bin" / ("jar" + EXE), "--create", "--file", game / "mods/horizon-managed.jar",
                        "-C", out, "horizon", "-C", source, "META-INF"], cwd=game, check=True)


def staging_python():
    if importlib.util.find_spec("requests"):
        return sys.executable
    env = WORK / "installer-env"
    python = env / ("Scripts/python.exe" if EXE else "bin/python")
    if not python.is_file():
        subprocess.run([sys.executable, "-m", "venv", env], check=True)
    subprocess.run([python, "-m", "pip", "install", "requests>=2.32,<3"], check=True)
    return python


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--dir", type=Path, default=ROOT / "Evolution2", help="new server directory")
    parser.add_argument("--private-java", action="store_true", help="install a local JDK even if JDK 25 is available")
    parser.add_argument("--eula-file", type=Path, help="existing accepted eula.txt")
    parser.add_argument("--accept-eula", action="store_true", help="I agree to https://www.minecraft.net/en-us/eula")
    args = parser.parse_args()
    destination = args.dir.absolute()
    if destination.exists() or destination.is_symlink():
        sys.exit(f"Refusing to replace {destination}. Run the start script or choose a new --dir.")
    if args.eula_file:
        settings = [line.strip() for line in args.eula_file.read_text().splitlines()
                    if line.strip() and not line.lstrip().startswith("#")]
        if settings != ["eula=true"]:
            sys.exit("Expected an accepted eula.txt containing eula=true")
    elif not args.accept_eula and not (sys.stdin.isatty() and input(
            "Do you accept https://www.minecraft.net/en-us/eula ? Type yes to proceed: ").strip().lower() == "yes"):
        sys.exit("EULA acceptance required. Nothing installed.")
    if sys.version_info < (3, 12) and not hasattr(tarfile, "data_filter"):
        sys.exit("Install Python 3.12 or newer for safe JDK extraction.")
    if not shutil.which("curl"):
        sys.exit("Install curl before running setup.")
    os.umask(0o077)
    WORK.mkdir(exist_ok=True)
    home = None if args.private_java else installed_jdk()
    supervisor = build()
    # Stage on the destination volume so publishing the installation is one
    # rename, even for a server on a different Windows drive.
    game = stage_server(staging_python(), destination.parent)
    try:
        if not home:
            home = private_jdk(game)
        java = home / "bin" / ("java" + EXE)
        if home == game / "runtime":
            java = java.relative_to(game)
        print(f"Using Java {JAVA}: {destination / java}", flush=True)
        install_loader(game, home)
        (game / ".gitignore").write_text("*\n", encoding="ascii")
        (game / "server.toml").write_text(server_config(java.as_posix()), encoding="utf-8")
        (game / "eula.txt").write_text("eula=true\n", encoding="ascii")
        shutil.copy(supervisor, game / supervisor.name)
        start = "start.bat" if EXE else "start.sh"
        shutil.copy(ROOT / start, game / start)
        destination.parent.mkdir(parents=True, exist_ok=True)
        if destination.exists() or destination.is_symlink():
            raise SystemExit(f"Destination appeared during setup: {destination}")
        game.rename(destination)
    finally:
        if game.exists():
            shutil.rmtree(game)
    print(f"Installed {PACK['pack']} {PACK['version']}. Review {destination / 'server.toml'}")
    print("Start with", destination / start)


if __name__ == "__main__":
    main()
