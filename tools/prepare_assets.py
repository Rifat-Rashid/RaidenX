"""Export registered PNGs and Android audio from the supplied RaidenX SWF.

Requires Pillow, JPEXS FFDec and FFmpeg. The supplied Ruffle title and menu
captures preserve the original script-driven screen composition.
"""

import argparse
from dataclasses import dataclass
from hashlib import sha256
import json
from math import ceil
import os
from pathlib import Path
import shutil
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave
import zlib

from PIL import Image, ImageChops, ImageFilter, ImageOps


PROJECT = Path(__file__).resolve().parents[1]
SOURCE_DIGEST = "333887ce6efd88aed74846120f3621c0f58a37cd91cdf448b8411fb7a9456efc"
DEFINITION_TAGS = {2, 6, 7, 8, 10, 11, 14, 20, 21, 22, 32, 33, 34, 35, 36, 37, 39, 46, 48}
DISPLAY_TAGS = {4, 5, 26, 28, 70}
DISPLAY_DEPTH_OFFSET = {4: 2, 5: 2, 26: 1, 28: 0, 70: 2}
RESULT_PANEL_DEPTHS = {1, 2, 13}
# Sprite 765 frame 2 plays the light at depth 3 and the short flash at depth 5.
# The separately exported timelines are drawn over the persistent hull at depths 1 and 2.
DESERT_CORE_DAMAGE_DEPTHS = {1, 2}
RASTER_SCALE = 2
CANVAS = 720
PIVOT = CANVAS // 2
STRIP_HEIGHT = 1024
INTRO_DOOR_FRAMES = (1, *range(31, 53))
INTRO_DOOR_COLUMNS = 6
PORTRAIT_MENU_PADDING = 325
TAKEOFF_SPRITE = 1674
TAKEOFF_FIRST_VISUAL_FRAME = 379
TAKEOFF_LAST_VISUAL_FRAME = 1485
TAKEOFF_CODE_PROMPT_DEPTH = 254
TAKEOFF_ATLAS_COLUMNS = 6
TAKEOFF_ATLAS_ROWS = 5
TAKEOFF_SOUND_SAMPLES = 546469
TAKEOFF_SOUND_SAMPLE_RATE = 11025

# Logical names map to the original display symbols. Boss art uses the live
# inner symbol so the outer timeline's offscreen entrance is not baked in.
ENEMIES = {
    23: 23, 111: 110, 142: 138, 149: 148, 162: 161, 169: 164, 170: 164,
    179: 178, 183: 182, 190: 189, 191: 189, 198: 195, 203: 202,
    206: 205, 209: 208, 216: 215, 319: 318, 321: 320,
    546: 546, 556: 556, 566: 566, 574: 574, 582: 582, 583: 583, 584: 584,
    585: 585, 586: 586, 588: 588, 598: 598, 603: 603, 608: 608, 621: 621,
    627: 627, 633: 633, 634: 634, 639: 639, 658: 658, 685: 685, 690: 690,
    698: 698, 703: 703, 708: 708, 713: 713, 718: 718, 723: 723, 726: 726,
    731: 731, 736: 736, 744: 744, 749: 749, 750: 750, 756: 756, 761: 761,
    768: 768, 773: 773, 778: 778, 779: 779, 790: 790, 797: 795, 798: 798,
    803: 803, 810: 810, 816: 816, 835: 835, 840: 839, 841: 839, 842: 839,
    843: 839, 855: 855, 862: 862, 868: 868, 887: 887, 888: 888, 898: 898,
    905: 905, 907: 907, 916: 916, 924: 924, 930: 930, 936: 936, 941: 941, 947: 947,
    949: 949, 960: 960, 965: 965, 966: 966, 972: 972, 973: 973, 979: 979,
    981: 981, 986: 986, 991: 991, 994: 994, 999: 999, 1004: 1004, 1006: 1006,
    1027: 1027,
}
ENEMY_SOURCE_FRAMES = {972: 92, 1004: 10}
ENEMY_VARIANTS = {
    # Pose 767's half-health action selects sprite 765 frame 2. The two
    # nested hull placements translate the artwork by (-5, 3) twips.
    "768-damaged": (765, 2, -5 / 20, 3 / 20),
    "905-deployed": (905, 61, 0, 0),
    "986-damaged": (985, 4, 0, 0),
    "991-damaged": (990, 4, 0, 0),
    "994-damaged": (993, 4, 0, 0),
}
# These frame-4 placements use the same source sprite 19 loop as the satellites.
# Preserve each pose's display-depth order and register offsets to the outer fly origin.
STAGE4_DAMAGE_SMOKE = {
    "756": {"pose_sprite": 754, "source_frame": 4, "emitters": [
        {"x": -33.05, "y": 1.75, "scale": 0.5},
        {"x": -6.25, "y": -7.85, "scale": 0.25},
        {"x": 36.35, "y": -3.5, "scale": 0.375},
        {"x": 11, "y": -13.4, "scale": 0.5},
    ]},
    "768": {"pose_sprite": 767, "source_frame": 4, "emitters": [
        {"x": -8.2, "y": -9.85, "scale": 0.5},
        {"x": -24, "y": -7.3, "scale": 0.25},
        {"x": 27.55, "y": 0.45, "scale": 0.375},
    ]},
    "773": {"pose_sprite": 772, "source_frame": 4, "emitters": [
        {"x": -14, "y": -9.3, "scale": 0.25},
        {"x": 9.55, "y": -0.55, "scale": 0.375},
    ]},
}
ENEMY_SHOTS = (220, 222, 224, 226, 230, 565, 567, 589, 650)
PICKUPS = {
    "274": (273, 2), "274-rare": (273, 3), "274-bonus": (273, 4),
    "278": (278, 2), "296": (295, 2), "296-laser": (295, 122), "296-plasma": (295, 242),
    "299": (298, 2), "299-alt": (298, 122), "305": (305, 1), "307": (307, 1),
    "835": (835, 1), "868": (868, 1), "874": (874, 1), "972": (972, 92),
}
WEAPON_PICTURES = {
    "vulcan-wide": (1388, 1), "vulcan-narrow": (1392, 1),
    **{f"laser-{level}": (symbol, 1)
       for level, symbol in enumerate((1373, 1375, 1377, 1379, 1382), 1)},
    **{f"laser-impact-{frame}": (819, frame) for frame in range(1, 6)},
    **{f"plasma-impact-{frame}": (1372, frame) for frame in range(2, 9)},
    "nuclear": (1396, 1), "nuclear-max-a": (1419, 1), "nuclear-max-b": (1420, 1),
    "homing": (45, 1),
    "bomb-blue-rays": (1173, 1), "bomb-blue-blast": (1177, 1),
    "bomb-purple-column": (1359, 1),
    **{f"nuclear-{level}-impact-{frame}": (symbol, frame)
       for level, (symbol, frames) in enumerate(((1402, 8), (1409, 9), (1417, 9), (1428, 9)), 1)
       for frame in range(2, frames + 1)},
}
WEAPON_AUDIO = {
    "laser-fire.wav": (1474, None),
    "nuclear-impact.wav": (1400, None), "homing-impact.wav": (46, None),
    "plasma-hit.wav": (1461, None), "plasma-discharge.wav": (1463, None),
    "bomb-blue-launch.wav": (1356, None), "bomb-blue-blast.wav": (1357, None),
    "bomb-purple-crackle.wav": (1360, None),
}
EFFECTS = {
    "vulcan.wav": (1484, None), "projectile.wav": (42, None),
    "bomb.wav": (1349, None), "bomb-blast.wav": (1350, None), "explosion.wav": (1350, None),
    "fighter-hit.wav": (167, None), "tank-hit.wav": (147, None),
    "item.wav": (1048, "itemget1"), "pause.wav": (1054, "pausesfx"), "confirm.wav": (1067, "back"),
    "startup-enemy-shot.wav": (1058, "eneshot"), "ending-bonus.wav": (1747, None),
    "boss1-charge.wav": (139, None),
    **WEAPON_AUDIO,
}


@dataclass(frozen=True)
class StageArt:
    prefix: str
    title: str
    artwork: int
    instance: int
    setup_frame: int
    x_twips: int
    y_twips: int
    scale_y_fixed: int
    underlay: tuple[int, int, int] | None
    banner: tuple[int, int]
    tracks: tuple[tuple[str, int, str], ...]
    transition_order: str | None = None


# The root PlaceObject2 transforms are encoded in twips and 16.16 fixed point.
# A transparent underlay leaves the original 1682 galaxy layer separable.
STAGES = (
    StageArt("forest", "Mildew Forest", 1342, 1343, 368, -879, -81080, 78400, (0, 32, 0), (1524, 3),
             (("stage-1.mp3", 1053, "lv1"),)),
    StageArt("city", "Basalt City", 1624, 1625, 371, -480, -149724, 99630, (0, 32, 0), (1632, 2),
             (("stage-2-intro.mp3", 1059, "lv2a"), ("stage-2-loop.mp3", 1061, "lv2b")), "above"),
    StageArt("harbour", "Rocky Harbour", 1635, 1636, 374, -1139, -140781, 96094, (0, 18, 40), (1643, 2),
             (("stage-3.mp3", 1063, "lv3"),), "below"),
    StageArt("desert", "Golden Desert", 1646, 1647, 377, -960, -119600, 76953, (72, 68, 48), (1654, 2),
             (("stage-4-intro.mp3", 1064, "lv4a"), ("stage-4-loop.mp3", 1066, "lv4b"))),
    StageArt("factory", "Nuclear Factory", 1656, 1657, 380, -1001, -120306, 91226, (72, 68, 48), (1679, 2),
             (("stage-5.mp3", 1068, "lv5"),), "below"),
    StageArt("asteroids", "Asteroid Belt", 1685, 1686, 383, -730, -112308, 81297, None, (1693, 2),
             (("stage-6.mp3", 1069, "lv6"),)),
    StageArt("battleship", "Dread Battleship", 1695, 1696, 386, -220, -88386, 75647, None, (1703, 2),
             (("stage-7.mp3", 1070, "lv7"),)),
    StageArt("hq", "Raiden HQ", 1709, 1709, 389, 0, -68600, 91843, None, (1717, 2),
             (("stage-2-intro.mp3", 1059, "lv2a"), ("stage-2-loop.mp3", 1061, "lv2b"))),
)


def tags(data, start=0):
    offset = start
    while offset < len(data):
        word, = struct.unpack_from("<H", data, offset)
        offset += 2
        kind, length = word >> 6, word & 63
        if length == 63:
            length, = struct.unpack_from("<I", data, offset)
            offset += 4
        end = offset + length
        if end > len(data):
            raise ValueError(f"Incomplete SWF tag {kind} at byte {offset}")
        yield kind, data[offset:end]
        offset = end


def tagged(kind, body=b""):
    size = len(body)
    header = struct.pack("<H", (kind << 6) | min(size, 63))
    if size >= 63:
        header += struct.pack("<I", size)
    return header + body


def pack_bits(fields):
    bits = "".join(format(value & ((1 << size) - 1), f"0{size}b") for value, size in fields)
    bits += "0" * (-len(bits) % 8)
    return int(bits, 2).to_bytes(len(bits) // 8, "big")


def rectangle(width, height):
    bit_count = max(width, height).bit_length() + 1
    return pack_bits([(bit_count, 5), *((v, bit_count) for v in (0, width, 0, height))])


def placement(symbol, x, y):
    bit_count = max(abs(x), abs(y)).bit_length() + 1
    matrix = pack_bits([(0, 2), (bit_count, 5), (x, bit_count), (y, bit_count)])
    return tagged(26, struct.pack("<BHH", 6, 1, symbol) + matrix)


def visual_frame(definition, frame, symbol, selected_depths=None):
    """Capture the authored display-list state while leaving out AVM1 actions."""
    display = bytearray()
    for kind, body in tags(definition, 4):
        if kind in DISPLAY_TAGS:
            depth, = struct.unpack_from("<H", body, DISPLAY_DEPTH_OFFSET[kind])
            if selected_depths is None or depth in selected_depths:
                display.extend(tagged(kind, body))
        elif kind == 1:
            frame -= 1
            if frame == 0:
                break
    if frame:
        raise ValueError("The requested display-list frame is outside the source timeline")
    return tagged(39, struct.pack("<HH", symbol, 1) + display + tagged(1) + tagged(0))


def visual_definitions(swf):
    data = zlib.decompress(swf[8:])
    tag_offset = (5 + (data[0] >> 3) * 4 + 7) // 8 + 4
    return [(kind, body) for kind, body in tags(data, tag_offset) if kind in DEFINITION_TAGS]


def render_source_movie(definitions, frames, output, width=CANVAS, height=CANVAS, origin=(PIVOT, PIVOT)):
    sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
    contents = bytearray(rectangle(width * 20, height * 20))
    contents.extend(struct.pack("<HH", 60 * 256, len(frames)))
    for kind, body in definitions:
        contents.extend(tagged(kind, body))
    for index, (symbol, source_frame, x, y) in enumerate(frames):
        if source_frame != 1:
            alias = 30000 + index
            selected_depths = RESULT_PANEL_DEPTHS if symbol == 541 else None
            if symbol == 765 and source_frame == 2:
                selected_depths = DESERT_CORE_DAMAGE_DEPTHS
            contents.extend(visual_frame(sprites[symbol], source_frame, alias, selected_depths))
            symbol = alias
        contents.extend(placement(symbol, round((origin[0] + x) * 20), round((origin[1] + y) * 20)))
        contents.extend(tagged(1))
        contents.extend(tagged(28, struct.pack("<H", 1)))
    contents.extend(tagged(0))
    output.write_bytes(b"FWS\x06" + struct.pack("<I", len(contents) + 8) + contents)


def placement_y_tag(matrix):
    bits = "".join(f"{byte:08b}" for byte in matrix)
    offset = 0

    def read(width):
        nonlocal offset
        value = int(bits[offset:offset + width], 2)
        offset += width
        return value

    for _ in range(2):
        if read(1):
            scale_or_skew_width = read(5)
            offset += 2 * scale_or_skew_width
    width = read(5)
    if not width:
        return 0
    offset += width
    y = read(width)
    return y - (1 << width) if y >> (width - 1) else y


def launcher_y_positions(definitions):
    launcher = next(body for kind, body in definitions if kind == 39 and body[:2] == struct.pack("<H", 890))
    positions = []
    y = None
    for kind, body in tags(launcher, 4):
        if kind == 26 and struct.unpack_from("<H", body, 1)[0] == 2:
            flags = body[0]
            if flags & 4:
                matrix_offset = 5 if flags & 2 else 3
                y = placement_y_tag(body[matrix_offset:])
        elif kind == 28 and body == b"\x02\x00":
            break
        elif kind == 1 and y is not None:
            positions.append(y)
    return positions


def checked_call(args):
    process = subprocess.run(args, stdout=subprocess.PIPE, stderr=subprocess.STDOUT, text=True,
                             errors="replace", check=False)
    if process.returncode:
        raise RuntimeError(process.stdout)


def export_effect(ffmpeg, source, path, definitions, symbol):
    """Decode a JPEXS sound at its native rate and keep only the SWF playback window."""
    sound = next(body for kind, body in definitions
                 if kind == 14 and struct.unpack_from("<H", body)[0] == symbol)
    flags, samples = struct.unpack_from("<BI", sound, 2)
    rate = {1: 11025, 2: 22050}[(flags >> 2) & 3]
    channels = 1 + (flags & 1)
    seek = 0
    if flags >> 4 == 2:
        seek, = struct.unpack_from("<h", sound, 7)
        if seek < 0 or source.read_bytes() != sound[9:]:
            raise ValueError(f"Unexpected MP3 payload or seek for sound {symbol}")
    # Both plasma sprites specify an out point in 44.1 kHz units. Other effects
    # use the full DefineSound interval, including script-linked bonus playback.
    if symbol in (1461, 1463):
        sprite = next(body for kind, body in definitions
                      if kind == 39 and struct.unpack_from("<H", body)[0] == symbol + 1)
        cue, = (body for kind, body in tags(sprite, 4)
                if kind == 15 and struct.unpack_from("<H", body)[0] == symbol)
        options, out_point = struct.unpack_from("<BI", cue, 2)
        if options != 0x12:  # SyncNoMultiple | HasOutPoint
            raise ValueError(f"Unexpected plasma sound options for {symbol}")
        samples = min(samples, out_point * rate // 44100)
    decoded = subprocess.check_output([str(ffmpeg), "-v", "error", "-i", str(source), "-vn",
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
    stride = channels * 2
    pcm = decoded[seek * stride:(seek + samples) * stride]
    if len(pcm) != samples * stride or not any(pcm):
        raise ValueError(f"Missing audio in authored window for sound {symbol}")
    with wave.open(str(path), "wb") as clip:
        clip.setnchannels(channels)
        clip.setsampwidth(2)
        clip.setframerate(rate)
        clip.writeframes(pcm)
    return {"sample_rate": rate, "samples": samples, "seek_samples": seek}


def half_rgb(source):
    red, green, blue, alpha = source.split()
    colors = [channel.point(lambda number: number // 2) for channel in (red, green, blue)]
    return Image.merge("RGBA", [*colors, alpha])


def registered(frame, destination, half_brightness=False):
    with Image.open(frame) as source:
        image = source.convert("RGBA")
    bounds = image.getchannel("A").getbbox()
    if bounds is None:
        raise ValueError(f"No artwork rendered for {destination.name}")
    middle = PIVOT * RASTER_SCALE
    x1, y1, x2, y2 = bounds
    half_width = max(middle - x1, x2 - middle)
    half_height = max(middle - y1, y2 - middle)
    cropped = image.crop((middle - half_width, middle - half_height,
                          middle + half_width, middle + half_height))
    (half_rgb(cropped) if half_brightness else cropped).save(destination, optimize=True)
    return {"pixels_per_unit": RASTER_SCALE, "pivot": [half_width, half_height]}


def prepare_background(source, output, stage):
    with Image.open(source) as image:
        image = image.convert("RGBA")
    # Sample at 1× world resolution and clip off the left side at the actual
    # stage placement. The retained bottom corresponds to Flash stage y=350.
    start_x = stage.x_twips / 20
    start_y = stage.y_twips / 20
    scale_y = stage.scale_y_fixed / 65536
    height = ceil(350 - start_y)
    fractional_start = height - (350 - start_y)
    if stage.prefix == "forest":
        # Keep shape 1342 below the original camera for the portrait takeoff.
        # Its painted terrain ends before the last few rows of the phone.
        extra = int(image.height / RASTER_SCALE * scale_y + start_y - 350)
        below = image.transform((300, extra), Image.Transform.AFFINE,
                                (RASTER_SCALE, 0, -start_x * RASTER_SCALE,
                                 0, RASTER_SCALE / scale_y, (350 - start_y) * RASTER_SCALE / scale_y),
                                Image.Resampling.BICUBIC)
        forest = Image.new("RGBA", below.size, (*stage.underlay, 255))
        forest.alpha_composite(half_rgb(below))
        forest.convert("RGB").save(output / "gfx/forest-launch.png", optimize=True)
    transformed = image.transform((300, height), Image.Transform.AFFINE,
                                  (RASTER_SCALE, 0, -start_x * RASTER_SCALE,
                                   0, RASTER_SCALE / scale_y, -fractional_start * RASTER_SCALE / scale_y),
                                  Image.Resampling.BICUBIC)
    tinted = half_rgb(transformed)
    if stage.underlay is not None and stage.transition_order != "below":
        underlay = Image.new("RGBA", transformed.size, (*stage.underlay, 255))
        underlay.alpha_composite(tinted)
        tinted = underlay.convert("RGB")
    strips = []
    for index, bottom in enumerate(range(height, 0, -STRIP_HEIGHT)):
        top = max(0, bottom - STRIP_HEIGHT)
        path = f"gfx/{stage.prefix}-{index}.png"
        tinted.crop((0, top, 300, bottom)).save(output / path, optimize=True)
        strips.append({"path": path, "width": 300, "height": bottom - top, "top": top})
    return strips


def stage_underlay(output, stage):
    if stage.underlay is None:
        return "gfx/galaxy.png"
    if stage.transition_order == "below":
        path = f"gfx/{stage.prefix}-base.png"
        Image.new("RGB", (1, 1), stage.underlay).save(output / path, optimize=True)
        return path
    return None


def prepare_intro_doors(render_directory, first_index, destination):
    atlas_rows = ceil(len(INTRO_DOOR_FRAMES) / INTRO_DOOR_COLUMNS)
    atlas = Image.new("RGBA", (300 * INTRO_DOOR_COLUMNS, 350 * atlas_rows))
    middle = PIVOT * RASTER_SCALE
    for index in range(len(INTRO_DOOR_FRAMES)):
        with Image.open(render_directory / f"{first_index + index}.png") as source:
            tile = source.crop((middle - 300, middle - 350, middle + 300, middle + 350))
            tile = tile.resize((300, 350), Image.Resampling.LANCZOS)
        atlas.paste(tile, (300 * (index % INTRO_DOOR_COLUMNS), 350 * (index // INTRO_DOOR_COLUMNS)))
    atlas.save(destination, optimize=True)


def render_timeline_movie(definitions, sprite_id, destination, hidden_depths=(), origin_twips=(0, 0)):
    sprite = next(body for kind, body in definitions
                  if kind == 39 and body[:2] == struct.pack("<H", sprite_id))
    frame_count, = struct.unpack_from("<H", sprite, 2)
    contents = bytearray(rectangle(300 * 20, 350 * 20))
    contents.extend(struct.pack("<HH", 60 * 256, frame_count))
    for kind, body in definitions:
        contents.extend(tagged(kind, body))
    display = bytearray()
    for kind, body in tags(sprite, 4):
        if kind in DISPLAY_TAGS:
            depth, = struct.unpack_from("<H", body, DISPLAY_DEPTH_OFFSET[kind])
            if depth not in hidden_depths:
                display.extend(tagged(kind, body))
        elif kind == 1:
            display.extend(tagged(kind, body))
    if origin_twips == (0, 0):
        contents.extend(display)
    else:
        alias = 60000
        contents.extend(tagged(39, struct.pack("<HH", alias, frame_count) + display + tagged(0)))
        contents.extend(placement(alias, *origin_twips))
        contents.extend(tagged(1) * frame_count)
    contents.extend(tagged(0))
    destination.write_bytes(b"FWS\x06" + struct.pack("<I", len(contents) + 8) + contents)
    return frame_count


def export_timeline_atlas(ffdec, definitions, scratch, output, sprite_id, prefix,
                          first_visual_frame, last_visual_frame, hidden_depths=(), origin_twips=(0, 0)):
    movie = scratch / f"{prefix}.swf"
    rendered = scratch / prefix
    frame_count = render_timeline_movie(definitions, sprite_id, movie, hidden_depths, origin_twips)
    frame_range = f"{first_visual_frame}-{last_visual_frame}"
    checked_call(ffdec + ["-select", frame_range, "-export", "frame", str(rendered), str(movie)])

    width, height = 300, 350
    columns, rows = TAKEOFF_ATLAS_COLUMNS, TAKEOFF_ATLAS_ROWS
    capacity = columns * rows
    atlas_size = (width * columns, height * rows)
    atlas_paths = []
    tiles_by_source_frame = [-1] * (frame_count + 1)
    previous_frame = None
    tile_number = -1
    atlas = None

    def save_atlas():
        path = f"gfx/{prefix}-{len(atlas_paths):02}.png"
        atlas.save(output / path, optimize=True)
        atlas_paths.append(path)

    for source_frame in range(first_visual_frame, last_visual_frame + 1):
        with Image.open(rendered / f"{source_frame}.png") as source:
            image = source.convert("RGBA")
        if image.size != (width, height):
            raise ValueError(f"Unexpected stage size {image.size} in {prefix} frame {source_frame}")
        if image.getchannel("A").getbbox() is None:
            previous_frame = None
            continue
        pixels = image.tobytes()
        if pixels != previous_frame:
            tile_number += 1
            cell = tile_number % capacity
            if cell == 0:
                if atlas is not None:
                    save_atlas()
                atlas = Image.new("RGBA", atlas_size)
            atlas.paste(image, (width * (cell % columns), height * (cell // columns)))
            previous_frame = pixels
        tiles_by_source_frame[source_frame] = tile_number
    if atlas is not None:
        save_atlas()

    return {
        "source_sprite": sprite_id, "source_frame_rate": 60,
        "first_frame": 1, "last_frame": frame_count,
        "tile_width": width, "tile_height": height, "columns": columns, "rows": rows,
        "tiles_by_source_frame": tiles_by_source_frame, "atlas_paths": atlas_paths,
    }


def export_factory_takeoff(ffdec, definitions, scratch, output):
    # Sprite 1665 stays on its blank first frame unless Ctrl is pressed.
    # FFDec raster playback does not execute that stop().
    timeline = export_timeline_atlas(ffdec, definitions, scratch, output, TAKEOFF_SPRITE, "factory-takeoff",
                                     TAKEOFF_FIRST_VISUAL_FRAME, TAKEOFF_LAST_VISUAL_FRAME,
                                     (TAKEOFF_CODE_PROMPT_DEPTH,))
    return {
        **timeline, "first_frame": 2,
        "sound_samples": TAKEOFF_SOUND_SAMPLES,
        "sound_sample_rate": TAKEOFF_SOUND_SAMPLE_RATE, "final_hold_ticks": 61,
        "audio": "audio/stage-5-takeoff.mp3",
    }


def extend_menu_band(band, seam, shade, top):
    height = band.height
    seam_y = height - 1 if top else 0
    # Match the environment's broad color at the seam without extending the
    # small credit glyphs or the sharp outlines of the original composition.
    seam = seam.filter(ImageFilter.MedianFilter(7)).filter(ImageFilter.GaussianBlur(10))
    band_edge = band.crop((0, seam_y, band.width, seam_y + 1)).filter(ImageFilter.GaussianBlur(10))
    light = ImageChops.subtract(seam, band_edge).resize(band.size)
    dark = ImageChops.subtract(band_edge, seam).resize(band.size)
    corrected = ImageChops.subtract(ImageChops.add(band, light), dark)
    distance = [abs(y - seam_y) for y in range(height)]
    mask = Image.new("L", (1, height))
    mask.putdata([round(255 * max(0, 1 - distance_px / 50) ** 2) for distance_px in distance])
    blended = Image.composite(corrected, band, mask.resize(band.size))
    mask.putdata([round(155 * (distance_px / (height - 1)) ** 1.55) for distance_px in distance])
    return Image.composite(Image.new("RGB", band.size, shade), blended, mask.resize(band.size))


def prepare_portrait_menu(menu_path, sky_path, tree_path, destination):
    width = 600
    stage_height = 700
    padding = PORTRAIT_MENU_PADDING
    with Image.open(menu_path) as image:
        # The Ruffle capture carries its white focus outline around the stage.
        menu = image.convert("RGB").crop((1, 1, 597, 697)).resize((width, stage_height), Image.Resampling.LANCZOS)
    with Image.open(sky_path) as image:
        sky = image.convert("RGB").point(lambda value: (value // 2 + 128) // 2).convert("RGBA")
    with Image.open(tree_path) as image:
        tree = half_rgb(image.convert("RGBA"))

    # This is the forest placement on frame 30 of the menu's 1188 backdrop.
    forest_scale = 84437 / 65536
    scene = Image.new("RGBA", (width, 900))
    scene.paste(sky, (0, 0))
    scene.paste(sky.crop((0, 699, width, 700)).resize((width, 200)), (0, 700))
    forest = tree.transform(scene.size, Image.Transform.AFFINE,
                            (1 / forest_scale, 0, 422.9 - 248.5 / forest_scale,
                             0, 1 / forest_scale, 351.9 - 448.5 / forest_scale),
                            Image.Resampling.BICUBIC)
    scene.alpha_composite(forest)
    scene = scene.convert("RGB")

    # Continue the clipped upper canopy and reveal the authored ground below.
    canopy = ImageOps.flip(scene.crop((0, 0, width, 100))).resize((width, padding), Image.Resampling.BICUBIC)
    ground = scene.crop((0, stage_height, width, 898)).resize((width, padding), Image.Resampling.BICUBIC)
    upper = extend_menu_band(canopy, menu.crop((0, 0, width, 1)), (15, 27, 25), top=True)
    lower = extend_menu_band(ground, menu.crop((0, stage_height - 1, width, stage_height)), (26, 34, 20), top=False)
    portrait = Image.new("RGB", (width, stage_height + padding * 2))
    portrait.paste(upper, (0, 0))
    portrait.paste(menu, (0, padding))
    portrait.paste(lower, (0, padding + stage_height))
    portrait.save(destination, optimize=True)


def export_stage_art(ffdec, definitions, swf_path, scratch, output):
    stage_sources = scratch / "backgrounds"
    shape_ids = ",".join(str(stage.artwork) for stage in STAGES if stage.artwork != stage.instance)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-selectid", shape_ids, "-format", "shape:png",
                          "-export", "shape", str(stage_sources), str(swf_path)])
    manifest = {}
    for number, stage in enumerate(STAGES, 1):
        if stage.artwork == stage.instance:
            # Stage 8 includes several shapes and morphs in one sprite. Render
            # from its registration point so the transformed layers stay aligned.
            compound_movie = scratch / "compound.swf"
            compound_directory = scratch / "compound"
            source_height = ceil((350 - stage.y_twips / 20) * 65536 / stage.scale_y_fixed)
            render_source_movie(definitions, [(stage.artwork, 1, 0, 0)], compound_movie,
                                width=300, height=source_height, origin=(0, 0))
            checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame",
                                  str(compound_directory), str(compound_movie)])
            source = compound_directory / "1.png"
        else:
            source = next(stage_sources.rglob(f"{stage.artwork}.png"))
        manifest[stage.prefix] = {
            "stage": number, "shape": stage.artwork, "instance": stage.instance,
            "root_setup_frame": stage.setup_frame, "initial_x": stage.x_twips / 20,
            "initial_y": stage.y_twips / 20, "scale_y": stage.scale_y_fixed / 65536,
            "underlay": stage_underlay(output, stage), "source_base_rgb": stage.underlay,
            "previous_stage": number - 1 if stage.transition_order else None,
            "transition_order": stage.transition_order,
            "banner": f"gfx/stage-{number}-banner.png",
            "number_card": f"gfx/stage-{number}-number.png",
            "number_card_ticks": 31 if number == 6 else 16,
            "banner_ticks": 106,
            "card_origin": [150, 96],
            "tracks": [f"audio/{name}" for name, _, _ in stage.tracks],
            "strips_bottom_first": prepare_background(source, output, stage),
        }
    return manifest


def stage_index(manifest):
    stages = []
    for number, stage in enumerate(STAGES, 1):
        authored = manifest[stage.prefix]
        audio = authored["tracks"]
        stages.append({
            "id": number, "title": stage.title, "strip_prefix": f"gfx/{stage.prefix}-",
            "strip_count": len(authored["strips_bottom_first"]),
            "background_type": "opaque" if stage.underlay is not None else "galaxy",
            "banner": authored["banner"], "number_card": authored["number_card"],
            "number_card_ticks": authored["number_card_ticks"], "banner_ticks": authored["banner_ticks"],
            "card_origin": authored["card_origin"],
            "audio_intro": audio[0] if len(audio) == 2 else None, "audio_loop": audio[-1],
        })
    return stages


def weapon_index():
    def asset(name):
        return f"gfx/weapons/{name}.png"

    return {
        "vulcan": {
            "shot": "gfx/vulcan.png", "wide_shot": asset("vulcan-wide"), "narrow_shot": asset("vulcan-narrow"),
            "source_slots": [1391, 1395], "fire_sound": "audio/vulcan.wav",
        },
        "laser": {
            "shots_by_level": [asset(f"laser-{level}") for level in range(1, 6)],
            "impact_frames": [asset(f"laser-impact-{frame}") for frame in range(1, 6)],
            "source_controller": 1384, "source_impact": 819, "impact_frame_rate": 60,
            "fire_sound": "audio/laser-fire.wav", "fire_source_frame": 3,
            "impact_y_offset": -24, "impact_sound": "audio/projectile.wav",
        },
        "plasma": {
            "source_controller": 1473, "source_levels": list(range(1465, 1473)),
            "arc_source_frames": [2, 4], "width_multipliers_per_level": [3, 2, 1],
            "color_by_source_frame": {"2": ["#f98af1", "#7f3e78", "#ffdfff"],
                                      "4": ["#fddffb", "#c182bb", "#ffffff"]},
            "outer_and_inner_alpha": 0.75, "middle_from_level": 4,
            "middle_alpha_untargeted": 1.0, "middle_alpha_locked_on": 0.5,
            "impact_frames": [asset(f"plasma-impact-{frame}") for frame in range(2, 9)],
            "impact_frame_rate": 60, "impact_scale": 0.625, "impact_alpha": 0.75,
            "hit_sound": "audio/plasma-hit.wav", "discharge_sound": "audio/plasma-discharge.wav",
        },
        "nuclear_missile": {
            "shot": asset("nuclear"), "max_level_shot_frames": [asset("nuclear-max-a"), asset("nuclear-max-b")],
            "source_controller": 1430, "source_impact_by_level": [1402, 1409, 1417, 1428],
            "impact_frames_by_level": [[asset(f"nuclear-{level}-impact-{frame}")
                                        for frame in range(2, last + 1)]
                                       for level, last in enumerate((8, 9, 9, 9), 1)],
            "impact_frame_rate": 60, "impact_sound": "audio/nuclear-impact.wav",
        },
        "homing_missile": {
            "shot": asset("homing"), "source_controller": 1436,
            "source_steering_by_level": [1432, 1433, 1434, 1435], "impact_sound": "audio/homing-impact.wav",
        },
        "bombs": {
            "red": {"source_sprite": 1355, "projectile": "gfx/bomb.png",
                    "launch_sound": "audio/bomb.wav", "blast_sound": "audio/bomb-blast.wav"},
            "blue": {"source_sprite": 1358, "ray": asset("bomb-blue-rays"),
                     "blast": asset("bomb-blue-blast"),
                     "launch_sound": "audio/bomb-blue-launch.wav", "blast_sound": "audio/bomb-blue-blast.wav",
                     "launch_source_frame": 2, "blast_source_frame": 31},
            "purple": {"source_sprite": 1361, "column": asset("bomb-purple-column"),
                       "crackle_sound": "audio/bomb-purple-crackle.wav", "sound_source_frame": 74},
        },
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, default=os.environ.get("FFDEC_JAR"), required=False)
    parser.add_argument("--ffmpeg", default=shutil.which("ffmpeg"))
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--reference", type=Path, default=PROJECT / "reverse_engineering" / "reference")
    parser.add_argument("--output", type=Path, default=PROJECT / "core" / "assets")
    args = parser.parse_args()
    if not args.ffdec or not args.ffmpeg:
        parser.error("Supply paths to FFDec (--ffdec or FFDEC_JAR) and FFmpeg (--ffmpeg)")
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("These asset mappings are authored for the RaidenX SWF in this project")

    output = args.output
    for directory in ("gfx/enemies", "gfx/shots", "gfx/pickups", "gfx/weapons", "audio"):
        (output / directory).mkdir(parents=True, exist_ok=True)
    for original, name in (("title.png", "title.png"), ("main-menu.png", "menu.png")):
        shutil.copyfile(args.reference / original, output / "gfx" / name)

    pictures = {
        "player": (337, 1, 0, 0), "player-thrust": (1507, 1, 0, 0),
        "vulcan": (1385, 1, 0, 0), "enemy-shot": (223, 1, 0, 0),
        "bomb": (1347, 1, 0, 0), "explosion": (20, 1, 0, 0),
        "hud-life": (1226, 1, 0, 0), "hud-bomb": (1535, 1, -13, -311),
        "launcher": (889, 1, 0, 0), "stage-clear-panel": (541, 228, 150, 175),
        "factory-interior": (1660, 1, -150, -175),
        "factory-underlay": (1020, 2, -150, -175),
        "galaxy": (1682, 1, 0, 0),
        **{f"galaxy-{frame}": (1682, frame, 0, 0) for frame in range(2, 5)},
        **{f"stage-{number}-banner": (*stage.banner, 0, 0) for number, stage in enumerate(STAGES, 1)},
        **{f"stage-{number}-number": (stage.banner[0], stage.banner[1] - 1, 0, 0)
           for number, stage in enumerate(STAGES, 1)},
        **{f"enemies/{identifier}": (source, ENEMY_SOURCE_FRAMES.get(identifier, 1), 0, 0)
           for identifier, source in ENEMIES.items()},
        **{f"enemies/{name}": source for name, source in ENEMY_VARIANTS.items()},
        **{f"shots/{identifier}": (identifier, 1, 0, 0) for identifier in ENEMY_SHOTS},
        **{f"pickups/{name}": (symbol, frame, 0, 0) for name, (symbol, frame) in PICKUPS.items()},
        **{f"weapons/{name}": (symbol, frame, 0, 0) for name, (symbol, frame) in WEAPON_PICTURES.items()},
        **{f"bomb-blast-{frame}": (1355, frame, 0, 0) for frame in (33, *range(36, 92, 4))},
    }
    audio = {
        **{name: (identifier, linkage) for stage in STAGES for name, identifier, linkage in stage.tracks},
        "stage-1-boss.mp3": (1049, "lvboss1"),
        "stage-1-boss-loop.mp3": (1051, "lvboss2"),
        "stage-5-takeoff.mp3": (1072, "takeoff"),
        "boss-2.mp3": (1051, "lvboss2"), "ending.mp3": (1071, "lv8"),
        "title.mp3": (1055, "intro1"), "menu.mp3": (1057, "intro2"),
        **EFFECTS,
    }
    manifest = {"source_sha256": SOURCE_DIGEST, "graphics": {}, "audio": {}}
    definitions = visual_definitions(swf)
    ffdec = ["java", "-jar", str(args.ffdec)]
    with TemporaryDirectory(prefix="raidenx-assets-") as scratch:
        scratch = Path(scratch)
        menu_layers = scratch / "menu-layers"
        checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-selectid", "1096,1097", "-format", "shape:png",
                              "-export", "shape", str(menu_layers), str(args.swf)])
        prepare_portrait_menu(args.reference / "main-menu.png", menu_layers / "1096.png", menu_layers / "1097.png",
                              output / "gfx/menu-portrait.png")
        render_movie = scratch / "registered.swf"
        render_directory = scratch / "registered"
        door_frames = [(1543, source_frame, 0, 0) for source_frame in INTRO_DOOR_FRAMES]
        render_source_movie(definitions, [*pictures.values(), *door_frames], render_movie)
        checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(render_directory), str(render_movie)])
        audio_ids = ",".join(str(identifier) for identifier in sorted({identifier for identifier, _ in audio.values()}))
        checked_call(ffdec + ["-selectid", audio_ids, "-export", "sound", str(scratch / "audio"), str(args.swf)])

        for index, (name, (symbol, frame, _, _)) in enumerate(pictures.items(), 1):
            path = f"gfx/{name}.png"
            graphic = registered(render_directory / f"{index}.png", output / path, half_brightness=symbol == 1682)
            manifest["graphics"][path] = {"swf_symbol": symbol, "swf_frame": frame, **graphic}
        shutil.copyfile(output / "gfx/enemies/169.png", output / "gfx/fighter.png")
        shutil.copyfile(output / "gfx/enemies/198.png", output / "gfx/tank.png")
        manifest.update(export_stage_art(ffdec, definitions, args.swf, scratch, output))
        manifest["factory_boss_underlay"] = {
            "path": "gfx/factory-underlay.png", "root_depth": 2, "origin": [150, 175],
            "first_visible_scroll": 5815.3, "terrain_end_scroll": 6365.3,
            "last_takeoff_frame": 384,
        }
        manifest["factory_takeoff"] = export_factory_takeoff(ffdec, definitions, scratch, output)

        launcher_positions = launcher_y_positions(definitions)
        y_path = "gfx/launcher-y.txt"
        (output / y_path).write_text("\n".join(map(str, launcher_positions)) + "\n", encoding="utf-8")
        manifest["launcher"] = {"sprite": 890, "shape": 889, "x_pixels": 150,
                                "y_twips_by_source_frame_1_to_135": y_path}
        door_path = "gfx/intro-doors.png"
        prepare_intro_doors(render_directory, len(pictures) + 1, output / door_path)
        manifest["intro_doors"] = {"sprite": 1543, "path": door_path, "tile_size": [300, 350],
                                   "columns": INTRO_DOOR_COLUMNS, "source_frames": INTRO_DOOR_FRAMES}

        clips = [clip for clip in (scratch / "audio").rglob("*") if clip.is_file()]
        for name, (identifier, linkage) in audio.items():
            stem = f"{identifier}_{linkage}" if linkage else str(identifier)
            source = next(clip for clip in clips if clip.stem == stem)
            path = output / "audio" / name
            entry = {"swf_sound": identifier, "linkage": linkage}
            if source.suffix == path.suffix == ".mp3":
                shutil.copyfile(source, path)
            else:
                entry.update(export_effect(args.ffmpeg, source, path, definitions, identifier))
            manifest["audio"][f"audio/{name}"] = entry

    manifest["screens"] = {"gfx/title.png": "Ruffle title capture", "gfx/menu.png": "Ruffle main menu capture"}
    manifest["portrait_menu"] = {"path": "gfx/menu-portrait.png", "size": [600, 1350],
                                 "source_menu_rect": [0, PORTRAIT_MENU_PADDING, 600, 700],
                                 "source_shapes": [1096, 1097]}
    manifest["stages"] = stage_index(manifest)
    manifest["weapons"] = weapon_index()
    manifest["stage4_damage_smoke"] = STAGE4_DAMAGE_SMOKE
    manifest_path = output / "asset-manifest.json"
    if manifest_path.exists():
        previous = json.loads(manifest_path.read_text(encoding="utf-8"))
        hud_font = previous.get("hud_counter_font")
        if previous.get("source_sha256") == SOURCE_DIGEST and hud_font and (output / hud_font["path"]).is_file():
            # The HUD uses observed Ruffle device-font rasterization, which is
            # exported separately by prepare_hud_counter_font.py.
            manifest["hud_counter_font"] = hud_font
    manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Prepared {len(pictures)} registered images, {len(audio)} original sounds, and {len(STAGES)} stage backgrounds.")


if __name__ == "__main__":
    main()
