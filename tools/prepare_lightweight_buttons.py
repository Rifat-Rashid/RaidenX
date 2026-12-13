"""Extract menu labels, untransformed effects and display lists from r.swf.

Requires JPEXS, Pillow and NumPy. Supply --xml to reuse a JPEXS -swf2xml dump.
Only the new layer assets are written. The older atlases remain references.
"""

import argparse
import hashlib
import json
from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

import numpy as np
from PIL import Image, ImageChops

from prepare_assets import PROJECT, SOURCE_DIGEST, checked_call, tagged, tags, visual_definitions
from prepare_menu_interactions import START, active_button, draw_button, root_tags
from prepare_menu_launch import CONFIRM_FRAMES, original_placement


def matrix(element):
    # Matrix entries are 16.16, translation is in twips.
    a, d, b, c = (round(float(element.get(key, default)) * 65536) / 65536
                  for key, default in (("scaleX", 1), ("scaleY", 1),
                                       ("rotateSkew0", 0), ("rotateSkew1", 0)))
    return np.array([[a, c, int(element.get("translateX"))],
                     [b, d, int(element.get("translateY"))], [0, 0, 1]])


def timeline(root, sprite):
    """Expand PlaceObject2 moves while preserving instance age and depth order."""
    display, frames = {}, []
    for tag in root.find(f"item[@spriteId='{sprite}']/subTags"):
        kind = tag.get("type")
        depth = int(tag.get("depth", 0))
        if kind == "PlaceObject2Tag":
            child, birth, _, tint = display.get(depth, (None, None, None, None))
            if tag.get("characterId"):
                child, birth = int(tag.get("characterId")), len(frames)
            if tag.find("colorTransform") is not None:
                tint = tag.find("colorTransform")
            display[depth] = child, birth, matrix(tag.find("matrix")), tint
        elif kind == "RemoveObject2Tag":
            del display[depth]
        elif kind == "ShowFrameTag":
            frames.append([display[z] for z in sorted(display)])
    return frames


def labels(source, definitions, ffdec, scratch):
    # Leave the effect record 1084 in its non-Up state for both text passes.
    place, = [body for f, kind, body in root_tags(source)[1]
              if f == START[1] and kind == 26 and struct.unpack_from("<H", body, 1)[0] == START[2]]
    active = [(kind, active_button(body, START[3][:-1]) if kind == 34 and
               body[:2] == struct.pack("<H", START[0]) else body) for kind, body in definitions]
    idle, = draw_button(definitions, place, 1, ffdec, scratch, "idle")
    over, = draw_button(active, place, 1, ffdec, scratch, "over")

    # Remove only the six spark placements. Nested selector 373 still animates.
    launch = []
    for kind, body in definitions:
        if kind == 39 and body[:2] == struct.pack("<H", 1291):
            body = body[:4] + b"".join(tagged(k, b) for k, b in tags(body, 4)
                                      if k != 26 or struct.unpack_from("<H", b, 3)[0] != 1290)
        launch.append((kind, body))
    place = original_placement(source.read_bytes(), 355, 343, 1291)
    menu = list(draw_button(launch, place, 11, ffdec, scratch, "selector"))
    changes = [ImageChops.difference(menu[0], im).getbbox(alpha_only=False) for im in menu[1:]]
    box = tuple((min if i < 2 else max)(rect[i] for rect in changes) for i in range(4))
    base = menu[0].copy()
    base.paste((0, 0, 0, 0), box)
    return [idle, over], [base, *[im.crop(box) for im in menu]], box[:2]


def atlas(path, images, width=1024):
    # Keep transparent gutters around linearly filtered texture regions.
    rects = []
    x = y = 1
    bottom = 0
    for im in images:
        if x + im.width >= width:
            x, y = 1, bottom + 2
        rects.append([x, y, *im.size])
        bottom = max(bottom, y + im.height)
        x += im.width + 2
    sheet = Image.new("RGBA", (max(x + w for x, y, w, h in rects) + 1, bottom + 1))
    for image, rect in zip(images, rects, strict=True):
        sheet.paste(image, tuple(rect[:2]))
    sheet.save(path, optimize=True)
    return rects


def layer(region, transform, tint=None):
    # A unit quad in stage coordinates followed by Flash CXFORM terms.
    # All these effects have one RGB multiplier and equal red/blue offsets.
    terms = {} if tint is None else tint.attrib
    mul = [int(terms.get(k + "MultTerm", 256)) for k in ("red", "green", "blue", "alpha")]
    add = [int(terms.get(k + "AddTerm", 0)) for k in ("red", "green", "blue", "alpha")]
    if not (mul[0] == mul[1] == mul[2] and add[0] == add[2] and add[3] == 0):
        raise ValueError("Unexpected menu color transform")
    coords = [round(float(x), 5) for x in transform[:2].T.flat]
    return [region, *coords, mul[0], add[0], add[1], mul[3]]


def export(root, output, name, paintings, origin, effects, outer, inner, count):
    text, poses = [], []
    for i, image in enumerate(paintings):
        x, y, right, bottom = image.getbbox()
        text.append(image.crop((x, y, right, bottom)))
        if i and name == "confirm":
            x += origin[0]
            y += origin[1]
        poses.append(layer(i, np.array([[text[-1].width, 0, x], [0, text[-1].height, y]]) / 2))
    prefix = f"gfx/menu-{name}-layers"
    text_rects = atlas(output / f"{prefix}-text.png", text)
    effect_rects = atlas(output / f"{prefix}-fx.png", [im for im, transform in effects.values()])
    symbols = {}
    for index, (symbol, (image, transform)) in enumerate(effects.items(), len(text)):
        symbols[symbol] = index, transform @ np.diag([*image.size, 1])
    start = name == "start"
    identifier = 1085 if start else 1291
    base = np.diag([1 / 20, 1 / 20, 1]) @ matrix(root.find(f"item[@characterId='{identifier}']/matrix"))
    if start:
        base = base @ matrix(root.find("item[@buttonId='1085']/characters/item[@characterId='1084']/placeMatrix"))
    parent = timeline(root, outer)
    nested = timeline(root, inner)
    frames = [[poses[0]] if start else []]
    if start:
        # 1084 stops on its last frame, but the eight instances of 1083 keep
        # playing. Include one full cycle with their final placements held.
        if len(parent) != count or not nested:
            raise ValueError("Unexpected START spark timeline")
        loop_from = count  # Frame zero is the unpressed label.
        count += len(nested) - 1
    for tick in range(count):
        children = parent[min(tick, len(parent) - 1)]
        row = [poses[1]] if start else []
        if not start and any(child == 373 for child, *_ in children):
            row.extend((poses[0], poses[tick + 1]))
        for child, birth, pose, tint in children:
            if child != inner:
                continue
            # 1083 loops. The launch sparks stop on their empty removal frame.
            age = tick - birth
            index = age % len(nested) if start else min(age, len(nested) - 1)
            for shape, _, local, color in nested[index]:
                region, offset = symbols[shape]
                if color is None:
                    color = tint
                elif tint is not None and tint.get("hasMultTerms") == "true":
                    raise ValueError("Unexpected nested tint")
                entry = layer(region, base @ pose @ local @ offset, color)
                if entry[-1] > 0:
                    row.append(entry)
        frames.append(row)
    result = {"text": text_rects, "effects": effect_rects, "frames": frames}
    if start:
        result["loop_from"] = loop_from
    (output / f"menu-{name}-layers.json").write_text(json.dumps(result, separators=(",", ":")) + "\n",
                                                    encoding="utf-8")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", required=True, type=Path)
    parser.add_argument("--xml", type=Path)
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = PROJECT / "r.swf"
    if hashlib.sha256(source.read_bytes()).hexdigest() != SOURCE_DIGEST:
        raise ValueError("Unexpected SWF revision")
    ffdec = ["java", "-jar", str(args.ffdec_jar)]
    (args.output / "gfx").mkdir(exist_ok=True, parents=True)
    with TemporaryDirectory(prefix="raidenx-buttons-") as temp:
        scratch = Path(temp)
        xml = args.xml or scratch / "source.xml"
        if not args.xml:
            checked_call(ffdec + ["-swf2xml", str(source), str(xml)])
        root = ET.parse(xml).find("tags")
        checked_call(ffdec + ["-selectid", "1079,1081", "-export", "image", str(scratch / "raw"), str(source)])
        checked_call(ffdec + ["-format", "shape:png", "-zoom", "4", "-selectid", "121",
                              "-export", "shape", str(scratch / "shape"), str(source)])
        start, menu, origin = labels(source, visual_definitions(source.read_bytes()), ffdec, scratch)
        effects = {}
        for shape in (1080, 1082):
            image = Image.open(scratch / f"raw/{shape - 1}.png").convert("RGBA")
            offset = root.find(f"item[@shapeId='{shape}']//item[@bitmapId='{shape - 1}']/bitmapMatrix")
            effects[shape] = image, matrix(offset)
        export(root, args.output, "start", start, (0, 0), effects, 1084, 1083, START[-1])
        spark = Image.open(scratch / "shape/121.png").convert("RGBA")
        # Shape 121 spans [-1350,1350] twips on each axis, rendered at 4x.
        offset = np.array([[5, 0, -1350], [0, 5, -1350], [0, 0, 1]])
        export(root, args.output, "confirm", menu, origin, {121: (spark, offset)}, 1291, 1290, CONFIRM_FRAMES)


if __name__ == "__main__":
    main()
