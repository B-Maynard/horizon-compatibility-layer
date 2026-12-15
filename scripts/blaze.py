"""Shared stock and Horizon assertions for the two pack recipes."""
from smoke import wait_ticks

BLOCK = "ftb:blaze_block"


def check(server, condition, marker):
    server.console(f"execute {condition} run say {marker}")
    server.wait_for(r"\[Server\] " + marker + "$", timeout=12)


def craft(server, reverse=False, label=None):
    server.console("setblock 4 100 5 air")
    server.console("setblock 4 100 3 chest[facing=south]")
    server.console("setblock 4 100 4 crafter[orientation=north_up]")
    if reverse:
        server.console("item replace block 4 100 4 container.0 from block 4 100 3 container.0")
        server.console("item replace block 4 100 3 container.0 with air")
        check(server, "if items block 4 100 4 container.0 ftb:blaze_block unless data block 4 100 3 Items[]",
              "transferred-block")
    else:
        for i in range(9):
            server.console(f"item replace block 4 100 4 container.{i} with minecraft:blaze_rod")
    server.console("setblock 4 100 5 redstone_block")
    wait_ticks(server, 15)
    server.console("data get block 4 100 3 Items")
    prefix = label or ("reverse" if reverse else "forward")
    check(server, "unless data block 4 100 4 Items[]", prefix + "-consumed")
    item, count = ("minecraft:blaze_rod", 9) if reverse else (BLOCK, 1)
    check(server, f'if data block 4 100 3 Items[{{id:"{item}",count:{count}}}] '
          'unless data block 4 100 3 Items[1]', prefix + "-output")
