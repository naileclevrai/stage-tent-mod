"""Closed stage trailer for Immersive Vehicles.

Writes the OBJ models and textures into the mod assets. Immersive Vehicles
reads them only when that mod is installed. The stage mod does not import it.
"""
import struct
import zlib
from pathlib import Path

ROOT = Path(__file__).resolve().parents[2] / "src" / "main" / "resources" / "assets" / "stagetents"

# IV flips V, so v=0 here is the top row of the PNG.
BODY = (0.00, 0.00, 0.50, 0.50)
CHASSIS = (0.50, 0.00, 1.00, 0.50)
TONGUE = (0.00, 0.50, 0.50, 1.00)
AMBER = (0.50, 0.50, 1.00, 1.00)


class Obj:
    def __init__(self):
        self.v = []
        self.vt = []
        self.vn = []
        self.objects = []
        self._faces = None

    def begin(self, name):
        self._faces = []
        self.objects.append((name, self._faces))

    def _vert(self, p):
        self.v.append(p)
        return len(self.v)

    def _uv(self, u, v):
        self.vt.append((u, v))
        return len(self.vt)

    def _n(self, n):
        self.vn.append(n)
        return len(self.vn)

    def quad(self, corners, normal, uv):
        u0, v0, u1, v1 = uv
        ni = self._n(normal)
        uvs = ((u0, v1), (u1, v1), (u1, v0), (u0, v0))
        ids = []
        for corner, tex in zip(corners, uvs):
            ids.append((self._vert(corner), self._uv(*tex), ni))
        self._faces.append(ids)

    def box(self, x0, y0, z0, x1, y1, z1, uv):
        p = [
            (x0, y0, z0), (x1, y0, z0), (x1, y1, z0), (x0, y1, z0),
            (x0, y0, z1), (x1, y0, z1), (x1, y1, z1), (x0, y1, z1),
        ]
        faces = [
            ((3, 2, 6, 7), (0, 1, 0)),
            ((0, 4, 5, 1), (0, -1, 0)),
            ((1, 5, 6, 2), (1, 0, 0)),
            ((4, 0, 3, 7), (-1, 0, 0)),
            ((4, 7, 6, 5), (0, 0, 1)),
            ((0, 1, 2, 3), (0, 0, -1)),
        ]
        for idxs, normal in faces:
            self.quad([p[i] for i in idxs], normal, uv)

    def cylinder_x(self, radius, half_width, sides, uv):
        import math
        rings = []
        for x in (-half_width, half_width):
            ring = []
            for i in range(sides):
                a = math.tau * i / sides
                ring.append((x, math.sin(a), math.cos(a)))
            rings.append(ring)
        left = [(x, y * radius, z * radius) for x, y, z in rings[0]]
        right = [(x, y * radius, z * radius) for x, y, z in rings[1]]
        for i in range(sides):
            j = (i + 1) % sides
            ny = (rings[0][i][1] + rings[0][j][1]) * 0.5
            nz = (rings[0][i][2] + rings[0][j][2]) * 0.5
            length = math.hypot(ny, nz) or 1.0
            self.quad((left[i], right[i], right[j], left[j]), (0, ny / length, nz / length), uv)
        cx0 = self._vert((-half_width, 0, 0))
        cx1 = self._vert((half_width, 0, 0))
        n0 = self._n((-1, 0, 0))
        n1 = self._n((1, 0, 0))
        u0, v0, u1, v1 = uv
        uc, vc = (u0 + u1) / 2, (v0 + v1) / 2
        for i in range(sides):
            j = (i + 1) % sides
            a = self._vert(left[i])
            b = self._vert(left[j])
            ta = self._uv(u0, v1)
            tb = self._uv(u1, v1)
            tc = self._uv(uc, vc)
            self._faces.append(((b, tb, n0), (a, ta, n0), (cx0, tc, n0)))
            a = self._vert(right[i])
            b = self._vert(right[j])
            ta = self._uv(u0, v1)
            tb = self._uv(u1, v1)
            tc = self._uv(uc, vc)
            self._faces.append(((a, ta, n1), (b, tb, n1), (cx1, tc, n1)))

    def save(self, path):
        lines = ["# Stage Tents closed trailer"]
        lines += [f"v {p[0]:.5f} {p[1]:.5f} {p[2]:.5f}" for p in self.v]
        lines += [f"vt {t[0]:.5f} {t[1]:.5f}" for t in self.vt]
        lines += [f"vn {n[0]:.5f} {n[1]:.5f} {n[2]:.5f}" for n in self.vn]
        for name, faces in self.objects:
            lines.append(f"o {name}")
            for face in faces:
                lines.append("f " + " ".join(f"{a}/{b}/{c}" for a, b, c in face))
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text("\n".join(lines) + "\n", encoding="utf-8")


def png(path, width, height, pixel):
    raw = bytearray()
    for y in range(height):
        raw.append(0)
        for x in range(width):
            raw.extend(pixel(x, y))
    def chunk(tag, data):
        return struct.pack(">I", len(data)) + tag + data + struct.pack(">I", zlib.crc32(tag + data) & 0xFFFFFFFF)
    blob = b"\x89PNG\r\n\x1a\n"
    blob += chunk(b"IHDR", struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0))
    blob += chunk(b"IDAT", zlib.compress(bytes(raw), 9))
    blob += chunk(b"IEND", b"")
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(blob)


def solid(w, h, colors):
    """colors: list of (x, y, w, h, rgb) in image space, top-left origin."""
    def pixel(x, y):
        rgb = (40, 42, 46)
        for cx, cy, cw, ch, color in colors:
            if cx <= x < cx + cw and cy <= y < cy + ch:
                rgb = color
        return (*rgb, 255)
    return pixel


def _rect(x, y, w, h, color, px, py):
    return color if x <= px < x + w and y <= py < y + h else None


def trailer_icon(x, y):
    """Side view of the closed box, transparent outside the trailer."""
    body = _rect(3, 8, 20, 12, (186, 190, 196), x, y)
    stripe = _rect(3, 8, 20, 3, (214, 122, 36), x, y)
    door = _rect(18, 11, 4, 8, (150, 154, 160), x, y)
    tongue = _rect(23, 14, 7, 3, (70, 74, 80), x, y)
    hitch = _rect(28, 13, 3, 5, (40, 42, 46), x, y)
    wheel = None
    hub = None
    for cx in (8, 18):
        if (x - cx) ** 2 + (y - 22) ** 2 <= 16:
            wheel = (22, 22, 24)
        if (x - cx) ** 2 + (y - 22) ** 2 <= 4:
            hub = (170, 172, 176)
    rgb = hub or wheel or hitch or tongue or door or stripe or body
    return (*(rgb or (0, 0, 0)), 255 if rgb else 0)


def wheel_icon_px(x, y):
    dx, dy = x - 15.5, y - 15.5
    d = dx * dx + dy * dy
    if d > 144:
        return (0, 0, 0, 0)
    if d > 100:
        return (22, 22, 24, 255)
    if d > 36:
        return (48, 50, 54, 255)
    return (176, 178, 182, 255)


def trailer():
    model = Obj()
    model.begin("box")
    model.box(-1.15, 0.46, -2.35, 1.15, 2.20, 2.35, BODY)
    model.box(-1.20, 0.70, -2.48, 1.20, 0.92, -2.35, AMBER)
    model.begin("chassis")
    model.box(-0.62, 0.08, -2.15, -0.38, 0.46, 2.40, CHASSIS)
    model.box(0.38, 0.08, -2.15, 0.62, 0.46, 2.40, CHASSIS)
    model.box(-0.85, -0.06, -1.72, 0.85, 0.08, -1.48, CHASSIS)
    model.begin("tongue")
    model.box(-0.07, 0.46, 2.35, 0.07, 0.64, 5.20, TONGUE)
    model.box(-0.22, 0.40, 5.05, 0.22, 0.70, 5.32, TONGUE)
    model.save(ROOT / "objmodels" / "vehicles" / "stage_trailer.obj")

    wheel = Obj()
    wheel.begin("tire")
    wheel.cylinder_x(0.40, 0.12, 16, CHASSIS)
    wheel.save(ROOT / "objmodels" / "parts" / "stage_wheel.obj")

    png(ROOT / "textures" / "vehicles" / "stage_trailer.png", 64, 64, solid(64, 64, [
        (0, 0, 32, 32, (154, 158, 164)),
        (32, 0, 32, 32, (42, 45, 50)),
        (0, 32, 32, 32, (28, 28, 30)),
        (32, 32, 32, 32, (196, 112, 32)),
    ]))
    png(ROOT / "textures" / "parts" / "stage_wheel.png", 32, 32, solid(32, 32, [
        (0, 0, 32, 32, (28, 28, 30)),
    ]))
    icon = ROOT / "textures" / "item" / "stage_trailer.png"
    wheel_icon = ROOT / "textures" / "item" / "stage_wheel.png"
    png(ROOT / "textures" / "items" / "vehicles" / "stage_trailer.png", 32, 32, trailer_icon)
    png(icon, 32, 32, trailer_icon)
    png(ROOT / "textures" / "items" / "parts" / "stage_wheel.png", 32, 32, wheel_icon_px)
    png(wheel_icon, 32, 32, wheel_icon_px)


if __name__ == "__main__":
    trailer()
    print("wrote", ROOT)
