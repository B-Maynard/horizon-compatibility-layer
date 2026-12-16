import hashlib
import os
import shutil
import tarfile
from pathlib import Path
import subprocess
import sys
import tempfile
import tomllib
import unittest
import zipfile
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
with patch.object(sys, "path", [str(ROOT / "scripts"), *sys.path]):
    import install_evolution as installer
    import portable_tools


class InstallerTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="server test ")
        self.addCleanup(tmp.cleanup)
        self.folder = Path(tmp.name)

    def invoke(self, *args):
        return subprocess.run([sys.executable, ROOT / "scripts/install_evolution.py",
                               "--dir", self.folder / "server", *args],
                              stdin=subprocess.DEVNULL, text=True, capture_output=True)

    def test_refuses_unaccepted_eula_without_staging(self):
        result = self.invoke()
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("EULA acceptance required", result.stderr)
        self.assertFalse((self.folder / "server").exists())

    def test_existing_world_is_not_reinstalled(self):
        world = self.folder / "server/world"
        world.mkdir(parents=True)
        (world / "level.dat").write_bytes(b"save")
        result = self.invoke()
        self.assertIn("Refusing to replace", result.stderr)
        self.assertEqual((world / "level.dat").read_bytes(), b"save")

    @unittest.skipUnless(sys.platform.startswith("linux"), "Linux shell launcher")
    def test_launcher_rejects_bad_bootstrap_before_extraction(self):
        # Restrict PATH to OS utilities. There is no Python, git, cc or cargo.
        tools = self.folder / "bin"
        tools.mkdir()
        for name in ("dirname", "uname", "mkdir", "mktemp", "sha256sum", "rm"):
            (tools / name).symlink_to(shutil.which(name))
        curl = tools / "curl"
        curl.write_text('#!/bin/sh\nfor arg do file=$arg; done\necho damaged > "$file"\n')
        curl.chmod(0o700)
        launcher = self.folder / "install.sh"
        shutil.copy(ROOT / "install.sh", launcher)
        result = subprocess.run([launcher, "--private-java"], env={"HOME": str(self.folder), "PATH": str(tools)},
                                capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("python.tgz: FAILED", result.stdout)
        self.assertEqual(list((self.folder / ".work").iterdir()), [])

    def test_private_rust_combines_windows_components_in_one_sysroot(self):
        triple = "x86_64-pc-windows-gnu"
        archives = {}
        files = {"rustc": "bin/rustc.exe", "cargo": "bin/cargo.exe",
                 "rust-std": "lib/rustlib/test/libstd.rlib", "rust-mingw": "lib/rustlib/test/ld.exe"}
        for package, example in files.items():
            name = f"{package}-{portable_tools.RUST}-{triple}"
            folder = f"{package}-{triple}" if package == "rust-std" else package
            archive = self.folder / (name + ".tar.xz")
            with tarfile.open(archive, "w:xz") as tar:
                tar.addfile(tarfile.TarInfo(f"{name}/{folder}/{example}"))
            archives[archive.name] = archive
        with patch.object(portable_tools, "TOOLS", self.folder), patch.object(
                portable_tools, "verified", side_effect=lambda url, sha, path: archives[path.name]):
            binary_dir = portable_tools.private_rust(triple)
        for example in files.values():
            self.assertTrue((binary_dir.parent / example).is_file(), example)

    def test_requires_full_matching_jdk(self):
        for tool in ("java", "javac"):
            path = self.folder / "bin" / (tool + installer.EXE)
            path.parent.mkdir(exist_ok=True)
            path.touch()
        self.assertFalse(installer.is_jdk(self.folder))
        (self.folder / "bin" / ("jar" + installer.EXE)).touch()
        for versions, expected in [((25, 25, 25), True), ((21, 21, 21), False), ((25, 21, 25), False)]:
            replies = [subprocess.CompletedProcess([], 0, f"{tool} {version}.0.2")
                       for tool, version in zip(("openjdk", "javac", "jar"), versions)]
            with patch.object(subprocess, "run", side_effect=replies):
                self.assertEqual(installer.is_jdk(self.folder), expected)

    def test_corrupt_java_download_does_not_replace_cache(self):
        archive = self.folder / "runtime.zip"
        archive.write_bytes(b"old")

        def corrupt(args, **kwargs):
            Path(args[args.index("-o") + 1]).write_bytes(b"wrong")

        with patch.object(subprocess, "run", side_effect=corrupt):
            with self.assertRaisesRegex(SystemExit, "SHA-256 mismatch"):
                installer.verified("https://invalid.test/jdk", hashlib.sha256(b"ok").hexdigest(), archive)
        self.assertEqual(archive.read_bytes(), b"old")

    def test_windows_private_jdk_extracts_to_server_relative_runtime(self):
        archive = self.folder / "temurin.zip"
        with zipfile.ZipFile(archive, "w") as z:
            for tool in ("java", "javac", "jar"):
                z.writestr(f"jdk-25/bin/{tool}.exe", tool)
        game = self.folder / "server"
        game.mkdir()
        with patch.object(installer.platform, "system", return_value="Windows"), \
                patch.object(installer.platform, "machine", return_value="AMD64"), \
                patch.object(installer, "verified", return_value=archive), \
                patch.object(installer, "is_jdk", return_value=True):
            runtime = installer.private_jdk(game)
        self.assertEqual(runtime, game / "runtime")
        self.assertEqual((runtime / "bin/java.exe").read_text(), "java")

    def test_config_uses_java_directly_without_26_3_assets(self):
        for path in ("runtime/bin/java", "runtime/bin/java.exe", "C:/Program Files/Java/bin/java.exe"):
            config = tomllib.loads(installer.server_config(path))
            self.assertEqual(config["engine"]["path"], path)
            self.assertNotIn("resources", config["engine"])
            self.assertTrue(config["server"]["online_mode"])
            self.assertTrue(config["server"]["whitelist"])
            self.assertEqual(config["server"]["bind"], "127.0.0.1")


class FastLauncherTests(unittest.TestCase):
    def test_windows_fast_launcher_checks_files_before_setting_all_flags(self):
        batch = (ROOT / "start-fast.bat").read_text()
        for name in ("mods\\horizon-terrain.jar", "horizon_terrain.dll"):
            self.assertIn(f'if not exist "{name}" goto missing', batch)
        self.assertIn('if not defined HORIZON_TERRAIN_JVM set "HORIZON_TERRAIN_JVM=on"', batch)
        for name in ("HORIZON_TERRAIN", "HORIZON_TERRAIN_PIPELINE", "HORIZON_TERRAIN_PARALLEL"):
            self.assertLess(batch.index(f'set "{name}=on"'), batch.index("call .\\start.bat"))

    @unittest.skipUnless(sys.platform.startswith("linux"), "Linux fast launcher")
    def test_fast_requires_native_files_and_sets_all_flags(self):
        with tempfile.TemporaryDirectory(prefix="terrain test ") as tmp:
            game = Path(tmp)
            fast = game / "start-fast.sh"
            shutil.copy(ROOT / fast.name, fast)
            (game / "mods").mkdir()
            (game / "mods/horizon-terrain.jar").touch()
            start = game / "start.sh"
            start.write_text('#!/bin/sh\necho "launcher=$HORIZON_TERRAIN/$HORIZON_TERRAIN_PIPELINE/$HORIZON_TERRAIN_PARALLEL/$HORIZON_TERRAIN_JVM"\n')
            start.chmod(0o700)
            missing = subprocess.run([fast], text=True, capture_output=True)
            self.assertNotEqual(missing.returncode, 0)
            self.assertIn("--native-terrain", missing.stderr)
            self.assertNotIn("launcher=", missing.stdout)
            (game / "libhorizon_terrain.so").touch()
            env = os.environ.copy()
            env.pop("HORIZON_TERRAIN_JVM", None)
            result = subprocess.run([fast], text=True, capture_output=True, check=True, env=env)
            self.assertIn("launcher=on/on/on/on", result.stdout)
            result = subprocess.run([fast], text=True, capture_output=True, check=True,
                                    env=dict(env, HORIZON_TERRAIN_JVM="off"))
            self.assertIn("launcher=on/on/on/off", result.stdout)
