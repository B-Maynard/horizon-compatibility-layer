import os
from pathlib import Path
import subprocess
import sys
import tempfile
import tomllib
import unittest
from unittest.mock import patch

ROOT = Path(__file__).resolve().parents[1]
with patch.object(sys, "path", [str(ROOT / "scripts"), *sys.path]):
    import install_evolution as installer
    import migrate_server as migration


class MigrationTests(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory(prefix="migration test ")
        self.addCleanup(tmp.cleanup)
        self.root = Path(tmp.name).resolve()
        self.source = self.root / "Old server"
        self.dest = self.root / "New server"
        self.work = self.root / "work"
        self.supervisor = self.root / ("horizon-server" + installer.EXE)
        self.supervisor.touch()
        self.argv = ["installer", "--migrate", str(self.source), "--dir", str(self.dest), "--accept-eula"]
        self.args = self.source / "libraries/net/neoforged/neoforge/26.1.2.130/win_args.txt"
        self.args.parent.mkdir(parents=True)
        self.args.write_text("--fml.neoForgeVersion 26.1.2.130\n--fml.mcVersion 26.1.2\n")
        for path in ["mods/unmodified.jar", "config/mod.toml", "local/ftbchunks/settings",
                     "kubejs/server_scripts/pack.js", "data/extra", "Our World/level.dat",
                     "Our World/players/data/id.dat", "Our World/ftbteams/player/id.json5",
                     "Our World/ftbquests/id.json5", "Our World/ftbchunks/id.json5",
                     "Our World/dimensions/mod/dim/region/r.0.0.mca", "Our World/session.lock",
                     "ops.json", "whitelist.json", "banned-ips.json", "banned-players.json",
                     "server.properties", "world/level.dat", "logs/latest.log", "ftbbackups3/old.zip"]:
            p = self.source / path
            p.parent.mkdir(parents=True, exist_ok=True)
            p.write_bytes(path.encode())

    def run_installer(self, online=True):
        def fake_import(cmd, cwd, check):
            self.assertEqual(cmd, [self.supervisor, "import", self.source / "server.properties"])
            (Path(cwd) / "server.toml").write_text(f'''
[server]
online_mode = {str(online).lower()}
port = 25585
bind = "0.0.0.0"
whitelist = false
[world]
name = "Our World"
difficulty = "hard"
[properties]
"custom.key" = "Extra ¡"
enable-rcon = true
"rcon.password" = "secret"
management-server-secret = "secret"
enable-query = true
accepts-transfers = true
''', encoding="utf-8")

        with patch.object(sys, "argv", self.argv), patch.object(installer, "WORK", self.work), \
                patch.object(os, "umask"), patch.object(installer, "build", return_value=self.supervisor), \
                patch.object(installer, "installed_jdk", return_value=self.root), \
                patch.object(installer, "install_loader"), patch.object(subprocess, "run", side_effect=fake_import), \
                patch.object(installer, "stage_server", side_effect=AssertionError("must not download FTB")):
            installer.main()

    def files(self, folder):
        return {p.relative_to(folder).as_posix(): p.read_bytes() for p in folder.rglob("*") if p.is_file()}

    def test_copies_selected_save_and_state_only(self):
        before = self.files(self.source)
        self.run_installer()
        self.assertEqual(before, self.files(self.source))
        copied = self.files(self.dest)
        for name, content in before.items():
            if name.startswith(("logs/", "libraries/", "ftbbackups3/", "world/")) or name in {
                    "server.properties", "Our World/session.lock"}:
                self.assertNotIn(name, copied)
            else:
                self.assertEqual(copied[name], content)
        self.assertNotIn(b"secret", copied["server.toml"])
        config = tomllib.loads(copied["server.toml"].decode())
        self.assertEqual(config["world"], {"name": "Our World", "difficulty": "hard"})
        self.assertEqual(config["server"]["port"], 25585)
        self.assertEqual(config["server"]["bind"], "127.0.0.1")
        self.assertTrue(config["server"]["whitelist"] and config["server"]["enforce_whitelist"])
        self.assertEqual(config["properties"], {"custom.key": "Extra ¡"})
        self.assertFalse(config["engine"]["restart_on_crash"])
        self.assertEqual(config["backups"]["every"], "0")
        (self.dest / "Our World/level.dat").write_bytes(b"new")
        self.assertEqual(before, self.files(self.source))
        with self.assertRaisesRegex(SystemExit, "Refusing to replace"):
            self.run_installer()

    def test_rejects_nested_destination_or_wrong_loader(self):
        for dest in (self.source / "new", self.source / "mods" / "new"):
            with self.assertRaisesRegex(SystemExit, "outside"):
                migration.check_source(self.source, dest, self.work, installer.PINS)
        self.args.write_text("--fml.neoForgeVersion 26.1.2.130\n--fml.mcVersion 26.2\n")
        with self.assertRaisesRegex(SystemExit, "Minecraft 26.1.2"):
            self.run_installer()
        self.args.unlink()
        with self.assertRaisesRegex(SystemExit, "NeoForge 26.1.2.130"):
            self.run_installer()

    def test_no_identity_conversion_or_fallback_to_another_world(self):
        with self.assertRaisesRegex(SystemExit, "Offline-mode"):
            self.run_installer(online=False)
        (self.source / "Our World/level.dat").unlink()
        with self.assertRaisesRegex(SystemExit, "level.dat"):
            self.run_installer()
        self.assertFalse(self.dest.exists())
        self.assertFalse(list(self.root.glob("migration-*")))

    @unittest.skipUnless(os.name == "posix", "POSIX FileChannel lock")
    def test_live_server_lock_blocks_migration(self):
        import fcntl
        with (self.source / "Our World/session.lock").open("r+b") as handle:
            fcntl.lockf(handle, fcntl.LOCK_EX)
            result = subprocess.run([sys.executable, "-c",
                                     "import migrate_server as m,sys; from pathlib import Path\n"
                                     "with m.stopped_world(Path(sys.argv[1])): pass",
                                     self.source / "Our World"], cwd=ROOT / "scripts",
                                    text=True, capture_output=True)
            self.assertIn("Stop the original server", result.stderr)

    @unittest.skipUnless(os.name == "posix", "symlink access")
    def test_refuses_linked_save_data(self):
        (self.source / "Our World/external").symlink_to(self.root)
        with self.assertRaisesRegex(SystemExit, "not a link"):
            self.run_installer()
        self.assertFalse(self.dest.exists())

    def test_source_mutation_aborts_without_publishing(self):
        real_snapshot = migration.snapshot

        def changed(source, world):
            files = real_snapshot(source, world)
            (world / "changed").touch()
            return files

        with patch.object(migration, "snapshot", side_effect=changed):
            with self.assertRaisesRegex(SystemExit, "Source changed"):
                self.run_installer()
        self.assertFalse(self.dest.exists())
        self.assertFalse(list(self.root.glob("migration-*")))

    def recover(self, action, source=None, dest=None):
        source = source or self.source
        dest = dest or self.dest
        return subprocess.run([sys.executable, ROOT / "scripts/install_evolution.py", action,
                               source, "--dir", dest], stdin=subprocess.DEVNULL, text=True, capture_output=True)

    def make_managed(self):
        self.args.with_name("unix_args.txt").write_bytes(self.args.read_bytes())
        (self.source / "server.toml").write_text('[world]\nname = "Our World"\n')
        (self.source / "server.properties").write_text(
            "level-name=Our World\nonline-mode=true\nserver-port=25585\nserver-ip=0.0.0.0\n"
            "enable-rcon=true\nrcon.password=secret\nmanagement-server-secret=secret\n"
            "white-list=false\nhorizon-max-view-distance=0\n")
        (self.source / ".horizon").mkdir()
        for name in ("mods/horizon-managed.jar", "mods/horizon-terrain.jar", "horizon-server",
                     "libhorizon_terrain.so", "start.sh", "eula.txt", ".horizon/lock", ".horizon/token"):
            (self.source / name).write_text("test")

    def test_backup_refuses_nested_git_destinations_before_copying(self):
        for kind in ("checkout", "worktree"):
            repo = self.root / kind
            repo.mkdir()
            marker = repo / ".git"
            if kind == "checkout":
                marker.mkdir()
            else:
                marker.write_text("gitdir: ../repo")
            result = self.recover("--backup", dest=repo / "private" / "backup")
            self.assertNotEqual(result.returncode, 0)
            self.assertIn("outside a Git checkout", result.stderr)
            self.assertFalse((repo / "private").exists())

    def test_full_backup_restores_stock_files_and_permissions(self):
        script = self.source / "launch-server.sh"
        script.write_text("#!/bin/sh\nexit 1\n")
        script.chmod(0o700)
        original = self.files(self.source)
        result = self.recover("--backup")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(original, self.files(self.source))
        original.pop("Our World/session.lock")
        self.assertEqual(self.files(self.dest), original)
        if os.name == "posix":
            self.assertTrue(os.access(self.dest / script.name, os.X_OK))
        result = self.recover("--backup")
        self.assertIn("Refusing to replace", result.stderr)
        self.assertEqual(self.files(self.dest), original)
        self.assertNotEqual(self.recover("--backup", dest=self.source / "nested").returncode, 0)

    def test_restore_current_progress_from_managed_backup(self):
        self.make_managed()
        save = self.source / "Our World/players/data/id.dat"
        save.write_bytes(b"progress on Horizon")
        before = self.files(self.source)
        backup = self.root / "Offline Backup"
        result = self.recover("--backup", dest=backup)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertTrue((backup / "mods/horizon-managed.jar").is_file())
        result = self.recover("--revert", source=backup)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(before, self.files(self.source))
        copied = self.files(self.dest)
        for name in ("Our World/players/data/id.dat", "Our World/ftbquests/id.json5",
                     "mods/unmodified.jar", "eula.txt", "ops.json", "config/mod.toml"):
            self.assertEqual(copied[name], before[name])
        self.assertFalse(any("horizon" in name or name in {"start.sh", "server.toml"} for name in copied))
        self.assertNotIn("world/level.dat", copied)
        self.assertEqual(copied[".gitignore"], b"*\n")
        settings = copied["server.properties"]
        self.assertEqual(settings, copied["default-server.properties"])
        for key in (b"server-ip=127.0.0.1", b"white-list=true", b"server-port=25585", b"level-name=Our World"):
            self.assertIn(key, settings)
        for key in (b"secret", b"horizon-", b"enable-rcon=true"):
            self.assertNotIn(key, settings)
        if os.name == "posix":
            java = self.dest / "runtime/bin/java"
            java.parent.mkdir(parents=True)
            java.write_text('#!/bin/sh\npwd\necho "$@"\n')
            java.chmod(0o700)
            run = subprocess.run([self.dest / "run.sh"], cwd=self.root, env={"PATH": os.environ["PATH"]},
                                 check=True, text=True, capture_output=True)
            self.assertEqual(Path(run.stdout.splitlines()[0]).resolve(), self.dest)
            self.assertIn("@libraries/net/neoforged/neoforge/26.1.2.130/unix_args.txt nogui", run.stdout)

    def test_revert_rejects_ambiguous_properties(self):
        self.make_managed()
        props = self.source / "server.properties"
        original = props.read_text()
        for extra in ("online-mode=false", "level-name:world", " motd=space",
                      r"rcon\u002epassword=test", "motd=continued\\\nnext=value"):
            with self.subTest(extra=extra):
                props.write_text(original + extra + "\n")
                result = self.recover("--revert")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("generated server.properties", result.stderr)
                self.assertFalse(self.dest.exists())

    def test_revert_fails_closed_without_managed_save(self):
        self.assertNotEqual(self.recover("--revert").returncode, 0)
        self.make_managed()
        (self.source / "server.toml").write_text('[world]\nname="world"\n')
        self.assertIn("level-name", self.recover("--revert").stderr)
        self.assertFalse(self.dest.exists())
        self.assertFalse(list(self.root.glob("recovery-*")))

    @unittest.skipUnless(os.name == "posix", "POSIX file locks")
    def test_backup_and_revert_refuse_running_servers(self):
        import fcntl
        self.make_managed()
        for name, lock in [(".horizon/lock", fcntl.flock), ("Our World/session.lock", fcntl.lockf)]:
            with (self.source / name).open("r+b") as handle:
                lock(handle, fcntl.LOCK_EX)
                for action in ("--backup", "--revert"):
                    result = self.recover(action)
                    self.assertIn("Stop the original server", result.stderr)
                    self.assertFalse(self.dest.exists())
