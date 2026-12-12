"""Extract Mildew Forest's two walkers, including the outer leg tracks."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, placement, tagged, visual_definitions
from prepare_combat_hitboxes import matrix, placements
from prepare_stage5_boss import FactoryPoses, flash_tracks, pack, render


def offset(sprites, *path):
    """Sum the translation-only registrations along a nested display-list path."""
    x = y = 0
    for clip, depth, frame in path:
        sx, b, c, sy, tx, ty = placements(sprites[clip], depth)[frame - 1].matrix
        if (sx, b, c, sy) != (1, 0, 0, 1):
            raise ValueError(f"Non-translation at {clip}/{depth}")
        x += tx
        y += ty
    return [x / 20, y / 20]


def walk(sprites):
    # The motion data already moves the live hull. Register each leg relative to it.
    poses = {}
    tracks = {}
    for actor, depth, leg, hull in ((142, 1, 119, 138), (319, 3, 317, 318)):
        layers = [placements(sprites[actor], depth + i * 6) for i in range(5)]
        frames = []
        for *limbs, body in zip(*layers):
            if body.symbol != hull or any(p.symbol != leg for p in limbs):
                raise ValueError(f"Walker {actor} changed display list")
            sx, b, c, sy, x, y = body.matrix
            if (sx, b, c) != (1, 0, 0):
                raise ValueError("Unexpected hull transform")
            row = [sy]
            for limb in limbs:
                a, b, c, d, tx, ty = limb.matrix
                row.extend((a, b, c, d, (tx - x) / 20, (ty - y) / 20))
            frames.append(poses.setdefault(tuple(row), len(poses)))
        tracks[actor] = frames
    return list(poses), tracks


def leg_fade(tags):
    alpha = []
    value = 1
    for tag in tags:
        if tag.get("type") == "ShowFrameTag":
            alpha.append(value)
        if tag.get("depth") == "3" and tag.find("colorTransform") is not None:
            value = int(tag.find("colorTransform").get("alphaMultTerm")) / 256
    return alpha


def smoke(tags, symbol):
    """Keep the moving particles as placements so the atlas needs only one tile."""
    display = {}
    frames = []
    for tag in tags:
        kind = tag.get("type")
        depth = int(tag.get("depth", 0))
        if kind == "ShowFrameTag":
            frames.append([v for d in sorted(display) for v in display[d]])
        elif kind == "RemoveObject2Tag":
            del display[depth]
        elif kind == "PlaceObject2Tag":
            if int(tag.get("characterId", symbol)) != symbol:
                raise ValueError("Unexpected smoke particle")
            sx, b, c, sy, x, y = matrix(tag.find("matrix"))
            if b or c or sx != sy:
                raise ValueError("Unexpected smoke transform")
            color = tag.find("colorTransform")
            alpha = 1 if color is None else int(color.get("alphaMultTerm", 256)) / 256
            display[depth] = (x / 20, y / 20, sx, alpha)
    return frames


def tile(art, symbol):
    sprite = art.alias
    art.alias += 1
    art.definitions.append((39, struct.pack("<HH", sprite, 1) + placement(symbol, 0, 0) + tagged(1) + tagged(0)))
    return sprite


def shell(art, controller, damaged, hit, light=None):
    # 132 holds the stationary base and the rotating gun at different depths.
    if light is None:
        part = art.pose(132, 1, {1})
    else:
        lens = art.pose(127, light)
        gun = art.pose(128, 1, replace=(127, lens))
        head = art.pose(131, 1, replace=(128, gun))
        part = art.pose(132, 1, {5}, replace=(131, head))
    health = art.pose(134, 3 if hit else 1, {3}, replace=(132, part))
    return art.pose(controller, 4 if damaged else 1, {5}, replace=(134, health))


def pose_groups(art):
    groups = {"shaft": [113], "foot": [art.pose(leg, 1, {5}) for leg in (119, 317)],
              "base": [], "turret": [],
              "smoke": [tile(art, 17), tile(art, 121)],
              "blast": [art.enlarged(129)], "core": [art.enlarged(109)]}
    for controller in (138, 318):
        for damaged in (False, True):
            for hit in (False, True):
                groups["base"].append(shell(art, controller, damaged, hit))
                groups["turret"].extend(shell(art, controller, damaged, hit, light) for light in (1, 11))
    return groups


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("This export applies to the supplied RaidenX revision")
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    art = FactoryPoses(visual_definitions(source))
    groups = pose_groups(art)
    with TemporaryDirectory(prefix="raidenx-walkers-") as directory:
        scratch = Path(directory)
        xml = scratch / "source.xml"
        checked_call(ffdec + ["-swf2xml", str(args.swf.resolve()), str(xml)])
        tags = ET.parse(xml).getroot().find("tags")
        stage = next(t for t in tags if t.get("name") == "lv1" and t.get("characterId") == "1346")
        stage_scale_y = matrix(stage.find("matrix"))[3]
        sprites = {int(n.get("spriteId")): n.find("subTags") for n in tags if n.get("spriteId")}
        poses, tracks = walk(sprites)
        rendered = render(ffdec, art, groups, scratch)
    pivots = {
        "shaft": offset(sprites, (119, 3, 1)),
        "foot": offset(sprites, (119, 5, 1), (118, 1, 1)),
        "turret": offset(sprites, (138, 5, 1), (134, 3, 1), (132, 5, 1)),
        "damage": offset(sprites, (138, 15, 4)),
        "wreck": offset(sprites, (138, 5, 1), (134, 3, 1), (132, 1, 1), (123, 3, 2)),
    }
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)
    atlas = pack(args.output, "walkers", rendered, path="gfx/stage1-boss.png")
    # Remove the offsets baked by the wrappers at the two independent rotation pivots.
    for name in ("foot", "turret"):
        x, y = pivots[name]
        for i, (left, top, w, h, px, py) in enumerate(atlas["frames"][name]):
            atlas["frames"][name][i] = [left, top, w, h, px + x * RASTER_SCALE, py + y * RASTER_SCALE]
    data = {
        "source_sha256": SOURCE_DIGEST, "stage_scale_y": stage_scale_y, "pixels_per_unit": RASTER_SCALE,
        "pivots": pivots,
        "lights": [int(p.symbol == 126) for p in placements(sprites[127], 1)],
        "atlas": atlas, "leg_fade": leg_fade(sprites[119]),
        "damage_smoke": smoke(sprites[135], 17), "wreck_smoke": smoke(sprites[122], 121),
        "gun_blast": flash_tracks(art, 131, {6: (129, "blast")}, 2, [(0, 51)])["blast"],
        "base_blast": flash_tracks(art, 138, {16: (109, "core"), 15: (129, "blast")},
                                   7, [(0, 12), (6, 33)]),
        "poses": poses, "tracks": tracks,
    }
    (args.output / "stage1-boss-manifest.json").write_text(json.dumps(data, separators=(",", ":")) + "\n",
                                                           encoding="utf-8")


if __name__ == "__main__":
    main()
