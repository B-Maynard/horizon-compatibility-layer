import json
from pathlib import Path
import tempfile
import unittest

from scripts.generate import ROOT, find_api, generate, validate


class ContractCheck(unittest.TestCase):
    row = json.loads((ROOT / "bindings/blocks.json").read_text())[0]
    hook = '''#[hook(side = "server", contract = "cancel", out = "canceled",
               neoforge = "BreakBlockEvent")] fn break_block();'''
    native = """fn native_break_block(&mut self, pos: [i32; 3], state: BlockStateId,
               canceled: &mut bool, exp_to_drop: &mut Option<u32>) {}"""
    api = """pub struct BreakBlockEvent<'a> {
        pub pos: [i32; 3], pub state: BlockState,
        /// Whether this action was cancelled.
        pub cancelled: bool,
    }"""

    def test_find_api_requires_one_cargo_build(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            build = root / "target/debug/build"
            with self.assertRaisesRegex(ValueError, "--api"):
                find_api(root)
            for suffix in ("abc", "def"):
                api = build / f"horizon-mod-vocab-{suffix}/out/mod_api_generated.rs"
                api.parent.mkdir(parents=True)
                api.touch()
                if suffix == "abc":
                    self.assertEqual(find_api(root), api)
            with self.assertRaisesRegex(ValueError, "--api"):
                find_api(root)

    def test_valid(self):
        validate(self.row, self.hook, self.native, self.api)

    def test_actor_mapping_drift(self):
        for context in (None, "player"):
            with self.subTest(context=context), self.assertRaisesRegex(ValueError, "actor mapping"):
                validate(dict(self.row, context=context), self.hook, self.native, self.api)

    def test_contract_drift(self):
        for old, new in [("server", "client"), ('"cancel"', '"listen"'),
                         ("canceled", "other"), ("BreakBlockEvent", "BreakBlockEventOther")]:
            with self.subTest(old=old), self.assertRaises(ValueError):
                validate(self.row, self.hook.replace(old, new), self.native, self.api)

    def test_field_drift(self):
        for field in ["pos", "state", "cancelled"]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate(self.row, self.hook, self.native, self.api.replace(field, "other"))
        for field in ["BlockStateId", "i32", "&mut bool"]:
            with self.subTest(field=field), self.assertRaises(ValueError):
                validate(self.row, self.hook, self.native.replace(field, "u64"), self.api)

    def test_ambiguous_mapping(self):
        for fields in [["state"], ["state", "state"], ["unknown", "pos"], ["pos", "state"]]:
            with self.subTest(fields=fields), self.assertRaises(ValueError):
                validate(dict(self.row, inputs=fields), self.hook, self.native, self.api)

    def test_duplicate_bindings(self):
        for key in ["method", "hook"]:
            with self.subTest(key=key), self.assertRaisesRegex(ValueError, "duplicate"):
                generate([self.row, {**self.row, key: "other"}], self.api)

    def test_observer_cannot_gain_cancellation(self):
        row = json.loads((ROOT / "bindings/blocks.json").read_text())[1]
        hook = '''#[hook(side = "server", contract = "listen", neoforge = "none (no event)")]
                  fn player_destroyed_block();'''
        native = "fn native_player_destroyed_block(&mut self, pos: [i32;3], state: BlockStateId) {}"
        api = "pub struct PlayerDestroyedBlockEvent { pub pos: [i32;3], pub state: BlockState, }"
        validate(row, hook, native, api)
        with self.assertRaisesRegex(ValueError, "unexpected cancellation flag"):
            validate(row, hook, native, api.replace("}", "pub cancelled: bool, }"))
