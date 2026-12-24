"""Render the Nova Flix store icon (512x512 PNG) with only the standard library.

Matches the Android vector assets in app/src/main/res/drawable/ic_launcher_*.xml.
Run: python -I branding/generate_icon.py
"""
from __future__ import annotations

import math
import struct
import zlib
from pathlib import Path

OUT_SIZE = 512
SS = 2  # supersampling factor
VIEW = 108.0

# icon layers (viewBox units)
N_PATH = [(32.0, 78.0), (32.0, 30.0), (72.0, 78.0), (72.0, 30.0)]
N_STROKE = 10.0
SPARKLE_CENTER = (74.0, 34.0)
SPARKLE_OUTER = 7.5
SPARKLE_INNER = 2.0

PURPLE = (193, 165, 255)
PINK = (247, 132, 189)


def lerp(a: float, b: float, t: float) -> float:
    return a + (b - a) * t


def mix(a: tuple[float, float, float], b: tuple[float, float, float], t: float) -> tuple[float, float, float]:
    return (lerp(a[0], b[0], t), lerp(a[1], b[1], t), lerp(a[2], b[2], t))


def radial(dx: float, dy: float, radius: float) -> float:
    """0 at center, 1 at radius (clamped)."""
    d = math.hypot(dx, dy) / radius
    return min(d, 1.0)


def bg_color(x: float, y: float) -> tuple[float, float, float]:
    # base radial gradient #241743 -> #130F20 -> #09070F
    t = radial(x - 54.0, y - 46.0, 80.0)
    if t < 0.55:
        base = mix((0x24, 0x17, 0x43), (0x13, 0x0F, 0x20), t / 0.55)
    else:
        base = mix((0x13, 0x0F, 0x20), (0x09, 0x07, 0x0F), (t - 0.55) / 0.45)

    # purple glow top-right
    gt = radial(x - 92.0, y - 14.0, 64.0)
    a = (1.0 - gt) * (0x59 / 255.0)
    base = mix(base, (0xC1, 0xA5, 0xFF), a)
    # pink glow bottom-left
    pt = radial(x - 14.0, y - 94.0, 66.0)
    a = (1.0 - pt) * (0x4D / 255.0)
    base = mix(base, (0xF7, 0x84, 0xBD), a)
    return base


def seg_distance(px: float, py: float, ax: float, ay: float, bx: float, by: float) -> float:
    dx, dy = bx - ax, by - ay
    length_sq = dx * dx + dy * dy
    if length_sq == 0:
        return math.hypot(px - ax, py - ay)
    t = max(0.0, min(1.0, ((px - ax) * dx + (py - ay) * dy) / length_sq))
    return math.hypot(px - (ax + dx * t), py - (ay + dy * t))


def n_alpha(x: float, y: float) -> float:
    d = min(
        seg_distance(x, y, *N_PATH[0], *N_PATH[1]),
        seg_distance(x, y, *N_PATH[1], *N_PATH[2]),
        seg_distance(x, y, *N_PATH[2], *N_PATH[3]),
    )
    return 1.0 if d <= N_STROKE / 2.0 else 0.0


def n_color(x: float) -> tuple[float, float, float]:
    t = max(0.0, min(1.0, (x - 32.0) / 40.0))
    if t < 0.55:
        return mix((0xD6, 0xC4, 0xFF), (0xC1, 0xA5, 0xFF), t / 0.55)
    return mix((0xC1, 0xA5, 0xFF), (0xF7, 0x84, 0xBD), (t - 0.55) / 0.45)


def sparkle_alpha(x: float, y: float) -> float:
    dx, dy = x - SPARKLE_CENTER[0], y - SPARKLE_CENTER[1]
    r = math.hypot(dx, dy)
    if r > SPARKLE_OUTER:
        return 0.0
    if r == 0.0:
        return 1.0
    theta = math.atan2(dy, dx)
    edge = SPARKLE_INNER + (SPARKLE_OUTER - SPARKLE_INNER) * (abs(math.cos(2.0 * theta)) ** 2.5)
    return 1.0 if r <= edge else 0.0


def render() -> list[bytearray]:
    size = OUT_SIZE * SS
    scale = size / VIEW
    rows: list[bytearray] = []
    for py in range(size):
        row = bytearray()
        for px in range(size):
            x = (px + 0.5) / scale
            y = (py + 0.5) / scale
            r, g, b = bg_color(x, y)
            na = n_alpha(x, y)
            if na:
                nr, ng, nb = n_color(x)
                r, g, b = nr, ng, nb
            if sparkle_alpha(x, y):
                r = g = b = 255.0
            row += bytes((
                int(max(0.0, min(255.0, r))),
                int(max(0.0, min(255.0, g))),
                int(max(0.0, min(255.0, b))),
                255,
            ))
        rows.append(row)
    return rows


def downsample(rows: list[bytearray]) -> list[bytearray]:
    out: list[bytearray] = []
    for y in range(OUT_SIZE):
        row = bytearray()
        for x in range(OUT_SIZE):
            totals = [0, 0, 0]
            for sy in range(SS):
                src = rows[y * SS + sy]
                for sx in range(SS):
                    idx = (x * SS + sx) * 4
                    totals[0] += src[idx]
                    totals[1] += src[idx + 1]
                    totals[2] += src[idx + 2]
            n = SS * SS
            row += bytes((totals[0] // n, totals[1] // n, totals[2] // n, 255))
        out.append(row)
    return out


def write_png(path: Path, rows: list[bytearray]) -> None:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    raw = b"".join(b"\x00" + bytes(row) for row in rows)
    png = b"\x89PNG\r\n\x1a\n"
    png += chunk(b"IHDR", struct.pack(">IIBBBBB", OUT_SIZE, OUT_SIZE, 8, 6, 0, 0, 0))
    png += chunk(b"IDAT", zlib.compress(raw, 9))
    png += chunk(b"IEND", b"")
    path.write_bytes(png)


def main() -> None:
    target = Path(__file__).resolve().parent / "nova-flix-icon-512.png"
    write_png(target, downsample(render()))
    print(f"Wrote {target} ({target.stat().st_size} bytes)")


if __name__ == "__main__":
    main()
