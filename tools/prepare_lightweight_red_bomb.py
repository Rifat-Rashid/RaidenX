"""Pack sprite 1355's tiny launch poses and four reusable Flash gradients.

Requires Pillow, JPEXS and the reference atlases from prepare_weapon_assets.py.
Pass --xml to reuse an existing JPEXS -swf2xml export of r.swf.
"""

import argparse
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from PIL import Image

from prepare_assets import PROJECT, SOURCE_DIGEST, checked_call


GRADIENTS = (1351, 1352, 1353, 1354)
LAST_LAUNCH = 31
PREFIX = "gfx/weapons/red-bomb"


def launch_poses(assets, timeline, frames):
    """Keep the pixel art exactly as sampled by the original nearest-filtered atlas."""
    w, h = timeline["tile_width"], timeline["tile_height"]
    px, py = timeline["pivot"]
    columns = timeline["columns"]
    capacity = timeline["rows"] * columns
    page = None
    poses = []
    for tick, cell in enumerate(timeline["tiles_by_source_frame"][:LAST_LAUNCH + 1]):
        if cell < 0:
            continue
        if page != cell // capacity:
            page = cell // capacity
            sheet = Image.open(assets / timeline["atlas_paths"][page]).convert("RGBA")
        left = cell % columns * w
        top = cell % capacity // columns * h
        art = sheet.crop((left, top, left + w, top + h))
        rect = art.getbbox()
        poses.append((tick, rect[0] - px, rect[1] - py, art.crop(rect)))
    sheet = Image.new("RGBA", (sum(im.width + 2 for _, _, _, im in poses),
                               max(im.height for _, _, _, im in poses) + 2))
    u = 1
    for tick, x, y, image in poses:
        sheet.paste(image, (u, 1))
        frames[tick].append([x, y, image.width, image.height, 256, u, 1, u + image.width, 1 + image.height])
        u += image.width + 2
    return sheet


def gradients(scratch, ffdec, source):
    folder = scratch / "shapes"
    checked_call(ffdec + ["-format", "shape:png", "-zoom", "2", "-selectid", ",".join(map(str, GRADIENTS)),
                          "-export", "shape", str(folder), str(source)])
    # Each symbol spans [-90,90] on both axes. Leave one pixel around each shape.
    sheet = Image.new("RGBA", (724, 724))
    positions = {}
    for index, symbol in enumerate(GRADIENTS):
        image = Image.open(folder / f"{symbol}.png").convert("RGBA")
        if image.size != (360, 360):
            raise ValueError(f"Unexpected bounds for gradient {symbol}")
        positions[symbol] = (index % 2 * 362 + 1, index // 2 * 362 + 1)
        sheet.paste(image, positions[symbol])
    return sheet, positions


def clipped_layer(matrix, opacity, position, bounds):
    # Clip the elongated glow at the old tile boundaries, adjusting the UVs
    # as well. This also preserves the cutoff in the extended portrait view.
    if matrix.get("hasRotate") != "false":
        raise ValueError("Unexpected rotation in sprite 1355")
    w = round(float(matrix.get("scaleX", 1)) * 65536) * 180 / 65536
    h = round(float(matrix.get("scaleY", 1)) * 65536) * 180 / 65536
    x = int(matrix.get("translateX")) / 20 - w / 2
    y = int(matrix.get("translateY")) / 20 - h / 2
    left, top = max(bounds[0], x), max(bounds[1], y)
    right, bottom = min(bounds[2], x + w), min(bounds[3], y + h)
    u, v = position
    return [round(value, 5) for value in (
        left, top, right - left, bottom - top, opacity,
        u + 360 * (left - x) / w, v + 360 * (top - y) / h,
        u + 360 * (right - x) / w, v + 360 * (bottom - y) / h)]


def blast_poses(root, timeline, frames, positions):
    px, py = timeline["pivot"]
    bounds = -px, -py, timeline["tile_width"] - px, timeline["tile_height"] - py
    display = {}
    tick = 1
    for tag in root.find("tags/item[@spriteId='1355']/subTags"):
        kind = tag.get("type")
        depth = int(tag.get("depth", 0))
        if kind == "RemoveObject2Tag":
            display.pop(depth, None)
        elif kind == "PlaceObject2Tag":
            # A move can swap only the symbol, retaining both matrix and alpha.
            symbol, matrix, opacity = display.get(depth, (None, None, 256))
            if tag.get("characterId"):
                symbol = int(tag.get("characterId"))
            if tag.find("matrix") is not None:
                matrix = tag.find("matrix")
            tint = tag.find("colorTransform")
            if tint is not None:
                opacity = int(tint.get("alphaMultTerm", 256))
            display[depth] = symbol, matrix, opacity
        elif kind == "ShowFrameTag":
            if tick > LAST_LAUNCH:
                for depth in sorted(display):
                    symbol, matrix, opacity = display[depth]
                    if symbol in positions and opacity > 0:
                        frames[tick].append(clipped_layer(matrix, opacity, positions[symbol], bounds))
            tick += 1
    if tick != len(frames) or any(bool(row) != (cell >= 0)
                                  for row, cell in zip(frames, timeline["tiles_by_source_frame"])):
        raise ValueError("Red effect timeline does not match the original visible frames")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--xml", type=Path)
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = PROJECT / "r.swf"
    assets = PROJECT / "core/assets"
    if hashlib.sha256(source.read_bytes()).hexdigest() != SOURCE_DIGEST:
        raise ValueError("Unexpected SWF revision")
    original = json.loads((assets / "weapon-manifest.json").read_text(encoding="utf-8"))
    timeline = original["bombs"]["red"]["timeline"]
    frames = [[] for _ in timeline["tiles_by_source_frame"]]
    launch = launch_poses(assets, timeline, frames)
    ffdec = ["java", "-jar", str(args.ffdec_jar)]
    with TemporaryDirectory(prefix="raidenx-red-bomb-") as temp:
        scratch = Path(temp)
        xml = args.xml or scratch / "source.xml"
        if not args.xml:
            checked_call(ffdec + ["-swf2xml", str(source), str(xml)])
        blast, positions = gradients(scratch, ffdec, source)
        blast_poses(ET.parse(xml), timeline, frames, positions)
    (args.output / "gfx/weapons").mkdir(parents=True, exist_ok=True)
    launch.save(args.output / f"{PREFIX}-launch.png", optimize=True)
    blast.save(args.output / f"{PREFIX}-glows.png", optimize=True)
    data = {"last_launch": LAST_LAUNCH, "frames": frames}
    (args.output / "red-bomb-layers.json").write_text(json.dumps(data, separators=(",", ":")) + "\n",
                                                      encoding="utf-8")


if __name__ == "__main__":
    main()
