"""Pack the RaidenX rescue fairy and floating prize clips into registered PNG atlases."""

import argparse
from hashlib import sha256
import json
from math import ceil
import os
from pathlib import Path
from tempfile import TemporaryDirectory

from PIL import Image, ImageChops

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, visual_definitions
from prepare_weapon_assets import clip_movie


CANVAS = (160, 560)
PIVOT = (80, 400)
ATLAS_LIMIT = 1024


def export_timeline(ffdec, definitions, scratch, output, name, sprite, count):
    movie = scratch / f"{name}.swf"
    rendered = scratch / name
    # The second and subsequent frames play the nested AVM1-free visual
    # timelines. Depth 1 is the source collider, which is not visible.
    clip_movie(definitions, sprite, count, (1,), movie, canvas=CANVAS, pivot=PIVOT)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])
    size = tuple(extent * RASTER_SCALE for extent in CANVAS)
    images = []
    bounds = []
    for source_frame in range(1, count + 1):
        with Image.open(rendered / f"{source_frame}.png") as source:
            image = source.convert("RGBA")
        if image.size != size:
            raise ValueError(f"Unexpected bounds for sprite {sprite}, frame {source_frame}: {image.size}")
        box = image.getchannel("A").getbbox()
        if box is not None:
            if min(box[0], box[1], size[0] - box[2], size[1] - box[3]) <= 0:
                raise ValueError(f"Sprite {sprite}, frame {source_frame} exceeds the extraction canvas")
            bounds.append(box)
        images.append(image if box else None)

    left, top = min(box[0] for box in bounds), min(box[1] for box in bounds)
    right, bottom = max(box[2] for box in bounds), max(box[3] for box in bounds)
    tile_width, tile_height = right - left, bottom - top
    columns = min(count, ATLAS_LIMIT // tile_width)
    rows = ATLAS_LIMIT // tile_height
    capacity = columns * rows
    atlas_paths, tiles_by_source_frame = [], [-1]
    registered, atlas = {}, None

    def save_atlas(occupied):
        path = f"gfx/weapons/{name}-{len(atlas_paths) + 1}.png"
        used = (tile_width * columns, tile_height * ceil(occupied / columns))
        atlas.crop((0, 0, *used)).save(output / path, optimize=True)
        atlas_paths.append(path)

    for source in images:
        if source is None:
            tiles_by_source_frame.append(-1)
            continue
        cropped = source.crop((left, top, right, bottom))
        key = sha256(cropped.tobytes()).hexdigest()
        if key not in registered:
            tile = len(registered)
            cell = tile % capacity
            if cell == 0:
                if atlas is not None:
                    save_atlas(capacity)
                atlas = Image.new("RGBA", (columns * tile_width, rows * tile_height))
            atlas.paste(cropped, ((cell % columns) * tile_width, (cell // columns) * tile_height))
            registered[key] = tile
        tiles_by_source_frame.append(registered[key])
    save_atlas((len(registered) - 1) % capacity + 1)

    for source, tile in zip(images, tiles_by_source_frame[1:]):
        if tile < 0:
            assert source is None
            continue
        page, cell = divmod(tile, capacity)
        x, y = cell % columns * tile_width, cell // columns * tile_height
        with Image.open(output / atlas_paths[page]) as atlas_page:
            packed = atlas_page.crop((x, y, x + tile_width, y + tile_height))
        difference = ImageChops.difference(source.crop((left, top, right, bottom)), packed)
        if any(channel.getbbox() is not None for channel in difference.split()):
            raise ValueError(f"Atlas does not match the original sprite {sprite}")
    return {"source_sprite": sprite, "source_frame_rate": 60, "source_frame_count": count,
            "pixels_per_unit": RASTER_SCALE, "pivot": [PIVOT[0] * RASTER_SCALE - left,
                                                       PIVOT[1] * RASTER_SCALE - top],
            "tile_width": tile_width, "tile_height": tile_height, "columns": columns, "rows": rows,
            "atlas_paths": atlas_paths, "tiles_by_source_frame": tiles_by_source_frame}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, default=os.environ.get("FFDEC_JAR"))
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core" / "assets")
    args = parser.parse_args()
    if not args.ffdec:
        parser.error("Supply the FFDec JAR path")
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("The extraction applies to the supplied RaidenX revision")

    output = args.output.resolve()
    (output / "gfx/weapons").mkdir(parents=True, exist_ok=True)
    definitions = visual_definitions(swf)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-fairy-assets-") as folder:
        scratch = Path(folder)
        departure = export_timeline(ffdec, definitions, scratch, output, "fairy-departure-atlas", 1453, 72)
        arriving = export_timeline(ffdec, definitions, scratch, output, "fairy-return-atlas", 1458, 95)
        maxed = export_timeline(ffdec, definitions, scratch, output, "prize-maxed-atlas", 294, 48)
        full_power = export_timeline(ffdec, definitions, scratch, output, "prize-full-power-atlas", 1440, 48)
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "departure": {"origin": "ship_at_death", "first_rescue_tick": 0, "timeline": departure},
        "return": {"origin": [150, 0], "first_rescue_tick": 71, "timeline": arriving,
                   "drop_source_frames": [51, 57, 63, 69, 75], "drop_y_twips": [2226, 2174, 2085, 1957, 1790]},
        "prizes": {
            "maxed": {"origin": "pickup", "first_visible_frame": 1, "last_visible_frame": 47, "timeline": maxed},
            "full_power": {"origin": "pickup", "first_visible_frame": 2, "last_visible_frame": 48,
                           "timeline": full_power},
        },
        "audio": {"fairy_pickup": "audio/weapon-pickup-fairy.wav", "fairy_pickup_source_sound": 1451,
                  "bonus": "audio/weapon-pickup-maxed.wav", "bonus_source_sound": 270},
    }
    (output / "fairy-rescue-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    atlases = [path for clip in (departure, arriving, maxed, full_power) for path in clip["atlas_paths"]]
    print(f"Verified {sum(clip['source_frame_count'] for clip in (departure, arriving, maxed, full_power))} "
          f"source frames across {len(atlases)} atlas pages ({sum((output / path).stat().st_size for path in atlases)} bytes).")


if __name__ == "__main__":
    main()
