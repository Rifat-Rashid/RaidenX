"""Export the authored Golden Desert defeat and half-health effects from RaidenX."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import (ENEMY_VARIANTS, PROJECT, RASTER_SCALE, SOURCE_DIGEST,
                            checked_call, registered, render_source_movie, tagged, tags, visual_definitions,
                            visual_frame)
from prepare_satellite_assets import save_checked_atlas


CANVAS = 380
PIVOT = CANVAS // 2
ATLAS_WIDTH = 4096
ATLAS_PATH = "gfx/stage4-effects.png"
HULL_PATH = "gfx/enemies/768-damaged.png"
FRAME_INFO = {
    "damage_light": {"source_sprite": 127, "source_first_frame": 1, "loop_start": 0},
    "damage_flash": {"source_sprite": 92, "source_first_frame": 1},
    "boss_burst": {"source_sprite": 754, "alternate_source_sprite": 767, "source_first_frame": 6},
    "engine_burst": {"source_sprite": 772, "source_first_frame": 6},
    "boss_wreck": {"source_sprite": 576, "source_first_frame": 1},
    "tank_wreck": {"source_sprite": 96, "child_sprite": 94, "source_first_frame": 1, "loop_start": 4},
    "debris": {"source_sprite": 315, "source_first_frame": 6},
}
SOUND_CUES = {
    "damage_flash": ((765,), 108, 2, 0),
    "boss_burst": ((754, 767), 137, 7, 1),
    "engine_burst": ((772,), 130, 7, 1),
}


class EffectFrames:
    def __init__(self, definitions):
        self.definitions = definitions.copy()
        self.sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
        self.alias = 59000

    def pose(self, sprite, frame, depths=None, replace=None):
        # Pin each sampled nested timeline while retaining the original placement matrix and color transform.
        definition, = (body for kind, body in tags(
            visual_frame(self.sprites[sprite], frame, self.alias, depths)) if kind == 39)
        if replace:
            previous, replacement = (struct.pack("<H", symbol) for symbol in replace)
            patched = bytearray(definition[:4])
            replaced = False
            for kind, body in tags(definition, 4):
                if kind == 26 and body[0] & 2 and body[3:5] == previous:
                    body = body[:3] + replacement + body[5:]
                    replaced = True
                patched.extend(tagged(kind, body))
            if not replaced:
                raise ValueError(f"Missing child {replace[0]} in sprite {sprite} frame {frame}")
            definition = bytes(patched)
        self.definitions.append((39, definition))
        self.alias += 1
        return self.alias - 1

    def damage_overlay(self, sprite, frame, depth):
        child = self.pose(sprite, frame)
        parent = self.pose(765, 2, {depth}, replace=(sprite, child))
        _, _, x, y = ENEMY_VARIANTS["768-damaged"]
        return parent, 1, x, y

    def tank_wreck(self, frame):
        flash = self.pose(92, min(12, frame))
        residual = self.pose(94, frame, replace=(92, flash))
        return self.pose(96, 1, replace=(94, residual)), 1, 0, 0

    def burst(self, sprite, last_frame, depths):
        return [(self.pose(sprite, frame, depths), 1, 0, 0) for frame in range(6, last_frame + 1)]


def pose_groups(poses):
    sequences = {
        "damage_light": [poses.damage_overlay(127, frame, 3) for frame in range(1, 22)],
        "damage_flash": [poses.damage_overlay(92, frame, 5) for frame in range(1, 13)],
        "boss_burst": poses.burst(754, 46, {31, 32}),
        "engine_burst": poses.burst(772, 24, {22}),
        "boss_wreck": [(576, 1, 0, 0)],
        "tank_wreck": [poses.tank_wreck(frame) for frame in range(1, 31)],
        "debris": [(poses.pose(315, 6, {1}), 1, 0, 0)],
        "boss_burst_check": poses.burst(767, 46, {28, 29}),
    }
    return sequences


def extract(ffdec, definitions, scratch):
    poses = EffectFrames(definitions)
    sequences = pose_groups(poses)
    movie = scratch / "effects.swf"
    rendered = scratch / "effects"
    all_frames = [pose for samples in sequences.values() for pose in samples]
    render_source_movie(poses.definitions, all_frames, movie, width=CANVAS, height=CANVAS, origin=(PIVOT, PIVOT))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])

    groups = {}
    frame_number = 1
    for name, sequence in sequences.items():
        groups[name] = []
        for _ in sequence:
            with Image.open(rendered / f"{frame_number}.png") as picture:
                image = picture.convert("RGBA")
            if image.size != (CANVAS * RASTER_SCALE,) * 2:
                raise ValueError(f"Unexpected canvas for {name} frame {len(groups[name]) + 1}")
            groups[name].append(image)
            frame_number += 1
    if groups.pop("boss_burst_check") != groups["boss_burst"]:
        raise ValueError("The two bosses have different defeat bursts")
    verify_timelines(groups)
    return groups


def verify_timelines(groups):
    def visible(image):
        return image.getchannel("A").getbbox() is not None

    light = groups["damage_light"]
    if light[0] == light[10] or light != [light[0]] * 10 + [light[10]] * 11:
        raise ValueError("The half-health light must hold its two distinct drawings for 10 and 11 frames")
    if [visible(frame) for frame in groups["damage_flash"]] != [True] * 10 + [False] * 2:
        raise ValueError("The half-health flash did not preserve its fade and stop")
    wreck = groups["tank_wreck"]
    if wreck[0] == wreck[1] or wreck[0] == wreck[11] or wreck[11:] != [wreck[11]] * 19:
        raise ValueError("The tank wreck did not preserve the opening flash and remaining hull")
    for name in ("boss_burst", "engine_burst"):
        images = groups[name]
        if visible(images[0]) or not visible(images[1]) or visible(images[-1]):
            raise ValueError(f"The {name} did not preserve its starting and terminal visuals")


def pack_atlas(groups, destination):
    unique = {}
    keys = {}
    for name, images in groups.items():
        keys[name] = []
        for frame, image in enumerate(images, 1):
            box = image.getchannel("A").getbbox()
            if box is None:
                keys[name].append(None)
                continue
            if min(box[0], box[1], image.width - box[2], image.height - box[3]) <= 0:
                raise ValueError(f"The {name} frame {frame} extends beyond the extraction canvas")
            crop = image.crop(box)
            key = (box, sha256(crop.tobytes()).digest())
            unique.setdefault(key, crop)
            keys[name].append(key)

    shelves = []
    placements = []
    rows = {}
    height = 0
    middle = PIVOT * RASTER_SCALE
    for key, image in sorted(unique.items(), key=lambda entry: -entry[1].height):
        width = image.width + 2
        shelf = next((row for row in shelves if row[0] + width <= ATLAS_WIDTH), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += image.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += width
        placements.append(((x, y), image))
        left, top, _, _ = key[0]
        rows[key] = [x, y, image.width, image.height, middle - left, middle - top]

    if height > ATLAS_WIDTH:
        raise ValueError(f"Effect atlas exceeds {ATLAS_WIDTH} by {ATLAS_WIDTH} pixels")
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, crop in placements:
        atlas.paste(crop, position)
    save_checked_atlas(destination, atlas, placements)
    return {name: {**FRAME_INFO[name], "path": ATLAS_PATH, "pixels_per_unit": RASTER_SCALE,
                   "frames": [rows.get(key) for key in frame_keys]}
            for name, frame_keys in keys.items()}


def export_sounds(ffdec, ffmpeg, swf, definitions, scratch, output):
    exported = scratch / "sounds"
    ids = ",".join(str(sound) for _, sound, _, _ in SOUND_CUES.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
    audio = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 14}
    cues = {}
    for name, (sprites_with_cue, sound, source_frame, tick_offset) in SOUND_CUES.items():
        for sprite in sprites_with_cue:
            frame = 1
            authored = []
            for kind, body in tags(sprites[sprite], 4):
                if kind == 15:
                    authored.append((frame, body))
                elif kind == 1:
                    frame += 1
            if authored != [(source_frame, struct.pack("<HB", sound, 0))]:
                raise ValueError(f"Unexpected sound cues in sprite {sprite}")
        source, = exported.glob(f"{sound}*.mp3")
        flags, samples, seek = struct.unpack_from("<BIh", audio[sound], 2)
        if flags != 0x26 or seek < 0 or source.read_bytes() != audio[sound][9:]:
            raise ValueError(f"Sound {sound} is missing its original 11,025 Hz mono MP3 stream")
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        if len(pcm) < (seek + samples) * 2:
            raise ValueError(f"Decoded sound {sound} is shorter than its SWF sample window")
        path = f"audio/stage4-{name.replace('_', '-')}.wav"
        # The raw MP3 has no gapless header. Its SWF seek includes the codec and encoder delay.
        with wave.open(str(output / path), "wb") as clip:
            clip.setnchannels(1)
            clip.setsampwidth(2)
            clip.setframerate(11025)
            clip.writeframes(pcm[seek * 2:(seek + samples) * 2])
        cues[name] = {"path": path, "source_symbol": sound, "source_frame": source_frame,
                      "tick_offset": tick_offset, "sample_rate": 11025, "samples": samples,
                      "seek_samples": seek}
    return cues


def render_damaged_hull(ffdec, definitions, scratch, output):
    movie = scratch / "hull.swf"
    rendered = scratch / "hull"
    render_source_movie(definitions, [ENEMY_VARIANTS["768-damaged"]], movie)
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])
    hull = scratch / "768-damaged.png"
    registration = registered(rendered / "1.png", hull)
    manifest = json.loads((PROJECT / "core/assets/asset-manifest.json").read_text(encoding="utf-8"))
    previous = {name: manifest["graphics"][HULL_PATH][name] for name in registration}
    if registration != previous:
        raise ValueError("Removing the baked half-health light changed the hull registration")
    (output / HULL_PATH).write_bytes(hull.read_bytes())


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("The Golden Desert mappings are specific to the supplied RaidenX revision")
    for directory in ("gfx/enemies", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(swf)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    manifest = {"source_sha256": SOURCE_DIGEST, "source_frame_rate": 60}
    with TemporaryDirectory(prefix="raidenx-stage4-effects-") as temporary:
        scratch = Path(temporary)
        manifest.update(pack_atlas(extract(ffdec, definitions, scratch), args.output / ATLAS_PATH))
        manifest["sounds"] = export_sounds(ffdec, args.ffmpeg, args.swf, definitions, scratch, args.output)
        render_damaged_hull(ffdec, definitions, scratch, args.output)
    (args.output / "stage4-effects-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported seven registered Golden Desert effect timelines and three original sound cues.")


if __name__ == "__main__":
    main()
