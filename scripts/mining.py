"""Small loopback player for the 26.1.2 and 26.3 protocols, with compression off.

Packet numbers follow horizon-protocol/src/{ids,adapter/v26_1_2}.rs. This observes wire
acknowledgements and server state, not a rendered client's prediction.
"""
import hashlib
import io
import math
import socket
import struct
import time
import uuid

from test_dedicated_server_parity import wait_ticks
from packets import bottom_state, packed_pos, read_int, section_updates, varint


def offline_id(name):
    return uuid.UUID(bytes=hashlib.md5(b"OfflinePlayer:" + name.encode("ascii")).digest(), version=3)


class Miner:
    horizon_mods = ()

    def __init__(self, sock, stream, protocol=777, name="Miner", registration=None):
        self.name = name
        self.registration = registration
        self.payloads = []
        if protocol not in (775, 777):
            raise ValueError(f"unsupported protocol {protocol}")
        self.protocol = protocol
        self.ore_state = 5307 if protocol == 775 else 6863
        self.sock, self.stream = sock, stream
        self.sequence = 0
        self.pos = None
        self.ack = 0
        self.loaded = False
        self.chunks = {}
        self.blocks = {}
        self.batches = 0
        self.spawns = []
        self.pong = None

    def send(self, packet, body=b""):
        data = varint(packet) + body
        self.sock.sendall(varint(len(data)) + data)

    def custom(self, channel, data=b"", configuration=False):
        if self.protocol != 775 or self.registration is None:
            raise ValueError("This payload test needs protocol 775 and a stock channel offer")
        key = channel.encode("ascii")
        self.send(2 if configuration else 22, varint(len(key)) + key + data)

    def read(self):
        size = read_int(self.stream)
        if not 0 < size <= 2097151:
            raise ValueError(f"unexpected packet size {size}")
        packet = io.BytesIO(self.stream.read(size))
        return read_int(packet), packet

    def login(self, port):
        self.send(0, varint(self.protocol) + b"\x09127.0.0.1" + struct.pack(">HB", port, 2))
        name = self.name.encode("ascii")
        self.send(0, varint(len(name)) + name + offline_id(self.name).bytes)
        kind, body = self.read()
        assert kind == 2, (kind, body.read()[:200])
        self.send(3)  # login acknowledged
        if self.horizon_mods:
            assert self.protocol == 777
            data = bytearray(b"\x10horizon:mod_list" + varint(len(self.horizon_mods)))
            for entry in self.horizon_mods:
                for field in entry:
                    raw = field.encode("ascii")
                    data.extend(varint(len(raw)) + raw)
            self.send(2, data)
        self.send(0, b"\x05en_us" + bytes([3, 0, 1, 127, 1, 0, 1, 0]))
        offered = negotiated = False
        known_packs = 14 if self.protocol == 775 else 15
        while True:
            kind, body = self.read()
            if kind == 1 and self.registration is not None:
                key = body.read(read_int(body))
                if key == b"neoforge:register":
                    assert not offered and body.read() == b"\x00"
                    self.custom("neoforge:register", self.registration, configuration=True)
                    offered = True
                elif key == b"neoforge:network":
                    setup = body.read()
                    assert offered and not negotiated and b"ftbchunks:login_data_packet" in setup
                    negotiated = True
            if kind == 3:
                assert self.registration is None or negotiated
                self.send(3)
                break
            if kind == 2:
                raise RuntimeError(body.read())
            if kind in (4, 5, known_packs):  # keepalive, ping, known packs
                self.send(7 if kind == known_packs else kind, body.read())
        self.until(lambda: self.loaded and self.pos is not None)
        self.send(44)  # player loaded

    def until(self, condition):
        deadline = time.monotonic() + 60
        while not condition():
            if time.monotonic() > deadline:
                raise TimeoutError("expected play packet did not arrive")
            kind, body = self.read()
            if kind == 24 and self.registration is not None:
                key = body.read(read_int(body)).decode("ascii")
                if key.startswith(("ftbteams:", "ftblibrary:", "ftbchunks:")):
                    self.payloads.append(key)
                continue
            if self.protocol == 775:
                # Normalize just the play packets used below. All of our serverbound
                # packet IDs are in the unchanged 0..45 range.
                kind = {1: 1, 4: 4, 8: 8, 11: 11, 32: 32, 44: 45, 45: 46,
                        61: 62, 62: 63, 72: 73, 84: 86}.get(kind)
            if kind == 32:
                raise RuntimeError(body.read())
            if kind == 73:  # teleport
                teleport = read_int(body)
                self.pos = struct.unpack(">ddd", body.read(24))
                body.read(24)  # velocity
                move = struct.pack(">ddd", *self.pos) + body.read(8)
                if self.protocol == 775:
                    self.send(0, varint(teleport))
                    self.send(31, move + b"\x00")
                else:
                    self.send(0, varint(teleport) + move)
            elif kind in (45, 62):
                self.send(28 if kind == 45 else 45, body.read())
            elif kind == 11:
                self.loaded = True
                self.send(11, struct.pack(">f", 4))
            elif kind == 1:  # add entity
                read_int(body)
                body.read(16)
                entity = read_int(body)
                self.spawns.append({71: 72, 49: 50}.get(entity) if self.protocol == 775 else entity)
            elif kind == 63:
                self.pong = body.read()
            elif kind == 8:  # single block update
                location, = struct.unpack(">Q", body.read(8))
                self.blocks[location] = read_int(body)
            elif kind == 86:  # multiple changes in a single section
                self.blocks.update(section_updates(body))
                self.batches += 1
            elif kind == 46:  # level chunk with light
                coords = struct.unpack(">ii", body.read(8))
                self.chunks[coords] = body
            elif kind == 4:
                self.ack = read_int(body)

    def barrier(self, number):
        token = struct.pack(">q", number)
        self.send(38, token)
        self.until(lambda: self.pong == token)

    def mine(self, server, x, y, z, expected_state):
        pos = packed_pos(x, y, z)
        # The console can confirm placement before a slow client receives the update.
        self.until(lambda: self.blocks.get(pos) == expected_state)
        # Drain login and placement traffic first. A restored drop may enter
        # view on join even if the server has already removed it by now.
        self.barrier(-1 - self.sequence)
        self.spawns.clear()
        for action in (0, 2 if self.protocol == 775 else 3):  # START and STOP
            self.sequence += 1
            self.send(41, struct.pack(">BQB", action, pos, 2) + varint(self.sequence))
            self.until(lambda: self.ack >= self.sequence)
            if action == 0:
                for _ in range(12):
                    self.send(33, b"\x01")
                    self.send(13)
                    wait_ticks(server, 6)
            else:
                wait_ticks(server, 6)
        # Drain play packets through a barrier after the break. Count spawns
        # even if an XP orb was collected before a console query could see it.
        self.barrier(self.sequence)


def exercise(server, port, veto, protocol=777):
    run_id = uuid.uuid4().hex[:8]

    def check(condition, label):
        marker = f"confirmed-{run_id}-{label}"
        server.console(f"execute {condition} run say {marker}")
        server.wait_for(r"\[Server\] " + marker + "$", timeout=10)

    with socket.create_connection(("127.0.0.1", port), timeout=60) as sock, sock.makefile("rb") as stream:
        player = Miner(sock, stream, protocol)
        x, y, z = prepare_player(player, server, port)
        for i, block in enumerate(("diamond_ore", "stone")):
            at = f"{x+i} {y} {z+3}"
            server.console(f"setblock {at} {block}")
            wait_ticks(server, 5)
            check(f"if block {at} {block}", f"placed-{block}")
            if i == 0:
                check("if items entity Miner weapon.mainhand diamond_pickaxe[damage=0]", "fresh-tool")
            player.mine(server, x+i, y, z+3, player.ore_state if i == 0 else 1)
            items, orbs = player.spawns.count(72), player.spawns.count(50)
            print(f"{block}: item spawns={items} orb spawns={orbs}", flush=True)
            expected = block if veto and i == 0 else "air"
            check(f"if block {at} {expected}", f"{block}-{expected}")
            wear = i + int(not veto)
            check(f"if items entity Miner weapon.mainhand diamond_pickaxe[damage={wear}]", f"wear-{wear}")
            if i == 0 and veto:
                assert (items, orbs) == (0, 0)
                for entity in ("item", "experience_orb"):
                    check(f"positioned {at} unless entity @e[type={entity},distance=..3]", f"no-{entity}")
            else:
                assert items == 1 and (orbs > 0) == (i == 0)
                drop = "diamond" if i == 0 else "cobblestone"
                check(f'positioned {at} if entity @e[type=item,distance=..2,nbt={{Item:{{id:"minecraft:{drop}"}}}}]', drop)
            print(f"{block}: ack={player.ack} server={expected} damage={wear}", flush=True)

    server.wait_for("Miner left the game")
    with socket.create_connection(("127.0.0.1", port), timeout=60) as sock, sock.makefile("rb") as stream:
        rejoined = Miner(sock, stream, protocol)
        rejoined.login(port)
        coords = x // 16, z // 16
        rejoined.until(lambda: coords in rejoined.chunks)
        state = bottom_state(rejoined.chunks[coords], x, y, z+3)
        expected = rejoined.ore_state if veto else 0  # minecraft:diamond_ore or minecraft:air
        assert state == expected, (state, expected)
        print(f"reconnect: ore position state={state}", flush=True)


def prepare_player(player, server, port, target=None):
    player.login(port)
    # Default to flat-world ground inside the initial chunk.
    sx, y, sz = map(math.floor, player.pos)
    x, z = (sx // 16) * 16 + 4, (sz // 16) * 16 + 4
    if target is not None:
        x, y, z = target
    wait_ticks(server, 5)
    server.console(f"tp {player.name} {x+0.5} {y} {z+0.5} 0 0")
    player.pos = None
    player.until(lambda: player.pos == (x+0.5, y, z+0.5))
    wait_ticks(server, 10)
    player.send(30, struct.pack(">dddB", x+0.5, y, z+0.5, 1))
    server.console(f"gamemode survival {player.name}")
    server.console(f"item replace entity {player.name} weapon.mainhand with diamond_pickaxe")
    return x, y, z


def sustained(server, port, protocol=777):
    """Mine one stone per placement, with a real survival client and instant mining."""
    with socket.create_connection(("127.0.0.1", port), timeout=15) as sock, sock.makefile("rb") as stream:
        player = Miner(sock, stream, protocol)
        x, y, z = prepare_player(player, server, port)
        z += 3
        pos = packed_pos(x, y, z)
        server.console("attribute Miner minecraft:block_break_speed base set 1024")
        wait_ticks(server, 10)
        start = time.monotonic()
        for n in range(1, 201):
            server.console(f"setblock {x} {y} {z} stone")
            player.until(lambda: player.blocks.get(pos) == 1)
            player.send(41, struct.pack(">BQB", 0, pos, 2) + varint(n))
            player.until(lambda: player.ack >= n and player.blocks.get(pos) == 0)
            if n % 50 == 0:
                server.console("tick query")
        elapsed = time.monotonic() - start
        print(f"Section update packets received: {player.batches}", flush=True)
        server.console("execute if items entity Miner weapon.mainhand diamond_pickaxe[damage=200] run say verified-wear")
        server.wait_for(r"\[Server\] verified-wear$", timeout=10)
        print(f"200 stone breaks in {elapsed:.2f}s, {200/elapsed:.2f} breaks/s", flush=True)
