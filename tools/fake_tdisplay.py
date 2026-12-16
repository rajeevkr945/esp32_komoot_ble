#!/usr/bin/env python3
# Copyright (c) 2026, BikeNav contributors. BSD-3-Clause, see the repository's license.
"""Fake T-Display: a BLE central that reads the Komoot navigation service like the firmware.

Tests a phone that advertises the Komoot "BLE Connect" service (the TurnRelay app, or the
Komoot app itself) from a Linux PC, without the board. Behaves like src/esp32_komoot_ble.cpp:
subscribe, read when the notified id changes or 3 s after the last read, give up after 5 s
without a notification, then scan again.

  .venv-sim/bin/python -u tools/fake_tdisplay.py            # run until Ctrl+C
  .venv-sim/bin/python -u tools/fake_tdisplay.py --seconds 30
"""
import argparse
import asyncio
import struct
import time

from bleak import BleakClient, BleakScanner

SERVICE = "71c1e128-d92f-4fa8-a2b2-0f171db3436c"
CHAR = "503dd605-9bcb-4f6e-b235-270a57483026"


def parse(v: bytes):
    """Same checks as parseNavPacket() in src/NavFormat.h."""
    if len(v) <= 4:
        return None, f"too short ({len(v)} bytes)"
    if len(v) < 9:
        return None, f"incomplete ({len(v)} bytes)"
    ident, direction, distance = struct.unpack_from("<IBI", v, 0)
    return (ident, direction, distance, v[9:].decode("utf-8", "replace")), None


def stamp():
    return time.strftime("%H:%M:%S")


async def session(dev, deadline):
    last_id = None
    last_read = 0.0
    last_notify = time.monotonic()
    notifies = 0
    wake = asyncio.Event()

    def on_notify(_char, data: bytearray):
        nonlocal notifies, last_notify
        notifies += 1
        last_notify = time.monotonic()
        if bytes(data[:4]) != last_id or time.monotonic() - last_read >= 3:
            wake.set()

    async with BleakClient(dev) as client:
        print(stamp(), "connected")
        await client.start_notify(CHAR, on_notify)
        print(stamp(), "subscribed")
        while client.is_connected:
            try:
                await asyncio.wait_for(wake.wait(), 1.0)
            except asyncio.TimeoutError:
                pass
            if time.monotonic() - last_notify > 5:
                print(stamp(), "no notification for 5 s: disconnecting (the firmware does the same)")
                return
            if wake.is_set():
                wake.clear()
                value = bytes(await client.read_gatt_char(CHAR))
                last_read = time.monotonic()
                last_id = value[:4]
                p, err = parse(value)
                if err:
                    print(stamp(), err)
                else:
                    print(stamp(), f"id={p[0]} dir={p[1]} dist={p[2]} m street={p[3]!r}"
                          f"  ({len(value)} bytes, {notifies} notifications)")
            if deadline and time.monotonic() > deadline:
                return


async def main():
    ap = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    ap.add_argument("--seconds", type=float, default=0, help="stop after this long (default: run forever)")
    args = ap.parse_args()
    deadline = time.monotonic() + args.seconds if args.seconds else None

    while not deadline or time.monotonic() < deadline:
        print(stamp(), "scanning for the Komoot service…")
        dev = await BleakScanner.find_device_by_filter(
            lambda d, ad: SERVICE in [u.lower() for u in ad.service_uuids], timeout=10)
        if dev is None:
            continue
        print(stamp(), f"found {dev.address}")
        try:
            await session(dev, deadline)
        except Exception as e:  # link loss, GATT errors: scan again like the firmware
            print(stamp(), f"error: {e!r}")
        await asyncio.sleep(1)


if __name__ == "__main__":
    try:
        asyncio.run(main())
    except KeyboardInterrupt:
        pass
