"""Bake the folded Opus 4200 into the Immersive Vehicles trailer model.

The mesh is the same geometry as the placed stage, packed on its wheels (fold = 1).
Immersive Vehicles uses one texture, so the stage materials are packed into an atlas.
The drawbar points toward +Z, which is the hitch end in Immersive Vehicles.
"""
import json
import math
import struct
from pathlib import Path

from PIL import Image

ROOT = Path(__file__).resolve().parents[2]
ASSETS = ROOT / "src" / "main" / "resources" / "assets" / "stagetents"
MESH = ASSETS / "models" / "structure" / "opus_4200.mesh"
TEX = ASSETS / "textures" / "block" / "props"
OUT_OBJ = ASSETS / "objmodels" / "vehicles" / "stage_trailer.obj"
OUT_PNG = ASSETS / "textures" / "vehicles" / "stage_trailer.png"
VEHICLE = ASSETS / "jsondefs" / "vehicles" / "stage_trailer.json"

MATERIALS = ["galvanised", "metal", "chrome", "black", "rubber", "stage_canvas",
             "stage_drape", "stage_deck", "tread", "red", "orange", "stage_label"]
# Same multiply tint the stage renderer applies: red shell, black lining.
TINT = {5: (0xB0, 0x2E, 0x26), 6: (0x24, 0x26, 0x2A)}
CELL = 64
COLS = 4

BODY, WING_POS, WING_NEG, ROOF, AWNING_POS, AWNING_NEG = range(6)
FACADE, CURTAIN, STAIRS, JACK, JACK_POS, JACK_NEG, POST, STRUT = range(6, 14)
DROP = 5.20


def rot_z(v, cx, cy, degrees):
    rad = math.radians(degrees)
    c, s = math.cos(rad), math.sin(rad)
    x, y = v[0] - cx, v[1] - cy
    v[0] = cx + x * c - y * s
    v[1] = cy + x * s + y * c
    nx, ny = v[5], v[6]
    v[5] = nx * c - ny * s
    v[6] = nx * s + ny * c


def tuck(quad):
    for v in quad:
        if v[0] > 2.50:
            v[0] = 2.50
        elif v[0] < -2.50:
            v[0] = -2.50


def seat(quad):
    for v in quad:
        if v[1] > 6.02:
            v[1] = 6.02


def fold(quad, part):
    """Exact packed pose. Mirrors StageFold.apply at t = 1."""
    if part == BODY:
        return
    if part in (JACK, JACK_POS, JACK_NEG):
        for v in quad:
            v[1] += (1.65 - v[1]) * 0.82
    if part == JACK_POS:
        for v in quad:
            rot_z(v, 2.50, 1.84, 90)
    elif part == JACK_NEG:
        for v in quad:
            rot_z(v, -2.50, 1.84, -90)
    elif part == WING_POS:
        for v in quad:
            rot_z(v, 2.50, 1.84, 90)
        tuck(quad)
    elif part == WING_NEG:
        for v in quad:
            rot_z(v, -2.50, 1.84, -90)
        tuck(quad)
    elif part == STAIRS:
        for v in quad:
            rot_z(v, -6.60, 1.76, -85)
            v[0] += 6.0
    elif part == CURTAIN:
        for v in quad:
            if v[0] > 2.35:
                v[0] = 2.35
            elif v[0] < -2.35:
                v[0] = -2.35
            if v[1] > 2.05:
                v[1] = 2.05
    elif part == FACADE:
        for v in quad:
            rot_z(v, 6.20, 2.04, 90)
            v[0] += 2.20 - v[0]
            if v[1] > 2.20:
                v[1] = 2.05
    elif part == AWNING_POS:
        for v in quad:
            rot_z(v, 2.44, 11.28, 180)
            v[1] -= DROP
        seat(quad)
    elif part == AWNING_NEG:
        for v in quad:
            rot_z(v, -2.44, 11.28, -180)
            v[1] -= DROP
        seat(quad)
    elif part == ROOF:
        for v in quad:
            v[1] -= DROP
    elif part == POST:
        base, span = 1.64, 10.86 - 1.64
        shrink = DROP / span
        for v in quad:
            v[1] = base + (v[1] - base) * (1.0 - shrink)
    elif part == STRUT:
        cx = (quad[0][0] + quad[1][0] + quad[2][0]) / 3.0
        cz = (quad[0][2] + quad[1][2] + quad[2][2]) / 3.0
        for v in quad:
            v[0], v[1], v[2] = cx, 1.15, cz
    if part not in (STRUT, CURTAIN, FACADE):
        tuck(quad)
        seat(quad)


def load():
    data = MESH.read_bytes()
    header, count = struct.unpack_from(">II", data, 0)
    if header != 0x53544733:
        raise SystemExit(f"unexpected mesh header {header:#x}")
    pos = 8
    tris = []
    for _ in range(count):
        mat, part = struct.unpack_from(">BB", data, pos)
        pos += 2
        quad = []
        for _v in range(4):
            quad.append(list(struct.unpack_from(">8f", data, pos)))
            pos += 32
        fold(quad, part)
        tris.append((mat, quad[:3]))
    return tris


def atlas():
    image = Image.new("RGBA", (COLS * CELL, COLS * CELL), (0, 0, 0, 255))
    for index, name in enumerate(MATERIALS):
        tile = Image.open(TEX / f"{name}.png").convert("RGBA").resize((CELL, CELL))
        tint = TINT.get(index)
        if tint:
            px = tile.load()
            for y in range(CELL):
                for x in range(CELL):
                    r, g, b, a = px[x, y]
                    px[x, y] = (r * tint[0] // 255, g * tint[1] // 255, b * tint[2] // 255, a)
        col, row = index % COLS, index // COLS
        image.paste(tile, (col * CELL, row * CELL))
    image.save(OUT_PNG)


def uv_of(u, v, mat):
    # v = 0 is the top of the material, which is what Immersive Vehicles stores after its flip.
    col, row = mat % COLS, mat // COLS
    return (col + (u % 1.0)) / COLS, (row + (v % 1.0)) / COLS


def write_obj(tris):
    verts = {}
    faces = []
    order = []

    def vid(p, n, uv):
        key = tuple(round(x, 4) for x in (*p, *n, *uv))
        got = verts.get(key)
        if got:
            return got
        verts[key] = len(order) + 1
        order.append((p, n, uv))
        return verts[key]

    for mat, tri in tris:
        ids = []
        for v in tri:
            # Mirror Z so the drawbar, at negative Z on the stage, points at the hitch (+Z).
            p = (v[0], v[1], -v[2])
            n = (v[5], v[6], -v[7])
            ids.append(vid(p, n, uv_of(v[3], v[4], mat)))
        # The mirror reverses winding. Flip it back so the shell faces outward.
        faces.append((ids[0], ids[2], ids[1]))
    lines = ["# Opus 4200, folded on its wheels", "o opus"]
    lines += [f"v {p[0]:.4f} {p[1]:.4f} {p[2]:.4f}" for p, _n, _uv in order]
    lines += [f"vt {uv[0]:.5f} {uv[1]:.5f}" for _p, _n, uv in order]
    lines += [f"vn {n[0]:.4f} {n[1]:.4f} {n[2]:.4f}" for _p, n, _uv in order]
    lines += [f"f {a}/{a}/{a} {b}/{b}/{b} {c}/{c}/{c}" for a, b, c in faces]
    OUT_OBJ.write_text("\n".join(lines) + "\n", encoding="utf-8")
    xs = [p[0] for p, _n, _uv in order]
    ys = [p[1] for p, _n, _uv in order]
    zs = [p[2] for p, _n, _uv in order]
    return (min(xs), max(xs)), (min(ys), max(ys)), (min(zs), max(zs)), len(faces)


def main():
    tris = load()
    atlas()
    (x0, x1), (y0, y1), (z0, z1), faces = write_obj(tris)
    print(f"faces {faces}")
    print(f"x {x0:.2f} {x1:.2f}")
    print(f"y {y0:.2f} {y1:.2f}")
    print(f"z {z0:.2f} {z1:.2f}")
    vehicle = json.loads(VEHICLE.read_text(encoding="utf-8"))
    vehicle["general"]["name"] = "Opus 4200"
    vehicle["general"]["description"] = "Opus 4200 repliée sur ses roues. S'attelle avec un crochet tow_bumper ou tow_bumper_heavy."
    vehicle["definitions"][0]["name"] = "Opus 4200"
    vehicle["definitions"][0]["description"] = "La scène repliée. Le timon est à l'avant."
    # Axles from the stage model (x = ±1.32, y = 0.38, z = ±0.67), scaled by 2, then Z mirrored.
    road = (1.32 * 2, 0.38 * 2, 0.67 * 2)
    jockey = (0.30 * 2, 0.14 * 2, -(-5.48 * 2))
    wheels = []
    for x, z, mirror, side in (
        (road[0], -road[2], False, "rear_left"),
        (-road[0], -road[2], True, "rear_right"),
        (road[0], road[2], False, None),
        (-road[0], road[2], True, None),
    ):
        slot = {
            "pos": [round(x, 3), round(road[1], 3), round(z, 3)],
            "isPermanent": True,
            "minValue": 0.7,
            "maxValue": 0.9,
            "defaultPart": "stagetents:stage_wheel",
            "types": ["ground_wheel"],
        }
        if mirror:
            slot["rot"] = [0.0, 180.0, 0.0]
            slot["isMirrored"] = True
        if side:
            slot["groundDevicePosition"] = side
        wheels.append(slot)
    wheels.append({
        "pos": [round(jockey[0], 3), round(jockey[1], 3), round(jockey[2], 3)],
        "groundDevicePosition": "front_center",
        "isPermanent": True,
        "minValue": 0.7,
        "maxValue": 0.9,
        "defaultPart": "stagetents:stage_jockey",
        "types": ["ground_wheel"],
    })
    vehicle["parts"] = wheels
    # Width is applied on both X and Z, so the long body is a row of boxes and the tongue stays narrow.
    # Strut specks sit far outside the box; the real shell and tyres stay inside ±3.6.
    body_w = 7.2
    body_h = round(y1 - min(y0, 0) + 0.15, 2)
    boxes = []
    z = z0 + body_w / 2
    while z < 8.2:
        boxes.append({"pos": [0.0, round(body_h / 2, 2), round(z, 2)], "width": body_w, "height": body_h})
        z += body_w * 0.85
    tongue = z
    while tongue < z1:
        boxes.append({"pos": [0.0, 0.7, round(tongue, 2)], "width": 0.7, "height": 0.9})
        tongue += 0.6
    vehicle["collisionGroups"] = [{
        "collisionTypes": ["block", "entity", "vehicle", "attack", "click"],
        "collisions": boxes,
    }]
    hitch_z = round(z1 - 0.05, 2)
    vehicle["connectionGroups"] = [{
        "groupName": "HOOKUP",
        "isHookup": True,
        "connections": [
            {"type": "tow_bumper", "pos": [0.0, 1.00, hitch_z], "distance": 2.5},
            {"type": "tow_bumper_heavy", "pos": [0.05, 1.12, hitch_z], "distance": 2.5},
        ],
    }]
    VEHICLE.write_text(json.dumps(vehicle, indent=2, ensure_ascii=False) + "\n", encoding="utf-8")
    print("hitch", hitch_z, "boxes", len(boxes))


if __name__ == "__main__":
    main()
