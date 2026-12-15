"""Build only the Rust supervisor, not the Minecraft 26.3 simulation or its assets."""
import hashlib
import os
import platform
import shutil
import subprocess
import tempfile
from pathlib import Path

from neo_profile import ROOT, profile

WORK = ROOT / ".work"
EXE = ".exe" if os.name == "nt" else ""
REV = profile("26.1.2")["HORIZON_REV"]
PATCH = ROOT / "patches/managed-server.patch"


def build():
    key = hashlib.sha256(REV.encode() + PATCH.read_bytes()).hexdigest()[:16]
    binary = WORK / "supervisors" / f"{platform.system()}-{platform.machine()}-{key}" / ("horizon-server" + EXE)
    if binary.is_file():
        return binary
    for tool in ("git", "cargo"):
        if not shutil.which(tool):
            raise SystemExit(f"Missing {tool}: see docs/managed-server.md for build prerequisites")
    WORK.mkdir(exist_ok=True)
    upstream = WORK / "upstream"
    target = WORK / "supervisor-target"
    with tempfile.TemporaryDirectory(dir=WORK, prefix="supervisor-") as tmp:
        def run(*args, **kwargs):
            subprocess.run(args, cwd=tmp, check=True, **kwargs)

        if (upstream / ".git").exists():
            run("git", "clone", "--no-checkout", upstream, ".")
        else:
            run("git", "init", "-q")
            run("git", "fetch", "--depth=1", "https://github.com/horizon-rust/horizon.git", REV)
        run("git", "-c", "core.autocrlf=false", "-c", "core.longpaths=true",
            "checkout", "--detach", REV)
        run("git", "apply", PATCH)
        env = dict(os.environ, CARGO_TARGET_DIR=str(target), CARGO_PROFILE_DEV_DEBUG="0")
        env.setdefault("RUSTFLAGS", "")
        run("cargo", "build", "--locked", "-p", "horizon-server", env=env)
        binary.parent.mkdir(parents=True, exist_ok=True)
        built = target / "debug" / binary.name
        staged = Path(tmp) / binary.name
        shutil.copy(built, staged)
        staged.replace(binary)
    return binary


if __name__ == "__main__":
    print(build())
