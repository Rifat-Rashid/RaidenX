"""Export the Raiden HQ support tank's original arrival, turret, and wreck."""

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


TANK = 1006
HEALTH = 1005
COLLIDER = 562
SHELL = 561
TURRET = 560
WRECK = 1007
CANVAS = 112
CENTER = CANVAS // 2
TURRET_ORIGIN = (-0.25, 0.15)


def shell_track(poses):
    source = poses.sprites[TANK]
    track = []
    x = y = 0
    scale = opacity = 1
    for frame, kind, part in timeline(source):
        if kind == 26 and struct.unpack_from("<H", part, 1)[0] == 2:
            flags = part[0]
            if flags & 2:
                opacity = 1
                if struct.unpack_from("<H", part, 3)[0] != HEALTH:
                    raise ValueError("The support tank shell has an unexpected child")
            bits = BitReader(part[5 if flags & 2 else 3:])
            if flags & 4:
                x, y, scale, sy = bits.matrix()
                if x or scale != sy:
                    raise ValueError("The support tank shell has unexpected matrix components")
            if flags & 8:
                opacity = bits.opacity()
            track.append((frame, y, scale, opacity))
    expected = list(range(1, 91))
    if [row[0] for row in track] != expected or track[0] != (1, 0, 0.5, 0) or track[-1] != (90, -40, 1, 1):
        raise ValueError("The support tank shell tween has changed")
    return [row[1:] for row in track]


def verify_layout(poses):
    sprites = poses.sprites
    if placements(sprites[SHELL], 1, {5}) != {5: (TURRET, 0, 0, 1.25, 1.25)}:
        raise ValueError("The support tank turret registration has changed")
    if placements(sprites[HEALTH], 1, {3}) != {3: (COLLIDER, -0.2, 0.1, 1, 1)}:
        raise ValueError("The support tank health clip registration has changed")
    if placements(sprites[COLLIDER], 1, {3}) != {3: (SHELL, -0.05, 0.05, 1, 1)}:
        raise ValueError("The support tank hull registration has changed")
    hit = [part[3:] for frame, kind, part in timeline(sprites[COLLIDER])
           if frame == 3 and kind == 26 and part[:3] == b"\x09\x03\x00"]
    if hit != [bytes.fromhex("a5fea07f8000")]:
        raise ValueError("The support tank hit transform has changed")
    if placements(sprites[TURRET], 2, {2}).get(2, (None,))[0] != 174:
        raise ValueError("The support tank muzzle flash has changed")


def defeat_opacity(poses):
    rows = [1]
    for frame, kind, part in timeline(poses.sprites[HEALTH]):
        if 7 <= frame <= 10 and kind == 26 and part[:3] == b"\x09\x03\x00":
            rows.append(BitReader(part[3:]).opacity())
    if rows != [1, 0.75, 0.5, 0.25, 0]:
        raise ValueError("The support tank hull fade has changed")
    return rows


def layer(poses, depths, hit, shot=None):
    turret = (TURRET, poses.pose(TURRET, shot)) if shot is not None else None
    shell = poses.pose(SHELL, 1, depths, replace=turret)
    collider = poses.pose(COLLIDER, 3 if hit else 1, {3}, replace=(SHELL, shell))
    return poses.pose(HEALTH, 1, {3}, replace=(COLLIDER, collider))


def artwork(poses):
    result = {
        "portal": [poses.pose(TANK, frame, {1}) for frame in range(1, 62)],
        "defeat": [poses.pose(HEALTH, frame, {13}) for frame in range(6, 12)],
        "wreck": [poses.pose(WRECK, 1, replace=(94, poses.pose(94, frame, replace=(92, poses.pose(92, frame)))))
                  for frame in range(1, 13)],
    }
    for suffix, hit in (("", False), ("_hit", True)):
        result["hull" + suffix] = [layer(poses, {2, 3}, hit)]
        result["turret" + suffix] = [layer(poses, {5}, hit, shot) for shot in (1, 2)]
    return result


def rasterize(ffdec, poses, groups, scratch):
    movie = scratch / "support-tank.swf"
    pictures = scratch / "frames"
    render_source_movie(poses.definitions, [(symbol, 1, 0, 0) for group in groups.values() for symbol in group],
                        movie, width=CANVAS, height=CANVAS, origin=(CENTER, CENTER))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(pictures), str(movie)])
    counts = {}
    index = 1
    for name, group in groups.items():
        crops = []
        for _ in group:
            with Image.open(pictures / f"{index}.png") as picture:
                frame = picture.convert("RGBA")
            if frame.size != (CANVAS * RASTER_SCALE,) * 2:
                raise ValueError(f"Unexpected canvas in {name}")
            bounds = frame.getchannel("A").getbbox()
            if bounds and min(*bounds[:2], frame.width - bounds[2], frame.height - bounds[3]) <= 0:
                raise ValueError(f"The {name} sample exceeds the extraction canvas")
            crops.append((bounds, frame.crop(bounds)) if bounds is not None else None)
            index += 1
        counts[name] = crops
    return counts


def pack(output, groups):
    rows = {name: [None] * len(frames) for name, frames in groups.items()}
    tiles = [(name, index, pose[0], pose[1]) for name, frames in groups.items()
             for index, pose in enumerate(frames) if pose is not None]
    shelves = []
    positions = []
    height = 0
    pivot = CENTER * RASTER_SCALE
    for name, index, box, tile in sorted(tiles, key=lambda entry: -entry[3].height):
        padded_width = tile.width + 2
        shelf = next((row for row in shelves if row[0] + padded_width <= 1024), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        positions.append(((x, y), tile))
        px, py = TURRET_ORIGIN if name.startswith("turret") else (0, 0)
        rows[name][index] = [x, y, tile.width, tile.height,
                             pivot + px * RASTER_SCALE - box[0], pivot + py * RASTER_SCALE - box[1]]
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for pos, tile in positions:
        atlas.paste(tile, pos)
    path = "gfx/stage8-support-tank.png"
    save_checked_atlas(output / path, atlas, positions)
    return {"path": path, "frames": rows}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The support tank mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    verify_layout(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage8-support-tank-", dir=args.scratch_dir) as work:
        images = rasterize(ffdec, poses, artwork(poses), Path(work))
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_symbol": TANK,
        "health_symbol": HEALTH,
        "source_frame_rate": 60,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "shell_frame_format": ["y", "scale", "opacity"],
        "shell_frames": shell_track(poses),
        "turret_origin": TURRET_ORIGIN,
        "turret_rotation_offset": 180,
        "defeat_first_frame": 6,
        "defeat_body_opacity": defeat_opacity(poses),
        "wreck_symbol": WRECK,
        "atlas": pack(args.output, images),
    }
    (args.output / "stage8-support-tank-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported the original support tank portal, split hull and turret, defeat, and wreck.")


if __name__ == "__main__":
    main()
