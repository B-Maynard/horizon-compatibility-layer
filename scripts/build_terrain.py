"""Optional double-precision terrain library against the pinned Horizon SIMD crate."""
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

from build_supervisor import EXE, REV, ROOT, WORK, build_environment, source_archive

LIBRARY = "horizon_terrain.dll" if EXE else "libhorizon_terrain.so"


def build_library(game):
    print("Building experimental native terrain library...", flush=True)
    env = build_environment()
    cargo = shutil.which("cargo", path=env["PATH"])
    # Never build against an arbitrary local clone. Only the workspace metadata
    # and the zero-dependency SIMD crate are needed from the verified archive.
    with tempfile.TemporaryDirectory(dir=WORK) as tmp:
        prefix = f"horizon-{REV}/"
        upstream = Path(tmp) / ".work"
        with tarfile.open(source_archive()) as tar:
            members = (m for m in tar if m.name == prefix + "Cargo.toml" or
                       m.name.startswith(prefix + "crates/horizon-simd/"))
            tar.extractall(upstream, members=members, filter="data")
        (upstream / prefix).rename(upstream / "upstream")
        source = Path(tmp) / "native"
        source.mkdir()
        for name in ("Cargo.lock", "Cargo.toml"):
            shutil.copy(ROOT / "native" / name, source)
        shutil.copytree(ROOT / "native/src", source / "src")
        target = Path(tmp) / "target"
        subprocess.run([cargo, "build", "--locked", "--offline", "--release", "--target-dir", target],
                       cwd=source, env=env, check=True)
        shutil.copy(target / "release" / LIBRARY, game / LIBRARY)


def install_terrain(game, home, cp):
    build_library(game)
    source = ROOT / "java/terrain"
    with tempfile.TemporaryDirectory(dir=game) as out:
        subprocess.run([home / "bin" / ("javac" + EXE), "-proc:none", "--release", "25",
                        "-cp", cp, "-d", out, *sorted(source.glob("*.java"))], cwd=game, check=True)
        subprocess.run([home / "bin" / ("jar" + EXE), "--create", "--file", game / "mods/horizon-terrain.jar",
                        "-C", out, "horizon", "-C", source, "META-INF",
                        "-C", source, "horizonterrain.mixins.json",
                        "-C", ROOT, "LICENSE", "-C", ROOT, "LICENSES/GPL-3.0.txt"], cwd=game, check=True)
