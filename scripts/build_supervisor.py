"""Build only the Rust supervisor, not the Minecraft 26.3 simulation or its assets."""
import hashlib
import os
import platform
import shutil
import subprocess
import sys
import tarfile
import tempfile
from pathlib import Path

from neo_profile import ROOT, profile
from pack_files import verified
from portable_tools import CACHE, build_environment

WORK = ROOT / ".work"
EXE = ".exe" if os.name == "nt" else ""
REV = profile("26.1.2")["HORIZON_REV"]
PATCH = ROOT / "patches/managed-server.patch"


def source_archive():
    return verified(f"https://codeload.github.com/horizon-rust/horizon/tar.gz/{REV}",
                    "eee7c015a8e02148291e5e774caf887fcf200faf9301aa2ccf146ae095b7d0f7",
                    CACHE / f"horizon-{REV}.tar.gz")


def source_tree(tmp):
    # GitHub's archive includes a documentation symlink. Windows users should
    # not need developer mode or administrator rights to extract the sources.
    archive = source_archive()
    with tarfile.open(archive) as tar:
        tar.extractall(tmp, members=(m for m in tar if not m.issym()), filter="data")
    source = Path(tmp) / f"horizon-{REV}"
    # Pure Python wheel; load it directly, without installing to site-packages.
    name = "patch_ng-1.19.1-py3-none-any.whl"
    wheel = verified("https://files.pythonhosted.org/packages/2c/ef/"
                     "c60c07b2f9d973672608815e4c176943146c353d3b60fdab914a6dcd44e8/" + name,
                     "d45fd47b3f74b48c3e336690341876bb26244a077a06f5f7e6e47c19c15c1ca4", CACHE / name)
    sys.path.insert(0, str(wheel))
    try:
        import patch_ng
        patch = patch_ng.fromfile(str(PATCH))
        if not patch or not patch.apply(strip=1, root=str(source)):
            raise SystemExit("Could not apply managed supervisor patch")
    finally:
        sys.path.pop(0)
    return source


def build():
    key = hashlib.sha256(REV.encode() + PATCH.read_bytes()).hexdigest()[:16]
    binary = WORK / "supervisors" / f"{platform.system()}-{platform.machine()}-{key}" / ("horizon-server" + EXE)
    if binary.is_file():
        return binary
    print("Building Horizon supervisor (first install only)...", flush=True)
    env = build_environment()
    target = WORK / "supervisor-target"
    env.update(CARGO_TARGET_DIR=str(target), CARGO_PROFILE_DEV_DEBUG="0")
    with tempfile.TemporaryDirectory(dir=WORK, prefix="supervisor-") as tmp:
        source = source_tree(tmp)
        cargo = shutil.which("cargo", path=env["PATH"])
        subprocess.run([cargo, "build", "--locked", "-p", "horizon-server"], cwd=source, check=True, env=env)
        binary.parent.mkdir(parents=True, exist_ok=True)
        built = target / "debug" / binary.name
        staged = Path(tmp) / binary.name
        shutil.copy(built, staged)
        staged.replace(binary)
    return binary


if __name__ == "__main__":
    print(build())
