"""Generates the prop textures, OBJ models, item models and blockstates into the mod resources.

Run from anywhere: python tools/props/build.py
"""
import json
import os
import sys

sys.path.insert(0, os.path.dirname(__file__))
import icons  # noqa: E402
import props  # noqa: E402
import textures  # noqa: E402
from export import write_model, PINT_DISPLAY, set_item_display  # noqa: E402
from mesh import chain  # noqa: E402

# Real-world sizes read small next to a 1.8 block player: seats are scaled up around the block centre, more in
# width than in height so the seat stays at sitting height.
CHAIR_SCALE = (1.45, 1.2)
STOOL_SCALE = (1.2, 1.1)


def scaled(mesh, k):
    kh, kv = k
    return mesh.transformed(lambda p: (0.5 + (p[0] - 0.5) * kh, p[1] * kv, 0.5 + (p[2] - 0.5) * kh))

ROOT = os.path.abspath(os.path.join(os.path.dirname(__file__), "..", ".."))
ASSETS = os.path.join(ROOT, "src", "main", "resources", "assets", "stagetents")
TEX = "stagetents:block/props/"
FACINGS = {"north": 0, "east": 90, "south": 180, "west": 270}


def tex_map(*names):
    return {n: TEX + n for n in names}


ALL_TEX = None


def model(mesh, name, tinted=(), **kw):
    mats = list(mesh.groups)
    write_model(mesh, name, ASSETS, {m: TEX + m for m in mats}, tinted=tinted, **kw)
    return mesh.tri_count()


def blockstate(name, parts):
    path = os.path.join(ASSETS, "blockstates", name + ".json")
    with open(path, "w", encoding="utf-8", newline="\n") as f:
        json.dump({"multipart": parts}, f, indent=2)
        f.write("\n")


def water_cannon_states():
    """Skid only. The barrel is drawn by the block entity so it can pan as well as tilt."""
    parts = []
    for f, y in FACINGS.items():
        base = {"model": "stagetents:block/props/water_cannon_base"}
        if y:
            base["y"] = y
        parts.append({"when": {"facing": f}, "apply": base})
    return parts


def facing_parts(model_name, extra_when=None):
    parts = []
    for f, y in FACINGS.items():
        when = {"facing": f}
        if extra_when:
            when.update(extra_when)
        apply = {"model": "stagetents:block/props/" + model_name}
        if y:
            apply["y"] = y
        parts.append({"when": when, "apply": apply})
    return parts


def main():
    names = textures.make_all(os.path.join(ASSETS, "textures", "block", "props"))
    print("textures:", ", ".join(names))
    report = {}
    report["round_table"] = model(props.round_table(), "round_table", tinted=("cloth",))
    report["standing_table"] = model(props.standing_table(True), "standing_table", tinted=("cloth",))
    report["standing_table_bare"] = model(props.standing_table(False), "standing_table_bare")
    report["banquet_chair"] = model(scaled(props.banquet_chair(), CHAIR_SCALE), "banquet_chair", tinted=("cloth",))
    report["folding_chair"] = model(scaled(props.folding_chair(), CHAIR_SCALE), "folding_chair", tinted=("seat",))
    report["bar_stool"] = model(scaled(props.bar_stool(), STOOL_SCALE), "bar_stool", tinted=("cloth",))
    report["bar_counter"] = model(props.bar_counter_base(), "bar_counter", tinted=("cloth",))
    report["bar_counter_end_left"] = model(props.bar_counter_end(-1), "bar_counter_end_left")
    report["bar_counter_end_right"] = model(props.bar_counter_end(1), "bar_counter_end_right")
    report["bleacher"] = model(props.bleacher_base(), "bleacher", tinted=("seat",))
    report["bleacher_end_right"] = model(props.bleacher_end_right(), "bleacher_end_right")
    report["bleacher_end_left"] = model(props.bleacher_end_left(), "bleacher_end_left")
    report["bleacher_aisle"] = model(props.bleacher_aisle(), "bleacher_aisle")
    report["bleacher_support"] = model(props.bleacher_support(), "bleacher_support")
    report["crowd_barrier"] = model(props.crowd_barrier(), "crowd_barrier", gui_scale=0.3)
    report["stanchion"] = model(props.stanchion_base(), "stanchion")
    report["stanchion_rope_1"] = model(props.stanchion_rope(1), "stanchion_rope_1", tinted=("velvet",))
    report["stanchion_rope_2"] = model(props.stanchion_rope(2), "stanchion_rope_2", tinted=("velvet",))
    report["turnstile"] = model(props.turnstile_cabinet(), "turnstile", gui_scale=0.5)
    report["guide_rail"] = model(props.guide_rail(), "guide_rail")
    report["guide_rail_corner"] = model(props.guide_rail_corner(), "guide_rail_corner")
    report["shooting_gallery"] = model(props.shooting_gallery(), "shooting_gallery", gui_scale=0.22, gui_offset=(0, -1.5, 0))
    for level in range(1, 5):
        report[f"stage_deck_{level}"] = model(props.stage_deck(level), f"stage_deck_{level}", tinted=("velour",))
        report[f"stage_deck_{level}_end_left"] = model(props.stage_deck_end(level, -1), f"stage_deck_{level}_end_left", tinted=("velour",))
        report[f"stage_deck_{level}_end_right"] = model(props.stage_deck_end(level, 1), f"stage_deck_{level}_end_right", tinted=("velour",))
    report["stage_stairs"] = model(props.stage_stairs(), "stage_stairs", tinted=("paint",))
    report["stage_ramp"] = model(props.stage_ramp(), "stage_ramp", tinted=("paint",))
    for n, fn in (("stage_stairs", props.stage_stairs_rail), ("stage_ramp", props.stage_ramp_rail)):
        report[n + "_end_left"] = model(fn(-1), n + "_end_left")
        report[n + "_end_right"] = model(fn(1), n + "_end_right")
    report["cyclorama"] = model(props.cyclorama(), "cyclorama", tinted=("muslin",), gui_scale=0.28, gui_offset=(0, -1.2, 0))
    report["cyclorama_end_left"] = model(props.cyclorama_end(-1), "cyclorama_end_left", tinted=("muslin",))
    report["cyclorama_end_right"] = model(props.cyclorama_end(1), "cyclorama_end_right", tinted=("muslin",))
    for n, w, top in (("flight_case", 1, 0.80), ("flight_case_trunk", 2, 0.76), ("flight_case_tall", 1, 1.85),
                      ("flight_case_xl", 2, 1.62)):
        report[n] = model(props.flight_case(w, top), n, tinted=("paint",))
    report["generator"] = model(props.generator(), "generator", tinted=("paint",))
    report["light_tower"] = model(props.light_tower(), "light_tower", tinted=("paint",), gui_scale=0.34, gui_offset=(-0.35, -0.2, 0))
    report["light_tower_section"] = model(props.light_tower_section(), "light_tower_section")
    report["light_tower_yoke"] = model(props.light_tower_yoke(), "light_tower_yoke")
    report["light_tower_lamp"] = model(props.light_tower_lamp(), "light_tower_lamp")
    report["power_distro"] = model(props.power_distro(), "power_distro", gui_scale=0.42, gui_offset=(0, -0.15, 0))
    report["power_rack"] = model(props.power_rack(), "power_rack", tinted=("paint",), gui_scale=0.42, gui_offset=(0, -0.12, 0))
    report["wash_station"] = model(props.wash_station(), "wash_station", gui_scale=0.45, gui_offset=(0, -0.5, 0))
    report["patio_heater"] = model(props.patio_heater(False), "patio_heater", tinted=("paint",), gui_scale=0.20, gui_offset=(0, -1.6, 0))
    report["patio_heater_lit"] = model(props.patio_heater(True), "patio_heater_lit", tinted=("paint",), gui_scale=0.20, gui_offset=(0, -1.6, 0))
    report["plancha"] = model(props.plancha(False), "plancha", tinted=("paint",), gui_scale=0.55, gui_offset=(0, -0.15, 0))
    report["plancha_lit"] = model(props.plancha(True), "plancha_lit", tinted=("paint",), gui_scale=0.55, gui_offset=(0, -0.15, 0))
    report["menu_board"] = model(props.menu_board(), "menu_board", tinted=("paint",), gui_scale=0.72, gui_offset=(0, -0.05, 0))
    report["work_light"] = model(props.work_light(False), "work_light", gui_scale=0.8)
    report["work_light_lit"] = model(props.work_light(True), "work_light_lit", gui_scale=0.8)
    report["traffic_cone"] = model(props.traffic_cone(), "traffic_cone", gui_scale=0.9)
    report["extinguisher"] = model(props.extinguisher(), "extinguisher", gui_scale=1.05)
    report["dj_foot"] = model(props.dj_foot(), "dj_foot", gui_scale=1.0)
    report["sorting_bins"] = model(props.sorting_bins(), "sorting_bins", gui_scale=0.7)
    report["festoon"] = model(props.festoon(), "festoon", gui_scale=0.32, gui_offset=(0, -1.2, 0))
    report["beer_tap"] = model(props.beer_tap(), "beer_tap", gui_scale=0.7)
    report["beer_tap_bar"] = model(props.beer_tap(True), "beer_tap_bar", gui_scale=0.7)
    report["beer_keg"] = model(props.beer_keg(), "beer_keg", gui_scale=0.7)
    report["co2_cylinder"] = model(props.co2_cylinder(), "co2_cylinder", gui_scale=0.38, gui_offset=(0, -0.7, 0))
    report["beer_mug"] = model(props.beer_glass(False), "beer_mug", render_type="minecraft:translucent", gui_scale=0.9)
    report["beer"] = model(props.beer_glass(True), "beer", render_type="minecraft:translucent", gui_scale=0.9)
    set_item_display(ASSETS, "beer_mug", PINT_DISPLAY)
    set_item_display(ASSETS, "beer", PINT_DISPLAY)
    report["site_toilet"] = model(props.site_toilet(False), "site_toilet", tinted=("paint",), gui_scale=0.4, gui_offset=(0, -0.4, 0))
    report["site_toilet_open"] = model(props.site_toilet(True), "site_toilet_open", tinted=("paint",))
    report["site_fence"] = model(props.site_fence(), "site_fence", tinted=("scrim", "hem"))
    report["oriflamme"] = model(props.oriflamme(), "oriflamme", tinted=("cloth", "hem"))
    report["picnic_table"] = model(props.picnic_table(), "picnic_table", gui_scale=0.22, gui_offset=(-0.4, 0, 0))
    report["picnic_table_parasol"] = model(props.picnic_table_parasol(), "picnic_table_parasol", tinted=("cloth",), gui_scale=0.18, gui_offset=(-0.4, 0, 0))
    report["folding_table"] = model(props.folding_table(), "folding_table", gui_scale=0.26, gui_offset=(-0.7, -0.15, 0))
    report["water_cannon"] = model(props.water_cannon(), "water_cannon", tinted=("paint",), gui_scale=0.28, gui_offset=(-0.35, -0.15, 0))
    report["water_cannon_base"] = model(props.water_cannon_base(), "water_cannon_base", tinted=("paint",))
    for i, elev in enumerate(range(20, 75, 5)):
        report["water_cannon_barrel_%d" % i] = model(props.water_cannon_aimed(elev), "water_cannon_barrel_%d" % i, tinted=("paint",))

    # Models of the earlier fence ends are gone.
    for n in ("site_fence_end_left", "site_fence_end_right", "site_fence_joint", "site_fence_end"):
        for ext in (".obj", ".mtl", ".json"):
            p = os.path.join(ASSETS, "models", "block", "props", n + ext)
            if os.path.exists(p):
                os.remove(p)

    # The connecting parts are not items.
    extra_items = ["guide_rail_corner", "site_toilet_open", "site_fence_end_left", "site_fence_end_right", "site_fence_joint", "site_fence_end",
                   "water_cannon_base", "beer_tap_bar", "light_tower_section", "light_tower_yoke", "light_tower_lamp", "patio_heater_lit", "plancha_lit",
                   "work_light_lit",
                   "cyclorama_end_left", "cyclorama_end_right", "stage_stairs_end_left", "stage_stairs_end_right",
                   "stage_ramp_end_left", "stage_ramp_end_right"] + ["water_cannon_barrel_%d" % i for i in range(11)]
    for level in range(1, 5):
        extra_items += [f"stage_deck_{level}_end_left", f"stage_deck_{level}_end_right"]
        if level < 4:
            extra_items.append(f"stage_deck_{level}")
    for n in ("bar_counter_end_left", "bar_counter_end_right", "bleacher_end_right", "bleacher_end_left", "stanchion_rope_1",
              "stanchion_rope_2", "standing_table_bare", *extra_items):
        p = os.path.join(ASSETS, "models", "item", n + ".json")
        if os.path.exists(p):
            os.remove(p)

    one = lambda m: [{"apply": {"model": "stagetents:block/props/" + m}}]
    blockstate("round_table", one("round_table"))
    blockstate("standing_table", [
        {"when": {"cover": "true"}, "apply": {"model": "stagetents:block/props/standing_table"}},
        {"when": {"cover": "false"}, "apply": {"model": "stagetents:block/props/standing_table_bare"}}])
    blockstate("banquet_chair", facing_parts("banquet_chair"))
    blockstate("folding_chair", facing_parts("folding_chair"))
    blockstate("bar_stool", one("bar_stool"))
    blockstate("bar_counter", facing_parts("bar_counter") + facing_parts("bar_counter_end_left", {"left": "false"})
               + facing_parts("bar_counter_end_right", {"right": "false"}))
    blockstate("bleacher", facing_parts("bleacher") + facing_parts("bleacher_end_right", {"right": "false"})
               + facing_parts("bleacher_end_left", {"left": "false"}))
    blockstate("bleacher_aisle", facing_parts("bleacher_aisle") + facing_parts("bleacher_end_right", {"right": "false"})
               + facing_parts("bleacher_end_left", {"left": "false"}))
    blockstate("bleacher_support", facing_parts("bleacher_support"))
    blockstate("crowd_barrier", facing_parts("crowd_barrier"))
    blockstate("stanchion", one("stanchion") + [
        {"when": {"east": "1"}, "apply": {"model": "stagetents:block/props/stanchion_rope_1"}},
        {"when": {"east": "2"}, "apply": {"model": "stagetents:block/props/stanchion_rope_2"}},
        {"when": {"south": "1"}, "apply": {"model": "stagetents:block/props/stanchion_rope_1", "y": 90}},
        {"when": {"south": "2"}, "apply": {"model": "stagetents:block/props/stanchion_rope_2", "y": 90}}])
    blockstate("shooting_gallery", facing_parts("shooting_gallery"))
    blockstate("turnstile", facing_parts("turnstile"))
    blockstate("guide_rail", facing_parts("guide_rail", {"corner": "false"})
               + facing_parts("guide_rail_corner", {"corner": "true"}))
    deck_parts = []
    for level in range(1, 5):
        deck_parts += facing_parts(f"stage_deck_{level}", {"height": str(level)})
        deck_parts += facing_parts(f"stage_deck_{level}_end_left", {"height": str(level), "left": "false"})
        deck_parts += facing_parts(f"stage_deck_{level}_end_right", {"height": str(level), "right": "false"})
    blockstate("stage_deck", deck_parts)
    for n in ("stage_stairs", "stage_ramp"):
        blockstate(n, facing_parts(n) + facing_parts(n + "_end_left", {"left": "false"})
                   + facing_parts(n + "_end_right", {"right": "false"}))
    blockstate("cyclorama", facing_parts("cyclorama")
               + facing_parts("cyclorama_end_left", {"left": "false"})
               + facing_parts("cyclorama_end_right", {"right": "false"}))
    for n in ("flight_case", "flight_case_trunk", "flight_case_tall", "flight_case_xl"):
        blockstate(n, facing_parts(n))
    blockstate("generator", facing_parts("generator"))
    blockstate("light_tower", facing_parts("light_tower"))
    blockstate("power_distro", facing_parts("power_distro"))
    blockstate("power_rack", facing_parts("power_rack"))
    blockstate("wash_station", facing_parts("wash_station"))
    heater = []
    for flag, name in (("false", "patio_heater"), ("true", "patio_heater_lit")):
        heater += facing_parts(name, {"lit": flag})
    blockstate("patio_heater", heater)
    plancha = []
    for flag, name in (("false", "plancha"), ("true", "plancha_lit")):
        plancha += facing_parts(name, {"lit": flag})
    blockstate("plancha", plancha)
    blockstate("menu_board", facing_parts("menu_board"))
    work_light = []
    for flag, name in (("false", "work_light"), ("true", "work_light_lit")):
        work_light += facing_parts(name, {"lit": flag})
    blockstate("work_light", work_light)
    blockstate("traffic_cone", facing_parts("traffic_cone"))
    blockstate("extinguisher", facing_parts("extinguisher"))
    blockstate("sorting_bins", facing_parts("sorting_bins"))
    blockstate("festoon", one("festoon"))
    blockstate("beer_tap", facing_parts("beer_tap", {"bar": "false"}) + facing_parts("beer_tap_bar", {"bar": "true"}))
    blockstate("beer_keg", one("beer_keg"))
    blockstate("co2_cylinder", one("co2_cylinder"))
    blockstate("site_toilet", facing_parts("site_toilet", {"open": "false"}) + facing_parts("site_toilet_open", {"open": "true"}))
    blockstate("site_fence", facing_parts("site_fence"))
    blockstate("oriflamme", facing_parts("oriflamme"))
    picnic = []
    for flag, name in (("false", "picnic_table"), ("true", "picnic_table_parasol")):
        picnic += facing_parts(name, {"parasol": flag})
    blockstate("picnic_table", picnic)
    blockstate("water_cannon", water_cannon_states())
    # The inventory icon is the full-height deck; the height variants are not items.
    deck_item = os.path.join(ASSETS, "models", "item", "stage_deck_4.json")
    deck_icon = os.path.join(ASSETS, "models", "item", "stage_deck.json")
    if os.path.exists(deck_item):
        os.replace(deck_item, deck_icon)
    # Pixel sheets stay on disk for the tents and drapes. Block items keep the model model() just wrote.
    icons.write_all(ASSETS)
    # NaileCola drinks fridge: its own textures, models and blockstate.
    import fridge
    fridge.export()
    # Invisible collision cells of multi-block props.
    forms = ["full", "panel_x", "panel_z", "wall_x", "wall_z", "pole", "table_x", "table_z",
             "fold_x", "fold_z", "fold_end_x", "fold_end_z", "tower_x", "tower_z",
             "cannon_side_n", "cannon_side_e", "cannon_side_s", "cannon_side_w",
             "cannon_nose_n", "cannon_nose_e", "cannon_nose_s", "cannon_nose_w"]
    with open(os.path.join(ASSETS, "blockstates", "prop_part.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump({"variants": {f"form={form}": {"model": "stagetents:block/prop_part"} for form in forms}}, f, indent=2)
        f.write("\n")
    with open(os.path.join(ASSETS, "models", "block", "prop_part.json"), "w", encoding="utf-8", newline="\n") as f:
        json.dump({"textures": {"particle": TEX + "red"}}, f, indent=2)
        f.write("\n")

    # Old box-built furniture models are replaced by the OBJ ones.
    for n in ("round_table", "standing_table", "banquet_chair", "bar_counter", "bleacher"):
        p = os.path.join(ASSETS, "models", "block", n + ".json")
        if os.path.exists(p):
            os.remove(p)

    for k, v in report.items():
        print(f"{k:24s} {v:6d} triangles")


if __name__ == "__main__":
    main()
