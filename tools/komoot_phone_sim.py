#!/usr/bin/env python3
"""Emulates the Komoot app's BLE Connect peripheral so the T-Display firmware
can be tested without a phone.

Why `bless` and not `bleak`: bleak only implements the central (client) role,
and pybluez is classic Bluetooth. The phone is the GATT *server*, so this uses
`bless` (bleak's companion for the peripheral role) on top of BlueZ.

What it reproduces (from the Komoot BLE Connect spec):
  service  71C1E128-D92F-4FA8-A2B2-0F171DB3436C   (advertised)
  char     503DD605-9BCB-4F6E-B235-270A57483026   (read + notify)
  read value : id(4, LE) | direction(1) | distance(4, LE, metres) | street(UTF-8)
  notification: the 4-byte id; sent when the instruction changes and repeated
                every 2 s (the app repeats the last instruction every 2 s).
  If nothing reads the characteristic for 5 s the real app assumes the link
  is lost; --watch-reads prints a warning when that happens.

Run (turn Komoot navigation off on the phone first, or the ESP32 may pick the
phone instead):
  .venv-sim/bin/python tools/komoot_phone_sim.py route
  .venv-sim/bin/python tools/komoot_phone_sim.py edge
  .venv-sim/bin/python tools/komoot_phone_sim.py silence
"""
import argparse
import asyncio
import inspect
import logging
import struct
import time

from bless import (BlessServer, GATTAttributePermissions,
                   GATTCharacteristicProperties)

SERVICE_UUID = "71C1E128-D92F-4FA8-A2B2-0F171DB3436C"
CHAR_UUID = "503DD605-9BCB-4F6E-B235-270A57483026"
NOTIFY_EVERY_S = 2.0

# direction codes from the spec: 0/13/14 reserved, 1 straight, 2 start,
# 3 finish, 4..9 slight-left..slight-right, 12 u-turn, 15..29 roundabouts, 30 out of route
# (identifier, direction, distance_m, street, seconds_to_show)
ROUTE = [
    (2, 120, "Infopark Expressway", 8),
    (9, 2464, "Infopark-Edachira road, MDR", 8),
    (5, 950, "Königsallee", 8),
    (8, 1960, "Rue de l'Église", 8),
    (15, 310, "Kreisverkehr Süd", 8),
    (23, 60, "Am Weißen Stein", 8),
    (12, 30, "", 8),
    (3, 0, "Ziel erreicht", 8),
]

# (label, raw bytes after the id are built from the tuple; 'raw' overrides)
EDGE = [
    ("0 m", dict(direction=1, distance=0, street="Null")),
    ("5 m", dict(direction=1, distance=5, street="Nahe")),
    ("999 m", dict(direction=4, distance=999, street="Tausend")),
    ("1950 m (old '1.10km' bug)", dict(direction=5, distance=1950, street="Rundung")),
    ("9999 m", dict(direction=6, distance=9999, street="Ærøskøbing Strandvej")),
    ("12000 m (> km)", dict(direction=7, distance=12000, street="Weit weg")),
    ("empty street", dict(direction=8, distance=200, street="")),
    ("long street, wraps + ellipsis", dict(direction=10, distance=400,
        street="Bundesstraße Zweihundertdreiundvierzig Richtung Hintertupfingen-Oberdorf")),
    ("reserved dir 0 (no arrow)", dict(direction=0, distance=100, street="Reserved 0")),
    ("reserved dir 13", dict(direction=13, distance=100, street="Reserved 13")),
    ("unknown dir 31", dict(direction=31, distance=100, street="Dir 31")),
    ("unknown dir 255", dict(direction=255, distance=100, street="Dir 255")),
    # truncated values: firmware must log and skip, not abort (old substr bug)
    ("5-byte value", dict(raw=b"\x01\x00\x00\x00\x05")),
    ("8-byte value", dict(raw=b"\x02\x00\x00\x00\x05\x0a\x00\x00")),
    ("9-byte value (empty street)", dict(raw=b"\x03\x00\x00\x00\x05\x0a\x00\x00\x00")),
    ("4-byte value (id only)", dict(raw=b"\x04\x00\x00\x00")),
]


def build_value(ident, direction, distance, street):
    return struct.pack("<IBI", ident, direction, distance) + street.encode("utf-8")


class Sim:
    def __init__(self, watch_reads):
        self.value = b""
        self.ident = 0
        self.last_read = None
        self.reads = 0
        self.watch_reads = watch_reads
        self.server = None

    # called by BlueZ when the ESP32 reads the characteristic
    def on_read(self, characteristic, **kwargs):
        self.reads += 1
        self.last_read = time.monotonic()
        print(f"  <- READ #{self.reads}: {len(self.value)} bytes "
              f"{bytes(self.value[:14]).hex(' ')}{' ...' if len(self.value) > 14 else ''}")
        return bytearray(self.value)

    async def start(self):
        loop = asyncio.get_running_loop()
        self.server = BlessServer(name="Komoot-SIM", loop=loop)
        self.server.read_request_func = self.on_read
        await self.server.add_new_service(SERVICE_UUID)
        await self.server.add_new_characteristic(
            SERVICE_UUID, CHAR_UUID,
            GATTCharacteristicProperties.read | GATTCharacteristicProperties.notify,
            bytearray(), GATTAttributePermissions.readable)
        await self.server.start()
        print(f"Advertising service {SERVICE_UUID} as 'Komoot-SIM'. Ctrl+C to stop.")

    async def stop(self):
        await self.server.stop()

    async def notify(self):
        char = self.server.get_characteristic(CHAR_UUID)
        char.value = bytearray(self.value[:4].ljust(4, b"\x00"))  # notification = id only
        r = self.server.update_value(SERVICE_UUID, CHAR_UUID)
        if inspect.isawaitable(r):
            await r

    def set_value(self, value):
        self.value = bytes(value)

    async def hold(self, seconds, label=""):
        """Keep repeating the current instruction every 2 s, like the app."""
        end = time.monotonic() + seconds
        while time.monotonic() < end:
            # the notification carries the first 4 bytes of the value, which
            # the firmware compares with the previous one
            await self.notify()
            ident = int.from_bytes(self.value[:4].ljust(4, b"\x00"), "little")
            print(f"  -> NOTIFY id={ident} {label}")
            await asyncio.sleep(NOTIFY_EVERY_S)
            if self.watch_reads and self.last_read is not None \
                    and time.monotonic() - self.last_read > 5:
                print("  !! no read for >5 s: the real app would drop the link and re-advertise")


async def run(args):
    sim = Sim(args.watch_reads)
    await sim.start()
    n = 0
    try:
        if args.scenario == "route":
            while True:
                for direction, dist, street, secs in ROUTE:
                    n += 1
                    sim.set_value(build_value(n, direction, dist, street))
                    print(f"[route] dir={direction} dist={dist} m street={street!r}")
                    await sim.hold(secs, f"({dist} m)")
        elif args.scenario == "edge":
            while True:
                for label, spec in EDGE:
                    n += 1
                    if "raw" in spec:
                        raw = bytearray(spec["raw"])
                        raw[0:4] = struct.pack("<I", n)
                        sim.set_value(raw)
                    else:
                        sim.set_value(build_value(n, **{k: spec[k] for k in ("direction", "distance", "street")}))
                    print(f"[edge] {label}")
                    await sim.hold(args.edge_seconds, label)
        elif args.scenario == "silence":
            # navigation runs, stops (no notifications/reads answered), runs again:
            # exercises the firmware's 5 s timeout -> reconnect()/scan() path
            while True:
                n += 1
                sim.set_value(build_value(n, 8, 500, "Silence test"))
                print("[silence] notifying for 20 s")
                await sim.hold(20)
                print("[silence] now quiet for 20 s (no notifications) - firmware should drop and reconnect")
                await asyncio.sleep(20)
    finally:
        await sim.stop()


def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("scenario", choices=["route", "edge", "silence"])
    ap.add_argument("--edge-seconds", type=float, default=7.0, help="seconds per edge case (default 7)")
    ap.add_argument("--watch-reads", action="store_true", help="warn when the central stops reading for 5 s")
    ap.add_argument("-v", "--verbose", action="store_true")
    args = ap.parse_args()
    logging.basicConfig(level=logging.DEBUG if args.verbose else logging.WARNING)
    try:
        asyncio.run(run(args))
    except KeyboardInterrupt:
        pass


if __name__ == "__main__":
    main()
