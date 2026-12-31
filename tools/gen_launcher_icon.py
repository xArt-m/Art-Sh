"""xArt Sh - "S+" launcher icon generator (single source of truth).

Run from the repository root:  python3 tools/gen_launcher_icon.py

Design space is 1024x1024. The mark is: bold white 'S' + white '+' on black.

Why this script exists: on Android 8+ (minSdk 33 here) the launcher renders the
*adaptive icon* from src/sinceOreo, never the legacy mipmap-*/app_launcher.png.
So this script renders BOTH the adaptive foreground (glyph on transparency,
inside the 66dp safe zone of the 108dp canvas) and the legacy pre-26 bitmaps
from the very same geometry.
"""
import math
import os
import struct
import zlib

DESIGN = 1024.0

# ------------------------------------------------------------------ mark geometry
# 'S': upper semicircle + diagonal + lower semicircle (classic geometric S).
S_CX, S_CY = 400.0, 512.0
S_R = 134.0
S_D = 84.0            # vertical offset of the two arc centres
S_STROKE = 96.0
# '+': to the right of the S, vertically centred
P_CX, P_CY = 728.0, 512.0
P_HALF = 54.0
P_STROKE = 48.0

S_HALF = S_STROKE / 2.0
P_HALF_STROKE = P_STROKE / 2.0


def _arc_points(cx, cy, r, a0, sweep, steps=48):
    return [
        (
            cx + r * math.cos(math.radians(a0 + sweep * i / steps)),
            cy + r * math.sin(math.radians(a0 + sweep * i / steps)),
        )
        for i in range(steps + 1)
    ]


def s_skeleton():
    """Skeleton of the 'S': upper arc, lower arc, middle diagonal."""
    cu = (S_CX, S_CY - S_D)
    cl = (S_CX, S_CY + S_D)
    top = (cu[0], cu[1], S_R, 0.0, -180.0)      # right -> top -> left
    bot = (cl[0], cl[1], S_R, 0.0, 180.0)       # right -> bottom -> left
    p_end_top = _arc_points(*top, steps=1)[-1]
    p_start_bot = _arc_points(*bot, steps=1)[0]
    return top, bot, (p_end_top, p_start_bot)


def dist_seg(px, py, x1, y1, x2, y2):
    dx, dy = x2 - x1, y2 - y1
    L = dx * dx + dy * dy
    if L <= 0.0:
        return math.hypot(px - x1, py - y1)
    t = ((px - x1) * dx + (py - y1) * dy) / L
    t = 0.0 if t < 0.0 else (1.0 if t > 1.0 else t)
    return math.hypot(px - (x1 + t * dx), py - (y1 + t * dy))


def _angle_norm(a):
    while a <= -180.0:
        a += 360.0
    while a > 180.0:
        a -= 360.0
    return a


def dist_arc(px, py, cx, cy, r, a0, sweep):
    """Exact distance from a point to a circular arc (skeleton)."""
    dx, dy = px - cx, py - cy
    ang = math.degrees(math.atan2(dy, dx))
    if sweep < 0.0:
        a0 = a0 + sweep
        sweep = -sweep
    # relative angle inside [0, 360)
    rel = (ang - a0) % 360.0
    span = sweep
    if rel <= span:
        return abs(math.hypot(dx, dy) - r)
    # outside the sweep: nearest endpoint
    d = 1e18
    for a in (a0, a0 + sweep):
        ex = cx + r * math.cos(math.radians(a))
        ey = cy + r * math.sin(math.radians(a))
        dd = math.hypot(px - ex, py - ey)
        if dd < d:
            d = dd
    return d


TOP, CONT, MID = s_skeleton()
MID_A, MID_B = MID


def s_distance(px, py):
    d = dist_arc(px, py, *TOP)
    d2 = dist_arc(px, py, *CONT)
    if d2 < d:
        d = d2
    d3 = dist_seg(px, py, MID_A[0], MID_A[1], MID_B[0], MID_B[1])
    if d3 < d:
        d = d3
    return d


def p_distance(px, py):
    d1 = dist_seg(px, py, P_CX - P_HALF, P_CY, P_CX + P_HALF, P_CY)
    d2 = dist_seg(px, py, P_CX, P_CY - P_HALF, P_CX, P_CY + P_HALF)
    return d1 if d1 < d2 else d2


GLYPH_SCALE = 0.90   # keeps the mark inside every launcher mask with a margin


def glyph_coverage(px, py, scale):
    """Anti-aliased coverage [0,1] of the white mark at design-space (px,py)."""
    gx = 512.0 + (px - 512.0) / GLYPH_SCALE
    gy = 512.0 + (py - 512.0) / GLYPH_SCALE
    d = s_distance(gx, gy) - S_HALF
    dp = p_distance(gx, gy) - P_HALF_STROKE
    if dp < d:
        d = dp
    # distance in design units -> device pixels -> edge coverage
    c = 1.0 - d * scale * GLYPH_SCALE
    return 0.0 if c <= 0.0 else (1.0 if c >= 1.0 else c)


def sdf_round_rect(px, py, cx, cy, hw, hh, r):
    qx = abs(px - cx) - (hw - r)
    qy = abs(py - cy) - (hh - r)
    ax = max(qx, 0.0)
    ay = max(qy, 0.0)
    return math.hypot(ax, ay) + min(max(qx, qy), 0.0) - r


def sdf_circle(px, py, cx, cy, r):
    return math.hypot(px - cx, py - cy) - r


# ------------------------------------------------------------------ PNG output
def write_png(path, w, h, rgba):
    raw = bytearray()
    for y in range(h):
        raw.append(0)
        raw += rgba[y * w * 4:(y + 1) * w * 4]

    def chunk(tag, data):
        c = struct.pack(">I", len(data)) + tag + data
        return c + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)

    ihdr = struct.pack(">IIBBBBB", w, h, 8, 6, 0, 0, 0)
    out = (b"\x89PNG\r\n\x1a\n" + chunk(b"IHDR", ihdr)
           + chunk(b"IDAT", zlib.compress(bytes(raw), 9)) + chunk(b"IEND", b""))
    os.makedirs(os.path.dirname(path), exist_ok=True)
    with open(path, "wb") as f:
        f.write(out)


def render(size, bg):
    """bg: None (transparent, adaptive foreground), 'square', or 'circle'."""
    scale = size / DESIGN
    out = bytearray(size * size * 4)
    cx = cy = DESIGN / 2.0
    for py in range(size):
        dy = (py + 0.5) / scale
        for px in range(size):
            dx = (px + 0.5) / scale
            idx = (py * size + px) * 4
            if bg is None:
                a_bg = 0.0
            elif bg == "circle":
                a_bg = 1.0 - (sdf_circle(dx, dy, cx, cy, 500.0) * scale)
            else:
                a_bg = 1.0 - (sdf_round_rect(dx, dy, cx, cy, 500.0, 500.0, 190.0) * scale)
            a_bg = 0.0 if a_bg < 0.0 else (1.0 if a_bg > 1.0 else a_bg)
            g = glyph_coverage(dx, dy, scale)
            # black background, white glyph composited over it
            if g >= 1.0:
                r = gch = b = 255
                a = 1.0
            elif g <= 0.0:
                r = gch = b = 0
                a = a_bg
            else:
                # white glyph with alpha g over black (or over transparency)
                r = gch = b = int(round(255 * g))
                a = g + a_bg * (1.0 - g)
            out[idx] = r
            out[idx + 1] = gch
            out[idx + 2] = b
            out[idx + 3] = int(round(255 * a))
    return out


# ------------------------------------------------------------------ emit
LEGACY = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}
ADAPTIVE = {"mdpi": 108, "hdpi": 162, "xhdpi": 216, "xxhdpi": 324, "xxxhdpi": 432}
LOGO = {"mdpi": 68, "hdpi": 102, "xhdpi": 136, "xxhdpi": 204}

for dens, sz in LEGACY.items():
    write_png("app/src/main/res/mipmap-%s/app_launcher.png" % dens, sz, sz,
              render(sz, "square"))
    write_png("app/src/main/res/mipmap-%s/app_launcher_round.png" % dens, sz, sz,
              render(sz, "circle"))
    print("legacy", dens, sz)

for dens, sz in ADAPTIVE.items():
    write_png("app/src/sinceOreo/res/mipmap-%s-v26/app_adaptive_fg.png" % dens,
              sz, sz, render(sz, None))
    print("adaptive fg", dens, sz)

for dens, sz in LOGO.items():
    write_png("app/src/main/res/mipmap-%s/logo_middle.png" % dens, sz, sz,
              render(sz, "square"))
    print("logo", dens, sz)
