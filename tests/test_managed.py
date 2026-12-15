import os
from pathlib import Path
import subprocess
import tempfile
import unittest

ROOT = Path(__file__).resolve().parents[1]


class ManagedEngine(unittest.TestCase):
    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.game = Path(tmp.name)
        (self.game / "mods").mkdir()
        (self.game / "mods/horizon-managed.jar").touch()
        (self.game / "server.properties").write_text("server-ip=127.0.0.1\nonline-mode=true\n")
        (self.game / "default-server.properties").write_text("server-ip=\n")
        (self.game / "bin").mkdir()
        self.java = self.game / "bin/java"
        self.java.write_text('#!/bin/sh\nprintf "%s\\n" "$@"\n')
        self.java.chmod(0o700)

    def launch(self, config, **env):
        (self.game / "server.toml").write_text("[server]\n" + config)
        return subprocess.run([ROOT / "scripts/managed-engine", "--dedicated", "--nogui", "--resources",
                               "/resources", "--control-socket", self.game / ".horizon/engine.json"],
                              cwd=self.game, capture_output=True, text=True,
                              env=dict(PATH=os.environ["PATH"], JAVA_HOME=str(self.game),
                                       HORIZON_SUPERVISED="1", **env))

    def test_supervisor_settings_replace_pack_first_boot_defaults(self):
        result = self.launch('bind = "127.0.0.1"\nonline_mode = true', HORIZON_PACK_HEAP_MIB="6144")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual((self.game / "default-server.properties").read_bytes(),
                         (self.game / "server.properties").read_bytes())
        self.assertIn("-Xmx6144m", result.stdout)
        self.assertIn("@libraries/net/neoforged/neoforge/26.1.2.130/unix_args.txt", result.stdout)

    def test_offline_mode_requires_both_explicit_test_and_loopback(self):
        for address, test in [("", "1"), ("0.0.0.0", "1"), ("127.0.0.1", "0")]:
            with self.subTest(address=address, test=test):
                result = self.launch(f'bind = "{address}"\nonline_mode = false',
                                     HORIZON_PACK_LOOPBACK_TEST=test)
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("Online mode is required", result.stderr)

    def test_rejects_proxy_that_would_disable_authentication(self):
        result = self.launch("online_mode = true\n[proxy]\nenabled = true")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("proxy", result.stderr)

    def test_init_does_not_replace_a_world(self):
        result = subprocess.run([ROOT / "scripts/evolution", "--dir", self.game, "init"],
                                env=dict(os.environ, JAVA_HOME=str(self.game)), capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Refusing to replace", result.stderr)
        self.assertTrue(self.java.exists())
