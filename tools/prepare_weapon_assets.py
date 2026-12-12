"""Export the authored RaidenX weapon, pickup and effect art and sound index."""

import argparse
from hashlib import sha256
import json
from math import ceil, floor
import os
from pathlib import Path
import shutil
import struct
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import (CANVAS, DISPLAY_DEPTH_OFFSET, DISPLAY_TAGS, PIVOT, PROJECT,
                            RASTER_SCALE, SOURCE_DIGEST, WEAPON_AUDIO, WEAPON_PICTURES,
                            checked_call, placement, rectangle, registered, render_source_movie,
                            tagged, tags, visual_definitions, visual_frame, weapon_index)


PICKUP_ART = {
    "vulcan": (282, 11, 1048, "itemget1"),
    "laser": (286, 11, 1050, "itemget2"),
    "plasma": (290, 11, 1052, "itemget3"),
    "nuclear": (153, 5, 297, None),
    "homing": (156, 5, 297, None),
    "bomb": (277, 1, 276, None),
    "full_power": (304, 5, 303, None),
    "extra_credit": (873, 5, 872, None),
    "fairy": (1450, 8, 1451, None),
}
NUCLEAR_FLIGHT = (1397, 1404, 1411, 1422)
EXTRA_IMPACTS = {"vulcan": (219, 5), "homing": (821, 7)}
SHIP_ART = {"vulcan": (1508, 337, 1507), "laser": (1509, 55, 57), "plasma": (1512, 339, 1511)}
SHIP_SHADOW_ALIAS = 59999
# Tick positions refer to each original bomb sprite, with blank frames kept.
BOMB_ART = {"red": (1355, 91, (1,)), "blue": (1358, 92, (1,)), "purple": (1361, 92, (1,))}
# Local bounds that can intersect the physical 300 × 350 game area. Purple
# bolts are stage-relative. Red and blue can follow any legal launch point.
BOMB_VISIBLE_BOUNDS = {"red": (-289, -340, 289, 302), "blue": (-285, -340, 285, 302),
                       "purple": (-120, -175, 180, 175)}
ATLAS_LIMIT = 2048
EXTRA_AUDIO = {
    "weapon-pickup-vulcan.wav": (1048, "itemget1"),
    "weapon-pickup-laser.wav": (1050, "itemget2"),
    "weapon-pickup-plasma.wav": (1052, "itemget3"),
    "weapon-pickup-secondary.wav": (297, None),
    "weapon-pickup-bomb.wav": (276, None),
    "weapon-pickup-full-power.wav": (303, None),
    "weapon-pickup-extra-credit.wav": (872, None),
    "weapon-pickup-fairy.wav": (1451, None),
    "weapon-pickup-maxed.wav": (270, "bonus"),
}


def path_for(name):
    return f"gfx/weapons/{name}.png"


def clip_movie(definitions, sprite, source_frames, ignored_depths, destination, *,
               canvas=(CANVAS, CANVAS), pivot=(PIVOT, PIVOT)):
    """Advance nested clips on the authored timeline while omitting collider depths."""
    width, height = canvas
    source = next(body for kind, body in definitions
                  if kind == 39 and struct.unpack_from("<H", body)[0] == sprite)
    sequence = bytearray(struct.pack("<HH", 60000, source_frames))
    source_frames_remaining = source_frames
    for kind, body in tags(source, 4):
        if kind == 1:
            sequence.extend(tagged(1))
            source_frames_remaining -= 1
            if source_frames_remaining == 0:
                break
        elif kind in DISPLAY_TAGS:
            depth = struct.unpack_from("<H", body, DISPLAY_DEPTH_OFFSET[kind])[0]
            if depth not in ignored_depths:
                sequence.extend(tagged(kind, body))
    sequence.extend(tagged(0))
    content = bytearray(rectangle(width * 20, height * 20))
    content.extend(struct.pack("<HH", 60 * 256, source_frames))
    for kind, body in definitions:
        content.extend(tagged(kind, body))
    content.extend(tagged(39, sequence))
    content.extend(placement(60000, pivot[0] * 20, pivot[1] * 20))
    content.extend(tagged(1) * source_frames)
    content.extend(tagged(0))
    destination.write_bytes(b"FWS\x06" + struct.pack("<I", len(content) + 8) + content)


def register_frames(ffdec, definitions, parts, scratch, output, graphics):
    movie = scratch / "weapons.swf"
    frames = scratch / "weapons"
    render_source_movie(definitions, list(parts.values()), movie)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(frames), str(movie)])
    for index, (name, (symbol, source_frame, _, _)) in enumerate(parts.items(), 1):
        path = path_for(name)
        data = registered(frames / f"{index}.png", output / path)
        graphics[path] = {"swf_symbol": symbol, "swf_frame": source_frame, **data}


def impact_frames(data):
    parts = {}
    for name, (symbol, count) in EXTRA_IMPACTS.items():
        keys = [f"{name}-impact-{i}" for i in range(1, count + 1)]
        parts.update({key: (symbol, frame, 0, 0) for frame, key in enumerate(keys, 1)})
        entry = data["homing_missile" if name == "homing" else name]
        entry.update(source_impact=symbol, impact_frames=[path_for(key) for key in keys], impact_frame_rate=60)
    data["vulcan"]["impact_sound"] = "audio/projectile.wav"
    data["laser"]["impact_x_offsets_by_art"] = [[0], [-6, 6], [0, -6, 6], [-6, 6, -12, 12], [-5, 5, -12, 12]]
    return parts


def ship_frames(data, definitions):
    parts = {}
    ships = {"source_selector": 1513, "shadow": path_for("ship-shadow")}
    for name, (source_sprite, hull, engine) in SHIP_ART.items():
        parts[f"ship-{name}"] = (hull, 1, 0, 0)
        parts[f"ship-{name}-thrust"] = (engine, 1, 0, 0)
        normal, thrust = path_for(f"ship-{name}"), path_for(f"ship-{name}-thrust")
        ships[name] = {"source_sprite": source_sprite, "normal": normal, "thrust": thrust,
                       "frames": [normal] * 3 + [thrust] * 3, "frame_ticks": 1}
    data["ships"] = ships
    source = next(body for kind, body in definitions if kind == 39 and struct.unpack_from("<H", body)[0] == 1513)
    definitions.extend(tags(visual_frame(source, 1, SHIP_SHADOW_ALIAS, (1,))))
    parts["ship-shadow"] = (SHIP_SHADOW_ALIAS, 1, 0, 0)
    return parts


def register_clips(ffdec, definitions, scratch, output, graphics, name, sprite, count, ignored_depths=()):
    movie = scratch / f"{name}.swf"
    frames = scratch / name
    clip_movie(definitions, sprite, count, ignored_depths, movie)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(frames), str(movie)])
    paths = []
    unique = {}
    for frame in range(1, count + 1):
        source = frames / f"{frame}.png"
        with Image.open(source) as picture:
            alpha = picture.convert("RGBA").getchannel("A")
            if alpha.getbbox() is None:
                paths.append(None)
                continue
        key = sha256(source.read_bytes()).hexdigest()
        if key not in unique:
            path = path_for(f"{name}-{frame}")
            data = registered(source, output / path)
            graphics[path] = {"swf_symbol": sprite, "swf_frame": frame, **data}
            unique[key] = path
        paths.append(unique[key])
    return paths


def pack_bomb_timeline(name, sprite, frames, graphics, source_root, output):
    files = list(dict.fromkeys(path for path in frames if path is not None))
    clip_left, clip_top, clip_right, clip_bottom = BOMB_VISIBLE_BOUNDS[name]
    visible_bounds = []
    for path in files:
        pivot_x, pivot_y = graphics[path]["pivot"]
        with Image.open(source_root / path) as art:
            left, top, right, bottom = art.getchannel("A").getbbox()
        visible_bounds.append((floor((left - pivot_x) / RASTER_SCALE), floor((top - pivot_y) / RASTER_SCALE),
                               ceil((right - pivot_x) / RASTER_SCALE), ceil((bottom - pivot_y) / RASTER_SCALE)))

    left = max(clip_left, min(box[0] for box in visible_bounds))
    top = max(clip_top, min(box[1] for box in visible_bounds))
    right = min(clip_right, max(box[2] for box in visible_bounds))
    bottom = min(clip_bottom, max(box[3] for box in visible_bounds))
    tile_width, tile_height = right - left, bottom - top
    columns, rows = ATLAS_LIMIT // tile_width, ATLAS_LIMIT // tile_height
    capacity = columns * rows
    paths, tiles, keys = [], {}, {}
    atlas = None

    def save_atlas(tile_count):
        path = path_for(f"bomb-{name}-atlas-{len(paths) + 1}")
        used_rows = ceil(tile_count / columns)
        atlas.crop((0, 0, tile_width * columns, tile_height * used_rows)).save(output / path, optimize=True)
        paths.append(path)

    for path in files:
        pivot_x, pivot_y = graphics[path]["pivot"]
        with Image.open(source_root / path) as source:
            art = source.crop((left * RASTER_SCALE + pivot_x, top * RASTER_SCALE + pivot_y,
                               right * RASTER_SCALE + pivot_x, bottom * RASTER_SCALE + pivot_y))
        art = art.resize((tile_width, tile_height), Image.Resampling.BOX)
        if art.getchannel("A").getbbox() is None:
            continue
        key = sha256(art.tobytes()).hexdigest()
        if key not in keys:
            tile = len(keys)
            cell = tile % capacity
            if cell == 0:
                if atlas is not None:
                    save_atlas(capacity)
                atlas = Image.new("RGBA", (tile_width * columns, tile_height * rows))
            atlas.paste(art, ((cell % columns) * tile_width, (cell // columns) * tile_height))
            keys[key] = tile
        tiles[path] = keys[key]
    if atlas is not None:
        save_atlas((len(keys) - 1) % capacity + 1)
    return {"source_sprite": sprite, "source_frame_rate": 60, "pixels_per_unit": 1, "pivot": [-left, -top],
            "tile_width": tile_width, "tile_height": tile_height, "columns": columns, "rows": rows,
            "tiles_by_source_frame": [-1, *(tiles.get(path, -1) for path in frames)], "atlas_paths": paths}


def export_audio(ffdec, ffmpeg, swf, scratch, output):
    audio = {**WEAPON_AUDIO, **EXTRA_AUDIO}
    exported = scratch / "sound"
    ids = ",".join(str(identifier) for identifier in sorted({identifier for identifier, _ in audio.values()}))
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    sources = {path.stem: path for path in exported.rglob("*") if path.is_file()}
    for name, (identifier, linkage) in audio.items():
        stem = f"{identifier}_{linkage}" if linkage else str(identifier)
        checked_call([ffmpeg, "-hide_banner", "-loglevel", "error", "-y", "-i", str(sources[stem]),
                      "-vn", "-c:a", "pcm_s16le", "-ar", "22050", str(output / "audio" / name)])
    return {f"audio/{name}": {"swf_sound": identifier, "linkage": linkage}
            for name, (identifier, linkage) in audio.items()}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, default=os.environ.get("FFDEC_JAR"))
    parser.add_argument("--ffmpeg", default=shutil.which("ffmpeg"))
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core" / "assets")
    args = parser.parse_args()
    if not args.ffdec or not args.ffmpeg:
        parser.error("Supply the FFDec JAR and FFmpeg executable paths")
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("These frame and sound mappings are specific to the supplied RaidenX revision")

    output = args.output.resolve()
    (output / "gfx" / "weapons").mkdir(parents=True, exist_ok=True)
    (output / "audio").mkdir(parents=True, exist_ok=True)
    # Already-used paths stay at their established locations for callers outside this pack.
    base = json.loads((PROJECT / "core" / "assets" / "asset-manifest.json").read_text(encoding="utf-8"))
    data = {"source_sha256": SOURCE_DIGEST, "graphics": {}, "audio": {}, **weapon_index(), "pickups": {}}
    for path in ("gfx/vulcan.png", "gfx/bomb.png"):
        data["graphics"][path] = base["graphics"][path]
    for name in ("vulcan.wav", "projectile.wav", "bomb.wav", "bomb-blast.wav"):
        path = f"audio/{name}"
        data["audio"][path] = base["audio"][path]
    parts = {name: (symbol, frame, 0, 0) for name, (symbol, frame) in WEAPON_PICTURES.items()}
    parts.update(impact_frames(data))
    parts.update({
        f"pickup-{name}-{frame}": (sprite, frame, 0, 0)
        for name, (sprite, frame_count, _, _) in PICKUP_ART.items()
        for frame in range(1, frame_count + 1)
    })
    parts.update({f"fairy-respawn-{frame}": (1457, frame, 0, 0) for frame in range(1, 9)})
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    definitions = visual_definitions(swf)
    parts.update(ship_frames(data, definitions))
    with TemporaryDirectory(prefix="raidenx-weapon-assets-") as directory:
        scratch = Path(directory)
        register_frames(ffdec, definitions, parts, scratch, output, data["graphics"])
        data["graphics"][data["ships"]["shadow"]].update(swf_symbol=1513, swf_depth=1)
        for name, (sprite, frame_count, sound_id, linkage) in PICKUP_ART.items():
            sound_name = next(clip for clip, source in EXTRA_AUDIO.items() if source == (sound_id, linkage))
            data["pickups"][name] = {
                "source_sprite": sprite, "frame_ticks": 1, "sound": f"audio/{sound_name}",
                "frames": [path_for(f"pickup-{name}-{frame}") for frame in range(1, frame_count + 1)],
            }
        data["pickups"]["maxed_sound"] = "audio/weapon-pickup-maxed.wav"
        data["pickups"]["fairy"]["respawn_frames"] = [path_for(f"fairy-respawn-{frame}") for frame in range(1, 9)]
        data["nuclear_missile"]["flight_frames_by_level"] = [
            register_clips(ffdec, definitions, scratch, output, data["graphics"],
                           f"nuclear-flight-{level}", sprite, 33 if level == 4 else 32)
            for level, sprite in enumerate(NUCLEAR_FLIGHT, 1)
        ]
        for name, (sprite, count, ignored_depths) in BOMB_ART.items():
            entry = data["bombs"][name]
            bomb_root = scratch / "registered-bombs"
            (bomb_root / "gfx" / "weapons").mkdir(parents=True, exist_ok=True)
            registration = {}
            frames = register_clips(ffdec, definitions, scratch, bomb_root, registration,
                                    f"bomb-{name}-frame", sprite, count, ignored_depths)
            entry["timeline"] = pack_bomb_timeline(name, sprite, frames, registration, bomb_root, output)
            entry["origin"] = [120, 175] if name == "purple" else "ship_on_launch"
        data["bombs"]["red"].update(launch_source_frame=2, blast_source_frame=31)
        data["bombs"]["purple"]["crackle_source_frames"] = [2, 7, 14, 17, 22, 54, 59, 66, 69, 74]
        data["audio"].update(export_audio(ffdec, args.ffmpeg, args.swf.resolve(), scratch, output))

    (output / "weapon-manifest.json").write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
    print(f"Exported {len(data['graphics'])} weapon image paths and {len(data['audio'])} original sound paths.")


if __name__ == "__main__":
    main()
