"""NaileCola drinks fridge: textures, cabinet, glass and item models.

Run alone with python tools/props/fridge.py, or through build.py. The drinks on the shelves are drawn in game by
DrinksFridgeRenderer from a per-fridge seed; the item model carries a fixed set so the icon isn't empty.
Model space: facing north (front towards -z), two blocks tall. Keep the numbers in step with DrinksFridgeRenderer.
"""
import json
import math
import os
import random
import sys

sys.path.insert(0, os.path.dirname(__file__))
from PIL import Image, ImageDraw, ImageFilter, ImageFont  # noqa: E402

from export import write_model, gui_fit, _mesh_points  # noqa: E402
from mesh import Mesh  # noqa: E402

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "stagetents")
TEX = "stagetents:block/props/"

# Cabinet.
X0, X1 = 0.03, 0.97
Z0, Z1 = 0.06, 0.97
TOP = 1.97
WALL = 0.045
IX0, IX1 = X0 + WALL, X1 - WALL  # inner faces of the side walls
BACK = Z1 - WALL
PLINTH = 0.12
# Door and header.
DOOR_Z0, DOOR_Z1 = 0.060, 0.100
DOOR_TOP = 1.62
FRAME = 0.045
GLASS_Z = 0.082
HEAD_X0, HEAD_X1, HEAD_Y0, HEAD_Y1, HEAD_Z = 0.075, 0.925, 1.635, 1.925, 0.053
# Inside: wire shelf tops (the first is the floor) and the ceiling.
SHELVES = (0.150, 0.452, 0.742, 1.032, 1.322)
CEILING = 1.585

PURPLE_DEEP = (52, 14, 88)
PURPLE = (106, 44, 154)
PURPLE_LIGHT = (150, 92, 206)
LILAC = (214, 186, 244)
CREAM = (250, 246, 255)


# ---------------------------------------------------------------------------------------------- textures

def _font(name, size):
    for n in (name, "arialbd.ttf"):
        try:
            return ImageFont.truetype(os.path.join(r"C:\Windows\Fonts", n), size)
        except OSError:
            pass
    return ImageFont.load_default()


def _lerp(a, b, t):
    return tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(len(a)))


def _gradient(w, h, top, bottom):
    im = Image.new("RGBA", (w, h))
    px = im.load()
    rnd = random.Random(7)
    for y in range(h):
        c = _lerp(top, bottom, y / max(1, h - 1))
        for x in range(w):
            n = rnd.uniform(-3, 3)
            px[x, y] = (max(0, min(255, int(c[0] + n))), max(0, min(255, int(c[1] + n))), max(0, min(255, int(c[2] + n))), 255)
    return im


def _bubble(d, cx, cy, r, k):
    d.ellipse([cx - r, cy - r, cx + r, cy + r], outline=(*LILAC, 200), width=max(2, int(r * 0.22)), fill=(*PURPLE_LIGHT, 70))
    hr = r * 0.32
    d.ellipse([cx - r * 0.45 - hr, cy - r * 0.45 - hr, cx - r * 0.45 + hr, cy - r * 0.45 + hr], fill=(*CREAM, 230))


def _sparkle(d, cx, cy, r, fill):
    w = r * 0.22
    d.polygon([(cx, cy - r), (cx + w, cy - w), (cx + r, cy), (cx + w, cy + w), (cx, cy + r), (cx - w, cy + w),
               (cx - r, cy), (cx - w, cy - w)], fill=fill)


def _wave(d, w, y, amp, period, phase, fill, width):
    pts = [(x, y + amp * math.sin((x / period) * math.tau + phase)) for x in range(-8, w + 9, 2)]
    d.line(pts, fill=fill, width=width, joint="curve")


def _bottle_shape(d, cx, base, h, fill):
    """Rounded soda bottle seen from the side, standing at base, h tall."""
    r = h * 0.17
    neck = h * 0.065
    body_top = base - h * 0.58
    shoulder = base - h * 0.80
    top = base - h
    pts = []
    steps = 24
    # Right side bottom to top, then the left side back down.
    prof = []
    for i in range(steps + 1):
        t = i / steps
        y = base - t * h
        if y > body_top:
            rr = r * (0.92 + 0.08 * math.sin(min(1, (base - y) / (h * 0.08)) * math.pi / 2))
            rr *= 1.0 - 0.07 * math.sin((base - y) / (base - body_top) * math.pi)  # waist
        elif y > shoulder:
            k = (body_top - y) / (body_top - shoulder)
            rr = r + (neck - r) * (0.5 - 0.5 * math.cos(k * math.pi))
        else:
            rr = neck * (1.15 if y < top + h * 0.06 else 1.0)
        prof.append((rr, y))
    pts = [(cx + rr, y) for rr, y in prof] + [(cx - rr, y) for rr, y in reversed(prof)]
    d.polygon(pts, fill=fill)


def make_side(path):
    """Cabinet side, 64x128, the front edge on the left. Drawn 4x and scaled down."""
    S = 4
    w, h = 64 * S, 128 * S
    im = _gradient(w, h, PURPLE_LIGHT, PURPLE_DEEP)
    d = ImageDraw.Draw(im, "RGBA")
    # Two swooping waves across the middle.
    _wave(d, w, h * 0.50, 26, w * 1.3, 0.4, (*LILAC, 235), 30)
    _wave(d, w, h * 0.50 + 46, 22, w * 1.3, 0.9, (*CREAM, 190), 10)
    _wave(d, w, h * 0.50 - 40, 18, w * 1.1, 2.2, (*PURPLE_DEEP, 255), 8)
    # A big bottle silhouette in the lower half, with a shine.
    bx, base, bh = w * 0.38, h * 0.965, h * 0.40
    _bottle_shape(d, bx, base, bh, (*PURPLE_DEEP, 235))
    _bottle_shape(d, bx, base - 10, bh - 20, (*PURPLE_LIGHT, 90))
    d.rounded_rectangle([bx - bh * 0.11, base - bh * 0.48, bx - bh * 0.07, base - bh * 0.12], radius=6, fill=(*LILAC, 150))
    # Bubbles rising out of the bottle.
    rnd = random.Random(11)
    for i in range(14):
        y = base - bh - 10 - i * h * 0.031 + rnd.uniform(-6, 6)
        x = bx + math.sin(i * 1.3) * w * 0.22 * min(1, i / 4) + rnd.uniform(-8, 8)
        _bubble(d, x, y, 6 + i * 1.4 + rnd.uniform(-2, 2), i)
    # Sparkles near the top.
    for (x, y, r) in ((0.22, 0.08, 18), (0.80, 0.13, 12), (0.30, 0.22, 9), (0.70, 0.04, 8), (0.84, 0.30, 7)):
        _sparkle(d, w * x, h * y, r * S / 2, (*CREAM, 235))
    # Vertical wordmark beside the bottle, reading bottom to top.
    txt = Image.new("RGBA", (int(h * 0.40), 64), (0, 0, 0, 0))
    td = ImageDraw.Draw(txt)
    size = 44
    while True:
        f = _font("segoescb.ttf", size)
        bb = td.textbbox((0, 0), "NaileCola", font=f)
        if bb[2] - bb[0] <= txt.width * 0.95 or size < 12:
            break
        size -= 2
    td.text(((txt.width - (bb[2] - bb[0])) / 2 - bb[0], (txt.height - (bb[3] - bb[1])) / 2 - bb[1]), "NaileCola",
            font=f, fill=(*CREAM, 240))
    txt = txt.rotate(90, expand=True)
    im.alpha_composite(txt, (int(w * 0.80 - txt.width / 2), int(h * 0.965 - txt.height)))
    # Trim along the edges.
    d.rectangle([0, 0, w - 1, 5], fill=(*PURPLE_DEEP, 255))
    d.rectangle([0, h - 6, w - 1, h - 1], fill=(*PURPLE_DEEP, 255))
    im = im.resize((64, 128), Image.LANCZOS)
    im.save(path)


def make_header(path):
    """Header sign, 192x64: NaileCola script over a wave, bubbles at both ends. Drawn 4x and scaled down."""
    S = 4
    w, h = 192 * S, 64 * S
    im = _gradient(w, h, PURPLE, PURPLE_DEEP)
    d = ImageDraw.Draw(im, "RGBA")
    # Soft glow behind the lettering.
    glow = Image.new("RGBA", (w, h), (0, 0, 0, 0))
    ImageDraw.Draw(glow).ellipse([w * 0.12, h * 0.12, w * 0.88, h * 0.92], fill=(*PURPLE_LIGHT, 150))
    im.alpha_composite(glow.filter(ImageFilter.GaussianBlur(40)))
    _wave(d, w, h * 0.80, 10, w * 0.55, 1.0, (*LILAC, 230), 14)
    _wave(d, w, h * 0.80 + 18, 8, w * 0.55, 1.6, (*CREAM, 120), 5)
    text = "NaileCola"
    size = int(h * 0.56)
    while True:
        f = _font("segoescb.ttf", size)
        bb = d.textbbox((0, 0), text, font=f)
        if bb[2] - bb[0] <= w * 0.76 or size < 20:
            break
        size -= 4
    tw, th = bb[2] - bb[0], bb[3] - bb[1]
    tx, ty = (w - tw) / 2 - bb[0], (h * 0.80 - th) / 2 - bb[1] + h * 0.02
    d.text((tx + 7, ty + 8), text, font=f, fill=(*PURPLE_DEEP, 220))
    d.text((tx, ty), text, font=f, fill=CREAM, stroke_width=3, stroke_fill=(*LILAC, 255))
    for side in (0, 1):
        for i, (dx, dy, r) in enumerate(((0.045, 0.30, 16), (0.075, 0.62, 10), (0.035, 0.75, 7), (0.085, 0.20, 6))):
            x = w * (dx if side == 0 else 1 - dx)
            _bubble(d, x, h * dy, r, i)
    d.rectangle([0, 0, w - 1, 9], fill=(*LILAC, 255))
    d.rectangle([0, h - 10, w - 1, h - 1], fill=(*LILAC, 255))
    im = im.resize((192, 64), Image.LANCZOS)
    im.save(path)


def _solid(path, rgb, noise=3, seed=1, size=16):
    rnd = random.Random(seed)
    im = Image.new("RGBA", (size, size))
    px = im.load()
    for y in range(size):
        for x in range(size):
            n = rnd.uniform(-noise, noise)
            px[x, y] = tuple(max(0, min(255, int(c + n))) for c in rgb) + (255,)
    im.save(path)


def make_textures(folder):
    os.makedirs(folder, exist_ok=True)
    make_side(os.path.join(folder, "fridge_side.png"))
    make_header(os.path.join(folder, "fridge_header.png"))
    _solid(os.path.join(folder, "fridge_paint.png"), PURPLE, noise=4, seed=3, size=32)
    _solid(os.path.join(folder, "fridge_inside.png"), (232, 234, 240), noise=2, seed=4, size=32)
    # Plinth grille: dark louvres.
    im = Image.new("RGBA", (32, 32), (28, 26, 32, 255))
    d = ImageDraw.Draw(im)
    for y in range(4, 30, 4):
        d.rectangle([2, y, 29, y + 1], fill=(8, 8, 10, 255))
    im.save(os.path.join(folder, "fridge_grille.png"))
    # Glass: pale blue, mostly clear, with two diagonal reflections.
    im = Image.new("RGBA", (32, 32))
    px = im.load()
    for y in range(32):
        for x in range(32):
            k = (x + (31 - y)) % 32
            a = 34
            if 4 <= k <= 7:
                a = 92
            elif k == 10:
                a = 70
            px[x, y] = (214, 234, 246, a)
    im.save(os.path.join(folder, "fridge_glass.png"))
    for name, rgb in DRINK_COLOURS.items():
        _solid(os.path.join(folder, name + ".png"), rgb, noise=2, seed=len(name))


DRINK_COLOURS = {
    "fridge_d_purple": (106, 44, 154),
    "fridge_d_band": (244, 238, 250),
    "fridge_d_silver": (201, 205, 211),
    "fridge_d_cola": (58, 26, 14),
    "fridge_d_orange": (240, 138, 28),
    "fridge_d_green": (124, 194, 66),
    "fridge_d_red": (210, 48, 72),
    "fridge_d_blue": (47, 111, 216),
}


# ---------------------------------------------------------------------------------------------- meshes

def _face_x(m, mat, x, z0, z1, y0, y1, outward):
    """Vertical face at x, uv 0..1 over the face, upright and read from outside."""
    if outward < 0:
        m.quad(mat, (x, y0, z0), (x, y0, z1), (x, y1, z1), (x, y1, z0), (-1, 0, 0), ((0, 0), (1, 0), (1, 1), (0, 1)))
    else:
        m.quad(mat, (x, y0, z1), (x, y0, z0), (x, y1, z0), (x, y1, z1), (1, 0, 0), ((0, 0), (1, 0), (1, 1), (0, 1)))


def _front(m, mat, x0, x1, y0, y1, z):
    """Face looking at -z, uv 0..1: seen from the front, +x is on the left."""
    m.quad(mat, (x1, y0, z), (x0, y0, z), (x0, y1, z), (x1, y1, z), (0, 0, -1), ((0, 0), (1, 0), (1, 1), (0, 1)))


def _shelf(m, y):
    """Chrome wire shelf whose top is at y, with a white price strip on the front."""
    t = 0.010
    m.box("chrome", IX0, y - t, 0.112, IX1, y, 0.124)
    m.box("chrome", IX0, y - t, BACK - 0.014, IX1, y, BACK - 0.002)
    for x in (IX0, IX1 - 0.010):
        m.box("chrome", x, y - t, 0.124, x + 0.010, y, BACK - 0.014, faces="nsewu")
    n = 13
    for i in range(1, n):
        x = IX0 + (IX1 - IX0) * i / n
        m.box("chrome", x - 0.0035, y - 0.007, 0.124, x + 0.0035, y - 0.0005, BACK - 0.014, faces="ewu")
    m.box("white", IX0 + 0.01, y - 0.034, 0.108, IX1 - 0.01, y - t, 0.116, faces="nu")


def cabinet():
    m = Mesh()
    P = "fridge_paint"
    # Side walls: printed outside, painted edges, white inside.
    m.box(P, X0, 0, Z0, IX0, TOP, Z1, faces="nsud")
    m.box(P, IX1, 0, Z0, X1, TOP, Z1, faces="nsud")
    _face_x(m, "fridge_side", X0, Z0, Z1, 0, TOP, -1)
    _face_x(m, "fridge_side", X1, Z0, Z1, 0, TOP, 1)
    m.box("fridge_inside", IX0, PLINTH, Z0, IX0 + 0.001, CEILING, BACK, faces="e")
    m.box("fridge_inside", IX1 - 0.001, PLINTH, Z0, IX1, CEILING, BACK, faces="w")
    # Back and top.
    m.box(P, IX0, 0, BACK, IX1, TOP, Z1, faces="su")
    m.box("fridge_inside", IX0, PLINTH, BACK - 0.001, IX1, CEILING, BACK, faces="n")
    m.box(P, IX0, TOP - 0.045, Z0, IX1, TOP, BACK, faces="un")
    # Header sign box, protruding a little; its face is drawn again, lit, by the renderer.
    m.box(P, HEAD_X0, DOOR_TOP, HEAD_Z, HEAD_X1, TOP - 0.045, Z0 + 0.04, faces="dewu")
    _front(m, "fridge_header", HEAD_X0, HEAD_X1, HEAD_Y0, HEAD_Y1, HEAD_Z)
    m.box("chrome", HEAD_X0, DOOR_TOP, HEAD_Z - 0.002, HEAD_X1, HEAD_Y0, HEAD_Z + 0.01, faces="nd")
    # Ceiling of the cooled space.
    m.box("fridge_inside", IX0, CEILING, DOOR_Z1, IX1, DOOR_TOP, BACK, faces="d")
    # Plinth with a grille, and the floor.
    m.box("black", IX0, 0, Z0 + 0.015, IX1, PLINTH, BACK, faces="nu")
    _front(m, "fridge_grille", IX0 + 0.03, IX1 - 0.03, 0.02, PLINTH - 0.02, Z0 + 0.014)
    m.box("fridge_inside", IX0, PLINTH, DOOR_Z1, IX1, SHELVES[0], BACK, faces="un")
    # Door frame.
    B = "black"
    m.box(B, IX0, PLINTH, DOOR_Z0, IX0 + FRAME, DOOR_TOP, DOOR_Z1)
    m.box(B, IX1 - FRAME, PLINTH, DOOR_Z0, IX1, DOOR_TOP, DOOR_Z1)
    m.box(B, IX0 + FRAME, PLINTH, DOOR_Z0, IX1 - FRAME, PLINTH + FRAME, DOOR_Z1, faces="nsu")
    m.box(B, IX0 + FRAME, DOOR_TOP - FRAME, DOOR_Z0, IX1 - FRAME, DOOR_TOP, DOOR_Z1, faces="nsd")
    # A purple stripe along the bottom rail.
    m.box(P, IX0 + FRAME, PLINTH + 0.012, DOOR_Z0 - 0.002, IX1 - FRAME, PLINTH + 0.030, DOOR_Z0, faces="nud")
    # Hinges on the viewer's left (+x), long handle on the right (-x).
    for y in (PLINTH + 0.01, DOOR_TOP - 0.04):
        m.box("chrome", IX1 - 0.03, y, DOOR_Z0 - 0.01, IX1 + 0.004, y + 0.03, DOOR_Z0 + 0.01)
    hx0, hx1 = IX0 + 0.012, IX0 + 0.030
    m.box("chrome", hx0, 0.72, 0.022, hx1, 1.34, 0.036)
    for y in (0.74, 1.30):
        m.box("chrome", hx0 + 0.003, y, 0.036, hx1 - 0.003, y + 0.02, DOOR_Z0, faces="ewud")
    for y in SHELVES[1:]:
        _shelf(m, y)
    # LED strips (drawn lit by the renderer in game; here for the item).
    return m


def glass():
    m = Mesh()
    _front(m, "fridge_glass", IX0 + FRAME, IX1 - FRAME, PLINTH + FRAME, DOOR_TOP - FRAME, GLASS_Z)
    return m


def item_model():
    """Cabinet plus a fixed, lively set of drinks for the inventory icon."""
    m = cabinet()
    rows = [
        (SHELVES[0], 0.047, 0.24, ["fridge_d_cola", "fridge_d_cola", "fridge_d_orange", "fridge_d_orange", "fridge_d_green", "fridge_d_green", "fridge_d_cola"]),
        (SHELVES[1], 0.033, 0.122, ["fridge_d_purple"] * 6 + ["fridge_d_red"] * 5),
        (SHELVES[2], 0.036, 0.19, ["fridge_d_cola"] * 5 + ["fridge_d_blue"] * 5),
        (SHELVES[3], 0.033, 0.122, ["fridge_d_orange"] * 4 + ["fridge_d_purple"] * 4 + ["fridge_d_green"] * 3),
        (SHELVES[4], 0.0275, 0.155, ["fridge_d_blue"] * 6 + ["fridge_d_red"] * 7),
    ]
    for y, r, h, mats in rows:
        x = IX0 + 0.008
        z = 0.12 + 0.02 + r
        for mat in mats:
            if x + 2 * r > IX1 - 0.004:
                break
            cx = x + r
            m.cylinder(mat, r, y, y + h * 0.42, cx=cx, cz=z, segs=6, caps=False)
            m.cylinder("fridge_d_band", r, y + h * 0.42, y + h * 0.62, cx=cx, cz=z, segs=6, caps=False)
            m.cylinder(mat, r, y + h * 0.62, y + h * 0.9, cx=cx, cz=z, segs=6, caps=False)
            m.cylinder("fridge_d_silver", r * 0.6 if h > 0.17 else r, y + h * 0.9, y + h, cx=cx, cz=z, segs=6)
            x += 2 * r + 0.005
    return m


# ---------------------------------------------------------------------------------------------- export

def _json(path, obj):
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump(obj, f, indent=2)
        f.write("\n")


def export():
    tex_folder = os.path.join(ASSETS, "textures", "block", "props")
    make_textures(tex_folder)
    cab = cabinet()
    write_model(cab, "drinks_fridge", ASSETS, {k: TEX + k for k in cab.groups}, particle=TEX + "fridge_paint")
    gl = glass()
    write_model(gl, "drinks_fridge_glass", ASSETS, {k: TEX + k for k in gl.groups}, particle=TEX + "fridge_paint",
                render_type="minecraft:translucent")
    it = item_model()
    write_model(it, "drinks_fridge_item", ASSETS, {k: TEX + k for k in it.groups}, particle=TEX + "fridge_paint")
    # Only the item model with drinks is an item.
    items = os.path.join(ASSETS, "models", "item")
    for n in ("drinks_fridge_glass",):
        p = os.path.join(items, n + ".json")
        if os.path.exists(p):
            os.remove(p)
    os.replace(os.path.join(items, "drinks_fridge_item.json"), os.path.join(items, "drinks_fridge.json"))
    parts = []
    for f, y in {"north": 0, "east": 90, "south": 180, "west": 270}.items():
        for name in ("drinks_fridge", "drinks_fridge_glass"):
            apply = {"model": "stagetents:block/props/" + name}
            if y:
                apply["y"] = y
            parts.append({"when": {"facing": f}, "apply": apply})
    _json(os.path.join(ASSETS, "blockstates", "drinks_fridge.json"), {"multipart": parts})
    return cab.tri_count(), it.tri_count()


if __name__ == "__main__":
    print("drinks_fridge tris (block, item):", export())
