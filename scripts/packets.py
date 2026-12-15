"""Block packet codecs for the 26.3 loopback tests."""
import io
import struct


def varint(value):
    data = bytearray()
    while value >= 128:
        data.append((value & 127) | 128)
        value >>= 7
    return bytes(data) + bytes([value])


def read_int(stream, max_bytes=5):
    value = 0
    for shift in range(0, 7 * max_bytes, 7):
        data = stream.read(1)
        if not data:
            raise EOFError("server closed the connection")
        value |= (data[0] & 127) << shift
        if data[0] < 128:
            return value
    raise ValueError("invalid VarInt")


def bottom_state(chunk, x, y, z):
    """Decode a 26.3 flat-world block in the lowest section of LevelChunkWithLight."""
    assert -64 <= y < -48
    for _ in range(read_int(chunk)):
        read_int(chunk)  # heightmap type
        chunk.read(8 * read_int(chunk))
    section = io.BytesIO(chunk.read(read_int(chunk)))
    section.read(4)  # nonempty and fluid counts
    bits = section.read(1)[0]
    if bits == 0:
        return read_int(section)
    assert 4 <= bits <= 8, "fixture expects a local block palette"
    palette = [read_int(section) for _ in range(read_int(section))]
    index = ((y & 15) << 8) | ((z & 15) << 4) | (x & 15)
    word, entry = divmod(index, 64 // bits)
    section.read(word * 8)
    packed, = struct.unpack(">Q", section.read(8))
    return palette[(packed >> (entry * bits)) & ((1 << bits) - 1)]


def packed_pos(x, y, z):
    return (x & 0x3ffffff) << 38 | (z & 0x3ffffff) << 12 | (y & 4095)


def section_updates(body):
    section, = struct.unpack(">Q", body.read(8))
    x = (section >> 42) << 4
    y = (section & 0xfffff) << 4
    z = ((section >> 20) & 0x3fffff) << 4
    for _ in range(read_int(body)):
        change = read_int(body, max_bytes=10)
        pos = packed_pos(x | (change >> 8 & 15), y | (change & 15), z | (change >> 4 & 15))
        yield pos, change >> 12
