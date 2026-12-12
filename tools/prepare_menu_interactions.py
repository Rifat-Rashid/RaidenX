"""Extract the SWF's mouse button states and menu-controller sound cues."""

import argparse
import json
from pathlib import Path
import struct
import sys
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import PROJECT, checked_call, rectangle, tagged, visual_definitions
from prepare_start_screen import TITLE_UI_DEPTHS, export_static_layer
from prepare_startup_intro import title_credit_for_ffdec
from reference_stage1 import root_tags

sys.path.insert(0, str(PROJECT / "reverse_engineering/staging/menu"))
from extract import export_foreground, root_placements


# DefineButton2 records carry state flags, character ID, and layer depth.
START = (1085, 3, 966, ((1076, 2, 1), (1077, 2, 14), (1078, 3, 14), (1084, 4, 6)), 110)
PORTAL = (75, 1, 981, ((73, 3, 1), (74, 3, 14)), 1)
SOUNDS = {"move": 376, "confirm": 377, "back": 378, "load-error": 1256, "type": 1065}


def active_button(data, records):
    for character, depth, flags in records:
        record = struct.pack("<BHH", flags, character, depth)
        if data.count(record) != 1:
            raise ValueError(f"Missing button record for symbol {character}")
        data = data.replace(record, bytes([14 if flags == 1 else 1]) + record[1:])
    return data


def draw_button(definitions, place, frames, ffdec, scratch, name, zoom=2):
    movie = scratch / f"{name}.swf"
    rendered = scratch / name
    body = bytearray(rectangle(300 * 20, 350 * 20))
    body.extend(struct.pack("<HH", 60 * 256, frames))
    for kind, data in definitions:
        body.extend(tagged(kind, data))
    body.extend(tagged(26, place))
    body.extend(tagged(1) * frames)
    body.extend(tagged(0))
    movie.write_bytes(b"FWS\x06" + struct.pack("<I", len(body) + 8) + body)
    checked_call(ffdec + ["-zoom", str(zoom), "-export", "frame", str(rendered), str(movie)])
    for frame in range(1, frames + 1):
        with Image.open(rendered / f"{frame}.png") as art:
            yield art.convert("RGBA")


def button_atlas(source, definitions, ffdec, scratch, assets, name, button):
    identifier, first_frame, depth, records, frame_count = button
    place, = [data for frame, tag, data in root_tags(source)[1]
              if frame == first_frame and tag == 26 and struct.unpack_from("<H", data, 1)[0] == depth]
    if struct.unpack_from("<H", place, 3)[0] != identifier:
        raise ValueError(f"Missing authored placement for {name}")
    over = [(kind, active_button(data, records) if kind == 34 and
             int.from_bytes(data[:2], "little") == identifier else data) for kind, data in definitions]
    images = [*draw_button(definitions, place, 1, ffdec, scratch, f"{name}-idle"),
              *draw_button(over, place, frame_count, ffdec, scratch, f"{name}-active")]
    bounds = [art.getchannel("A").getbbox() for art in images]
    if bounds[0] is None or any(bound is None for bound in bounds[1:]):
        empty = [index for index, bound in enumerate(bounds) if bound is None]
        raise ValueError(f"Empty authored {name} button state at indices {empty}")
    left, top, right, bottom = [(min if i < 2 else max)(bound[i] for bound in bounds) for i in range(4)]
    width, height = right - left, bottom - top
    tiles = {}
    unique = []
    frame_map = []
    for image in images:
        art = image.crop((left, top, right, bottom))
        pixels = art.tobytes()
        if pixels not in tiles:
            tiles[pixels] = len(unique)
            unique.append(art)
        frame_map.append(tiles[pixels])
    if len(unique) < 2 or frame_count > 1 and len(unique) < 10:
        raise ValueError(f"FFDec did not render the original active {name} animation")
    columns = min(len(unique), 2048 // width)
    rows = min((len(unique) + columns - 1) // columns, 2048 // height)
    capacity = columns * rows
    paths = []
    for first in range(0, len(unique), capacity):
        page = unique[first:first + capacity]
        atlas = Image.new("RGBA", (columns * width, ((len(page) + columns - 1) // columns) * height))
        for index, art in enumerate(page):
            atlas.paste(art, (index % columns * width, index // columns * height))
        path = f"gfx/menu-button-{name}-{len(paths)}.png"
        atlas.save(assets / path, optimize=True)
        paths.append(path)
    return {"source_symbol": identifier, "columns": columns, "rows": rows,
            "tile_width": width, "tile_height": height, "atlas_paths": paths,
            "tiles_by_source_frame": frame_map,
            "pixel_rect": [left, top, width, height]}


def export_audio(source, ffdec, ffmpeg, scratch, assets):
    exported = scratch / "menu-sounds"
    symbols = ",".join(map(str, SOUNDS.values()))
    checked_call(ffdec + ["-selectid", symbols, "-export", "sound", str(exported), str(source)])
    data = {}
    for name, symbol in SOUNDS.items():
        path = f"audio/menu-{name}.wav"
        match, = (file for file in exported.iterdir() if file.stem.split("_", 1)[0] == str(symbol))
        checked_call([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-y",
                      "-i", str(match), "-c:a", "pcm_s16le", str(assets / path)])
        data[name] = {"path": path, "source_symbol": symbol}
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    args = parser.parse_args()
    source = PROJECT / "r.swf"
    assets = PROJECT / "core/assets"
    ffdec = ["java", "-jar", str(args.ffdec_jar)]
    definitions = visual_definitions(source.read_bytes())
    title = [(kind, title_credit_for_ffdec(data) if kind == 37 and data[:2] == struct.pack("<H", 80) else data)
             for kind, data in definitions]
    with TemporaryDirectory(prefix="raidenx-menu-interaction-") as temporary:
        scratch = Path(temporary)
        start = button_atlas(source, definitions, ffdec, scratch, assets, "start", START)
        portal = button_atlas(source, definitions, ffdec, scratch, assets, "portal", PORTAL)
        export_static_layer(ffdec, scratch, source, title, "title-ui", TITLE_UI_DEPTHS, 0).save(
            assets / "gfx/start-screen-foreground.png", optimize=True)
        export_foreground(ffdec, definitions, root_placements(source.read_bytes()), scratch, assets)
        audio = export_audio(source, ffdec, args.ffmpeg, scratch, assets)
    data = {"start": start, "portal": portal, "audio": audio}
    (assets / "menu-interaction-manifest.json").write_text(json.dumps(data, separators=(",", ":")) + "\n",
                                                          encoding="utf-8")
    print("Exported the original Start animation, portal button states, and five menu sounds")


if __name__ == "__main__":
    main()
