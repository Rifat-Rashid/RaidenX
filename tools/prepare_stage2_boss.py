"""Export the Basalt City boss's original registered animation and audio."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import (PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call,
                            render_source_movie, tagged, tags, visual_definitions)
from prepare_satellite_assets import save_checked_atlas
from prepare_stage4_effects import EffectFrames


CANVAS = 440
PIVOT = CANVAS // 2
FIRST_DEFEAT_FRAME = 6
FIRST_FADING_SHELL_FRAME = 16
LAST_DEFEAT_FRAME = 34
LAST_FIGHTER_FRAME = 30
SOUNDS = {
    "defeat": (130, 596, (6,)),
    "swarm": (139, 598, (121, 201, 281)),
    "swarm_transition": (140, 598, (362,)),
    "burst": (597, 598, (483,)),
    "enemy_shot": (1058, 598, ()),
}


class BossPoses(EffectFrames):
    def remap(self, sprite, frame, depths, children):
        """Pin several children without changing their placement or color transform."""
        alias = self.pose(sprite, frame, depths)
        _, definition = self.definitions[-1]
        result = bytearray(definition[:4])
        for kind, body in tags(definition, 4):
            if kind == 26 and body[0] & 2:
                depth, symbol = struct.unpack_from("<HH", body, 1)
                replacement = children.get((depth, symbol))
                if replacement is not None:
                    body = body[:3] + struct.pack("<H", replacement) + body[5:]
            result.extend(tagged(kind, body))
        self.definitions[-1] = (39, bytes(result))
        return alias

    def shell(self, damaged, hit, jet, light):
        sprite = self.remap(593, 1, None, {
            (depth, 103): jet for depth in (3, 5, 7, 9, 12, 14, 16, 18, 20, 22)
        } | {(26, 127): light})
        collider = self.pose(594, 3 if hit else 1, {3}, replace=(593, sprite))
        return self.pose(596, 4 if damaged else 1, {3}, replace=(594, collider))

    def defeat(self, jets, lights):
        flash = [self.pose(554, frame) for frame in range(1, 13)]
        source = self.sprites[596]
        fading_shell = {}
        burst_start = {}
        frame = 1
        for kind, body in tags(source, 4):
            if kind == 1:
                frame += 1
            elif kind == 26 and body[0] & 2:
                depth, symbol = struct.unpack_from("<HH", body, 1)
                if frame == FIRST_FADING_SHELL_FRAME and symbol in (103, 127):
                    fading_shell[depth] = symbol
                if symbol == 554:
                    burst_start[depth] = frame
        if burst_start != {30: 16, 32: 18, 34: 19, 36: 21, 38: 22}:
            raise ValueError("Unexpected burst placements in the Basalt City defeat timeline")

        result = []
        for frame in range(FIRST_DEFEAT_FRAME, LAST_DEFEAT_FRAME + 1):
            if frame < FIRST_FADING_SHELL_FRAME:
                alias = self.pose(596, frame, {41})
            else:
                age = frame - FIRST_FADING_SHELL_FRAME
                children = {
                    (depth, symbol): (jets[(age // 2) % 2] if symbol == 103 else lights[(age % 21) >= 10])
                    for depth, symbol in fading_shell.items()
                }
                children.update({
                    (depth, 554): flash[min(frame - start, 11)]
                    for depth, start in burst_start.items() if start <= frame
                })
                # Exclude the live body and its later zero-opacity placeholder at depth 3.
                depths = set(range(4, 42))
                alias = self.remap(596, frame, depths, children)
            result.append(alias)
        return result

    def sequences(self):
        jets = [self.pose(103, frame) for frame in (1, 3)]
        lights = [self.pose(127, frame) for frame in (1, 11)]
        shell = {(damaged, hit): [self.shell(damaged, hit, jet, light) for jet in jets for light in lights]
                 for damaged in (False, True) for hit in (False, True)}
        return {
            "intact": shell[False, False],
            "intact_hit": shell[False, True],
            "damaged": shell[True, False],
            "damaged_hit": shell[True, True],
            "fighter_appear": [
                self.pose(603, 1, {1}, replace=(602, self.pose(602, frame)))
                for frame in range(1, LAST_FIGHTER_FRAME + 1)
            ],
            "smoke": [
                self.pose(596, 4, {34}, replace=(135, self.pose(135, frame)))
                for frame in range(1, 42)
            ],
            "defeat": self.defeat(jets, lights),
            "debris": [self.pose(315, 6, {1})],
        }


def render(ffdec, definitions, scratch):
    poses = BossPoses(definitions)
    groups = poses.sequences()
    movie = scratch / "basalt-city.swf"
    frames = scratch / "frames"
    render_source_movie(poses.definitions, [(symbol, 1, 0, 0) for group in groups.values() for symbol in group],
                        movie, width=CANVAS, height=CANVAS, origin=(PIVOT, PIVOT))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(frames), str(movie)])
    index = 1
    for name, group in groups.items():
        images = []
        for _ in group:
            with Image.open(frames / f"{index}.png") as image:
                if image.size != (CANVAS * RASTER_SCALE,) * 2:
                    raise ValueError(f"Unexpected image size for source group {name}")
                images.append(image.convert("RGBA"))
            index += 1
        groups[name] = images
    boxes = [image.getchannel("A").getbbox() for image in groups["defeat"]]
    visible = [frame for frame, box in enumerate(boxes, FIRST_DEFEAT_FRAME) if box is not None]
    if visible != list(range(7, 32)):
        raise ValueError(f"Unexpected visible defeat overlay frames: {visible}")
    if len({image.tobytes() for image in groups["intact"]}) != 4:
        raise ValueError("Unexpected jet/light pose count")
    fighter = groups["fighter_appear"]
    if any(image.getchannel("A").getbbox() is None for image in fighter) or fighter[0] == fighter[-1]:
        raise ValueError("Missing visible fighter emergence artwork")
    return groups


def pack(output, name, groups, width):
    tiles = {}
    groups_keys = {}
    for name_of_group, images in groups.items():
        groups_keys[name_of_group] = keys = []
        for image in images:
            box = image.getchannel("A").getbbox()
            if box is None:
                keys.append(None)
                continue
            if min(*box[:2], image.width - box[2], image.height - box[3]) <= 0:
                raise ValueError(f"{name_of_group} exceeds the source render canvas")
            crop = image.crop(box)
            key = (box, hashlib.sha256(crop.tobytes()).digest())
            tiles.setdefault(key, crop)
            keys.append(key)

    shelves = []
    placements = []
    rows = {None: None}
    height = 0
    center = PIVOT * RASTER_SCALE
    for key, tile in sorted(tiles.items(), key=lambda item: -item[1].height):
        padded_width = tile.width + 2
        if padded_width > width:
            raise ValueError(f"{name} has a tile wider than {width} pixels")
        shelf = next((shelf for shelf in shelves if shelf[0] + padded_width <= width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        left, top, _, _ = key[0]
        placements.append(((x, y), tile))
        rows[key] = [x, y, tile.width, tile.height, center - left, center - top]
    if height > 4096:
        raise ValueError(f"{name} exceeds the atlas texture height")
    path = f"gfx/stage2-boss-{name}.png"
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, tile in placements:
        atlas.paste(tile, position)
    save_checked_atlas(output / path, atlas, placements)
    return {"path": path, "frames": {group: [rows[key] for key in keys] for group, keys in groups_keys.items()}}


def source_audio(data, export, symbol):
    flags, samples = struct.unpack_from("<BI", data, 2)
    if flags == 0x26:
        source, = export.glob(f"{symbol}*.mp3")
        seek, = struct.unpack_from("<h", data, 7)
        if source.read_bytes() != data[9:] or seek < 0:
            raise ValueError(f"MP3 payload or authored seek was altered for sound {symbol}")
        return source, samples, seek
    if flags == 0x66:
        source, = export.glob(f"{symbol}*.flv")
        flv = source.read_bytes()
        offset = int.from_bytes(flv[5:9], "big") + 4
        size = int.from_bytes(flv[offset + 1:offset + 4], "big")
        if flv[:3] != b"FLV" or flv[offset] != 8 or flv[offset + 11:offset + 11 + size] != data[2:3] + data[7:]:
            raise ValueError(f"Nellymoser payload was altered for sound {symbol}")
        return source, samples, 0
    raise ValueError(f"Unexpected format, rate, or channel count for sound {symbol}")


def sounds(ffdec, ffmpeg, swf, definitions, scratch, output):
    export = scratch / "sounds"
    ids = ",".join(str(symbol) for symbol, _, _ in SOUNDS.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(export), str(swf)])
    symbols = {(kind, struct.unpack_from("<H", body)[0]): body for kind, body in definitions if kind in (14, 39)}
    result = {}
    for name, (symbol, sprite, expected_frames) in SOUNDS.items():
        frame = 1
        actual_frames = []
        for kind, body in tags(symbols[39, sprite], 4):
            if kind == 1:
                frame += 1
            elif kind == 15 and body == struct.pack("<HB", symbol, 0):
                actual_frames.append(frame)
        if tuple(actual_frames) != expected_frames:
            raise ValueError(f"Unexpected timeline placement for sound {symbol}")
        source, samples, seek = source_audio(symbols[14, symbol], export, symbol)
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        if len(pcm) < (seek + samples) * 2:
            raise ValueError(f"Decoded sound {symbol} misses part of its authored interval")
        path = f"audio/stage2-boss-{name.replace('_', '-')}.wav"
        with wave.open(str(output / path), "wb") as clip:
            clip.setnchannels(1)
            clip.setsampwidth(2)
            clip.setframerate(11025)
            clip.writeframes(pcm[seek * 2:(seek + samples) * 2])
        result[name] = {"path": path, "symbol": symbol, "source_sprite": sprite, "source_frames": expected_frames,
                        "sample_rate": 11025, "samples": samples, "seek_samples": seek}
    result["enemy_shot"]["source_callback"] = "598 frame 421, depth 45 onClipEvent(enterFrame)"
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if hashlib.sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Basalt City mappings are specific to the supplied RaidenX revision")
    for directory in ("gfx", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(source)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage2-boss-") as temporary:
        scratch = Path(temporary)
        images = render(ffdec, definitions, scratch)
        effects = {name: images.pop(name) for name in ("defeat", "debris")}
        smoke = {"smoke": images.pop("smoke")}
        manifest = {
            "source_sha256": SOURCE_DIGEST, "source_frame_rate": 60, "pixels_per_unit": RASTER_SCALE,
            "stage_scale_y": 65229 / 65536, "jet_frames": [2, 2], "light_frames": [10, 11],
            "defeat_first_frame": FIRST_DEFEAT_FRAME,
            "defeat_retained_body_ticks": FIRST_FADING_SHELL_FRAME - FIRST_DEFEAT_FRAME,
            "live": pack(args.output, "live", images, 2048),
            "smoke": pack(args.output, "smoke", smoke, 1536),
            "effects": pack(args.output, "effects", effects, 2048),
            "sounds": sounds(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, scratch, args.output),
        }
    (args.output / "stage2-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported Basalt City's animated boss, fighter emergence, smoke, defeat, debris, and five sound cues.")


if __name__ == "__main__":
    main()
