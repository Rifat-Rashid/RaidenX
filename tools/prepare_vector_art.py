"""Compile JPEXS SVG display lists into the indexed Android portrait artwork bank."""
import argparse
import base64
from functools import lru_cache
from hashlib import sha256
from io import BytesIO
import json
from pathlib import Path
import re
from struct import pack
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from PIL import Image

from export_vector_scenes import export, panel_frames, unique_tiles
from prepare_assets import PROJECT, SOURCE_DIGEST, PIVOT
from prepare_cinematics import LAYER_ORIGIN, TERRAIN_DEPTH, TERRAIN_CROWN, compose, pack as pack_cinema, portrait_terrain


ASSETS = PROJECT / 'core/assets'
OUTPUT = PROJECT / 'app/src/main/assets/gfx/portraits.rxv'
IDENTITY = (1, 0, 0, 1, 0, 0)
HREF = '{http://www.w3.org/1999/xlink}href'
SYMBOL = '{https://www.free-decompiler.com/flash}characterId'


def matrix(text):
    if not text:
        return IDENTITY
    if not text.startswith('matrix('):
        raise ValueError(text)
    a, b, c, d, x, y = map(float, text[7:-1].split(','))
    return a, b, c, d, x, y


def place(x, y, scale=1):
    return scale, 0, 0, scale, x, y


def color(hexcode, opacity=1):
    return bytes([round(float(opacity) * 255)]) + bytes.fromhex(hexcode.removeprefix('#'))


def varint(n):
    value = n * 2 if n >= 0 else -2 * n - 1
    while value >= 128:
        yield (value & 127) | 128
        value >>= 7
    yield value


@lru_cache(maxsize=8192)
def path_bytes(data):
    """Absolute JPEXS path commands to signed deltas in original Flash twips."""
    result = bytearray()
    tokens = iter(re.findall(r'[MLQZ]|[-+]?(?:\d+\.?\d*|\.\d+)(?:[eE][-+]?\d+)?', data))
    if re.search('[a-zA-Z]', re.sub(r'[MLQZeE]', '', data)):
        raise ValueError('Unsupported SVG path command')
    x = y = 0
    op = None
    for token in tokens:
        if token in ('M', 'L', 'Q', 'Z'):
            op = token
            if op == 'Z':
                result.append(3)
                continue
            token = next(tokens)
        result.append('MLQ'.index(op))
        for i in range(2 if op == 'Q' else 1):
            u = round(float(token if not i else next(tokens)) * 20)
            v = round(float(next(tokens)) * 20)
            result.extend(varint(u - x))
            result.extend(varint(v - y))
            x, y = u, v
        if op == 'M':
            op = 'L'
    return bytes(result)


def rect(w, h):
    return path_bytes(f'M0 0 L{w} 0 {w} {h} 0 {h} Z')


def brush(value, alpha, stroke, refs):
    head = pack('>f', stroke)
    if value.startswith('#'):
        return head + b'\0' + color(value, alpha)
    node = refs[value[5:-1]]
    if node.tag == 'pattern':
        png = base64.b64decode(node.find('image').get(HREF).split(',', 1)[1])
        return head + b'\3' + pack('>6f', *matrix(node.get('patternTransform'))) + png
    radial = node.tag == 'radialGradient'
    if (node.get('spreadMethod') != 'pad' or
            (radial and float(node.get('r')) != 819.2) or
            (not radial and (float(node.get('x1')), float(node.get('x2'))) != (-819.2, 819.2))):
        raise ValueError(node.attrib)
    stops = node.findall('stop')
    header = pack('>B6fB', 2 if radial else 1, *matrix(node.get('gradientTransform')), len(stops))
    return head + header + b''.join(pack('>f', float(stop.get('offset'))) + color(
        stop.get('stop-color'), alpha * float(stop.get('stop-opacity', 1))) for stop in stops)


class Bank:
    def __init__(self, work):
        self.work = work
        self.paths, self.paints, self.textures = {}, {}, {}
        self.labels = {}
        if not (work / 'labels.json').exists():
            return
        for i, (symbol, dx, dy) in enumerate(json.loads((work / 'labels.json').read_text()), 1):
            with Image.open(work / f'labels/{i}.png') as source:
                box = source.getbbox()
                if not box:
                    continue
                image = source.crop(box)
                data = BytesIO()
                image.save(data, format='PNG', optimize=True)
                self.labels[symbol, dx, dy] = (rect(*image.size), pack('>fB6f', 0, 4, *IDENTITY) + data.getvalue(),
                                              place(box[0]/2-PIVOT-dx/20, box[1]/2-PIVOT-dy/20, .5))

    def draw(self, path, paint, transform):
        path_id = self.paths.setdefault(path, len(self.paths))
        paint_id = 65535 if paint is None else self.paints.setdefault(paint, len(self.paints))
        return pack('>HH6f', path_id, paint_id, *transform)

    def scene(self, filename, outer, *, source_strokes=False):
        root = ET.parse(self.work / (filename + '.svg')).getroot()
        refs = {}
        for el in root.iter():
            el.tag = el.tag.split('}')[-1]
            if el.get('id'):
                refs[el.get('id')] = el

        def walk(el, parent, fill='#000000', opacity=1):
            if el.tag in ('defs', 'style', 'rect', 'clipPath', 'pattern', 'linearGradient', 'radialGradient'):
                # The stage background is provided by the game, with its live star layer.
                return
            if 'button-frame' in el.get('class', '') and 'button-frame-up' not in el.get('class'):
                return
            local = matrix(el.get('transform'))
            transform = compose(parent, local)
            fill = el.get('fill', fill)
            if el.get('style', '').startswith('fill:'):
                fill = el.get('style')[5:].rstrip(';')
            opacity *= float(el.get('fill-opacity', 1))
            if el.tag == 'use':
                ref = el.get(HREF)[1:]
                key = (int(el.get(SYMBOL, 0)), round(local[4] * 20) % 10, round(local[5] * 20) % 10)
                if ref in refs:
                    yield from walk(refs[ref], transform, fill, opacity)
                elif key in self.labels:
                    shape, paint, placement = self.labels[key]
                    a, b, c, d, x, y = compose(transform, placement)
                    # Keep the device-font samples pixel-aligned at their original 2x resolution.
                    if (a, b, c, d) == (1, 0, 0, 1):
                        x, y = round(x), round(y)
                    yield self.draw(shape, paint, (a, b, c, d, x, y))
                elif not ref.startswith(('text', 'sprite')):
                    raise ValueError(f'Unresolved reference {ref} in {filename}')
            elif el.tag == 'path':
                path = path_bytes(el.get('d'))
                if path and fill != 'none' and opacity:
                    yield self.draw(path, brush(fill, opacity, 0, refs), transform)
                if path and el.get('stroke', 'none') != 'none':
                    width = float(el.get('stroke-width', 1))
                    if source_strokes:
                        # JPEXS expands scaled-down strokes to a screen pixel for SVG viewers.
                        width = float(el.get('{https://www.free-decompiler.com/flash}original-stroke-width', width))
                    yield self.draw(path, brush(el.get('stroke'), float(el.get('stroke-opacity', 1)),
                                                width, refs), transform)
            elif el.tag in ('svg', 'g'):
                clip = el.get('clip-path')
                if clip:
                    mask, = refs[clip[5:-1]]
                    yield self.draw(path_bytes(mask.get('d')), None, compose(transform, matrix(mask.get('transform'))))
                for child in el:
                    yield from walk(child, transform, fill, opacity)
                if clip:
                    yield pack('>H', 65535)
            else:
                raise ValueError((filename, el.tag))

        return list(walk(root, outer))

    def tile(self, name, bounds, commands, edge=0, crown=0):
        """Coordinates refer to the unextended visible rectangle inside the destination page."""
        if name not in self.textures:
            with Image.open(ASSETS / name) as im:
                self.textures[name] = (im.size, [])
        (width, height), tiles = self.textures[name]
        x, y, w, h = bounds or (0, 0, width, height)
        if not (0 <= x < x+w <= width and 0 <= y < y+h <= height):
            raise ValueError((name, bounds, width, height))
        tiles.append(pack('>4HBBH', x, y, w, h, edge, crown, len(commands)) + b''.join(commands))

    def encode(self):
        result = bytearray(pack('>4sH', b'RXV1', len(self.textures)))
        for name, ((w, h), tiles) in sorted(self.textures.items()):
            stream = pack('>H', len(tiles)) + b''.join(tiles)
            result.extend(pack('>H', len(name)) + name.encode('ascii') + pack('>HHI', w, h, len(stream)) + stream)
        for table in (self.paths, self.paints):
            result.extend(pack('>H', len(table)))
            for block in table:
                result.extend(pack('>I', len(block)) + block)
        return bytes(result)


def cinematics(bank):
    assets, sources = {}, {}
    work = bank.work
    plan = json.loads((work / 'plan.json').read_text())
    for index, (symbol, phase, scale) in enumerate(plan, 1):
        key = symbol, phase
        with Image.open(work / f'cpng/{index}.png') as source:
            image = source.convert('RGBA')
            box = image.getchannel('A').getbbox()
            assets[key] = (image.crop(box), (box[0]-LAYER_ORIGIN, box[1]-LAYER_ORIGIN), scale) if box else None
            sources[key] = index
    assets[11, 0] = Image.new('RGBA', (16, 16), 'white'), (-8, -8), 1
    portrait_terrain(assets)
    (work / 'gfx').mkdir(exist_ok=True)
    slots = pack_cinema(assets, work)
    for page in range(3):
        name = f'gfx/cinema-{page}.png'
        with Image.open(work / name) as generated, Image.open(ASSETS / name) as original:
            if generated.size != original.size or generated.tobytes() != original.tobytes():
                raise ValueError(f'{name} differs from the P0 page. Check the FFDec version and sources.')
    seen = set()
    for key, (page, left, top, w, h, x, y, density) in slots.items():
        if (page, left, top) in seen:
            continue
        seen.add((page, left, top))
        symbol = key[0]
        depth = TERRAIN_DEPTH.get(symbol, 1)
        crown = 115 if symbol in TERRAIN_CROWN else 0
        if symbol == 11:
            commands = [bank.draw(rect(16, 16), brush('#ffffff', 1, 0, {}), place(left, top))]
        else:
            commands = bank.scene(f'csvg/{sources[key]}', place(left-x-LAYER_ORIGIN, top-y-LAYER_ORIGIN))
        height = h - (crown + 210 if depth > 1 else 0)
        bank.tile(f'gfx/cinema-{page}.png', (left, top+crown, w, height), commands, depth, crown)


def startup(bank, manifest):
    layers = json.loads((ASSETS / 'startup-layers.json').read_text())
    name = layers['atlas']
    seen = set()
    with Image.open(ASSETS / name) as original:
        for frame, tile in unique_tiles(manifest, 35):
            for region in layers['layers_by_tile'][tile]:
                if region in seen:
                    continue
                seen.add(region)
                x, y, w, h, *pivot = layers['regions'][region]
                if pivot:
                    commands = bank.scene(f'intro/{frame}', place(x-pivot[0], y-pivot[1]))
                else:
                    r, g, b, a = original.getpixel((x, y))
                    commands = [bank.draw(rect(1, 1), pack('>f5B', 0, 0, a, r, g, b), place(x, y))]
                bank.tile(name, (x, y, w, h), commands)
    if len(seen) != len(layers['regions']):
        raise ValueError('Missing intro regions')


def menus(bank, inputs):
    panels = panel_frames(inputs['menu-animation'], inputs['secondary-menu'], inputs['ending'], inputs['start-screen'])
    for index, (_, _, item) in enumerate(panels, 1):
        x, y = item['pivot']
        bank.tile(item['path'], None, bank.scene(f'panels-ui/{index}', place(x-2*PIVOT, y-2*PIVOT, 2)))
    for item in inputs['start-screen']['plane_frames']:
        source = f"planes/DefineSprite_59/{item['source_frame']}"
        bank.tile(item['path'], None, bank.scene(source, place(0, 0, 2)))
    for file, name in [('title', 'start-screen-foreground'), ('logo', 'menu-foreground')]:
        bank.tile(f'gfx/{name}.png', None, bank.scene(f'{file}/1', place(0, 0, 2)))
    bank.tile('gfx/start-screen-backdrop.png', (0, 480, 600, 700), bank.scene('galaxy/1', place(0, 480, 2)), 2)
    effects = inputs['start-screen-effects']['atlas']
    seen = set()
    for i, frame in enumerate((f for group in effects['frames'].values() for f in group), 1):
        if not frame or tuple(frame) in seen:
            continue
        seen.add(tuple(frame))
        x, y, w, h, u, v = frame
        commands = bank.scene(f'effects/{i}', place(x+u-2*PIVOT, y+v-2*PIVOT, 2))
        bank.tile(effects['path'], frame[:4], commands)


def controls(bank):
    for name in ('start', 'confirm'):
        layers = json.loads((ASSETS / f'menu-{name}-layers.json').read_text())
        path = f'gfx/menu-{name}-layers-text.png'
        origins = {p[0]: (round(2*p[5]), round(2*p[6])) for f in layers['frames'] for p in f}
        for index, (x, y, w, h) in enumerate(layers['text']):
            left, top = origins[index]
            svg = ('idle/1', 'over/1')[index] if name == 'start' else f'selector/{max(index, 1)}'
            commands = bank.scene(svg, place(x-left, y-top, 2))
            if name == 'confirm' and index == 0:
                # The moving selector occupies the upper-left corner of the shared static text.
                # Use the union of its original poses to cut out exactly that part of the base.
                cut_x = max(origins[i][0]+r[2] for i, r in enumerate(layers['text']) if i) - left
                cut_y = max(origins[i][1]+r[3] for i, r in enumerate(layers['text']) if i) - top
                bank.tile(path, (x+cut_x, y, w-cut_x, cut_y), commands)
                bank.tile(path, (x, y+cut_y, w, h-cut_y), commands)
            else:
                bank.tile(path, (x, y, w, h), commands)
    bank.tile('gfx/menu-confirm-layers-fx.png', (1, 1, 540, 540), bank.scene('spark/121', place(1, 1, 4)))
    result = json.loads((ASSETS / 'game-over-manifest.json').read_text())
    bank.tile(result['announcement_path'], None, bank.scene('announce/DefineSprite_1623/6', place(0, 0, 2)))
    bank.tile(result['ranking_backdrop_path'], (0, 320, 600, 700), bank.scene('ranking/1', place(0, 320, 2)), 2)
    x, y, _, _ = result['retry']['rect']
    for state, scene in [('idle_path', 'retry'), ('active_path', 'retry-on')]:
        bank.tile(result['retry'][state], None, bank.scene(scene+'/1', place(-2*x, -2*y, 2)))


def ending(bank, manifest):
    bank.tile(manifest['ground']['path'], None, bank.scene('ground/1718', place(-36, 0, 2)))
    bonus = manifest['bonus_overlay']['timeline']
    for frame, tile in unique_tiles(bonus, 1):
        page, index = divmod(tile, 30)
        x, y = index % 6 * 300, index // 6 * 350
        bank.tile(bonus['atlas_paths'][page], (x, y, 300, 350), bank.scene(f'bonus/{frame}', place(x, y)))
    name = manifest['postlude']['background']
    # Preserve the original portrait extension's colors and gradient at the two outer edges.
    with Image.open(ASSETS / name) as image:
        for y, h in [(0, 320), (1020, 260), (1280, 60)]:
            start, end = image.getpixel((0, y)), image.getpixel((0, y+h-1))
            paint = pack('>fB6fB', 0, 1, 0, h/1638.4, 1, 0, 0, h/2, 2)
            for pos, (r, g, b, a) in enumerate((start, end)):
                paint += pack('>f4B', pos, a, r, g, b)
            bank.tile(name, (0, y, 600, h), [bank.draw(rect(600, h), paint, place(0, y))])
    bank.tile(name, (0, 320, 600, 700), bank.scene('postlude/1', place(0, 0, 2)))
    bank.tile(name, (0, 1020, 600, 260), bank.scene('postlude/2', place(0, 0, 2)))


def build(work, jar):
    source = PROJECT / 'r.swf'
    if sha256(source.read_bytes()).hexdigest() != SOURCE_DIGEST:
        raise ValueError('The portrait mappings require the original RaidenX SWF')
    inputs = {n: json.loads((ASSETS / (n + '-manifest.json')).read_text()) for n in
              ('startup-intro', 'menu-animation', 'secondary-menu', 'ending', 'start-screen', 'start-screen-effects')}
    if jar:
        export(work, jar, inputs, source)
    bank = Bank(work)
    cinematics(bank)
    startup(bank, inputs['startup-intro'])
    menus(bank, inputs)
    controls(bank)
    ending(bank, inputs['ending'])
    print(f'{len(bank.paths)} paths, {len(bank.paints)} paints, {len(bank.textures)} textures')
    return bank.encode()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ffdec', type=Path, required=True)
    parser.add_argument('--output', type=Path, default=OUTPUT)
    parser.add_argument('--check', action='store_true')
    args = parser.parse_args()
    with TemporaryDirectory(prefix='rx-vector-') as directory:
        data = build(Path(directory), args.ffdec.resolve())
    if args.check:
        if args.output.read_bytes() != data:
            parser.error('Rebuild the vector bank with the supplied SWF')
    else:
        args.output.write_bytes(data)
    print(f'{len(data):,} bytes before APK compression')


if __name__ == '__main__':
    main()
