"""Export the Rocky Harbour boss's registered drawing layers and audio cues."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, render_source_movie, tagged, tags, visual_definitions, visual_frame
from prepare_satellite_assets import save_checked_atlas
from prepare_stage4_effects import EffectFrames


CANVAS = 520
ORIGIN = CANVAS // 2
TURRET_OFFSET = (-0.30, 0.20)
DEFEAT_FRAMES = range(7, 42)
SOUNDS = {
    "defeat": (137, 657, (7,)),
    "opening_volley": (141, 658, (30,)),
    "enemy_shot": (1058, 658, (62, 86, 91, 187, 192, 197, 202, 207)),
}


class BossPoses(EffectFrames):
    def shell(self, depths, damaged, hit=False, light_frame=1):
        light = self.pose(127, light_frame)
        art = self.pose(655, 1, depths, replace=(127, light) if 7 in depths else None)
        shell = self.pose(656, 3 if hit else 1, {3}, replace=(655, art))
        body = self.pose(657, 4 if damaged else 1, {3}, replace=(656, shell))
        # The renderer rotates the turret around its own origin, then adds its registered offset.
        x, y = (-TURRET_OFFSET[0], -TURRET_OFFSET[1]) if depths == {3} else (0, 0)
        return body, 1, x, y

    def smoke(self, frame):
        child = self.pose(135, frame)
        body = self.pose(657, 4, {15}, replace=(135, child))
        return body, 1, 0, 0

    def defeat(self):
        flashes = [self.pose(554, frame) for frame in range(1, 13)]
        source = self.sprites[657]
        active_depths = {45}
        depth_start = {}
        frame = 1
        for kind, body in tags(source, 4):
            if kind == 1:
                frame += 1
            elif kind == 26 and body[0] & 2 and struct.unpack_from("<H", body, 3)[0] == 554:
                depth = struct.unpack_from("<H", body, 1)[0]
                active_depths.add(depth)
                depth_start[depth] = frame

        frames = []
        for frame in DEFEAT_FRAMES:
            original, = (body for kind, body in tags(visual_frame(source, frame, self.alias, active_depths))
                         if kind == 39)
            patched = bytearray(original[:4])
            for kind, body in tags(original, 4):
                if kind == 26 and body[0] & 2 and struct.unpack_from("<H", body, 3)[0] == 554:
                    depth = struct.unpack_from("<H", body, 1)[0]
                    # Sprite 554 stops on its blank 12th frame, so a completed flash stays blank.
                    sample = flashes[min(frame - depth_start[depth], len(flashes) - 1)]
                    body = body[:3] + struct.pack("<H", sample) + body[5:]
                patched.extend(tagged(kind, body))
            self.definitions.append((39, bytes(patched)))
            frames.append((self.alias, 1, 0, 0))
            self.alias += 1
        return frames


def body_opacity(source):
    frame = 1
    values = {}
    for kind, body in tags(source, 4):
        if kind == 1:
            frame += 1
        elif kind == 26 and frame in DEFEAT_FRAMES and body[:3] == b"\x09\x03\x00":
            bits = "".join(f"{byte:08b}" for byte in body[3:])
            width = int(bits[2:6], 2)
            if bits[:2] != "01" or width != 10:
                raise ValueError(f"Unexpected boss fade color transform at frame {frame}")
            values[frame] = int(bits[6 + 3 * width:6 + 4 * width], 2) / 256
    if sorted(values) != list(range(7, 24)) or values[7] != 241 / 256 or values[23] != 0:
        raise ValueError("Rocky Harbour shell fade failed the SWF timeline checks")
    return [values.get(frame, 0) for frame in DEFEAT_FRAMES]


def render(ffdec, poses, groups, scratch):
    movie = scratch / "stage3-boss.swf"
    rendered = scratch / "frames"
    samples = [pose for frames in groups.values() for pose in frames]
    render_source_movie(poses.definitions, samples, movie, width=CANVAS, height=CANVAS, origin=(ORIGIN, ORIGIN))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])
    picture = 1
    result = {}
    for group, frames in groups.items():
        result[group] = []
        for _ in frames:
            with Image.open(rendered / f"{picture}.png") as file:
                image = file.convert("RGBA")
            if image.size != (CANVAS * RASTER_SCALE,) * 2:
                raise ValueError(f"Unexpected canvas in {group}")
            result[group].append(image)
            picture += 1
    return result


def pack(output, name, images, width):
    groups = {}
    unique = {}
    for group, frames in images.items():
        keys = []
        for image in frames:
            box = image.getchannel("A").getbbox()
            if box is None:
                keys.append(None)
                continue
            if min(*box[:2], image.width - box[2], image.height - box[3]) <= 0:
                raise ValueError(f"Frame {group}:{len(keys) + 1} bounds {box} exceed the {image.size} canvas")
            crop = image.crop(box)
            key = (box, sha256(crop.tobytes()).digest())
            keys.append(key)
            unique.setdefault(key, crop)
        groups[group] = keys

    shelves = []
    placements = []
    registrations = {None: None}
    height = 0
    for key, crop in sorted(unique.items(), key=lambda item: -item[1].height):
        wide = crop.width + 2
        if wide > width:
            raise ValueError(f"Frame exceeds the {name} atlas width")
        shelf = next((row for row in shelves if row[0] + wide <= width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += crop.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += wide
        placements.append(((x, y), crop))
        registrations[key] = [x, y, crop.width, crop.height,
                              ORIGIN * RASTER_SCALE - key[0][0], ORIGIN * RASTER_SCALE - key[0][1]]
    if height > 4096:
        raise ValueError(f"The {name} atlas would be {width}×{height}, exceeding 4096 px height")
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, crop in placements:
        atlas.paste(crop, position)
    path = f"gfx/stage3-boss-{name}.png"
    save_checked_atlas(output / path, atlas, placements)
    return {"path": path, "frames": {group: [registrations[key] for key in keys] for group, keys in groups.items()}}


def export_audio(ffdec, ffmpeg, swf, definitions, scratch, output):
    exported = scratch / "audio"
    ids = ",".join(str(symbol) for symbol, _, _ in SOUNDS.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    raw = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 14}
    result = {}
    for name, (symbol, parent, frames) in SOUNDS.items():
        source, = exported.glob(f"{symbol}*.mp3")
        flags, count, seek = struct.unpack_from("<BIh", raw[symbol], 2)
        if flags != 0x26 or seek < 0 or source.read_bytes() != raw[symbol][9:]:
            raise ValueError(f"Sound {symbol} differs from the SWF's 11025 Hz mono MP3")
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        if len(pcm) < 2 * (seek + count):
            raise ValueError(f"Sound {symbol} does not cover its authored window")
        path = f"audio/stage3-boss-{name.replace('_', '-')}.wav"
        with wave.open(str(output / path), "wb") as clip:
            clip.setnchannels(1)
            clip.setsampwidth(2)
            clip.setframerate(11025)
            clip.writeframes(pcm[seek * 2:(seek + count) * 2])
        result[name] = {"path": path, "symbol": symbol, "source_sprite": parent,
                        "source_frames": frames, "samples": count, "seek_samples": seek}
    return result


def pose_groups(poses):
    groups = {}
    for damaged, hit, name in ((False, False, "intact"), (True, False, "damaged"),
                               (False, True, "intact_hit"), (True, True, "damaged_hit")):
        groups[name] = [poses.shell({2}, damaged, hit), poses.shell({3}, damaged, hit),
                        *(poses.shell({6, 7}, damaged, hit, light) for light in (1, 11))]
    groups["smoke"] = [poses.smoke(frame) for frame in range(1, 42)]
    groups["wreck"] = [(978, 1, 0, 0)]
    groups["debris"] = [(poses.pose(315, 8, {1}), 1, 0, 0)]
    groups["defeat"] = poses.defeat()
    return groups


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("The Rocky Harbour mappings apply to the supplied RaidenX revision")

    for name in ("gfx", "audio"):
        (args.output / name).mkdir(parents=True, exist_ok=True)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    definitions = visual_definitions(swf)
    poses = BossPoses(definitions)
    groups = pose_groups(poses)
    with TemporaryDirectory(prefix="raidenx-stage3-boss-") as temporary:
        scratch = Path(temporary)
        artwork = render(ffdec, poses, groups, scratch)
        effects = {name: artwork.pop(name) for name in ("defeat", "wreck", "debris")}
        smoke = pack(args.output, "smoke", {"smoke": artwork.pop("smoke")}, 2048)
        live = pack(args.output, "live", artwork, 1536)
        defeat = pack(args.output, "defeat", effects, 2048)
        audio = export_audio(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, scratch, args.output)

    manifest = {
        "source_sha256": SOURCE_DIGEST, "source_frame_rate": 60, "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536, "turret_offset": TURRET_OFFSET, "light_frames": [10, 11],
        "defeat_first_frame": DEFEAT_FRAMES.start, "defeat_shell_opacity": body_opacity(poses.sprites[657]),
        "wreck_opacity": 0.25, "live": live, "smoke": smoke, "effects": defeat, "sounds": audio,
    }
    (args.output / "stage3-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported the Rocky Harbour boss shell, rotating turret, smoke, defeat, wreck, and three cues.")


if __name__ == "__main__":
    main()
