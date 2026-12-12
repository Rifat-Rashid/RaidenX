"""Rebuild the combat and terrain banks using the same registrations as the desktop exports."""
import argparse
from io import BytesIO
from math import ceil
from struct import pack
from hashlib import sha256
import json
from pathlib import Path
import subprocess
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import (PROJECT, SOURCE_DIGEST, PIVOT, ENEMIES, ENEMY_SOURCE_FRAMES,
                            STAGES, INTRO_DOOR_COLUMNS, INTRO_DOOR_FRAMES,
                            ENEMY_VARIANTS, render_source_movie, visual_definitions)
from prepare_vector_art import ASSETS, Bank, IDENTITY, place, rect
from prepare_weapon_assets import BOMB_ART, NUCLEAR_FLIGHT, ship_frames, clip_movie
from prepare_stage4_effects import EffectFrames
from prepare_stage5_boss import FactoryPoses
import prepare_stage1_boss as walkers
import prepare_stage1_tank as tanks
import prepare_stage1_flyer as flyers
import prepare_stage2_boss as carrier
import prepare_stage3_boss as harbour
import prepare_stage3_flyer as rocky
import prepare_stage4_effects as desert
import prepare_stage6_boss as asteroid
import prepare_stage7_boss as battleship
import prepare_stage7_asteroid as rocks
import prepare_stage8_boss as hq
import prepare_stage8_diamonds as diamonds
import prepare_stage8_support_tank as support
import prepare_ship_death as death

OUTPUT = PROJECT / 'app/src/main/assets/gfx'
# Tile effects shared with VectorArtwork. Apply the tint after all SWF layers are drawn.
HALF, FOREST, DESERT = 3, 4, 5


def metadata(name):
    return json.loads((ASSETS / (name + '.json')).read_text(encoding='utf-8'))


class Export:
    def __init__(self, folder, jar):
        self.work = folder
        self.jar = jar
        self.source = PROJECT / 'r.swf'
        source = self.source.read_bytes()
        if sha256(source).hexdigest() != SOURCE_DIGEST:
            raise ValueError('Unexpected SWF revision')
        self.definitions = visual_definitions(source)
        self.tiles = {}
        self.work.mkdir(parents=True, exist_ok=True)

    def svg(self, name, movie, kind='frame', selection=()):
        if self.jar:
            print('Exporting', name, flush=True)
            subprocess.run(['java', '-Xmx3g', '-jar', str(self.jar), '-format', kind + ':svg',
                            *selection, '-export', kind, str(self.work / name), str(movie)],
                           check=True, stdout=subprocess.DEVNULL)

    def movie(self, name, frames, definitions=None):
        if not self.jar:
            return
        movie = self.work / (name + '.swf')
        render_source_movie(definitions or self.definitions, frames, movie)
        self.svg(name, movie)

    def clip(self, name, symbol, count, hidden=()):
        if self.jar:
            movie = self.work / (name + '.swf')
            clip_movie(self.definitions, symbol, count, hidden, movie)
            self.svg(name, movie)

    def tile(self, name, svg, row, density=2, offset=(0, 0), edge=0):
        if not row:
            return
        x, y, w, h, px, py = row
        key = name, x, y, w, h
        # Several frames can share an identical tile. Drawing it twice changes its alpha.
        self.tiles.setdefault(key, (svg, place(x+px-density*(PIVOT+offset[0]),
                                               y+py-density*(PIVOT+offset[1]), density), edge))

    def poses(self, name, poses, groups, atlas, offsets=None):
        frames = []
        for track, rows in atlas['frames'].items():
            sequence = groups[track]
            if len(rows) != len(sequence):
                raise ValueError(f'{name}/{track} has {len(rows)} tiles for {len(sequence)} poses')
            for row, sample in zip(rows, sequence):
                if row is None:
                    continue
                frames.append((sample, 1, 0, 0) if isinstance(sample, int) else sample)
                self.tile(atlas['path'], f'{name}/{len(frames)}', row, offset=(offsets or {}).get(track, (0, 0)))
        self.movie(name, frames, poses.definitions)

    def timeline(self, name, timeline):
        cols, rows = timeline['columns'], timeline['rows']
        w, h = timeline['tile_width'], timeline['tile_height']
        for frame, tile in enumerate(timeline['tiles_by_source_frame']):
            if tile < 0:
                continue
            page, index = divmod(tile, cols*rows)
            spec = [index % cols*w, index // cols*h, w, h, *timeline['pivot']]
            self.tile(timeline['atlas_paths'][page], f'{name}/{frame}', spec, timeline['pixels_per_unit'])

    def compile(self):
        bank = Bank(self.work)
        for (path, x, y, w, h), (svg, matrix, edge) in self.tiles.items():
            if svg is None or svg == 'ray':
                with Image.open(ASSETS / path) as page:
                    data = BytesIO()
                    sample = page.crop((x, y, x+w, y+h))
                    if svg == 'ray':
                        # Flash's blue hairlines (1171) are thinner than a pixel. Save
                        # their coverage after downsampling, with a single shared RGB.
                        sample = sample.getchannel('A')
                        sample.putpalette([0x43, 0xde, 0xff] * 256)
                        sample.info['transparency'] = bytes(range(256))
                    sample.save(data, 'PNG', optimize=True)
                    paint = pack('>fB6f', 0, 4, *IDENTITY) + data.getvalue()
                    commands = [bank.draw(rect(w, h), paint, matrix)]
            else:
                commands = bank.scene(svg, matrix, source_strokes=True)
            if not commands:
                raise ValueError(f'Missing artwork for {path} at {x},{y} from {svg}')
            bank.tile(path, (x, y, w, h), commands, edge)
        print(f'{len(bank.textures)} textures, {len(self.tiles)} distinct tiles, '
              f'{len(bank.paths)} paths, {len(bank.paints)} paints')
        return bank.encode()


def sprites(job):
    base = metadata('asset-manifest')['graphics']
    equipment = metadata('weapon-manifest')
    weapons = equipment['graphics']
    bullets = metadata('projectile-atlas')
    poses = {f'gfx/enemies/{actor}.png': (symbol, ENEMY_SOURCE_FRAMES.get(actor, 1), 0, 0)
             for actor, symbol in ENEMIES.items()}
    poses.update({f'gfx/enemies/{actor}.png': pose for actor, pose in ENEMY_VARIANTS.items()})
    definitions = job.definitions.copy()
    ships = ship_frames({}, definitions)
    for path in [*bullets['regions'], *weapons, *base]:
        if path in poses or (path not in bullets['regions'] and not path.startswith(
                ('gfx/weapons/', 'gfx/pickups/')) and path not in (
                    'gfx/launcher.png', 'gfx/explosion.png', 'gfx/player.png', 'gfx/player-thrust.png')):
            continue
        item = weapons.get(path, base.get(path))
        if not item:
            raise ValueError(path)
        key = Path(path).stem
        poses[path] = ships.get(key, (item['swf_symbol'], item['swf_frame'], 0, 0))
    frames = []
    for path, (symbol, frame, dx, dy) in poses.items():
        if symbol in NUCLEAR_FLIGHT:
            svg = f'flight-{symbol}/{frame}'
        else:
            frames.append((symbol, frame, dx, dy))
            svg = f'sprites/{len(frames)}'
        if path in bullets['regions']:
            x, y, w, h = bullets['regions'][path]
            name = bullets['texture']
        else:
            name = path
            x = y = 0
            with Image.open(ASSETS / path) as im:
                w, h = im.size
        job.tile(name, svg, (x, y, w, h, w/2, h/2))
        # Preserve the deliberately stepped outlines of the fairy and medal.
        stem = Path(path).stem
        if stem.startswith('pickup-fairy-') or stem in ('274', '274-rare', 'bomb-blue-rays'):
            job.tiles[name, x, y, w, h] = (None, place(x, y), 0)
    job.movie('sprites', frames, definitions)
    for symbol in NUCLEAR_FLIGHT:
        job.clip(f'flight-{symbol}', symbol, 33 if symbol == NUCLEAR_FLIGHT[-1] else 32)
    for name in ('blue', 'purple'):
        job.clip(name, *BOMB_ART[name])
        job.timeline(name, equipment['bombs'][name]['timeline'])
    for key, (svg, _, edge) in job.tiles.items():
        if svg and svg.startswith('blue/') and int(svg.split('/')[1]) <= 30:
            job.tiles[key] = ('ray', place(*key[1:3]), edge)
    job.svg('glows', job.source, 'shape', ['-selectid', '1351,1352,1353,1354'])
    for i in range(4):
        x, y = 1 + (i%2)*362, 1 + (i//2)*362
        job.tiles['gfx/weapons/red-bomb-glows.png', x, y, 360, 360] = (f'glows/{1351+i}', place(x, y, 2), 0)


def bosses(job):
    def group(name, build, factory=EffectFrames, offsets=None, key='atlas'):
        poses = factory(job.definitions.copy())
        data = metadata(name + '-manifest')
        job.poses(name, poses, build(poses), data[key], offsets)
        return poses

    pivots = metadata('stage1-boss-manifest')['pivots']
    group('stage1-boss', walkers.pose_groups, FactoryPoses,
          {part: pivots[part] for part in ('foot', 'turret')})
    group('stage1-tank', tanks.pose_groups, offsets={part: tanks.BARREL_ORIGIN
                                                   for part in ('turret', 'turret_hit', 'defeat_turret')})
    group('stage1-flyer', flyers.raster_sources, offsets={'hull': flyers.HULL_ORIGIN})
    group('stage2-boss', carrier.BossPoses.sequences, carrier.BossPoses, key='live')
    group('stage3-boss', harbour.pose_groups, harbour.BossPoses, key='live')
    group('stage3-flyer', rocky.artwork, offsets={'live': rocky.HULL_ORIGIN, 'hull': rocky.HULL_ORIGIN})
    group('stage5-boss', FactoryPoses.live_sequences, FactoryPoses, key='live')
    turrets = metadata('stage6-boss-manifest')['turrets']
    group('stage6-boss', asteroid.artwork, FactoryPoses,
          {t['key']+suffix: (t['x'], t['y']) for t in turrets for suffix in ('', '_hit')})
    group('stage7-boss', battleship.artwork, FactoryPoses)
    poses = group('stage7-asteroid', rocks.pose_groups)
    burst = [poses.pose(rocks.ASTEROID, f, rocks.BURST_DEPTHS)
             for f in range(rocks.DEFEAT_FIRST_FRAME, rocks.DEFEAT_LAST_FRAME + 1)]
    job.poses('rock-burst', poses, {'burst': burst}, metadata('stage7-asteroid-manifest')['defeat']['atlas'])
    group('stage8-boss', hq.live_sequences, FactoryPoses, key='live')
    group('stage8-diamonds', diamonds.artwork)
    group('stage8-support-tank', support.artwork, offsets={'turret': support.TURRET_ORIGIN,
                                                           'turret_hit': support.TURRET_ORIGIN})


def explosions(job):
    satellite = metadata('satellite-art-manifest')
    smoke = satellite['smoke']['timeline']
    job.clip('smoke', 19, 33)
    job.timeline('smoke', smoke)
    hull = satellite['destruction']
    job.clip('satellite', 189, hull['last_frame'], (5,))
    for frame, row in enumerate(hull['frames'], hull['first_frame']):
        job.tile(hull['path'], f'satellite/{frame}', row)
    definitions = job.definitions.copy()
    groups, frames = death.pose_groups(definitions)
    job.movie('ship', frames, definitions)
    ship = metadata('ship-death-manifest')
    frame = 0
    for name, samples in groups.items():
        if name == 'checks':
            continue
        rows = [ship[name]] if name == 'wash' else ship[name]
        if len(rows) != len(samples):
            raise ValueError('Death pose count changed')
        for row in rows:
            frame += 1
            job.tile(ship['path'], f'ship/{frame}', row)


def shared_effects(job):
    # Match the atlas assembled by prepare_boss_layers. Different bosses share some tiles.
    atlas = metadata('boss-effects')
    parts = atlas['frames']['parts']
    if len(parts) != 22:
        raise ValueError('Unexpected boss effect part table')
    for number, factory, build in (
            (2, carrier.BossPoses, carrier.BossPoses.sequences),
            (3, harbour.BossPoses, harbour.pose_groups),
            (4, EffectFrames, desert.pose_groups),
            (5, FactoryPoses, FactoryPoses.effect_sequences)):
        poses = factory(job.definitions.copy())
        groups = build(poses)
        frames = []
        def add(sample, row):
            if row is None:
                return
            frames.append((sample, 1, 0, 0) if isinstance(sample, int) else sample)
            job.tile(atlas['path'], f'breakup-{number}/{len(frames)}', row, edge=1)

        for key, rows in atlas['frames'].items():
            if key.startswith(str(number) + '/'):
                for sample, row in zip(groups[key.split('/')[1]], rows, strict=True):
                    add(sample, row)
        if number == 2:
            for i in range(3):
                add(groups['defeat'][i+1], parts[i])
        if number == 4:
            for i in range(7):
                add(groups['engine_burst'][i+1], parts[i+14])
        job.movie(f'breakup-{number}', frames, poses.definitions)

    # These primitives are reused by the 263 live burst frames. Parts 3 and 13
    # are the same large gradients already exported with Stage 5.
    poses = FactoryPoses(job.definitions.copy())
    frames = []
    for part, symbol, phase, density in [(4, 590, 1, 2), (5, 103, 1, 6), (6, 591, 1, 2),
                                          (8, 592, 1, 2), (9, 127, 1, 2), (10, 121, 1, 4),
                                          (11, 103, 3, 6), (21, 20, 1, 4)]:
        frames.append((symbol, phase, 0, 0))
        job.tile(atlas['path'], f'parts/{len(frames)}', parts[part], density, edge=1)
    job.movie('parts', frames, poses.definitions)
    # Keep the two tiny additive-tinted exhaust swatches as sampled by the original packer.
    for index in (7, 12):
        x, y, w, h, _, _ = parts[index]
        job.tiles[atlas['path'], x, y, w, h] = (None, place(x, y), 1)
    for rows in atlas['frames'].values():
        for row in rows:
            if row and (atlas['path'], *row[:4]) not in job.tiles:
                raise ValueError(f'Unmapped boss effect {row}')


def combat(job):
    sprites(job)
    bosses(job)
    explosions(job)
    shared_effects(job)


def terrain(job):
    base = metadata('asset-manifest')
    shapes = ','.join(str(s.artwork) for s in STAGES if s.artwork != s.instance)
    job.svg('terrain', job.source, 'shape', ['-selectid', shapes])
    for stage in STAGES:
        data = base[stage.prefix]
        x, y = stage.x_twips / 20, stage.y_twips / 20
        sy = stage.scale_y_fixed / 65536
        height = ceil(350 - y)
        # Align to the bottom of the SWF, including the subpixel offset on the first row.
        top = height - (350 - y)
        effect = HALF
        if stage.underlay and stage.transition_order != 'below':
            effect = {(0, 32, 0): FOREST, (72, 68, 48): DESERT}[stage.underlay]
        if stage.artwork == stage.instance:
            # HQ includes morph shapes and nested clips. Keep their registration as one scene.
            svg = 'hq/1'
            if job.jar:
                movie = job.work / 'hq.swf'
                render_source_movie(job.definitions, [(stage.artwork, 1, 0, 0)], movie,
                                    width=300, height=ceil((350-y)/sy), origin=(0, 0))
                job.svg('hq', movie)
        else:
            svg = 'terrain/' + str(stage.artwork)
        for strip in data['strips_bottom_first']:
            key = strip['path'], 0, 0, strip['width'], strip['height']
            job.tiles[key] = (svg, (1, 0, 0, sy, x, top-strip['top']), effect)
        if stage.prefix == 'forest':
            name = 'gfx/forest-launch.png'
            with Image.open(ASSETS / name) as im:
                job.tiles[name, 0, 0, *im.size] = (svg, (1, 0, 0, sy, x, y-350), effect)

    frames = []
    for path, info in base['graphics'].items():
        symbol = info['swf_symbol']
        if symbol not in (1682, 1020, 1660):
            continue
        galaxy = symbol == 1682
        frames.append((symbol, info['swf_frame'], *((0, 0) if galaxy else (-150, -175))))
        with Image.open(ASSETS / path) as im:
            job.tile(path, f'scenery/{len(frames)}', (0, 0, *im.size, *info['pivot']), edge=HALF if galaxy else 0)
    for i, frame in enumerate(INTRO_DOOR_FRAMES):
        frames.append((1543, frame, 0, 0))
        row, col = divmod(i, INTRO_DOOR_COLUMNS)
        job.tile('gfx/intro-doors.png', f'scenery/{len(frames)}', (300*col, 350*row, 300, 350, 150, 175), 1)
    job.movie('scenery', frames)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--ffdec', type=Path, required=True)
    parser.add_argument('--check', action='store_true')
    builders = {'combat': combat, 'terrain': terrain}
    parser.add_argument('--bank', choices=builders)
    args = parser.parse_args()
    for name, build in builders.items():
        if args.bank and name != args.bank:
            continue
        with TemporaryDirectory(prefix='rx-' + name + '-') as directory:
            job = Export(Path(directory), args.ffdec.resolve())
            build(job)
            data = job.compile()
        target = OUTPUT / (name + '.rxv')
        if args.check:
            if target.read_bytes() != data:
                parser.error(f'Rebuild {target.name} with the supplied SWF')
        else:
            target.write_bytes(data)
        print(f'{target.name} {len(data):,} bytes before APK compression')


if __name__ == '__main__':
    main()
