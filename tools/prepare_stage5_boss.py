"""Export the original Nuclear Factory boss layers, effect tracks, and cues."""

import argparse
from collections import defaultdict
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import (PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, pack_bits,
                            render_source_movie, tagged, tags, visual_definitions)
from prepare_satellite_assets import save_checked_atlas
from prepare_stage2_boss import BossPoses, source_audio


CANVAS = 580
PIVOT = CANVAS // 2
FLASH_TEXTURE_SCALE = 16
GROUND_DEFEAT_FRAME = 6
EFFECT_FRAMES = {
    "797_transition": (797, range(31, 47)),
    "810_transition": (810, range(423, 439)),
    "797_defeat": (795, range(5, 33)),
    "810_defeat": (809, range(6, 34)),
}
SMOKE_DEPTHS = {
    790: (787, (12, 17, 22, 27)),
    797: (795, (14, 19, 24, 29)),
    810: (809, (16, 21, 26, 31)),
}
SOUND_CUES = {
    "warning": (788, [(790, 2)]),
    "takeoff": (789, [(790, 5)]),
    "air_launch": (796, [(797, 31), (810, 31)]),
    "final_transition": (108, [(810, 423)]),
    "defeat": (130, [(787, 7), (795, 5)]),
    "large_defeat": (137, [(787, 66), (809, 6)]),
    "enemy_shot": (1058, []),
}


class BitReader:
    def __init__(self, data):
        self.bits = "".join(f"{byte:08b}" for byte in data)
        self.offset = 0

    def read(self, width, signed=False):
        if width == 0:
            return 0
        value = int(self.bits[self.offset:self.offset + width], 2)
        self.offset += width
        if signed and value >> (width - 1):
            return value - (1 << width)
        return value

    def matrix(self):
        sx = sy = 1.0
        if self.read(1):
            width = self.read(5)
            sx, sy = (self.read(width, True) / 65536 for _ in range(2))
        if self.read(1):
            width = self.read(5)
            skew = [self.read(width, True) for _ in range(2)]
            if any(skew):
                raise ValueError("Unexpected rotation in a Factory effect placement")
        width = self.read(5)
        x, y = (self.read(width, True) / 20 for _ in range(2))
        return x, y, sx, sy

    def opacity(self):
        self.offset = (self.offset + 7) // 8 * 8
        addition, multiply, width = self.read(1), self.read(1), self.read(4)
        multipliers = [self.read(width, True) for _ in range(4)] if multiply else [256] * 4
        offsets = [self.read(width, True) for _ in range(4)] if addition else [0] * 4
        if multipliers[:3] != [256] * 3 or any(offsets):
            raise ValueError("A Factory flash uses more than an alpha transform")
        return multipliers[3] / 256


class FactoryPoses(BossPoses):
    def enlarged(self, shape):
        """Sample one high-resolution gradient. The renderer applies the source scale track."""
        value = FLASH_TEXTURE_SCALE * 65536
        width = value.bit_length() + 1
        matrix = pack_bits([(1, 1), (width, 5), (value, width), (value, width), (0, 1), (0, 5)])
        placement = tagged(26, struct.pack("<BHH", 6, 1, shape) + matrix)
        self.definitions.append((39, struct.pack("<HH", self.alias, 1) + placement + tagged(1) + tagged(0)))
        self.alias += 1
        return self.alias - 1

    def ground_shell(self, hit):
        hull = self.pose(786, 2 if hit else 1, {3})
        return self.pose(787, 1, {3, 6}, replace=(786, hull))

    def air_shell(self, ship, collider, controller, hit, jet, light=None):
        children = {(2, 103): jet, (4, 103): jet}
        if light is not None:
            children[8, 127] = light
        shell = self.remap(ship, 1, None, children)
        flash = self.pose(collider, 3 if hit else 1, {3}, replace=(ship, shell))
        return self.pose(controller, 1, {3}, replace=(collider, flash))

    def live_sequences(self):
        jets = [self.pose(103, frame) for frame in (1, 3)]
        lights = [self.pose(127, frame) for frame in (1, 11)]
        return {
            "790_intact": [self.ground_shell(False)],
            "790_hit": [self.ground_shell(True)],
            "790_hatch": [self.pose(787, 1, {4}, replace=(783, self.pose(783, frame))) for frame in range(3, 6)],
            "790_falling_body": [self.pose(787, 6, {3, 6})],
            "790_wreck": [self.pose(817, 1)],
            "797_intact": [self.air_shell(793, 794, 795, False, jet) for jet in jets],
            "797_hit": [self.air_shell(793, 794, 795, True, jet) for jet in jets],
            "810_intact": [self.air_shell(807, 808, 809, False, jet, light) for jet in jets for light in lights],
            "810_hit": [self.air_shell(807, 808, 809, True, jet, light) for jet in jets for light in lights],
        }

    def air_defeat(self, controller, frames, expected_starts, burst_poses):
        timeline = self.sprites[controller]
        starts = {}
        frame = 1
        for kind, body in tags(timeline, 4):
            if kind == 1:
                frame += 1
            elif kind == 26 and body[0] & 2:
                depth, symbol = struct.unpack_from("<HH", body, 1)
                if symbol == 554:
                    starts[depth] = frame
        if starts != expected_starts:
            raise ValueError(f"Unexpected nested burst placement in sprite {controller}")
        result = []
        for frame in frames:
            children = {
                (depth, 554): burst_poses[min(frame - start, 11)]
                for depth, start in starts.items() if start <= frame
            }
            result.append(self.remap(controller, frame, {depth for depth, _ in children}, children))
        return result

    def effect_sequences(self):
        bursts = [self.pose(554, frame) for frame in range(1, 13)]
        b_outer, b_transition = EFFECT_FRAMES["797_transition"]
        c_outer, c_transition = EFFECT_FRAMES["810_transition"]
        b_inner, b_defeat = EFFECT_FRAMES["797_defeat"]
        c_inner, c_defeat = EFFECT_FRAMES["810_defeat"]
        return {
            "797_transition": [self.pose(b_outer, frame, {1}) for frame in b_transition],
            "810_transition": [self.pose(c_outer, frame, {1}) for frame in c_transition],
            "797_defeat": self.air_defeat(b_inner, b_defeat, {14: 15, 16: 17, 18: 18, 20: 20, 22: 21}, bursts),
            "810_defeat": self.air_defeat(c_inner, c_defeat, {16: 16, 18: 18, 20: 19, 22: 21, 24: 22}, bursts),
            "790_core_flash": [self.enlarged(109)],
            "790_fade_flash": [self.enlarged(129)],
            "fuel": [self.pose(804, frame) for frame in range(1, 12)],
            "debris_7": [self.pose(315, 7, {1})],
            "debris_8": [self.pose(315, 8, {1})],
        }

def emitter_layout(poses):
    result = {}
    for outer, (inner, expected_depths) in SMOKE_DEPTHS.items():
        placements = {}
        frame = 1
        for kind, body in tags(poses.sprites[inner], 4):
            if kind == 1:
                if frame == 4:
                    break
                frame += 1
            elif kind == 26 and body[0] & 2:
                depth, symbol = struct.unpack_from("<HH", body, 1)
                if symbol != 19:
                    continue
                x, y, sx, sy = BitReader(body[5:]).matrix()
                if depth not in expected_depths or sx != sy or not body[0] & 4:
                    raise ValueError(f"Unexpected sprite 19 placement in {inner}")
                placements[depth] = {"x": x, "y": y, "scale": sx}
        result[outer] = [placements[depth] for depth in expected_depths]
    return result


def flash_tracks(poses, sprite, layer, first_frame, expected_intervals):
    tracks = {name: {"first_age": None, "rows": []} for _, name in layer.values()}
    active = {}
    frame = 1
    for kind, body in tags(poses.sprites[sprite], 4):
        if kind == 1:
            for depth, sample in active.items():
                record = tracks[layer[depth][1]]
                if record["first_age"] is None:
                    record["first_age"] = frame - first_frame
                record["rows"].append(sample)
            frame += 1
        elif kind == 28:
            active.pop(struct.unpack_from("<H", body)[0], None)
        elif kind == 26:
            flags, depth = struct.unpack_from("<BH", body)
            if depth not in layer:
                continue
            offset = 3
            if flags & 2:
                if struct.unpack_from("<H", body, offset)[0] != layer[depth][0]:
                    active.pop(depth, None)
                    continue
                offset += 2
            elif depth not in active:
                continue
            reader = BitReader(body[offset:])
            x, y, sx, sy = reader.matrix()
            if x or y or not flags & 4:
                raise ValueError(f"Unexpected flash matrix at depth {depth}")
            alpha = reader.opacity() if flags & 8 else active.get(depth, (0, 0, 1))[2]
            active[depth] = [sx / FLASH_TEXTURE_SCALE, sy / FLASH_TEXTURE_SCALE, alpha]
    if [(a["first_age"], len(a["rows"])) for a in tracks.values()] != expected_intervals:
        raise ValueError(f"The flash intervals in sprite {sprite} changed")
    return tracks


def render(ffdec, poses, groups, scratch):
    movie = scratch / "factory-art.swf"
    frames = scratch / "frames"
    render_source_movie(poses.definitions, [(symbol, 1, 0, 0) for group in groups.values() for symbol in group],
                        movie, width=CANVAS, height=CANVAS, origin=(PIVOT, PIVOT))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(frames), str(movie)])
    index = 1
    result = {}
    for name, group in groups.items():
        result[name] = []
        for _ in group:
            with Image.open(frames / f"{index}.png") as raster:
                if raster.size != (CANVAS * RASTER_SCALE,) * 2:
                    raise ValueError(f"Unexpected canvas for {name}")
                image = raster.convert("RGBA")
                box = image.getchannel("A").getbbox()
                if box is not None and min(*box[:2], image.width - box[2], image.height - box[3]) <= 0:
                    raise ValueError(f"{name} extends beyond the extraction canvas")
                result[name].append((box, image.crop(box)) if box is not None else None)
            index += 1
    return result


def pack(output, name, groups, path=None):
    width = 2048
    unique = {}
    keys = {}
    for group, frames in groups.items():
        keys[group] = []
        for frame in frames:
            if frame is None:
                keys[group].append(None)
                continue
            box, tile = frame
            key = (box, sha256(tile.tobytes()).digest())
            unique.setdefault(key, tile)
            keys[group].append(key)

    shelves = []
    placements = []
    height = 0
    rows = {None: None}
    center = PIVOT * RASTER_SCALE
    for key, tile in sorted(unique.items(), key=lambda item: -item[1].height):
        padded_width = tile.width + 2
        if padded_width > width:
            raise ValueError(f"{name} has a tile wider than the {width}-pixel atlas")
        shelf = next((shelf for shelf in shelves if shelf[0] + padded_width <= width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        placements.append(((x, y), tile))
        left, top = key[0][:2]
        rows[key] = [x, y, tile.width, tile.height, center - left, center - top]
    if height > 4096:
        raise ValueError(f"The {name} atlas height exceeds 4096 pixels")

    atlas = Image.new("RGBA", (max(shelf[0] for shelf in shelves), height))
    for position, tile in placements:
        atlas.paste(tile, position)
    path = path or f"gfx/stage5-boss-{name}.png"
    save_checked_atlas(output / path, atlas, placements)
    return {"path": path, "frames": {name: [rows[key] for key in frames] for name, frames in keys.items()}}


def export_audio(ffdec, ffmpeg, swf, definitions, scratch, output):
    exported = scratch / "audio"
    ids = ",".join(str(symbol) for symbol, _ in SOUND_CUES.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
    raw = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 14}
    source_placements = defaultdict(list)
    shot_frames = defaultdict(list)
    for sprite in (787, 790, 795, 797, 809, 810):
        frame = 1
        for kind, body in tags(sprites[sprite], 4):
            if kind == 1:
                frame += 1
            elif kind == 15:
                symbol, sound_info = struct.unpack("<HB", body)
                if sound_info != 0:
                    raise ValueError(f"Unexpected sound envelope in sprite {sprite}")
                source_placements[symbol].append((sprite, frame))
            elif kind == 12 and b"bsound\0" in body and b"start\0" in body:
                shot_frames[sprite].append(frame)

    result = {}
    for name, (symbol, placements) in SOUND_CUES.items():
        if source_placements[symbol] != placements:
            raise ValueError(f"Unexpected original placements for sound {symbol}")
        source, samples, seek = source_audio(raw[symbol], exported, symbol)
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        if len(pcm) < 2 * (seek + samples):
            raise ValueError(f"Sound {symbol} is shorter than its authored sample window")
        path = f"audio/stage5-boss-{name.replace('_', '-')}.wav"
        with wave.open(str(output / path), "wb") as clip:
            clip.setnchannels(1)
            clip.setsampwidth(2)
            clip.setframerate(11025)
            clip.writeframes(pcm[seek * 2:(seek + samples) * 2])
        result[name] = {"path": path, "symbol": symbol, "source_placements": placements,
                        "sample_rate": 11025, "samples": samples, "seek_samples": seek}
    result["enemy_shot"]["source_callbacks"] = [
        "790 frame 4, depth 35 onClipEvent(enterFrame)",
        "810 frame 668, depth 36 onClipEvent(enterFrame)",
    ]
    if set(shot_frames) != {797, 810} or len(shot_frames[797]) != 56 or len(shot_frames[810]) != 72:
        raise ValueError("Unexpected frame-action sound calls in the Factory bosses")
    result["enemy_shot"]["sound_frames"] = shot_frames
    return result


def validate_art(images):
    for name, frames in images.items():
        if name.endswith("_defeat"):
            if [frame is not None for frame in frames] != [False] * 10 + [True] * 16 + [False] * 2:
                raise ValueError(f"The {name} overlay does not reproduce the authored burst")
        elif name.endswith("_transition") or name == "fuel":
            if frames[-1] is not None or any(frame is None for frame in frames[:-1]):
                raise ValueError(f"The {name} effect lost an authored visible frame")
        elif any(frame is None for frame in frames):
            raise ValueError(f"Unexpected blank frame in {name}")
        if name.endswith("_intact") or name.endswith("_hit"):
            if len({frame[1].tobytes() for frame in frames}) != len(frames):
                raise ValueError(f"The {name} strip lost a source animation pose")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Factory art mappings are specific to the supplied RaidenX revision")
    for directory in ("gfx", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(source)
    poses = FactoryPoses(definitions)
    live = poses.live_sequences()
    effects = poses.effect_sequences()
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage5-boss-") as temporary:
        scratch = Path(temporary)
        images = render(ffdec, poses, live | effects, scratch)
        validate_art(images)
        manifest = {
            "source_sha256": SOURCE_DIGEST,
            "source_frame_rate": 60,
            "pixels_per_unit": RASTER_SCALE,
            "stage_scale_y": 65229 / 65536,
            "jet_frames": [2, 2],
            "light_frames": [10, 11],
            "live": pack(args.output, "live", {name: images[name] for name in live}),
            "effects": pack(args.output, "effects", {name: images[name] for name in effects}),
            "effect_source_frames": {name: [symbol, frames.start, frames.stop - 1]
                                     for name, (symbol, frames) in EFFECT_FRAMES.items()},
            "smoke_emitters": emitter_layout(poses),
            "ground_flash_tracks": flash_tracks(poses, 787, {33: (109, "790_core_flash"), 32: (129, "790_fade_flash")},
                                                GROUND_DEFEAT_FRAME, [(60, 12), (66, 33)]),
            "air_core_flash_tracks": (
                flash_tracks(poses, 795, {16: (109, "797_defeat")}, 5, [(1, 11)])
                | flash_tracks(poses, 809, {18: (109, "810_defeat")}, 6, [(1, 11)])
            ),
            "ground_wreck_age": 83 - GROUND_DEFEAT_FRAME,
            "air_retained_body_ticks": 18,
            "sounds": export_audio(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, scratch, args.output),
        }
    (args.output / "stage5-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported Nuclear Factory's three registered boss phases, effects, and source cues.")


if __name__ == "__main__":
    main()
