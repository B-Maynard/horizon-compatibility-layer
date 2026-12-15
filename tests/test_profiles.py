import hashlib
import os
from pathlib import Path
import tempfile
import unittest
from unittest.mock import patch

from scripts import pack_files
from scripts.neo_profile import profile


class Profiles(unittest.TestCase):
    def test_default_and_regression_have_separate_installs(self):
        with patch.dict(os.environ, {}, clear=True):
            current = profile()
        regression = profile("26.3")
        self.assertEqual((current["NEOFORGE"], current["PROTOCOL"]), ("26.1.2.130", "775"))
        self.assertEqual((regression["NEOFORGE"], regression["PROTOCOL"]), ("26.3.0.119", "777"))
        self.assertNotEqual(current["NEO_DIR"], regression["NEO_DIR"])

    def test_unknown_loader_target_fails(self):
        with self.assertRaisesRegex(ValueError, "Unsupported"):
            profile("26.2")

    def test_stage_only_requested_verified_jars(self):
        data = b"local artifact"
        digest = hashlib.sha256(data).hexdigest()
        pin = {"name": "test.jar", "sha256": digest}
        with tempfile.TemporaryDirectory() as tmp, patch.object(pack_files, "WORK", Path(tmp)), \
                patch.object(pack_files, "PACK", {"claims": {"one": pin, "two": {}}}):
            jar = Path(tmp, digest + ".jar")
            jar.write_bytes(data)
            mods = Path(tmp, "mods")
            pack_files.stage_claim_mods(mods, ["one"])
            self.assertEqual([p.name for p in mods.iterdir()], ["test.jar"])
            self.assertEqual((mods / "test.jar").read_bytes(), data)
            jar.write_bytes(b"corrupted")
            with patch.object(pack_files, "release", return_value={"files": []}):
                with self.assertRaises(ValueError):
                    pack_files.stage_claim_mods(Path(tmp, "other"), ["one"])
            self.assertFalse(Path(tmp, "other/test.jar").exists())
