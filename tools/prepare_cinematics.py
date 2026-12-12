from pathlib import Path
import argparse
import hashlib
import struct
import xml.etree.ElementTree as ET
from tempfile import TemporaryDirectory

from PIL import Image, ImageOps
from prepare_assets import (PROJECT, SOURCE_DIGEST, checked_call, pack_bits, rectangle,
                            tagged, visual_definitions)
from prepare_combat_hitboxes import matrix

# Root 351 places sprite 1188 at half brightness. 1674's Ctrl hint and
# 1819's interactive bonus display have separate controllers in the game.
SCENES = {1188: ('menu-motion', 1, 2329, 0), 1674: ('factory-takeoff', 379, 1485, 254),
          1819: ('ending-scene', 1, 1427, 1267)}
IDENTITY = (1, 0, 0, 1, 0, 0)
LAYER_ORIGIN = 540
TERRAIN_DEPTH = {1097: 42, 1108: 72, 1115: 62, 1132: 44, 1133: 43, 1137: 36, 1147: 76}
TERRAIN_CROWN = {1097, 1108, 1115, 1133}
PLAIN = (256, 256, 256, 256, 0, 0, 0, 0)


def display_lists(sprites, symbol):
    """Resolve the matrix and color inherited on Flash move-only placements."""
    _, first, last, omit = SCENES.get(symbol, (None, 1, 65535, 0))
    display = {}
    frames = [[]]
    for tag in sprites[symbol]:
        kind = tag.get("type")
        depth = int(tag.get("depth", 0))
        if kind == "ShowFrameTag":
            frame = len(frames)
            layers = []
            if first <= frame <= last:
                for d in sorted(display):
                    item, begin, pose, color, ratio = display[d]
                    if d != omit and item != 49 and (color[3] or color[7]):
                        layers.append((item, frame - begin, pose, color, ratio, d))
            frames.append(layers)
        elif kind == "RemoveObject2Tag":
            display.pop(depth)
        elif kind == "PlaceObject2Tag":
            prev = display.get(depth) if tag.get("placeFlagMove") == "true" else None
            item, begin, pose, color, ratio = prev or (0, len(frames), IDENTITY, PLAIN, 0)
            if tag.get('characterId'):
                item, begin = int(tag.get('characterId')), len(frames)
            if tag.find("matrix") is not None:
                pose = matrix(tag.find("matrix"))
            tint = tag.find("colorTransform")
            if tint is not None:
                color = tuple(int(tint.get(ch + mode, default))
                              for mode, default in (("MultTerm", 256), ("AddTerm", 0))
                              for ch in ("red", "green", "blue", "alpha"))
            display[depth] = item, begin, pose, color, int(tag.get('ratio', ratio))
    return frames


def compose(parent, child):
    a, b, c, d, x, y = parent
    e, f, g, h, u, v = child
    return a*e+c*f, b*e+d*f, a*g+c*h, b*g+d*h, a*u+c*v+x, b*u+d*v+y


def timelines(sprites):
    # Nested particle systems can span thousands of twips outside the viewport.
    # Place their shared primitives, rather than baking that empty space.
    nested = {i: display_lists(sprites, i)[1:] for i in
              (1157, 1170, 1173, 1174, 1763, 1726)}

    def expand(row):
        i, age, pose, color, ratio, depth = row
        if i in nested:
            for j, step, local, tint, r, _ in nested[i][age % len(nested[i])]:
                mult = tuple(round(color[k] * tint[k] / 256) for k in range(4))
                add = tuple(round(color[k+4] + color[k] * tint[k+4] / 256) for k in range(4))
                yield from expand((j, step, compose(pose, local), mult + add, r, depth))
        elif i not in (1164, 1180):  # transparent bounds and an empty timing clip
            yield row

    return {i: [[piece for row in layers for piece in expand(row)]
                for layers in display_lists(sprites, i)] for i in SCENES}


def draw_sizes(scenes):
    """Only smooth gradients and small effects need extra sampling at large scale."""
    sizes = {}
    for frames in scenes.values():
        for layers in frames:
            for i, _, _, _, _, _ in layers:
                if i not in (11, 1181, 1184):
                    sizes[i] = 12 if i == 129 else 2 if i in (1106, 1107, 1114, 1170, 1156, 1174) else 1
    return sizes


def layer_movie(sprites, definitions, sizes, movie):
    # A synthetic display list renders each child at its own pivot, without
    # its parent motion. The source definitions (including masks) are unchanged.
    origin = LAYER_ORIGIN
    plan = []
    body = bytearray()
    for i, scale in sorted(sizes.items()):
        count = max(1, sum(t.get('type') == 'ShowFrameTag' for t in sprites.get(i, ())))
        if i == 1670:
            count = 2  # linear sky gradient, interpolated in the scene
        for f in range(count):
            if f == 0 or i == 1670:
                bits = [(1, 1), (22, 5), (scale << 16, 22), (scale << 16, 22),
                        (0, 1), (15, 5), (origin * 20, 15), (origin * 20, 15)]
                tag = struct.pack("<BHH", 22, 1, i) + pack_bits(bits)
                body.extend(tagged(26, tag + struct.pack("<H", 65535 if i == 1670 and f else 0)))
            body.extend(tagged(1))
            plan.append((i, f))
            if i == 1670 or f == count - 1:
                body.extend(tagged(28, struct.pack("<H", 1)))
    data = bytearray(rectangle(origin * 40, origin * 40))
    data.extend(struct.pack("<HH", 60 * 256, len(plan)))
    for kind, definition in definitions:
        data.extend(tagged(kind, definition))
    data.extend(body + tagged(0))
    movie.write_bytes(b"FWS\x06" + struct.pack("<I", len(data) + 8) + data)
    return plan


def pieces(sprites, definitions, sizes, scratch, ffdec):
    origin = LAYER_ORIGIN
    movie = scratch / "layers.swf"
    plan = layer_movie(sprites, definitions, sizes, movie)
    output = scratch / "layers"
    checked_call(ffdec + ["-export", "frame", str(output), str(movie)])
    assets = {}
    for k, (item, phase) in enumerate(plan, 1):
        with Image.open(output / f'{k}.png') as im:
            image = im.convert('RGBA')
        box = image.getchannel('A').getbbox()
        if not box:
            print('Empty', item, phase)
            assets[item, phase] = None
            continue
        if min(box[:2]) == 0 or max(box[2:]) == origin * 2:
            raise ValueError(f'Clipped symbol {item}, frame {phase}, {box}')
        assets[item, phase] = image.crop(box), (box[0] - origin, box[1] - origin), sizes[item]
    assets[11, 0] = Image.new('RGBA', (16, 16), 'white'), (-8, -8), 1
    return assets


def portrait_terrain(assets):
    # Continue the actual river, canopy and ground *before* their camera transform.
    # Aircraft, logo and foreground objects never enter the extra scenery strip.
    for symbol, depth in TERRAIN_DEPTH.items():
        img, (x, y), scale = assets[symbol, 0]
        w, h = img.size
        top = 115 if symbol in TERRAIN_CROWN else 0
        # These JPEXS bounds include anti-aliased strokes outside the opaque
        # bank. Start inside the bank so a stretched transparent row can't
        # expose the sky underneath it.
        skip = 2 if top else 0
        h -= {1108: 6, 1133: 2, 1147: 11}.get(symbol, 0)
        img = img.crop((0, skip, w, h))
        h -= skip
        y += skip
        bottom = 210
        result = Image.new("RGBA", (w, h + top + bottom))
        result.paste(img, (0, top))
        if top:
            crown = ImageOps.flip(img.crop((0, 0, w, min(39, h)))).resize((w, top))
            fade = Image.linear_gradient("L").resize((w, top))
            crown.putalpha(Image.composite(crown.getchannel("A"), Image.new("L", (w, top)),
                                           fade.point(lambda v: min(255, v*2))))
            result.paste(crown, (0, 0))
        # Stretch the nearest strip in perspective, without another horizon.
        ground = ImageOps.flip(img.crop((0, h - depth, w, h)))
        result.paste(ground.resize((w, bottom), Image.Resampling.BILINEAR), (0, top+h))
        assets[symbol, 0] = result, (x, y - top), scale


def pack(assets, output, name="cinema"):
    """Shelf-pack each distinct child once. Extend outer pixels for linear filtering."""
    pages, slots, seen = [], {}, {}
    for key, value in sorted(assets.items(), key=lambda kv: -(kv[1][0].height if kv[1] else 0)):
        if not value:
            continue
        image, origin, density = value
        width, height = image.size
        digest = width, height, hashlib.sha256(image.tobytes()).digest()
        if digest not in seen:
            if not pages or (x + width + 2 > 2048 and bottom + height + 2 > 2048):
                pages.append(Image.new('RGBA', (2048, 2048)))
                x = y = bottom = 0
            if x + width + 2 > 2048:
                x, y = 0, bottom
            px, py = x + 1, y + 1
            page = pages[-1]
            page.paste(image, (px, py))
            for edge in (0, width-1):
                page.paste(image.crop((edge, 0, edge+1, height)), (x if edge == 0 else px+width, py))
            for edge in (0, height-1):
                page.paste(page.crop((x, py+edge, px+width+1, py+edge+1)), (x, y if edge == 0 else py+height))
            seen[digest] = len(pages) - 1, px, py
            x += width + 2
            bottom = max(bottom, y + height + 2)
        slots[key] = (*seen[digest], width, height, *origin, density)
    for page, image in enumerate(pages):
        image.crop((0, 0, 2048, min(2048, image.getbbox()[3] + 1))).save(
            output / f'gfx/{name}-{page}.png', optimize=True)
    return slots


def draws(scene, layers, slots, counts):
    mask = None
    for i, age, pose, color, ratio, depth in layers:
        a, b, c, d, tx, ty = pose
        if i in (1181, 1184):
            # Two opposing triangular mattes meet along a diagonal in sprite 1188.
            mask = (53 if i == 1181 else 157, 1 if i == 1181 else -1,
                    (tx - 3000) / 20 - (ty - (3499 if i == 1181 else 3347)) / 20 * 6000 / 6999)
            continue
        if mask and depth > mask[0]:
            mask = None
        clip, edge = mask[1:] if mask else (0, 0)
        if i == 11:
            # A fully transparent white rectangle is colored by the alpha-add transform.
            color = (*[min(256, max(0, color[k] + color[k+4])) for k in range(3)],
                     color[7], 0, 0, 0, 0)
            if not color[3]:
                continue
            if scene == 1188:
                d *= 670 / 350
        if color[7] or max(color[:4]) > 256 or min(color[:4]) < 0:
            raise ValueError((i, color))
        for phase in (range(2) if i == 1670 else [age % counts[i]]):
            slot = slots.get((i, phase))
            if not slot or (phase and i == 1670 and ratio == 0):
                continue
            page, left, top, width, height, x, y, density = slot
            alpha = round(256 * ratio / 65535) if i == 1670 and phase else color[3]
            tint = (*color[:3], alpha, *color[4:7])
            # Convert twips and the local registration to a unit rectangle in stage space.
            u, v = (x*a + y*c)/density + tx/20, (x*b + y*d)/density + ty/20
            ax, ay = a*width/density, b*width/density
            bx, by = c*height/density, d*height/density
            if (u + min(ax, 0) + min(bx, 0) >= 300 or u + max(ax, 0) + max(bx, 0) <= 0
                    or v + min(ay, 0) + min(by, 0) >= (510 if scene == 1188 else 350)
                    or v + max(ay, 0) + max(by, 0) <= (-160 if scene == 1188 else 0)):
                continue
            # Extend only the background plate beyond the 350-unit Flash window.
            if scene == 1188 and i in (1096, 1110, 1131, 1142, 1155) and ay == bx == 0:
                if by > 0 and v <= 1:
                    yield (page, left, top, width, 1, u, -160, ax, 0, 0, v+160, *tint, 0, 0)
                if by > 0 and v+by < 510:
                    yield (page, left, top+height-1, width, 1, u, v+by, ax, 0, 0, 510-v-by, *tint, 0, 0)
            yield (page, left, top, width, height, u, v, ax, ay, bx, by, *tint, clip, edge)


def encode(scenes, assets, output):
    from collections import Counter
    (output / "gfx").mkdir(parents=True, exist_ok=True)
    portrait_terrain(assets)
    slots = pack(assets, output)
    counts = Counter(i for i, _ in assets)
    for scene, frames in scenes.items():
        prefix = SCENES[scene][0]
        ids, stream = {}, bytearray()
        for layers in frames:
            order = [ids.setdefault(struct.pack('>B4H6f7hbf', *draw), len(ids))
                     for draw in draws(scene, layers, slots, counts)]
            stream.extend(struct.pack('>B' + 'H'*len(order), len(order), *order))
        print(prefix, len(ids), 'unique placements,', len(frames)-1, 'frames')
        with (output / (prefix + '.layers')).open('wb') as f:
            f.write(struct.pack('>4sHHH', b'RX01', scene, len(frames), len(ids)))
            f.writelines(ids)
            f.write(stream)


def main():
    parser = argparse.ArgumentParser(description="Extract the three SWF cinematics as shared child layers.")
    parser.add_argument('--swf', type=Path, default=PROJECT/'r.swf')
    parser.add_argument('--ffdec', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=PROJECT/'core/assets')
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if hashlib.sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error('This extractor needs the supplied revision of r.swf')
    ffdec = ['java', '-jar', str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix='raidenx-cinema-') as folder:
        scratch = Path(folder)
        xml = scratch / 'movie.xml'
        checked_call(ffdec + ['-swf2xml', str(args.swf.resolve()), str(xml)])
        tags = ET.parse(xml).getroot().find('tags')
        sprites = {int(t.get('spriteId')): t.find('subTags') for t in tags if t.get('spriteId')}
        scenes = timelines(sprites)
        art = pieces(sprites, visual_definitions(source), draw_sizes(scenes), scratch, ffdec)
        encode(scenes, art, args.output)


if __name__ == '__main__':
    main()
