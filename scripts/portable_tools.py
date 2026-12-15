"""Pinned, private build tools for machines without a Rust/C development setup."""
import os
from pathlib import Path
import platform
import shutil
import subprocess
import tarfile
import tempfile
import zipfile

from pack_files import ROOT, verified

WORK = ROOT / ".work"
CACHE = WORK / "downloads"
TOOLS = WORK / "tools"
RUST = "1.97.1"
RUST_HASHES = {
    "x86_64-pc-windows-gnu": {
        "rustc": "11de14fa7ee410e9baaa070ce0cda44e155c0e9e32329db0b5f20efc0f2fa5e4",
        "cargo": "7809b05eabda3205167a8bde739e93a76ded00d65fe8984666130b1034c18b4c",
        "rust-std": "513ed4875d5a3726d02c5872034f0673593ae343ea62a70939213e894c274be3",
        "rust-mingw": "aa257e5f8354bd1bc1cacbcbcdede3ebb89a100bef504d72da56db8527807ad2",
    },
    "x86_64-unknown-linux-gnu": {
        "rustc": "9819d0a32d56bd339585319c80260e332779f5541fd66838ab7e016d6c814819",
        "cargo": "e1be5f5ff7f7f80ca506fb65770b759edbdc6d303781ed71c5de8ec8a8394779",
        "rust-std": "1c1e704ae80126b7de34f72ea2825f7fd01736dec20732faed47374b95282fba",
    },
    "aarch64-unknown-linux-gnu": {
        "rustc": "b344b81f0cd4c2246c7da8b197fe7a339d7dd02bb15cb69b2524115d9c75224c",
        "cargo": "8f70bcaccea5ba4db187c3fd4d64e24592b4e16af513497201f5909d61691dbe",
        "rust-std": "46aed8e63186350004d8ec6afca798811e6530b514352e5a8a26f3dc4939b3be",
    },
}
ZIG = {
    "x86_64": ("9d/ef/494f128ea7ec3345850bbd75d2cb7b987006fb5601c37543e8fa83e5e3d4",
               "manylinux_2_12_x86_64.manylinux2010_x86_64.musllinux_1_1_x86_64",
               "6eb9d4d759b292c83810dbee2e9e8e3fbfbf01d864e6e9811bae711fd74e1c2f"),
    "aarch64": ("94/84/2ca431d4f7984a260b5115a5ab130c1459d0b0ed08c5ae7d4093e52cb4a3",
                "manylinux_2_17_aarch64.manylinux2014_aarch64.musllinux_1_1_aarch64",
                "7994b27f3cbfcedea43f9b7552e38b45857bdf0e9a45065474092dd74e7048cf"),
}


def private_rust(target):
    # The distribution component directories are relative to the same sysroot.
    # Do not run the global installers or change rustup defaults.
    root = TOOLS / f"rust-{RUST}-{target}"
    if not root.exists():
        with tempfile.TemporaryDirectory(dir=TOOLS) as tmp:
            for component, sha in RUST_HASHES[target].items():
                name = f"{component}-{RUST}-{target}"
                file = verified(f"https://static.rust-lang.org/dist/2026-07-16/{name}.tar.xz",
                                sha, CACHE / (name + ".tar.xz"))
                with tarfile.open(file) as tar:
                    tar.extractall(tmp, filter="data")
                folder = f"rust-std-{target}" if component == "rust-std" else component
                shutil.copytree(Path(tmp) / name / folder, Path(tmp) / "root", dirs_exist_ok=True, symlinks=True)
            (Path(tmp) / "root").rename(root)
    return root / "bin"


def mingw():
    root = TOOLS / "mingw-16.2.0"
    if not root.exists():
        name = "winlibs-x86_64-posix-seh-gcc-16.2.0-mingw-w64ucrt-14.0.0-r3.zip"
        url = "https://github.com/brechtsanders/winlibs_mingw/releases/download/16.2.0posix-23.1.3-14.0.0-ucrt-r3/"
        file = verified(url + name, "3c69305081e4a647144339a936244fcf7d3d9e558319e1ad7be2cd2886d4b6a1", CACHE / name)
        with tempfile.TemporaryDirectory(dir=TOOLS) as tmp, zipfile.ZipFile(file) as archive:
            archive.extractall(tmp)
            (Path(tmp) / "mingw64").rename(root)
    return root / "bin"


def zig(arch):
    root = TOOLS / f"zig-0.14.1-{arch}-v3"
    if not root.exists():
        package, tag, sha = ZIG[arch]
        name = f"ziglang-0.14.1-py3-none-{tag}.whl"
        file = verified(f"https://files.pythonhosted.org/packages/{package}/{name}", sha, CACHE / name)
        with tempfile.TemporaryDirectory(dir=TOOLS) as tmp, zipfile.ZipFile(file) as archive:
            archive.extractall(tmp)
            folder = Path(tmp) / "ziglang"
            (folder / "zig").chmod(0o700)
            # cc-rs identifies Clang and adds the LLVM target triple. Zig
            # expects a three-part triple; keep all other arguments intact.
            (folder / "cc").write_text(f'''#!/bin/sh
for arg do
    shift
    case "$arg" in
        --target={arch}-unknown-linux-gnu) ;;
        *) set -- "$@" "$arg" ;;
    esac
done
exec "$(dirname "$0")/zig" cc -target {arch}-linux-gnu.2.31 "$@"
''')
            (folder / "ar").write_text('#!/bin/sh\nexec "$(dirname "$0")/zig" ar "$@"\n')
            for tool in ("cc", "ar"):
                (folder / tool).chmod(0o700)
            folder.rename(root)
    return root


def has_rust():
    try:
        for tool in ("cargo", "rustc"):
            version = subprocess.check_output([tool, "--version"], text=True, stderr=subprocess.DEVNULL)
            if tuple(map(int, version.split()[1].split(".")[:2])) < (1, 95):
                return False
        return True
    except (OSError, subprocess.CalledProcessError, ValueError, IndexError):
        return False


def build_environment():
    arch = platform.machine().lower()
    arch = {"amd64": "x86_64", "arm64": "aarch64"}.get(arch, arch)
    windows = os.name == "nt"
    target = arch + ("-pc-windows-gnu" if windows else "-unknown-linux-gnu")
    if target not in RUST_HASHES:
        raise SystemExit(f"Unsupported build platform: {target}")
    TOOLS.mkdir(parents=True, exist_ok=True)
    env = dict(os.environ)
    paths = []
    # A Windows cargo on PATH may require an uninstalled Visual Studio SDK.
    # Pair the private GNU Rust target with its matching native build tools.
    if windows or not has_rust():
        paths.append(private_rust(target))
        env.update(CARGO_HOME=str(TOOLS / "cargo"), RUSTC=str(paths[0] / ("rustc.exe" if windows else "rustc")))
    if windows:
        paths.append(mingw())
        env.update(CC="gcc", AR="ar", CARGO_TARGET_X86_64_PC_WINDOWS_GNU_LINKER="gcc")
    elif not (shutil.which("cc") and shutil.which("ar") and Path("/usr/include/stdio.h").exists()):
        paths.append(zig(arch))
        env.update(CC="cc", AR="ar", ZIG_GLOBAL_CACHE_DIR=str(TOOLS / "zig-cache"))
    env["PATH"] = os.pathsep.join([*map(str, paths), env["PATH"]])
    env.setdefault("CARGO_BUILD_JOBS", "4")
    env.setdefault("RUSTFLAGS", "")
    return env
