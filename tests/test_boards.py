import sys
from pathlib import Path
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parents[1] / "scripts"))
from boards import AUX, CORE, boards


class BoardTest(unittest.TestCase):
    def setUp(self):
        self.core = {"id": CORE, "x": -14, "y": 268, "z": -20, "width": 5, "height": 5, "rank": 5}
        self.links = [{"id": AUX, "x": -14 + dx, "y": 268 + dy, "z": -20, "core_offset": [-dx, -dy, 0]}
                      for dx in range(-2, 3) for dy in range(5) if dx or dy]

    def test_offset_direction_and_order(self):
        self.assertEqual(boards([*self.links, self.core]), {(-14, 268, -20): 5})

    def test_rejects_missing_duplicate_or_misdirected_links(self):
        for links in [self.links[:-1], self.links + self.links[:1],
                      self.links[:-1] + [self.links[-1] | {"core_offset": [2, 4, 0]}]]:
            with self.assertRaises(ValueError):
                boards([self.core, *links])
