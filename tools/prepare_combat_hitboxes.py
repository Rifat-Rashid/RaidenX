"""Register AVM1 hitTest clips against the simulation actor origins."""

import argparse
from dataclasses import dataclass
import json
from pathlib import Path
import re
import xml.etree.ElementTree as ET


ROOT = Path(__file__).resolve().parent.parent
JAVA_OUTPUT = ROOT / "core/src/main/java/com/genius/raidenx/sim/CombatHitboxes.java"
REPORT_OUTPUT = ROOT / "reverse_engineering/staging/combat-hitboxes.json"
SCRIPTS = ROOT / "reverse_engineering/actionscript/scripts"
IDENTITY = (1, 0, 0, 1, 0, 0)
TWIPS_PER_PIXEL = 20
# Registered against the current authored pose in the sprite 106 contact trace.
# See reverse_engineering/reference/stage1-combat/satellite-contact.md.
SATELLITE_LIVE_BOUNDS = (-29.25, -6.05, 28.75, 20.75)
TANK_LIVE_BOUNDS = (-11.2, -14.55, 10.8, 17.25)


@dataclass(frozen=True)
class Actor:
    name: str
    symbol: int
    outer_depth: int
    inner_depth: int
    collider_frame: int
    collider_depth: int
    stage: int = 0
    active: int = 1
    stage_layer: tuple[int, int, int] | None = None  # Root frame, depth, and sprite ID.


ACTORS = (
    Actor("BOMBER", 111, 1, 1, 2, 17),
    Actor("BOSS1A", 142, 25, 5, 2, 9, stage=1),
    Actor("BOX", 149, 3, 1, 2, 4),
    Actor("CONTAINER", 162, 3, 3, 2, 6),
    Actor("FLY", 169, 1, 3, 2, 4),
    Actor("FLY2", 170, 1, 3, 2, 4),
    Actor("GTANK", 179, 1, 3, 2, 8),
    Actor("MAGIC_BUSH", 183, 1, 1, 1, 4),
    Actor("SATELLITE", 190, 1, 1, 2, 7),
    Actor("SATELLITE1", 191, 1, 1, 2, 7),
    Actor("TANK", 198, 1, 3, 2, 10),
    Actor("TANK2", 203, 1, 3, 2, 10),
    Actor("TANK3", 206, 1, 3, 2, 10),
    Actor("TANK4", 209, 1, 3, 2, 10),
    Actor("TTANK", 216, 1, 3, 2, 7),
    Actor("BOSS1B", 319, 27, 5, 2, 9, stage=1),
    Actor("BOX2", 321, 1, 1, 2, 4),
    Actor("VULTURE_LEFT", 546, 1, 3, 2, 8, stage=2, active=6),
    Actor("VULTURE_RIGHT", 586, 1, 3, 2, 8, stage=2, active=6),
    Actor("AIRSHIP", 556, 1, 1, 2, 16, stage=2, active=11),
    Actor("RTANK", 566, 2, 3, 2, 9, stage=2, active=31),
    Actor("TURRET", 574, 3, 3, 1, 5, stage=2, active=1),
    Actor("FPLANE", 582, 1, 3, 2, 8, stage=2, active=11),
    Actor("TURRET2", 584, 3, 3, 1, 5, stage=2, active=1),
    Actor("TANK2Z", 585, 1, 3, 2, 10, stage=2, active=11),
    Actor("BOX3", 750, 1, 1, 2, 4, stage=2, active=1),
    Actor("FPLANE2", 583, 1, 3, 2, 8, stage=2, active=11),
    Actor("TGROUP", 608, 1, 3, 2, 11, stage=3, active=11),
    Actor("MTANK", 621, 1, 3, 1, 5, stage=3, active=31),
    Actor("TRACTOR", 627, 1, 3, 2, 6, stage=3, active=11),
    Actor("MOZ", 633, 1, 1, 2, 11, stage=3, active=11),
    Actor("STRUC", 639, 1, 1, 1, 5, stage=3, active=1),
    Actor("SUBMARINE", 708, 1, 3, 2, 9, stage=3, active=11),
    Actor("WTANK", 713, 1, 3, 2, 11, stage=3, active=11),
    Actor("WTANK2", 718, 1, 3, 2, 11, stage=3, active=11),
    Actor("WTANK2Z", 723, 1, 3, 2, 11, stage=3, active=11),
    Actor("WTANK3", 726, 1, 3, 2, 11, stage=3, active=11),
    Actor("WTANK4", 731, 1, 3, 2, 10, stage=3, active=11),
    Actor("WTANK5", 736, 1, 3, 2, 11, stage=3, active=11),
    Actor("BOAT", 744, 1, 3, 2, 7, stage=3, active=11),
    Actor("BOX4", 1027, 3, 1, 2, 4, stage=3, active=21),
    Actor("KAMI", 685, 1, 1, 2, 11, stage=4, active=20),
    Actor("SUPPLY", 690, 1, 1, 1, 4, stage=4, active=1),
    Actor("CANNON", 703, 1, 3, 2, 6, stage=4, active=11),
    Actor("PLATFORM", 749, 1, 3, 2, 8, stage=4, active=31),
    Actor("PILLAR", 761, 1, 3, 1, 7, stage=4, active=31),
    Actor("STUMP", 778, 1, 1, 1, 5, stage=4, active=1),
    Actor("LIFT2", 23, 1, 3, 2, 7, stage=5, active=11),
    Actor("LIFT", 779, 1, 3, 2, 7, stage=5, active=11),
    Actor("TRACTOR2", 798, 1, 3, 2, 6, stage=5, active=11),
    Actor("LASERJET", 816, 1, 1, 2, 11, stage=5, active=21),
    Actor("SPIRAL_RIGHT", 840, 1, 3, 2, 8, stage=6, active=4),
    Actor("SPIRAL_RIGHT_TOP", 841, 1, 3, 2, 8, stage=6, active=4),
    Actor("SPIRAL_LEFT", 842, 1, 3, 2, 8, stage=6, active=4),
    Actor("SPIRAL_LEFT_TOP", 843, 1, 3, 2, 8, stage=6, active=4),
    Actor("ETANK", 855, 1, 3, 2, 10, stage=6, active=11),
    Actor("ASTEROID_BASE", 862, 1, 3, 2, 6, stage=6, active=11),
    Actor("RUBY6", 868, 1, 1, 1, 21, stage=6, active=1),
    Actor("MOZ2", 888, 1, 1, 2, 11, stage=6, active=11),
    Actor("BTANK", 898, 1, 3, 2, 10, stage=7, active=11),
    Actor("UTANK", 905, 2, 3, 2, 9, stage=7, active=61),
    Actor("COPTER", 924, 1, 3, 2, 7, stage=7, active=11),
    Actor("ROCKET", 930, 1, 1, 2, 12, stage=7, active=11),
    Actor("GLIDER", 936, 1, 3, 2, 9, stage=7, active=16),
    Actor("SPACESHIP", 941, 1, 3, 2, 9, stage=7, active=61),
    Actor("SPACESHIP2", 947, 1, 3, 2, 10, stage=7, active=11),
    Actor("SUBMTANK", 949, 1, 3, 1, 5, stage=7, active=31),
    Actor("CENTRY2", 979, 1, 1, 2, 15, stage=7, active=11),
    Actor("BOMBER2", 981, 1, 1, 2, 17, stage=7, active=11),
    Actor("CENTRY", 916, 1, 1, 2, 15, stage=8, active=11),
    Actor("STANK", 965, 1, 3, 2, 6, stage=8, active=11),
    Actor("BOSS2", 598, 1, 3, 2, 30, stage_layer=(372, 39, 1627)),
    Actor("BOSS3", 658, 1, 3, 2, 11, stage_layer=(374, 39, 1638)),
    Actor("BOSS4A", 756, 1, 3, 2, 7),
    Actor("BOSS4B", 768, 1, 3, 2, 9),
    Actor("ENGINE", 773, 1, 3, 2, 8),
    Actor("BOSS5A", 790, 1, 6, 1, 5, stage_layer=(381, 39, 1659)),
    Actor("BOSS5B", 797, 2, 3, 2, 10, stage_layer=(381, 39, 1659)),
    Actor("BOSS5C", 810, 2, 3, 2, 12, stage_layer=(381, 39, 1659)),
    Actor("BOSS6", 887, 1, 3, 2, 13, stage_layer=(384, 39, 1688)),
    Actor("BOSS7", 960, 1, 3, 1, 10, stage_layer=(387, 39, 1698)),
    Actor("BOSS8", 986, 1, 3, 1, 7, stage_layer=(390, 39, 1712)),
    Actor("BOSS8B", 991, 1, 3, 1, 7, stage_layer=(390, 39, 1712)),
    Actor("BOSS8C", 994, 1, 3, 1, 5, stage_layer=(390, 39, 1712)),
)


@dataclass(frozen=True)
class Placement:
    symbol: int
    matrix: tuple


def matrix(tag):
    return tuple(float(tag.get(name, default)) for name, default in zip(
        ("scaleX", "rotateSkew0", "rotateSkew1", "scaleY", "translateX", "translateY"), IDENTITY))


def placements(tags, depth):
    """Follow a single display-list depth through character and matrix changes."""
    current = None
    result = []
    for tag in tags:
        kind = tag.get("type")
        if kind == "ShowFrameTag":
            result.append(current)
        if tag.get("depth") != str(depth):
            continue
        if kind in ("RemoveObjectTag", "RemoveObject2Tag"):
            current = None
        elif kind in ("PlaceObjectTag", "PlaceObject2Tag", "PlaceObject3Tag"):
            placed_symbol = tag.get("characterId")
            previous = current if tag.get("placeFlagMove") == "true" else None
            placed_matrix = tag.find("matrix")
            symbol = int(placed_symbol) if placed_symbol is not None else previous.symbol
            transform = matrix(placed_matrix) if placed_matrix is not None else (
                previous.matrix if previous is not None else IDENTITY)
            current = Placement(symbol, transform)
    return result


def transform_point(transform, point):
    a, b, c, d, tx, ty = transform
    x, y = point
    return a * x + c * y + tx, b * x + d * y + ty


def registered_bounds(shape, transforms):
    rect = shape.find("shapeBounds")
    points = [(int(rect.get(x)), int(rect.get(y))) for x in ("Xmin", "Xmax") for y in ("Ymin", "Ymax")]
    # Keep the rotated geometry through the complete transform chain before taking its AABB.
    for transform in reversed(transforms):
        points = [transform_point(transform, point) for point in points]
    left = min(x for x, _ in points)
    top = min(y for _, y in points)
    right = max(x for x, _ in points)
    bottom = max(y for _, y in points)
    return tuple(round(value / TWIPS_PER_PIXEL, 7) for value in (left, top, right, bottom))


def callback(symbol):
    # Scope this extractor to an actual combat onEnterFrame handler.
    folder = next(SCRIPTS.glob(f"DefineSprite_{symbol}"))
    path = folder / "frame_1/DoAction.as"
    action = path.read_text(encoding="utf-8")
    if "this.onEnterFrame" not in action or re.search(r"hitTest\([^\n]*\.v1\.vc\)", action) is None:
        raise ValueError(f"Sprite {symbol} no longer resolves to a supported combat callback")
    return str(path.relative_to(ROOT).as_posix()), re.search(r"hitTest\([^\n]*\.plane\.ha\)", action) is not None


# These actors' local clip positions are unscaled in the simulation. The display
# layer applies its Y scale after the clip offset has been added to the moving actor.
LAYERS = {1: 1346, 2: 1627, 3: 1638, 4: 1649, 5: 1659, 6: 1688, 7: 1698, 8: 1712}


def detector_bounds(shape, layer, clip, inner, detector, artwork):
    rect = shape.find("shapeBounds")
    corners = [(int(rect.get(x)), int(rect.get(y))) for x in ("Xmin", "Xmax") for y in ("Ymin", "Ymax")]
    center = (0, 0)
    for transform in (artwork, detector, inner, clip[:4] + (0, 0)):
        # Flash stores each nested translation in twips. The shape vertices round only once.
        center = tuple(round(v) for v in transform_point(transform, center))
        corners = [transform_point(transform[:4] + (0, 0), p) for p in corners]
    cx, cy = center
    xs = [cx + round(x) for x, y in corners]
    ys = [cy + round(y * layer[3]) for x, y in corners]
    return tuple(v / TWIPS_PER_PIXEL for v in (min(xs), min(ys), max(xs), max(ys)))


def extract(swf, *, register_detectors=False):
    root_tags = swf.find("tags")
    nodes = {}
    exports = {}
    for tag in root_tags:
        symbol = tag.get("spriteId", tag.get("shapeId"))
        if symbol is not None:
            nodes[int(symbol)] = tag
        if tag.get("type") == "ExportAssetsTag":
            exports.update((int(key.text), name.text) for key, name in zip(tag.find("tags"), tag.find("names")))
    result = []
    for actor in ACTORS:
        outer_frames = placements(nodes[actor.symbol].find("subTags"), actor.outer_depth)
        outer = outer_frames[actor.active - 1]
        inner = placements(nodes[outer.symbol].find("subTags"), actor.inner_depth)[0]
        detector = placements(nodes[inner.symbol].find("subTags"), actor.collider_depth)[actor.collider_frame - 1]
        source, body = callback(detector.symbol)
        shape = placements(nodes[detector.symbol].find("subTags"), 1)[0]
        if shape.symbol != 11:
            raise ValueError(f"Unexpected collider shape {shape.symbol} on sprite {detector.symbol}")
        stage_matrix = IDENTITY
        if actor.stage_layer:
            frame, depth, symbol = actor.stage_layer
            layer = placements(root_tags, depth)[frame - 1]
            if layer is None or layer.symbol != symbol:
                raise ValueError(f"Unexpected stage layer at root frame {frame}, depth {depth}")
            stage_matrix = layer.matrix
            if stage_matrix != (1, 0, 0, stage_matrix[3], 0, 0):
                raise ValueError(f"Expected a Y-only scale for {actor.name}'s stage layer")
        # The sim already applies both translations of the moving outer 'fly' placement.
        # Preserve orientation and scale, including any stage layer scale, relative to that origin.
        last_occupied_frame = max(i for i, clip in enumerate(outer_frames) if clip is not None)
        register = register_detectors and actor.stage > 0
        if register:
            frame, symbol = 366 + actor.stage * 3, LAYERS[actor.stage]
            layer = placements(root_tags, 39)[frame - 1]
            if layer.symbol != symbol or layer.matrix != (1, 0, 0, layer.matrix[3], 0, 0):
                raise ValueError("Unexpected stage scale or symbol")
        frames = []
        for position, clip in enumerate(outer_frames[:last_occupied_frame + 1], 1):
            if actor.name in ("MTANK", "PILLAR", "SUBMTANK") and not 31 <= position <= 60:
                # The raised clip exists only in this interval. The runtime gates the other frames.
                clip = outer
            if clip is None or clip.symbol != outer.symbol:
                raise ValueError(f"Unsupported collider visibility change for {actor.name}")
            if register:
                frames.append(detector_bounds(nodes[shape.symbol], layer.matrix, clip.matrix,
                                                 inner.matrix, detector.matrix, shape.matrix))
                continue
            transforms = (stage_matrix, clip.matrix[:4] + (0, 0), inner.matrix, detector.matrix, shape.matrix)
            frames.append(registered_bounds(nodes[shape.symbol], transforms))
        registration = {
            "name": actor.name,
            "symbol": actor.symbol,
            "linkage": exports[actor.symbol],
            "placements": [
                {"sprite": actor.symbol, "frame": actor.active, "depth": actor.outer_depth, "symbol": outer.symbol},
                {"sprite": outer.symbol, "frame": 1, "depth": actor.inner_depth, "symbol": inner.symbol},
                {"sprite": inner.symbol, "frame": actor.collider_frame,
                 "depth": actor.collider_depth, "symbol": detector.symbol},
                {"sprite": detector.symbol, "frame": 1, "depth": 1, "symbol": shape.symbol},
            ],
            "callback": source,
            "body_contact": body,
            "bounds_by_frame": frames,
        }
        if actor.stage_layer:
            registration["stage_layer"] = {"frame": frame, "depth": depth, "symbol": symbol, "scale_y": stage_matrix[3]}
        if register:
            registration["detector_scale_y"] = layer.matrix[3]
            registration["first_frame"] = actor.active
            folder = "stage1-boss-edges" if actor.stage == 1 else "stage2-actor-edges" if actor.stage == 2 else "later-actor-edges"
            registration["calibration"] = f"reference/{folder}/README.md"
        result.append(registration)
    return result


def values(bounds):
    return ", ".join(str(value) for value in bounds)


def java_source(actors):
    lines = [
        "package com.genius.raidenx.sim;",
        "",
        "import com.genius.raidenx.sim.WeaponPatterns.Bounds;",
        "",
        "/** Stage-axis actor collision bounds generated by tools/prepare_combat_hitboxes.py. */",
        "final class CombatHitboxes {",
    ]
    # Multiple parts of a boss share the stage placement of its first sprite.
    stage_layers = set()
    for actor in actors:
        if stage := actor.get("stage_layer"):
            placement = (stage["frame"], stage["depth"], stage["symbol"])
            if placement not in stage_layers:
                stage_layers.add(placement)
                lines.append(f"    static final double {actor['name']}_STAGE_Y_SCALE = {stage['scale_y']};")
    variants = {}
    for actor in actors:
        frames = tuple(actor["bounds_by_frame"])
        # The trailing duration does not change the hitbox. Keep one copy for shared static paths.
        while len(frames) > 1 and frames[-1] == frames[-2]:
            frames = frames[:-1]
        variants.setdefault(frames, actor["name"])
        actor["variant"] = variants[frames]

    for frames, name in variants.items():
        if len(frames) == 1:
            lines.append(f"    private static final Bounds {name} = new Bounds({values(frames[0])});")
            continue
        indices = {bounds: index for index, bounds in enumerate(dict.fromkeys(frames))}
        lines.append(f"    private static final Bounds[] {name} = {{")
        lines.extend(f"        new Bounds({values(bounds)})," for bounds in indices)
        lines.extend(("    };", f"    private static final byte[] {name}_POSE = {{"))
        for start in range(0, len(frames), 24):
            lines.append("        " + ", ".join(str(indices[bounds]) for bounds in frames[start:start + 24]) + ",")
        lines.extend(("    };", ""))

    lines.extend((
        "    private CombatHitboxes() {}",
        "",
        "    static int firstFrame(int symbolId) {",
        "        switch (symbolId) {",
    ))
    for frame in sorted({a["first_frame"] for a in actors if a.get("first_frame", 1) > 1}):
        lines.extend(f"            case {a['symbol']}:" for a in actors if a.get("first_frame") == frame)
        lines.append(f"                return {frame};")
    lines.extend((
        "            default: return 1;",
        "        }",
        "    }",
        "",
        "    // These bounds include the scaled shape, but their pivot moves with the local actor.",
        "    static double detectorY(int symbolId, int frame, double y) {",
        "        switch (symbolId) {",
    ))
    for scale in sorted({actor["detector_scale_y"] for actor in actors if "detector_scale_y" in actor}):
        lines.extend(f"            case {actor['symbol']}:" for actor in actors
                     if actor.get("detector_scale_y") == scale)
        lines.append(f"                return scaledY(y, enemy(symbolId, frame).centerY(), {scale});")
    lines.extend((
        "            default: return y;",
        "        }",
        "    }",
        "",
        "    private static double scaledY(double y, double pivot, double scale) {",
        "        return Math.rint(Math.round((y + pivot) * 20) * scale) / 20 - pivot;",
        "    }",
        "",
        "    static Bounds enemy(int symbolId, int positionFrame) {",
        "        switch (symbolId) {",
    ))
    animated = {name for frames, name in variants.items() if len(frames) > 1}
    for name in variants.values():
        symbols = [actor["symbol"] for actor in actors if actor["variant"] == name]
        lines.extend(f"            case {symbol}:" for symbol in symbols)
        value = f"atFrame({name}, {name}_POSE, positionFrame)" if name in animated else name
        lines.append(f"                return {value};")
    lines.extend((
        "            default: return null;",
        "        }",
        "    }",
        "",
        "    static Bounds body(int symbolId) {",
        "        return body(symbolId, 1);",
        "    }",
        "",
        "    static Bounds body(int symbolId, int positionFrame) {",
        "        switch (symbolId) {",
    ))
    lines.extend(f"            case {actor['symbol']}:" for actor in actors if actor["body_contact"])
    lines.extend((
        "                return enemy(symbolId, positionFrame);",
        "            default: return null;",
        "        }",
        "    }",
        "",
        "    private static Bounds atFrame(Bounds[] bounds, byte[] poses, int positionFrame) {",
        "        int frameIndex = Math.max(0, Math.min(positionFrame - 1, poses.length - 1));",
        "        return bounds[poses[frameIndex]];",
        "    }",
        "}",
    ))
    return "\n".join(lines) + "\n"


def write_report(path, actors):
    for actor in actors:
        frames = actor.pop("bounds_by_frame")
        del actor["variant"]
        actor["bounds_changes"] = [[index + 1, *bounds] for index, bounds in enumerate(frames)
                                   if index == 0 or bounds != frames[index - 1]]
    report = {
        "registration": "SWF pixels relative to the outer fly placement origin, positive y down",
        "bounds_format": ["source_frame", "left", "top", "right", "bottom"],
        "actors": actors,
    }
    path.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--xml", type=Path, default=ROOT / "reverse_engineering/structure.xml")
    parser.add_argument("--java", type=Path, default=JAVA_OUTPUT)
    parser.add_argument("--report", type=Path, default=REPORT_OUTPUT)
    args = parser.parse_args()
    actors = extract(ET.parse(args.xml).getroot(), register_detectors=True)
    for actor in actors:
        if actor["symbol"] in (190, 191):
            actor["bounds_by_frame"] = [SATELLITE_LIVE_BOUNDS] * len(actor["bounds_by_frame"])
            actor["calibration"] = "reference/stage1-combat/satellite-contact.md"
        elif actor["symbol"] == 198:
            actor["bounds_by_frame"] = [TANK_LIVE_BOUNDS] * len(actor["bounds_by_frame"])
            actor["calibration"] = "reference/tank-missile-order/README.md"
    args.java.write_text(java_source(actors), encoding="utf-8")
    write_report(args.report, actors)


if __name__ == "__main__":
    main()
