"""Rebuild the SWF display lists used by the Android vector compiler."""
import json
import struct
import subprocess
import xml.etree.ElementTree as ET

import prepare_cinematics as cinema
from prepare_assets import (PROJECT, render_source_movie, render_timeline_movie, tagged, tags,
                            visual_definitions, visual_frame)
from prepare_start_screen import TITLE_UI_DEPTHS, write_title_movie
from prepare_startup_intro import original_art_without_frozen_stars, title_credit_for_ffdec
from prepare_game_over import BACKGROUND, RETRY, active_button, ranking_placements
from prepare_title_effects import EffectFrames, TRACKS, asteroid_poses
from reference_stage1 import root_tags


def panel_definitions(definitions):
    """Keep the moving glint, slot labels and live Android fields out of static panels."""
    sprites = {int.from_bytes(b[:2], 'little'): b for k, b in definitions if k == 39}
    # The first two volume choices have different slider poses. The thumb is live.
    for alias, frame in ((59000, 3), (59001, 2)):
        yield from tags(visual_frame(sprites[1231], frame, alias, range(1, 7)))
    for kind, body in definitions:
        symbol = int.from_bytes(body[:2], 'little')
        if kind == 37:
            if body.endswith(b'\0WWWWW\0'):
                body = body[:-6] + b'\0'
            if symbol in (533, 534) or 1576 <= symbol <= 1604:
                for field in (b'dif', b'missionno', b'itemno', b'busedno', b'letter'):
                    prefix, marker, _ = body.partition(b'\0' + field + b'\0')
                    if marker:
                        body = prefix + marker + b'\0'
                        break
            if symbol in (1744, 1745):
                body = body[:body.index(b'tbonus\0')] + b'tbonus\0\0'
        elif kind == 39 and symbol == 375:
            body = struct.pack('<HH', 375, 1) + tagged(1) + tagged(0)
        elif kind == 39 and symbol in (1289, 1613):
            first = 29 if symbol == 1289 else 28
            timeline = bytearray(body[:4])
            frame = 1
            for tag, data in tags(body, 4):
                if tag == 1:
                    frame += 1
                elif (tag == 26 and first <= frame <= first + 1 and data[0] & 2
                      and data[3:5] == struct.pack('<H', 1231)):
                    data = data[:3] + struct.pack('<H', 59000 + frame - first) + data[5:]
                timeline.extend(tagged(tag, data))
            body = bytes(timeline)
        yield kind, body
    yield from tags(visual_frame(sprites[1614], 6, 59002, (1,)))
    yield from tags(visual_frame(sprites[1614], 4, 59003, (2, 3, 4, 5)))


def ending_art(definitions, movie):
    # Unmask the purple aircraft only beyond the bottom of the authored stage.
    sprites = {int.from_bytes(b[:2], 'little'): b for k, b in definitions if k == 39}
    native, = tags(visual_frame(sprites[1819], 1428, 59100, {1, 9, 14, 1272, 1273, 1307, 1308}))
    plane = sprites[1130]
    unmasked = struct.pack('<H', 59101) + plane[2:4] + b''.join(
        tagged(k, b) for k, b in tags(plane, 4) if k != 26 or not b[0] & 64)
    extra = bytearray(struct.pack('<HH', 59102, 1))
    for kind, data in tags(native[1], 4):
        if kind == 26 and data[0] & 2 and data[3:5] == struct.pack('<H', 1130):
            data = data[:3] + struct.pack('<H', 59101) + data[5:]
        extra.extend(tagged(kind, data))
    render_source_movie([*definitions, native, (39, unmasked), (39, bytes(extra))],
                        [(59100, 1, 0, 0), (59102, 1, 0, 0)], movie, 300, 670, (0, 160))


def panel_frames(menu, secondary, ending, start):
    for symbol, items in ((1289, menu['options']), (1613, secondary['pause']['frames']),
                          (540, secondary['result_save']['frames']), (1816, ending['postlude']['options'])):
        for item in items:
            yield symbol, item['source_frame'], item
    yield 59002, 1, secondary['pause']['backdrop']
    yield 59003, 1, secondary['pause']['opening']
    yield 538, 3, secondary['result_save']['initials_cursor']
    yield 1227, 1, menu['volume_thumb']
    for item in [start[k] for k in ('asteroid', 'laser', 'homing', 'star')]:
        yield item['source_sprite'], item['source_frame'], item


def unique_tiles(manifest, first):
    seen = set()
    for frame, tile in enumerate(manifest['tiles_by_source_frame']):
        if frame >= first and tile >= 0 and tile not in seen:
            seen.add(tile)
            yield frame, tile


def export(work, jar, inputs, source):
    def run(*args):
        subprocess.run(['java', '-Xmx3g', '-jar', str(jar), *map(str, args)], check=True,
                       stdout=subprocess.DEVNULL)

    def svg(name, selection=None):
        select = ['-select', ','.join(str(frame) for frame, _ in selection)] if selection else []
        run('-format', 'frame:svg', *select, '-export', 'frame', work / name, work / (name + '.swf'))

    work.mkdir(parents=True, exist_ok=True)
    definitions = visual_definitions(source.read_bytes())
    run('-swf2xml', source, work / 'source.xml')
    root = ET.parse(work / 'source.xml').find('tags')
    sprites = {int(t.get('spriteId')): t.find('subTags') for t in root if t.get('spriteId')}
    sizes = cinema.draw_sizes(cinema.timelines(sprites))
    plan = cinema.layer_movie(sprites, definitions, sizes, work / 'csvg.swf')
    (work / 'plan.json').write_text(json.dumps([(i, f, sizes[i]) for i, f in plan]))
    svg('csvg')
    # Recover identical visible bounds, deduplication and page packing for the P0 display lists.
    run('-export', 'frame', work / 'cpng', work / 'csvg.swf')
    original_art_without_frozen_stars(source, work / 'intro.swf')
    svg('intro', unique_tiles(inputs['startup-intro'], 35))
    panels = list(panel_definitions(definitions))
    frames = [(symbol, frame, 0, 0) for symbol, frame, _ in panel_frames(
        inputs['menu-animation'], inputs['secondary-menu'], inputs['ending'], inputs['start-screen'])]
    render_source_movie(panels, frames, work / 'panels-ui.swf')
    svg('panels-ui')
    # The two engine poses come from a nested timeline and must advance with sprite 59.
    run('-format', 'sprite:svg', '-selectid', '59', '-select', '59:1-5',
        '-export', 'sprite', work / 'planes', source)
    render_timeline_movie(panels, 1748, work / 'bonus.swf', origin_twips=(2970, 1288))
    svg('bonus', unique_tiles(inputs['ending']['bonus_overlay']['timeline'], 1))
    ending_art(definitions, work / 'postlude.swf')
    svg('postlude')
    run('-format', 'shape:svg', '-selectid', '1718', '-export', 'shape', work / 'ground', source)
    poses = EffectFrames(definitions.copy())
    sequence, _ = asteroid_poses(poses)
    for symbol, track in TRACKS.values():
        sequence.extend(poses.pose(symbol, f) for f in track)
    render_source_movie(poses.definitions, [(symbol, 1, 0, 0) for symbol in sequence], work / 'effects.swf')
    svg('effects')
    title = [(k, title_credit_for_ffdec(b) if k == 37 and b[:2] == b'P\0' else b) for k, b in definitions]
    _, root = root_tags(source)
    for name, frame, depths in [('galaxy', 4, {1}), ('title', 4, TITLE_UI_DEPTHS),
                                ('logo', 351, set(inputs['menu-animation']['foreground_root_depths']))]:
        display = b''.join(tagged(k, b) for f, k, b in root if (f == 351 if frame == 351 else f <= 4)
                           and k in (26, 28) and struct.unpack_from('<H', b, int(k == 26))[0] in depths)
        write_title_movie(work / (name + '.swf'), title, display, 350)
        svg(name)

    export_controls(work, jar, source, definitions)
    export_fields(work, jar, panels)


def export_controls(work, jar, source, definitions):
    def run(*args):
        subprocess.run(['java', '-jar', str(jar), *map(str, args)], check=True, stdout=subprocess.DEVNULL)

    def render(name, data, display, frames=1):
        movie = work / (name + '.swf')
        write_title_movie(movie, data, display, 350, frames)
        run('-format', 'frame:svg', '-export', 'frame', work / name, movie)

    run('-format', 'shape:svg', '-selectid', '121', '-export', 'shape', work / 'spark', source)
    run('-format', 'sprite:svg', '-selectid', '1623', '-select', '1623:6',
        '-export', 'sprite', work / 'announce', source)
    render('ranking', definitions, ranking_placements(source, BACKGROUND))
    render('retry', definitions, ranking_placements(source, RETRY))
    highlight = [(k, active_button(b) if k == 34 and b[:2] == struct.pack('<H', 1824) else b)
                 for k, b in definitions]
    render('retry-on', highlight, ranking_placements(source, RETRY))
    placements = {(f, struct.unpack_from('<H', b, 1)[0]): tagged(k, b)
                  for f, k, b in root_tags(source)[1] if k == 26}
    # The start sparks have their own live timeline. Select just the two button labels.
    render('idle', definitions, placements[3, 966])
    active = []
    launch = []
    for kind, body in definitions:
        if kind == 34 and body[:2] == struct.pack('<H', 1085):
            for symbol, depth, flags in [(1076, 2, 1), (1077, 2, 14), (1078, 3, 14)]:
                record = struct.pack('<BHH', flags, symbol, depth)
                if body.count(record) != 1:
                    raise ValueError(f'Unexpected START button record {symbol}')
                body = body.replace(record, bytes([14 if flags == 1 else 1]) + record[1:])
        active.append((kind, body))
        if kind == 39 and body[:2] == struct.pack('<H', 1291):
            body = body[:4] + b''.join(tagged(k, b) for k, b in tags(body, 4)
                                      if k != 26 or struct.unpack_from('<H', b, 3)[0] != 1290)
        launch.append((kind, body))
    render('over', active, placements[3, 966])
    render('selector', launch, placements[355, 343], 11)


def export_fields(work, jar, panels):
    # FFDec emits unresolved #text references for device-font DefineEditText fields.
    # Keep their original antialiasing as small shared bitmaps. Dynamic fields are empty.
    fields = set()
    for folder in ('panels-ui', 'title', 'logo', 'csvg', 'postlude', 'retry', 'retry-on', 'announce',
                   'idle', 'over', 'selector', 'ranking'):
        for svg in (work / folder).rglob('*.svg'):
            root = ET.parse(svg)
            ids = {node.get('id') for node in root.iter()}
            for node in root.iter():
                ref = node.get('{http://www.w3.org/1999/xlink}href', '')
                if ref.startswith('#text') and ref[1:] not in ids:
                    # Position each field at its authored subpixel phase. A 2x pixel spans ten twips.
                    symbol = int(node.get('{https://www.free-decompiler.com/flash}characterId'))
                    x, y = map(float, node.get('transform')[7:-1].split(',')[-2:])
                    fields.add((symbol, round(x * 20) % 10, round(y * 20) % 10))
    visible = {int.from_bytes(b[:2], 'little') for k, b in panels if k == 37 and b[-2:] != b'\0\0'}
    symbols = sorted(key for key in fields if key[0] in visible)
    title = [(k, title_credit_for_ffdec(b) if k == 37 and b[:2] == b'P\0' else b) for k, b in panels]
    render_source_movie(title, [(i, 1, x/20, y/20) for i, x, y in symbols], work / 'labels.swf')
    (work / 'labels.json').write_text(json.dumps(symbols))
    subprocess.run(['java', '-Xmx3g', '-jar', str(jar), '-zoom', '2', '-export', 'frame',
                    str(work / 'labels'), str(work / 'labels.swf')], check=True, stdout=subprocess.DEVNULL)
