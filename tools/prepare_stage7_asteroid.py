"""Export the original Dread Battleship asteroid's live and defeat artwork."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, render_source_movie, visual_definitions
from prepare_satellite_assets import save_checked_atlas
from prepare_stage4_effects import EffectFrames
from prepare_stage5_boss import BitReader
from prepare_stage6_boss import placements, timeline


ASTEROID = 907
ROTATION = 906
HIT_CONTROLLER = 834
FRAME_COUNT = 11
CANVAS = 64
PIVOT = CANVAS // 2
ROTATION_FRAMES = range(1, FRAME_COUNT + 1)
TRANSLATION = (0.05, 0.1)
SCALE = (1, 65662 / 65536)
DEFEAT_FIRST_FRAME, DEFEAT_LAST_FRAME = 6, 16
DEFEAT_CANVAS = 128
DEFEAT_SOUND = 167
BURST_DEPTHS = {5, 6, 7}

# Ruffle getBounds at the origin with the d3 registration intact. Each group
# retains the scale set against frame one while advancing the child poses.
COLLISION = {
    0: (
        (-19.45, -14.3, 19.55, 14.55), (-20, -12.6, 20, 12.85), (-19.95, -14.4, 20.05, 15.2),
        (-22.1, -14.55, 22.2, 14.8), (-19.45, -11.85, 19.65, 12.15), (-19.1, -12.6, 19.25, 12.9),
        (-19.65, -13.2, 19.8, 13.55), (-20.05, -14.4, 20.2, 14.7), (-19.85, -14.05, 20, 14.35),
        (-20.4, -13.9, 20.6, 14.2), (-19.65, -14.45, 19.8, 14.75),
    ),
    12: (
        (-6, -4.75, 6, 4.85), (-6.15, -4.2, 6.15, 4.3), (-6.15, -4.8, 6.15, 5.05),
        (-6.8, -4.85, 6.85, 4.9), (-6, -3.95, 6.05, 4.05), (-5.9, -4.2, 5.9, 4.3),
        (-6.05, -4.4, 6.1, 4.5), (-6.15, -4.8, 6.2, 4.9), (-6.1, -4.7, 6.15, 4.8),
        (-6.3, -4.65, 6.35, 4.75), (-6.05, -4.8, 6.1, 4.9),
    ),
    24: (
        (-11.95, -9.5, 12.05, 9.7), (-12.3, -8.4, 12.3, 8.55), (-12.3, -9.6, 12.35, 10.1),
        (-13.6, -9.7, 13.65, 9.85), (-11.95, -7.9, 12.1, 8.1), (-11.75, -8.4, 11.85, 8.6),
        (-12.1, -8.8, 12.2, 9), (-12.35, -9.6, 12.45, 9.8), (-12.2, -9.35, 12.3, 9.55),
        (-12.55, -9.25, 12.7, 9.45), (-12.1, -9.6, 12.2, 9.8),
    ),
    36: (
        (-17.95, -14.3, 18.05, 14.5), (-18.45, -12.6, 18.45, 12.85), (-18.4, -14.4, 18.5, 15.15),
        (-20.4, -14.5, 20.5, 14.75), (-17.95, -11.85, 18.15, 12.15), (-17.65, -12.6, 17.75, 12.9),
        (-18.15, -13.2, 18.3, 13.55), (-18.5, -14.4, 18.65, 14.65), (-18.3, -14.05, 18.45, 14.35),
        (-18.85, -13.9, 19, 14.2), (-18.15, -14.4, 18.3, 14.7),
    ),
}


def verify_layout(poses):
    sprites = poses.sprites
    if placements(sprites[ASTEROID], 1, {3}) != {3: (ROTATION, *TRANSLATION, *SCALE)}:
        raise ValueError("The asteroid's depth-3 registration changed")
    frames, = struct.unpack_from("<H", sprites[ROTATION], 2)
    poses_at_depth = [(frame, struct.unpack_from("<HH", body, 1)) for frame, kind, body in timeline(sprites[ROTATION])
                      if kind == 26 and body[0] & 2]
    if frames != FRAME_COUNT or poses_at_depth != [(frame, (1, frame + 27)) for frame in ROTATION_FRAMES]:
        raise ValueError("The asteroid's authored rotation poses changed")
    hit = placements(sprites[ASTEROID], 3, {1})
    changes = [part[3:] for frame, kind, part in timeline(sprites[ASTEROID])
               if frame == 3 and kind == 26 and part[:3] == b"\x09\x03\x00"]
    controller_has_art = any(kind in (4, 26, 70) for _, kind, _ in timeline(sprites[HIT_CONTROLLER]))
    if hit != {1: (HIT_CONTROLLER, 0, 0, 1, 1)} or controller_has_art or changes != [bytes.fromhex("a5fe807f8000")]:
        raise ValueError("The asteroid hit controller or tint changed")


def defeat_metadata(poses):
    display_list = list(timeline(poses.sprites[ASTEROID]))
    sound_starts = [(frame, body) for frame, kind, body in display_list if kind == 15]
    if sound_starts != [(DEFEAT_FIRST_FRAME, struct.pack("<HB", DEFEAT_SOUND, 0))]:
        raise ValueError("The asteroid defeat sound changed")
    burst_starts = [(frame, struct.unpack_from("<HH", body, 1)) for frame, kind, body in display_list
                    if kind == 26 and body[0] & 2 and struct.unpack_from("<H", body, 1)[0] in BURST_DEPTHS]
    if burst_starts != [(6, (5, 20)), (8, (6, 20)), (9, (7, 20))]:
        raise ValueError("The asteroid defeat burst placements changed")
    rock_fade = [(frame, BitReader(body[3:]).opacity()) for frame, kind, body in display_list
                 if frame >= DEFEAT_FIRST_FRAME and kind == 26 and body[:3] == b"\x09\x03\x00"]
    if rock_fade != [(6, 1), (7, 171 / 256), (8, 85 / 256), (9, 0)]:
        raise ValueError("The asteroid defeat rock fade changed")
    return {
        "source_first_frame": DEFEAT_FIRST_FRAME,
        "source_last_frame": DEFEAT_LAST_FRAME,
        "rock_alpha": [alpha for _, alpha in rock_fade],
        "source_sound": DEFEAT_SOUND,
    }


def rasterize(poses, ffdec, scratch, stem, variants, canvas):
    movie = scratch / f"{stem}.swf"
    exported = scratch / stem
    pivot = canvas // 2
    render_source_movie(poses.definitions, [(symbol, 1, 0, 0) for group in variants.values() for symbol in group],
                        movie, width=canvas, height=canvas, origin=(pivot, pivot))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(exported), str(movie)])

    result = {}
    index = 1
    for name, frames in variants.items():
        crops = []
        for _ in frames:
            with Image.open(exported / f"{index}.png") as frame:
                image = frame.convert("RGBA")
            box = image.getchannel("A").getbbox()
            if image.size != (canvas * RASTER_SCALE,) * 2 or box is None:
                raise ValueError(f"Missing asteroid artwork in {name} at pose {len(crops) + 1}")
            if min(*box[:2], image.width - box[2], image.height - box[3]) <= 0:
                raise ValueError(f"Asteroid artwork in {name} touches the canvas edge")
            crops.append((box, image.crop(box)))
            index += 1
        if len({crop.tobytes() for _, crop in crops}) != len(frames):
            raise ValueError(f"{name} must have {len(frames)} distinct poses")
        result[name] = crops
    return result


def pose_groups(poses):
    rock = [poses.pose(ROTATION, frame) for frame in ROTATION_FRAMES]
    variants = {
        name: [poses.pose(ASTEROID, parent, {3}, replace=(ROTATION, alias)) for alias in rock]
        for name, parent in (("rock", 1), ("rock_hit", 3))
    }
    return variants


def artwork(poses, ffdec, scratch):
    variants = pose_groups(poses)
    result = rasterize(poses, ffdec, scratch, "asteroid-907", variants, CANVAS)
    for (rock_box, rock_art), (hit_box, hit_art) in zip(result["rock"], result["rock_hit"]):
        if rock_box != hit_box or rock_art.getchannel("A").tobytes() != hit_art.getchannel("A").tobytes():
            raise ValueError("The source hit tint should preserve the asteroid silhouette")
    return result


def defeat_artwork(poses, ffdec, scratch):
    burst = [poses.pose(ASTEROID, frame, BURST_DEPTHS) for frame in range(DEFEAT_FIRST_FRAME, DEFEAT_LAST_FRAME + 1)]
    return rasterize(poses, ffdec, scratch, "asteroid-defeat-907", {"burst": burst}, DEFEAT_CANVAS)


def pack(output, crops, path, canvas):
    entries = [(name, box, tile) for name, frames in crops.items() for box, tile in frames]
    columns = 6
    cell_width = max(tile.width for _, _, tile in entries) + 2
    cell_height = max(tile.height for _, _, tile in entries) + 2
    rows = (len(entries) + columns - 1) // columns
    atlas = Image.new("RGBA", (columns * cell_width, rows * cell_height))
    placements = []
    registration = {name: [] for name in crops}
    pivot = (canvas // 2) * RASTER_SCALE
    for index, (name, box, tile) in enumerate(entries):
        x, y = (index % columns) * cell_width + 1, (index // columns) * cell_height + 1
        placements.append(((x, y), tile))
        atlas.paste(tile, (x, y))
        registration[name].append([x, y, tile.width, tile.height, pivot - box[0], pivot - box[1]])
    save_checked_atlas(output / path, atlas, placements)
    return {"path": path, "frames": registration}


def write_java_bounds(path):
    rows = [
        "package com.genius.raidenx.sim;",
        "",
        "import com.genius.raidenx.sim.WeaponPatterns.Bounds;",
        "",
        "/** Original asteroid bounds generated by tools/prepare_stage7_asteroid.py. */",
        "final class BattleshipAsteroidBounds {",
        "    static final double STAGE_Y_SCALE = 65229.0 / 65536.0;",
        "    private static final Bounds[][] BY_SIZE = {",
    ]
    for size in (12, 24, 36):
        rows.extend(("        {", f"            // Width {size}, in source pose order."))
        for left, top, right, bottom in COLLISION[size]:
            rows.append(f"            new Bounds({left}, {top} * STAGE_Y_SCALE, {right}, {bottom} * STAGE_Y_SCALE),")
        rows.append("        },")
    rows += [
        "    };",
        "",
        "    private BattleshipAsteroidBounds() {}",
        "",
        "    static Bounds at(int size, int zeroBasedPose) {",
        "        switch (size) {",
        "            case 12: return BY_SIZE[0][zeroBasedPose];",
        "            case 24: return BY_SIZE[1][zeroBasedPose];",
        "            case 36: return BY_SIZE[2][zeroBasedPose];",
        '            default: throw new IllegalArgumentException("Invalid asteroid size " + size);',
        "        }",
        "    }",
        "",
        "    static double scaleX(int size) {",
        "        return size / 39.0;",
        "    }",
        "",
        "    static double scaleY(int size) {",
        "        return 0.8 * size / 28.85;",
        "    }",
        "}",
        "",
    ]
    path.write_text("\n".join(rows), encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    parser.add_argument("--bounds-java", type=Path, help="Write the portable Java collision bounds")
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Dread Battleship asteroid mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    verify_layout(poses)
    defeat = defeat_metadata(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage7-asteroid-", dir=args.scratch_dir) as temporary:
        scratch = Path(temporary)
        crops = artwork(poses, ffdec, scratch)
        burst = defeat_artwork(poses, ffdec, scratch)
    defeat["atlas"] = pack(args.output, burst, "gfx/stage7-asteroid-burst.png", DEFEAT_CANVAS)
    center = PIVOT * RASTER_SCALE
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_symbol": ASTEROID,
        "source_clip": ROTATION,
        "source_depth": 3,
        "source_frame_rate": 60,
        "frame_count": FRAME_COUNT,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "registration": {"translation": TRANSLATION, "scale": SCALE},
        "unscaled_frame_one_bounds": COLLISION[0][0],
        "unscaled_frame_one_height": 28.85,
        "spawn_y": -28.85,
        "scale_by_width": {width: [width / 39, (0.8 * width) / 28.85] for width in (12, 24, 36)},
        "bounds_format": ["left", "top", "right", "bottom"],
        "collision_bounds": COLLISION[0],
        "collision_bounds_by_width": {width: bounds for width, bounds in COLLISION.items() if width != 0},
        "alpha_bounds": [[(edge - center) / RASTER_SCALE for edge in box] for box, _ in crops["rock"]],
        "hit": {"controller": HIT_CONTROLLER, "first_frame": 3, "last_frame": 4, "color_add": [255, 128, 255, 0]},
        "atlas": pack(args.output, crops, "gfx/stage7-asteroid.png", CANVAS),
        "defeat": defeat,
    }
    (args.output / "stage7-asteroid-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    if args.bounds_java is not None:
        write_java_bounds(args.bounds_java)
    print("Exported the eleven asteroid rotation poses, their hit tint, and the eleven original defeat poses.")


if __name__ == "__main__":
    main()
