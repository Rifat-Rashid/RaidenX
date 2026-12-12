"""Export the authored player destruction layers and sound from RaidenX."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import (PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, render_source_movie,
                            tags, visual_definitions, visual_frame)
from prepare_satellite_assets import save_checked_atlas


SHIP = 1519
DEBRIS = 315
PLASMA_GLARE = 1459
SOUND = 1516
CANVAS = 300
PIVOT = CANVAS // 2
ATLAS_WIDTH = 512
ATLAS_PATH = "gfx/ship-death.png"
SOUND_PATH = "audio/ship-death.wav"


def pose_groups(definitions):
    sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
    poses = {
        "burst": [(SHIP, frame, 20) for frame in range(4, 14)],
        "wash": [(SHIP, 5, 19)],
        "hull": [(SHIP, frame, 5) for frame in range(6, 10)],
        "debris": [(DEBRIS, frame, 1) for frame in range(1, 4)],
        "plasma_glare": [(PLASMA_GLARE, frame, 1) for frame in range(2, 10)],
        "checks": [(SHIP, 6, 19), (SHIP, 14, 20)],
    }
    movie_frames = []
    for group in poses.values():
        for symbol, frame, depth in group:
            alias = 59000 + len(movie_frames)
            definitions.extend(tags(visual_frame(sprites[symbol], frame, alias, {depth})))
            movie_frames.append((alias, 1, 0, 0))
    return poses, movie_frames


def extract_poses(ffdec, definitions, scratch):
    poses, movie_frames = pose_groups(definitions)
    movie = scratch / "ship-death.swf"
    rendered = scratch / "ship-death"
    render_source_movie(definitions, movie_frames, movie, width=CANVAS, height=CANVAS, origin=(PIVOT, PIVOT))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])

    groups = {}
    index = 1
    for name, group in poses.items():
        groups[name] = []
        for _ in group:
            with Image.open(rendered / f"{index}.png") as source:
                image = source.convert("RGBA")
            if image.size != (CANVAS * RASTER_SCALE,) * 2:
                raise ValueError(f"Unexpected canvas for ship destruction pose {index}")
            groups[name].append(image)
            index += 1

    second_wash, blank_burst = groups.pop("checks")
    if groups["wash"][0].tobytes() != second_wash.tobytes() or blank_burst.getchannel("A").getbbox():
        raise ValueError("The frame 6 wash or terminal burst differs from the authored timing")
    return groups


def pack_atlas(groups, destination):
    crops = {}
    for name, images in groups.items():
        for index, image in enumerate(images):
            bounds = image.getchannel("A").getbbox()
            if bounds is None or min(bounds[0], bounds[1], image.width - bounds[2], image.height - bounds[3]) <= 0:
                raise ValueError(f"The {name} pose {index} is blank or clipped")
            crops[name, index] = image.crop(bounds), bounds

    shelves = []
    placements = []
    rows = {name: [None] * len(images) for name, images in groups.items()}
    height = 0
    for (name, index), (image, bounds) in sorted(crops.items(), key=lambda entry: -entry[1][0].height):
        width = image.width + 2
        shelf = next((row for row in shelves if row[0] + width <= ATLAS_WIDTH), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += image.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += width
        placements.append(((x, y), image))
        rows[name][index] = [x, y, image.width, image.height,
                             PIVOT * RASTER_SCALE - bounds[0], PIVOT * RASTER_SCALE - bounds[1]]

    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, image in placements:
        atlas.paste(image, position)
    save_checked_atlas(destination, atlas, placements)
    rows["wash"] = rows["wash"][0]
    return rows


def export_sound(ffdec, ffmpeg, swf, definitions, scratch, destination):
    exported = scratch / "sounds"
    checked_call(ffdec + ["-selectid", str(SOUND), "-export", "sound", str(exported), str(swf)])
    source, = exported.glob(f"{SOUND}*.mp3")
    body = next(body for kind, body in definitions if kind == 14 and struct.unpack_from("<H", body)[0] == SOUND)
    flags, samples, seek = struct.unpack_from("<BIh", body, 2)
    if flags != 0x26 or seek < 0 or source.read_bytes() != body[9:]:
        raise ValueError("FFDec did not export the original 11,025 Hz mono MP3 bitstream")
    # A raw SWF MP3 has no gapless header. Its signed seek already includes codec/encoder delay.
    pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                   "-f", "s16le", "-c:a", "pcm_s16le", "-"])
    if len(pcm) < (seek + samples) * 2:
        raise ValueError("Decoded ship destruction cue is shorter than the SWF sample window")
    with wave.open(str(destination), "wb") as clip:
        clip.setnchannels(1)
        clip.setsampwidth(2)
        clip.setframerate(11025)
        clip.writeframes(pcm[seek * 2:(seek + samples) * 2])
    return {"path": SOUND_PATH, "source_symbol": SOUND, "source_frame": 4,
            "sample_rate": 11025, "samples": samples, "seek_samples": seek, "decoded_samples": len(pcm) // 2}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("The ship destruction mappings are specific to the supplied RaidenX revision")
    for directory in ("gfx", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(swf)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    manifest = {"source_sha256": SOURCE_DIGEST, "source_sprite": SHIP, "first_frame": 4,
                "last_visible_frame": 13, "pixels_per_unit": RASTER_SCALE, "path": ATLAS_PATH}
    with TemporaryDirectory(prefix="raidenx-ship-death-") as temporary:
        scratch = Path(temporary)
        manifest.update(pack_atlas(extract_poses(ffdec, definitions, scratch), args.output / ATLAS_PATH))
        manifest["sound"] = export_sound(ffdec, args.ffmpeg, args.swf, definitions, scratch, args.output / SOUND_PATH)
    (args.output / "ship-death-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported 26 registered ship destruction layers and source sound 1516.")


if __name__ == "__main__":
    main()
