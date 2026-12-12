"""Pack reusable sponsor layers from the SWF export made by prepare_startup_intro.py."""

import argparse
from io import BytesIO
import json
from pathlib import Path
import struct
import zlib

from PIL import Image, ImageChops, PngImagePlugin


ASSETS = Path(__file__).resolve().parents[1] / "core/assets"
ATLAS = "gfx/startup-layers.png"
PLAN = "startup-layers.json"
STAGE_HEIGHT = 350
ATLAS_WIDTH = 1300
# Root 6–34 uses the live title battle and the animated black cover.
AFTER_TITLE = 35
# Shape 1089 with its glint, PRESENTS (1092), tribute (1094), and author (1095).
# The sponsor's vector fills fade independently, so keep their exact raster poses.
BANDS = ((0, 162), (162, 190), (190, 268), (268, STAGE_HEIGHT))


def original_tiles(assets, manifest):
    width, height = manifest["tile_width"], manifest["tile_height"]
    columns = manifest["columns"]
    count = columns * manifest["rows"]
    tiles = set(manifest["tiles_by_source_frame"][AFTER_TITLE:])
    for page, path in enumerate(manifest["atlas_paths"]):
        indices = sorted(tiles.intersection(range(page * count, (page + 1) * count)))
        if not indices:
            continue
        with Image.open(assets / path) as source:
            for index in indices:
                x, y = index % columns * width, index % count // columns * height
                tile = source.crop((x, y, x + width, y + height)).convert("RGBA")
                yield index, tile


def layers(tile):
    # Margins hold only a flat field or transparency over the native starfield.
    margin = (tile.height - STAGE_HEIGHT) // 2
    background = tile.getpixel((0, 0))
    if background[3]:
        yield (), Image.new("RGBA", (1, 1), background)
    for top, bottom in BANDS:
        band = tile.crop((0, margin + top, tile.width, margin + bottom))
        diff = ImageChops.difference(band, Image.new("RGBA", band.size, background))
        box = diff.getbbox(alpha_only=False)
        if box:
            yield (box[0], top + box[1]), band.crop(box)


def pack(poses):
    # Tallest first keeps unused space at the end of each shelf small.
    atlas = Image.new("RGBA", (ATLAS_WIDTH, 2048))
    regions = [None] * len(poses)
    x = y = row_height = 0
    for index, (position, image) in sorted(enumerate(poses), key=lambda pair: -pair[1][1].height):
        if x + image.width > atlas.width:
            x, y, row_height = 0, y + row_height, 0
        if y + image.height > atlas.height:
            raise ValueError("Sponsor artwork exceeds one texture page")
        atlas.paste(image, (x, y))
        regions[index] = [x, y, image.width, image.height, *position]
        x += image.width
        row_height = max(row_height, image.height)
    return atlas.crop((0, 0, atlas.width, y + row_height)), regions


def unfiltered_png(atlas):
    # Repeated RGBA runs compress better without PNG's adaptive row differencing.
    output = BytesIO()
    output.write(b"\x89PNG\r\n\x1a\n")
    header = struct.pack(">IIBBBBB", atlas.width, atlas.height, 8, 6, 0, 0, 0)
    PngImagePlugin.putchunk(output, b"IHDR", header)
    raw = atlas.tobytes()
    stride = atlas.width * 4
    rows = b"".join(b"\0" + raw[i:i + stride] for i in range(0, len(raw), stride))
    PngImagePlugin.putchunk(output, b"IDAT", zlib.compress(rows, 9))
    PngImagePlugin.putchunk(output, b"IEND")
    return output.getvalue()


def build(assets):
    manifest = json.loads((assets / "startup-intro-manifest.json").read_text(encoding="utf-8"))
    # Keep the existing source-frame-to-tile lookup, including all authored holds.
    by_tile = [[] for _ in range(1 + max(manifest["tiles_by_source_frame"]))]
    poses, known = [], {}
    for index, tile in original_tiles(assets, manifest):
        for position, image in layers(tile):
            key = position, image.size, image.tobytes()
            if key not in known:
                known[key] = len(poses)
                poses.append((position, image))
            by_tile[index].append(known[key])
    atlas, regions = pack(poses)
    plan = {"atlas": ATLAS, "regions": regions, "layers_by_tile": by_tile}
    return unfiltered_png(atlas), plan


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, default=ASSETS)
    parser.add_argument("--output", type=Path, default=ASSETS)
    options = parser.parse_args()
    png, plan = build(options.assets)
    (options.output / "gfx").mkdir(parents=True, exist_ok=True)
    (options.output / ATLAS).write_bytes(png)
    (options.output / PLAN).write_text(json.dumps(plan, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Packed {len(plan['regions'])} reusable regions in {len(png):,} bytes")


if __name__ == "__main__":
    main()
