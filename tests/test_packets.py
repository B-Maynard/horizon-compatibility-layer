import io
import struct
import unittest

from scripts.packets import packed_pos, section_updates, varint


class SectionUpdates(unittest.TestCase):
    def test_flat_world_batch(self):
        # Local (4,4,7) is the mining cell in the section beginning at Y = -64.
        data = struct.pack(">Q", 0xffffc) + varint(2)
        data += varint(1 << 12 | 0x474) + varint(6863 << 12 | 0x573)
        self.assertEqual(list(section_updates(io.BytesIO(data))),
                         [(packed_pos(4, -60, 7), 1), (packed_pos(5, -61, 7), 6863)])

    def test_negative_columns(self):
        section = (0x3fffff << 42) | (0x3ffffe << 20) | 2
        data = struct.pack(">Q", section) + varint(1) + varint(0xf01)
        self.assertEqual(list(section_updates(io.BytesIO(data))), [(packed_pos(-1, 33, -32), 0)])

    def test_truncated_batch(self):
        with self.assertRaises(EOFError):
            list(section_updates(io.BytesIO(bytes(8) + b"\x01\x80")))
