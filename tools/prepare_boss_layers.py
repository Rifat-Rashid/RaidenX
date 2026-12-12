"""Replace five baked boss effects sheets with the source SWF's registered children."""
import argparse
import hashlib
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from PIL import Image

from prepare_assets import PROJECT, SOURCE_DIGEST, checked_call, visual_definitions
from prepare_cinematics import compose, display_lists, pack, pieces

# Stage, group -> (source controller, first frame, visible depths).
# The nested sprite 554 has a stop action on its final blank frame.
BURSTS = {
    (2, 'defeat'): (596, 6, range(4, 42)),
    (3, 'defeat'): (657, 7, (45,)),
    (4, 'boss_burst'): (754, 6, (31, 32)),
    (4, 'engine_burst'): (772, 6, (22,)),
    (5, '797_transition'): (797, 31, (1,)),
    (5, '810_transition'): (810, 423, (1,)),
    (5, '797_defeat'): (795, 5, ()),
    (5, '810_defeat'): (809, 6, ()),
    (8, '991_defeat'): (990, 6, (11, 12, 13)),
    (8, '994_defeat'): (993, 6, (34,)),
}


def load_tiles(source, art):
    groups = {}
    for stage in (2, 3, 4, 5, 8):
        suffix = 'effects' if stage == 4 else 'boss'
        data = json.loads((source / f'stage{stage}-{suffix}-manifest.json').read_bytes())
        if stage == 4:
            path = data['boss_burst']['path']
            groups[stage] = {k: v['frames'] for k, v in data.items() if isinstance(v, dict) and 'frames' in v}
        else:
            path = data['effects']['path']
            groups[stage] = data['effects']['frames']
        with Image.open(source / path) as page:
            for group, rows in groups[stage].items():
                for index, row in enumerate(rows):
                    # Preserve FFDec's subpixel coverage for tiny flashes. Scaling a 512 px
                    # gradient down to eight pixels changes the brightness of its centre.
                    if row is not None and ((stage, group) not in BURSTS or max(row[2:4]) < 64):
                        x, y, w, h, px, py = row
                        tile = page.crop((x, y, x+w, y+h)).convert('RGBA')
                        art[stage, group, index] = tile, (-px, -py), 2
    # Stages 5 and 8 already have 16x magnified shapes 109 and 129 for their flash tracks.
    for symbol, name in ((109, '790_core_flash'), (129, '790_fade_flash')):
        tile, origin, _ = art[5, name, 0]
        art[symbol, 0] = tile, origin, 32
    return groups


def placements(sprites, art, stage, group, count):
    symbol, start, depths = BURSTS[stage, group]
    flash = display_lists(sprites, 554)
    frames = display_lists(sprites, symbol)
    for frame in range(start, start + count):
        parts = []
        for item, age, pose, tint, _, depth in frames[frame]:
            if item == 554:
                if age + 1 >= len(flash) or not flash[1 + age]:
                    continue
                (item, _, local, tint, _, _), = flash[age + 1]
                pose = compose(pose, local)
            elif depth not in depths or (stage == 2 and frame < 16 and depth != 41):
                continue
            if tint[3] <= 1:  # The final 1/256 fade renders fully transparent in FFDec.
                continue
            phase = age % 4 if item == 103 else age % 21 if item == 127 else 0
            key = (item, phase)
            if tint[4:7] != (0, 0, 0):
                # The red exhaust on the Basalt carrier has an additive colour transform.
                key = item, phase, tint[4:7]
                if key not in art:
                    tile, origin, density = art[item, phase]
                    bands = [band.point(lambda v: v + delta) for band, delta in zip(tile.split(), tint[4:])]
                    art[key] = Image.merge('RGBA', bands), origin, density
            a, b, c, d, x, y = pose
            if b or c or tint[:3] != (256, 256, 256) or tint[7]:
                raise ValueError((symbol, frame, pose, tint))
            parts.append((key, x/20, y/20, a, d, tint[3]/256))
        yield parts


def export(sprites, source, output, art):
    groups = load_tiles(source, art)
    animations = {}
    for (stage, group) in BURSTS:
        rows = groups[stage][group]
        frames = list(placements(sprites, art, stage, group, len(rows)))
        for index, (parts, reference) in enumerate(zip(frames, rows)):
            if bool(parts) != bool(reference):
                raise ValueError(f'Unexpected visible frame {stage}/{group}/{index}')
            if (stage, group, index) in art:
                frames[index] = [((stage, group, index), 0, 0, 1, 1, 1)]
        animations[f'{stage}/{group}'] = frames
    (output / 'gfx').mkdir(parents=True, exist_ok=True)
    slots = pack(art, output, 'boss-effects')
    if any(slot[0] for slot in slots.values()):
        raise ValueError("The shared effects must fit one page")
    data = {'path': 'gfx/boss-effects-0.png', 'frames': {}, 'bursts': {}}
    for stage, group_defs in groups.items():
        for group, rows in group_defs.items():
            if (stage, group) not in BURSTS:
                data['frames'][f'{stage}/{group}'] = [
                    [*slots[stage, group, i][1:5], *row[4:]] if row else None for i, row in enumerate(rows)]
    parts = data['frames']['parts'] = []
    for name, frames in animations.items():
        sequence = data['bursts'][name] = []
        for frame in frames:
            values = []
            for key, x, y, sx, sy, alpha in frame:
                _, u, v, w, h, ox, oy, density = slots[key]
                rect = [u, v, w, h, -ox, -oy]
                if rect not in parts:
                    parts.append(rect)
                values.extend([parts.index(rect), x, y, round(2*sx/density, 8), round(2*sy/density, 8), alpha])
            sequence.append(values)
    (output / 'boss-effects.json').write_text(json.dumps(data, separators=(',', ':')) + '\n', encoding='utf8')
    print(len(parts), 'parts,', sum(map(len, animations.values())), 'registered frames')


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ffdec', required=True, type=Path)
    parser.add_argument('--swf', type=Path, default=PROJECT/'r.swf')
    parser.add_argument('--output', type=Path, default=PROJECT/'core/assets')
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if hashlib.sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error('Unexpected source movie')
    ffdec = ['java', '-jar', str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix='raidenx-boss-') as folder:
        scratch = Path(folder)
        xml = scratch / 'source.xml'
        checked_call(ffdec + ['-swf2xml', str(args.swf.resolve()), str(xml)])
        tags = ET.parse(xml).getroot().find('tags')
        sprites = {int(t.get('spriteId')): t.find('subTags') for t in tags if t.get('spriteId')}
        art = pieces(sprites, visual_definitions(source),
                     {20: 4, 121: 4, 590: 2, 591: 2, 592: 2, 103: 6, 127: 2}, scratch, ffdec)
        export(sprites, PROJECT / 'core/assets', args.output, art)


if __name__ == '__main__':
    main()
