"""Export the original Asteroid Belt boss's registered artwork and sound cues."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, tags, visual_definitions
from prepare_satellite_assets import save_checked_atlas
from prepare_stage2_boss import source_audio
from prepare_stage5_boss import BitReader, FactoryPoses, PIVOT, flash_tracks, render


BOSS = 887
CONTROLLER = 885
COLLIDER = 884
HULL = 883
WRECK = 1021
FIRST_DEFEAT_FRAME = 6
LAST_DEFEAT_FRAME = 46
DEBRIS_COUNT = 32
LIGHT_DURATION = (10, 11)
TURRET_DEPTHS = {
    3: (877, 10.0, -1.15, 1.5, 98324 / 65536),
    5: (879, 0.0, -14.0, 1.5, 98324 / 65536),
}
SMOKE_DEPTHS = (17, 22, 27, 32)
SHOT_FRAMES = (37, 42, 47, 137, 260, 264, 268, 272, 276, 280, 284, 288, 292, 296, 300, 341, 373, 378, 383)
SOUNDS = {
    "engage": (886, [(BOSS, 4)], "audio/stage6-boss-engage.wav"),
    "blast": (130, [(CONTROLLER, 7), (BOSS, 170)], "audio/stage5-boss-defeat.wav"),
    "enemy_shot": (1058, [], "audio/stage5-boss-enemy-shot.wav"),
}


def timeline(sprite):
    frame = 1
    for kind, body in tags(sprite, 4):
        if kind == 1:
            frame += 1
        else:
            yield frame, kind, body


def placements(sprite, source_frame, depths):
    result = {}
    for frame, kind, body in timeline(sprite):
        if frame > source_frame:
            break
        if frame != source_frame or kind != 26 or not body[0] & 2:
            continue
        depth, symbol = struct.unpack_from("<HH", body, 1)
        if depth in depths:
            matrix = BitReader(body[5:]).matrix() if body[0] & 4 else (0, 0, 1, 1)
            result[depth] = (symbol, *matrix)
    return result


def verify_layout(poses):
    sprites = poses.sprites
    if placements(sprites[HULL], 1, TURRET_DEPTHS) != TURRET_DEPTHS:
        raise ValueError("The Asteroid Belt boss turrets have changed registration")
    if placements(sprites[HULL], 2, {8}) != {8: (882, 0, 0, 1, 1)}:
        raise ValueError("The damaged panel replacement has moved")
    hit = [part[3:] for frame, kind, part in timeline(sprites[COLLIDER])
           if frame == 3 and kind == 26 and part[:3] == b"\x09\x03\x00"]
    if hit != [bytes.fromhex("a5fea07f8000")]:
        raise ValueError("The Asteroid Belt boss hit transform has changed")
    if not any(frame == 23 and kind == 28 and part == b"\x03\x00"
               for frame, kind, part in timeline(sprites[CONTROLLER])):
        raise ValueError("The retained body must leave the display list on detector frame 23")
    defeats, = (part for frame, kind, part in timeline(sprites[CONTROLLER]) if frame == FIRST_DEFEAT_FRAME and kind == 12)
    # Push 0.0 and constant-pool index 8 ("generate"), then CallFunction and Pop.
    generate_call = bytes.fromhex("960b0006000000000000000008083d17")
    if defeats.count(generate_call) != DEBRIS_COUNT or b"boss6dead\0" not in defeats:
        raise ValueError("Unexpected wreck or debris spawn in detector frame 6")


def smoke_emitters(poses):
    parts = placements(poses.sprites[CONTROLLER], 4, SMOKE_DEPTHS)
    result = []
    for depth in SMOKE_DEPTHS:
        sprite, x, y, sx, sy = parts[depth]
        if sprite != 19 or sx != sy:
            raise ValueError(f"Smoke emitter at depth {depth} no longer uses uniform sprite 19")
        result.append({"x": x, "y": y, "scale": sx})
    return result


def turret_metadata(poses):
    collider, collider_x, collider_y, _, _ = placements(poses.sprites[CONTROLLER], 1, {3})[3]
    hull, hull_x, hull_y, _, _ = placements(poses.sprites[COLLIDER], 1, {3})[3]
    if (collider, hull) != (COLLIDER, HULL):
        raise ValueError("The live hull must inherit the two original registration offsets")
    return [
        {"key": f"turret_{symbol}", "source_symbol": symbol, "depth": depth,
         "x": round((collider_x + hull_x + x) * 20) / 20,
         "y": round((collider_y + hull_y + y) * 20) / 20,
         "source_scale": [sx, sy], "rotation_offset": 180}
        for depth, (symbol, x, y, sx, sy) in TURRET_DEPTHS.items()
    ]


def hull_layer(poses, body_frame, hit_frame, depths, light=None):
    hull = poses.pose(HULL, body_frame, depths, replace=(127, light) if light is not None else None)
    # The hidden hit detector is omitted. The additive hit color remains on the authored layer.
    collider = poses.pose(COLLIDER, hit_frame, {3}, replace=(HULL, hull))
    return poses.pose(CONTROLLER, 1, {3}, replace=(COLLIDER, collider))


def artwork(poses):
    lights = [poses.pose(127, frame) for frame in (1, 11)]
    groups = {}
    for suffix, hit_frame in (("", 2), ("_hit", 3)):
        groups["body" + suffix] = [hull_layer(poses, 1, hit_frame, {2})]
        for depth, (symbol, *_) in TURRET_DEPTHS.items():
            groups[f"turret_{symbol}" + suffix] = [hull_layer(poses, 1, hit_frame, {depth})]
        for state, body_frame in (("intact", 1), ("damaged", 2)):
            groups[state + suffix] = [hull_layer(poses, body_frame, hit_frame, {7, 8, 9}, light)
                                      for light in lights]
    return {
        **groups,
        "wreck": [poses.pose(WRECK, 1)],
        "debris": [poses.pose(315, 4, {1})],
        "core_flash": [poses.enlarged(109)],
        "fade_flash": [poses.enlarged(129)],
    }


def pack(output, groups, turrets):
    width = 1152
    shelves = []
    packed = []
    height = 0
    center = PIVOT * RASTER_SCALE
    origins = {turret["key"] + suffix: (turret["x"], turret["y"])
               for turret in turrets for suffix in ("", "_hit")}
    frames = {name: [None] * len(images) for name, images in groups.items()}
    tiles = []
    for name, images in groups.items():
        if any(image is None for image in images):
            raise ValueError(f"Missing visible artwork in {name}")
        if len({tile.tobytes() for _, tile in images}) != len(images):
            raise ValueError(f"{name} lost a light pose in the source export")
        for index, (box, tile) in enumerate(images):
            tiles.append((name, index, box, tile))

    for name, index, box, tile in sorted(tiles, key=lambda entry: -entry[3].height):
        padded_width = tile.width + 2
        if padded_width > width:
            raise ValueError(f"{name} is wider than the atlas")
        shelf = next((row for row in shelves if row[0] + padded_width <= width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        packed.append(((x, y), tile))
        offset_x, offset_y = origins.get(name, (0, 0))
        frames[name][index] = [x, y, tile.width, tile.height,
                               center + offset_x * RASTER_SCALE - box[0],
                               center + offset_y * RASTER_SCALE - box[1]]
    if height > 4096:
        raise ValueError("The Asteroid Belt boss atlas exceeds 4096 pixels")
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, tile in packed:
        atlas.paste(tile, position)
    path = "gfx/stage6-boss.png"
    save_checked_atlas(output / path, atlas, packed)
    return {"path": path, "frames": frames}


def export_audio(ffdec, ffmpeg, swf, definitions, poses, scratch, output):
    source_placements = {symbol: [] for symbol, _, _ in SOUNDS.values()}
    shots = []
    for sprite in (CONTROLLER, BOSS):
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
        raise ValueError("Unexpected set of Asteroid Belt boss shot sound frames")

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
        if len(pcm) < 2 * (seek + samples):
            raise ValueError(f"Sound {symbol} is shorter than its authored sample window")
        pcm = pcm[seek * 2:(seek + samples) * 2]
        if name == "engage":
            with wave.open(str(output / path), "wb") as clip:
                clip.setnchannels(1)
                clip.setsampwidth(2)
                clip.setframerate(11025)
                clip.writeframes(pcm)
        else:
            # These IDs and windows are shared with the Nuclear Factory source cues.
            with wave.open(str(PROJECT / "core/assets" / path), "rb") as shared:
                if (shared.getnchannels(), shared.getsampwidth(), shared.getframerate()) != (1, 2, 11025):
                    raise ValueError(f"Unexpected format for shared sound {symbol}")
                if shared.readframes(shared.getnframes()) != pcm:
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
        parser.error("The Asteroid Belt boss mapping applies to the supplied RaidenX revision")
    for directory in ("gfx", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(source)
    poses = FactoryPoses(definitions)
    verify_layout(poses)
    turrets = turret_metadata(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage6-boss-", dir=args.scratch_dir) as temporary:
        scratch = Path(temporary)
        manifest = {
            "source_sha256": SOURCE_DIGEST,
            "source_sprite": BOSS,
            "source_detector": CONTROLLER,
            "source_frame_rate": 60,
            "pixels_per_unit": RASTER_SCALE,
            "stage_scale_y": 65229 / 65536,
            "light_frames": LIGHT_DURATION,
            "damaged_panel_frame": 170,
            "atlas": pack(args.output, render(ffdec, poses, artwork(poses), scratch), turrets),
            "turrets": turrets,
            "smoke_emitters": smoke_emitters(poses),
            "flash_tracks": flash_tracks(poses, CONTROLLER, {38: (109, "core_flash"), 37: (129, "fade_flash")},
                                         FIRST_DEFEAT_FRAME, [(1, 12), (7, 33)]),
            "defeat_source_frames": [FIRST_DEFEAT_FRAME, LAST_DEFEAT_FRAME],
            "retained_body_ticks": 17,
            "wreck": {"source_symbol": WRECK, "root_depth": 37, "spawn_age": 0, "exit_y": 430,
                      "normal_scroll": 5 / 6, "warp_scroll": 3},
            "debris": {"source_symbol": 315, "source_frame": 4, "count": DEBRIS_COUNT,
                       "root_depth": 226, "spawn_age": 0},
            "sounds": export_audio(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, poses, scratch,
                                   args.output),
        }
    (args.output / "stage6-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported the Asteroid Belt boss hull, damage and defeat artwork, and source cues.")


if __name__ == "__main__":
    main()
