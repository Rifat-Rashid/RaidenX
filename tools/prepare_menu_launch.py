"""Export the SWF's New Game confirmation and menu-to-stage mosaic."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import PROJECT, checked_call, tags, tagged, visual_definitions
from prepare_menu_interactions import draw_button, root_placements


CONFIRM_FRAMES = 37
MOSAIC_FRAMES = 25


def hold_spark_timelines(definitions):
    for kind, body in definitions:
        symbol, = struct.unpack_from("<H", body)
        if kind != 39 or symbol not in (1290, 1291):
            yield kind, body
            continue
        timeline = bytearray(struct.pack("<HH", symbol, CONFIRM_FRAMES))
        frames = 0
        for tag, data in tags(body, 4):
            if tag in (26, 28, 1):
                timeline.extend(tagged(tag, data))
                frames += tag == 1
        timeline.extend(tagged(1) * (CONFIRM_FRAMES - frames))
        timeline.extend(tagged(0))
        yield kind, bytes(timeline)


def atlas(assets, name, art, divisor):
    images = list(art)
    bounds = [im.getbbox() for im in images]
    occupied = [rect for rect in bounds if rect is not None]
    if divisor == 1:
        box = (0, 0, *images[0].size)
    else:
        box = tuple((min if i < 2 else max)(rect[i] for rect in occupied) for i in range(4))
    width, height = box[2] - box[0], box[3] - box[1]
    columns, rows = 2048 // width, 2048 // height
    capacity = columns * rows
    unique = {}
    cells = []
    frame_map = [-1]
    for image, rect in zip(images, bounds, strict=True):
        if rect is None:
            frame_map.append(-1)
            continue
        picture = image.crop(box)
        pixels = picture.tobytes()
        if pixels not in unique:
            unique[pixels] = len(unique)
            cells.append(picture)
        frame_map.append(unique[pixels])
    paths = []
    for first in range(0, len(cells), capacity):
        page = cells[first:first + capacity]
        grid = Image.new("RGBA", (columns * width, ((len(page) + columns - 1) // columns) * height))
        for index, image in enumerate(page):
            grid.paste(image, (index % columns * width, index // columns * height))
        path = f"gfx/menu-launch-{name}-{len(paths)}.png"
        grid.save(assets / path, optimize=True)
        paths.append(path)
    return {
        "tile_width": width, "tile_height": height, "columns": columns, "rows": rows,
        "tiles_by_source_frame": frame_map, "atlas_paths": paths,
        "stage_rect": [box[0] / divisor, box[1] / divisor, width / divisor, height / divisor],
    }


def original_placement(source, root_frame, depth, symbol):
    data = root_placements(source, root_frame)[depth]
    if struct.unpack_from("<H", data, 3)[0] != symbol:
        raise ValueError(f"Missing the placement of source sprite {symbol}")
    return data


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    options = parser.parse_args()
    source = PROJECT / "r.swf"
    definitions = list(hold_spark_timelines(visual_definitions(source.read_bytes())))
    ffdec = ["java", "-jar", str(options.ffdec_jar)]
    assets = options.output
    (assets / "gfx").mkdir(parents=True, exist_ok=True)
    (assets / "audio").mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix="raidenx-launch-art-") as temporary:
        scratch = Path(temporary)
        confirm = original_placement(source.read_bytes(), 355, 343, 1291)
        mosaic = original_placement(source.read_bytes(), 359, 392, 1340)
        confirmation_art = draw_button(definitions, confirm, CONFIRM_FRAMES, ffdec, scratch, "confirm")
        mosaic_art = draw_button(definitions, mosaic, MOSAIC_FRAMES, ffdec, scratch, "mosaic", zoom=1)
        manifest = {
            "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
            "confirm": atlas(assets, "confirm", confirmation_art, 2),
            "mosaic": atlas(assets, "mosaic", mosaic_art, 1),
        }
        exported = scratch / "sounds"
        checked_call(ffdec + ["-selectid", "1292", "-export", "sound", str(exported), str(source)])
        sound, = exported.glob("1292*")
        cue = "audio/menu-launch.wav"
        checked_call([str(options.ffmpeg), "-hide_banner", "-loglevel", "error", "-y", "-i", str(sound),
                      "-c:a", "pcm_s16le", str(assets / cue)])
        manifest["cue"] = {"path": cue, "source_symbol": 1292}
    (assets / "menu-launch-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported original launch-confirmation sparks, mosaic and cue.")


if __name__ == "__main__":
    main()
