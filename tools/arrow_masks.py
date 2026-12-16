#!/usr/bin/env python3
# Copyright (c) 2026, BikeNav contributors. BSD-3-Clause, see the repository's license.
"""Turn labelled Google Maps arrow PNGs into the reference shapes in ArrowShapes.kt.

TurnRelay saves every new arrow it sees on the phone. To add references:

  adb pull /sdcard/Android/data/dev.bikenav.turnrelay/files/arrows arrows
  python3 tools/arrow_masks.py arrows/265349d17c9d.png=RIGHT arrows/e7d9b47a97f2.png=LEFT ...

and paste the printed lines into ArrowShapes.REFERENCES. Labels are Dir constant names.
The mask algorithm must stay identical to ArrowShapes.normalizedMask() in Kotlin.
Needs Pillow (python3 -m pip install pillow) only to decode the PNGs.
"""
import sys

from PIL import Image

GRID = 32
SUB = 4  # 4x4 sample points per cell


def normalized_mask(alpha, w, h):
    """alpha: list of w*h ints. Same steps as ArrowShapes.normalizedMask()."""
    xs = [i % w for i in range(w * h) if alpha[i] >= 128]
    ys = [i // w for i in range(w * h) if alpha[i] >= 128]
    if not xs:
        return [False] * (GRID * GRID)
    x0, x1, y0, y1 = min(xs), max(xs), min(ys), max(ys)
    side = max(x1 - x0 + 1, y1 - y0 + 1)
    sx = (x0 + x1 + 1) / 2.0 - side / 2.0
    sy = (y0 + y1 + 1) / 2.0 - side / 2.0
    cell = side / GRID
    out = []
    for j in range(GRID):
        for i in range(GRID):
            hits = 0
            for b in range(SUB):
                for a in range(SUB):
                    px = int(sx + (i + (a + 0.5) / SUB) * cell)
                    py = int(sy + (j + (b + 0.5) / SUB) * cell)
                    if 0 <= px < w and 0 <= py < h and alpha[py * w + px] >= 128:
                        hits += 1
            out.append(hits * 2 >= SUB * SUB)
    return out


def to_hex(mask):
    bits = bytearray(len(mask) // 8)
    for i, on in enumerate(mask):
        if on:
            bits[i // 8] |= 1 << (i % 8)
    return bits.hex()


def main():
    if len(sys.argv) < 2:
        sys.exit(__doc__)
    for arg in sys.argv[1:]:
        path, label = arg.rsplit("=", 1)
        im = Image.open(path).convert("RGBA")
        alpha = list(im.getchannel("A").getdata())
        mask = normalized_mask(alpha, im.width, im.height)
        name = path.rsplit("/", 1)[-1]
        print(f'        Ref(Dir.{label}, "{name}", "{to_hex(mask)}"),')


if __name__ == "__main__":
    main()
