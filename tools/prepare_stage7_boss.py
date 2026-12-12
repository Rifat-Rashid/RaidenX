"""Export the registered Dread Battleship boss artwork and source sound cues."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, render_source_movie, visual_definitions
from prepare_satellite_assets import save_checked_atlas
from prepare_stage2_boss import source_audio
from prepare_stage5_boss import FactoryPoses, flash_tracks
from prepare_stage6_boss import placements, timeline


BOSS = 960
CONTROLLER = 959
COLLIDER = 958
HULL = 957
CANVAS = (320, 460)
PIVOT = (160, 145)
FIRST_DEFEAT_FRAME = 6
LAST_DEFEAT_FRAME = 46
DEBRIS_COUNT = 32
SMOKE_DEPTHS = (14, 19, 24, 29)
EXHAUSTS = {
    "exhaust_inner": (4, 953, 0.05, 54.7),
    "exhaust_outer": (6, 956, 0, 225.9),
}
SHOT_FRAMES = (138, 142, 146, 167, 171, 175, 222, 225, 228, 231, 234, 237, 240, 243,
               249, 252, 255, 258, 261, 264, 267, 270, 301, 304, 307, 310, 313, 316, 319, 322,
               325, 328, 328, 331, 334, 337, 340, 343, 346, 349, 352, 355)
SOUNDS = {
    "engage": (789, [(HULL, 2)], "audio/stage5-boss-takeoff.wav"),
    "blast": (137, [(CONTROLLER, 7)], "audio/stage5-boss-large-defeat.wav"),
    "enemy_shot": (1058, [], "audio/stage5-boss-enemy-shot.wav"),
}


def verify_layout(poses):
    sprites = poses.sprites
    if placements(sprites[HULL], 1, {1, 2}) != {1: (950, 0, 0, 1, 1), 2: (127, 0, -0.05, 1, 1)}:
        raise ValueError("The Dread Battleship hull or light moved")
    exhausts = {depth: (symbol, x, y, 1, 1) for depth, symbol, x, y in EXHAUSTS.values()}
    if placements(sprites[HULL], 2, exhausts) != exhausts:
        raise ValueError("The Dread Battleship exhausts have changed registration")
    hit = [part[3:] for frame, kind, part in timeline(sprites[COLLIDER])
           if frame == 2 and kind == 26 and part[:3] == b"\x09\x03\x00"]
    if hit != [bytes.fromhex("a5fea07f8000")]:
        raise ValueError("The Dread Battleship hit transform has changed")
    removed = {struct.unpack("<H", part)[0] for frame, kind, part in timeline(sprites[CONTROLLER])
               if frame == 23 and kind == 28}
    if removed != {3, *SMOKE_DEPTHS}:
        raise ValueError("The hull and smoke must leave the display list together on detector frame 23")
    defeats, = (part for frame, kind, part in timeline(sprites[CONTROLLER]) if frame == FIRST_DEFEAT_FRAME and kind == 12)
    # Push 0.0 and constant-pool index 7 ("generate"), then CallFunction and Pop.
    generate_call = bytes.fromhex("960b0006000000000000000008073d17")
    if defeats.count(generate_call) != DEBRIS_COUNT or b"boss7dead\0" in defeats:
        raise ValueError("Unexpected debris spawn in detector frame 6")


def smoke_emitters(poses):
    parts = placements(poses.sprites[CONTROLLER], 4, SMOKE_DEPTHS)
    result = []
    for depth in SMOKE_DEPTHS:
        sprite, x, y, sx, sy = parts[depth]
        if sprite != 19 or sx != sy:
            raise ValueError(f"Smoke emitter at depth {depth} no longer uses uniform sprite 19")
        result.append({"x": x, "y": y, "scale": sx})
    return result


def hull_layer(poses, hull_frame, hit_frame, depths, child=None):
    hull = poses.pose(HULL, hull_frame, depths, replace=child)
    # Retain the additive hit transform and omit the invisible collision clip.
    collider = poses.pose(COLLIDER, hit_frame, {3}, replace=(HULL, hull))
    return poses.pose(CONTROLLER, 1, {3}, replace=(COLLIDER, collider))


def artwork(poses):
    parts = {"light": (2, 127, 1, (1, 11))}
    parts.update({name: (depth, symbol, 2, (1, 3))
                  for name, (depth, symbol, _, _) in EXHAUSTS.items()})
    groups = {}
    for suffix, hit_frame in (("", 1), ("_hit", 2)):
        groups["hull" + suffix] = [hull_layer(poses, 1, hit_frame, {1})]
        for name, (depth, symbol, frame, samples) in parts.items():
            groups[name + suffix] = [hull_layer(poses, frame, hit_frame, {depth},
                                                 (symbol, poses.pose(symbol, pose))) for pose in samples]
    return {
        **groups,
        "debris": [poses.pose(315, 7, {1})],
        "core_flash": [poses.enlarged(109)],
        "fade_flash": [poses.enlarged(129)],
    }


def render(ffdec, poses, groups, scratch):
    movie = scratch / "dread-battleship.swf"
    exported = scratch / "frames"
    render_source_movie(poses.definitions,
                        [(symbol, 1, 0, 0) for group in groups.values() for symbol in group], movie,
                        width=CANVAS[0], height=CANVAS[1], origin=PIVOT)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(exported), str(movie)])
    result = {}
    expected = tuple(dimension * RASTER_SCALE for dimension in CANVAS)
    index = 1
    for name, group in groups.items():
        crops = []
        for _ in group:
            with Image.open(exported / f"{index}.png") as frame:
                image = frame.convert("RGBA")
            box = image.getchannel("A").getbbox()
            if image.size != expected or box is None:
                raise ValueError(f"Missing registered artwork for {name}")
            if min(*box[:2], image.width - box[2], image.height - box[3]) <= 0:
                raise ValueError(f"{name} touches the edge of the extraction canvas")
            crops.append((box, image.crop(box)))
            index += 1
        if len({tile.tobytes() for _, tile in crops}) != len(crops):
            raise ValueError(f"Duplicate source poses in {name}")
        result[name] = crops
    return result


def pack(output, groups):
    max_width = 1536
    shelves = []
    packed = []
    height = 0
    frames = {name: [None] * len(images) for name, images in groups.items()}
    tiles = [(name, index, box, tile) for name, images in groups.items()
             for index, (box, tile) in enumerate(images)]
    for name, index, box, tile in sorted(tiles, key=lambda entry: -entry[3].height):
        padded_width = tile.width + 2
        if padded_width > max_width:
            raise ValueError(f"{name} is wider than the atlas")
        shelf = next((row for row in shelves if row[0] + padded_width <= max_width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        packed.append(((x, y), tile))
        frames[name][index] = [x, y, tile.width, tile.height,
                               PIVOT[0] * RASTER_SCALE - box[0], PIVOT[1] * RASTER_SCALE - box[1]]
    if height > 2048:
        raise ValueError("The Dread Battleship boss atlas exceeds 2048 pixels")
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, tile in packed:
        atlas.paste(tile, position)
    path = "gfx/stage7-boss.png"
    save_checked_atlas(output / path, atlas, packed)
    return {"path": path, "frames": frames}


def verify_audio(ffdec, ffmpeg, swf, definitions, poses, scratch):
    source_placements = {symbol: [] for symbol, _, _ in SOUNDS.values()}
    shots = []
    for sprite in (HULL, CONTROLLER, BOSS):
        for frame, kind, part in timeline(poses.sprites[sprite]):
            if kind == 15:
                symbol, sound_info = struct.unpack("<HB", part)
                if sound_info or symbol not in source_placements:
                    raise ValueError(f"Unexpected sound in sprite {sprite} frame {frame}")
                source_placements[symbol].append((sprite, frame))
            elif kind == 12 and b"bsound\0" in part and b"start\0" in part:
                if sprite != BOSS:
                    raise ValueError("Expected direct shot sound callbacks only on the outer boss")
                shots.append(frame)
    if tuple(shots) != SHOT_FRAMES:
        raise ValueError("Unexpected Dread Battleship shot sound order")

    exported = scratch / "sounds"
    ids = ",".join(str(symbol) for symbol, _, _ in SOUNDS.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    raw = {struct.unpack_from("<H", part)[0]: part for kind, part in definitions if kind == 14}
    result = {}
    for name, (symbol, expected, path) in SOUNDS.items():
        if source_placements[symbol] != expected:
            raise ValueError(f"Unexpected timeline placements for sound {symbol}")
        source, samples, seek = source_audio(raw[symbol], exported, symbol)
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        last_byte = (seek + samples) * 2
        if len(pcm) < last_byte:
            raise ValueError(f"Sound {symbol} is shorter than its authored sample window")
        with wave.open(str(PROJECT / "core/assets" / path), "rb") as shared:
            actual = (shared.getnchannels(), shared.getsampwidth(), shared.getframerate(), shared.getnframes())
            if actual != (1, 2, 11025, samples) or shared.readframes(samples) != pcm[seek * 2:last_byte]:
                raise ValueError(f"Shared sound {symbol} differs from its source sample window")
        result[name] = {"path": path, "symbol": symbol, "source_placements": expected,
                        "sample_rate": 11025, "samples": samples, "seek_samples": seek}
    result["enemy_shot"]["sound_frames"] = {BOSS: shots}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Dread Battleship boss mapping applies to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(source)
    poses = FactoryPoses(definitions)
    verify_layout(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage7-boss-", dir=args.scratch_dir) as temporary:
        scratch = Path(temporary)
        manifest = {
            "source_sha256": SOURCE_DIGEST,
            "source_sprite": BOSS,
            "source_detector": CONTROLLER,
            "source_frame_rate": 60,
            "pixels_per_unit": RASTER_SCALE,
            "stage_scale_y": 65229 / 65536,
            "light_frames": [10, 11],
            "exhaust_frames": [2, 2],
            "exhaust_activation_hull_frame": 2,
            "atlas": pack(args.output, render(ffdec, poses, artwork(poses), scratch)),
            "smoke_emitters": smoke_emitters(poses),
            "flash_tracks": flash_tracks(poses, CONTROLLER, {35: (109, "core_flash"), 34: (129, "fade_flash")},
                                         FIRST_DEFEAT_FRAME, [(1, 12), (7, 33)]),
            "defeat_source_frames": [FIRST_DEFEAT_FRAME, LAST_DEFEAT_FRAME],
            "retained_body_ticks": 17,
            "debris": {"source_symbol": 315, "source_frame": 7, "count": DEBRIS_COUNT,
                       "root_depth": 226, "spawn_age": 0},
            "sounds": verify_audio(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, poses, scratch),
        }
    (args.output / "stage7-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported the Dread Battleship boss hull, four exhaust plumes, damage layers, and defeat effects.")


if __name__ == "__main__":
    main()
