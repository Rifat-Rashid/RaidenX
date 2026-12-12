"""Export the original RaidenX satellite destruction and damaged smoke clips."""

import argparse
from hashlib import sha256
import json
from math import ceil
import os
from pathlib import Path
import struct
from tempfile import TemporaryDirectory

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, visual_definitions
from prepare_weapon_assets import clip_movie


CANVAS = (300, 300)
PIVOT = (150 * RASTER_SCALE, 150 * RASTER_SCALE)
DESTRUCTION_FRAMES = range(7, 34)
SMOKE_FRAMES = range(3, 34)

# Placements at sprite 189 frame 4 in ascending display depth.
DAMAGE_EMITTERS = (
    {"x": 9.05, "y": -1.65, "scale": 0.5625},
    {"x": -2.2, "y": 13.5, "scale": 0.28125},
    {"x": -6.7, "y": 5.95, "scale": 0.3515625},
)

# The destruction action enters frame 6 and its first visible pose is frame 7.
# The second sound's constant envelope sets both channels to 0x51e0.
SOUNDS = (
    {"tick": 0, "source_frame": 6, "source_symbol": 108,
     "path": "audio/satellite-destruction.wav", "gain": 1},
    {"tick": 10, "source_frame": 17, "source_symbol": 21,
     "path": "audio/satellite-flash.wav", "gain": 0x51e0 / 32768},
)


def render(ffdec, definitions, scratch, symbol, wanted, ignored_depths=()):
    movie = scratch / f"sprite-{symbol}.swf"
    rendered = scratch / f"sprite-{symbol}"
    clip_movie(definitions, symbol, wanted.stop - 1, ignored_depths, movie, canvas=CANVAS, pivot=(150, 150))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(rendered), str(movie)])
    expected_size = tuple(value * RASTER_SCALE for value in CANVAS)
    images = []
    bounds = []
    for frame in wanted:
        with Image.open(rendered / f"{frame}.png") as source:
            image = source.convert("RGBA")
        box = image.getchannel("A").getbbox()
        if image.size != expected_size or box is None:
            raise ValueError(f"Sprite {symbol}, frame {frame} did not render at the expected scale")
        if min(box[0], box[1], image.width - box[2], image.height - box[3]) <= 0:
            raise ValueError(f"Sprite {symbol}, frame {frame} extends beyond the extraction canvas")
        images.append(image)
        bounds.append(box)
    return images, bounds


def save_checked_atlas(path, atlas, placement):
    atlas.save(path, optimize=True)
    with Image.open(path) as packed:
        for (x, y), frame in placement:
            recovered = packed.crop((x, y, x + frame.width, y + frame.height))
            if recovered.tobytes() != frame.tobytes():
                raise ValueError(f"Frame pixels changed while packing {path.name}")


def pack_destruction(output, images, bounds):
    # Compact the 27 unequal crops on shelves with a one-pixel transparent border around each.
    frames = [image.crop(box) for image, box in zip(images, bounds)]
    shelves = []
    positions = [None] * len(frames)
    height = 0
    for index in sorted(range(len(frames)), key=lambda i: -frames[i].height):
        frame = frames[index]
        occupied = frame.width + 2
        shelf = next((row for row in shelves if row[0] + occupied <= 1152), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += frame.height + 2
        positions[index] = (shelf[0] + 1, shelf[1] + 1)
        shelf[0] += occupied

    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    placements = list(zip(positions, frames))
    for position, frame in placements:
        atlas.paste(frame, position)
    path = "gfx/satellite-destruction.png"
    save_checked_atlas(output / path, atlas, placements)
    return {
        "path": path, "pixels_per_unit": RASTER_SCALE,
        "first_frame": DESTRUCTION_FRAMES.start, "last_frame": DESTRUCTION_FRAMES.stop - 1,
        "frames": [[x, y, frame.width, frame.height, PIVOT[0] - box[0], PIVOT[1] - box[1]]
                   for ((x, y), frame), box in zip(placements, bounds)],
        "sounds": SOUNDS,
    }


def pack_smoke(output, images, bounds):
    left, top = min(box[0] for box in bounds), min(box[1] for box in bounds)
    right, bottom = max(box[2] for box in bounds), max(box[3] for box in bounds)
    width, height = right - left, bottom - top
    columns = 1024 // width
    rows = ceil(len(images) / columns)
    atlas = Image.new("RGBA", (columns * width, rows * height))
    placement = []
    for index, image in enumerate(images):
        position = (index % columns * width, index // columns * height)
        frame = image.crop((left, top, right, bottom))
        atlas.paste(frame, position)
        placement.append((position, frame))
    path = "gfx/satellite-smoke.png"
    save_checked_atlas(output / path, atlas, placement)
    return {
        "first_frame": SMOKE_FRAMES.start, "last_frame": SMOKE_FRAMES.stop - 1,
        "timeline": {
            "source_sprite": 19, "source_frame_rate": 60, "source_frame_count": SMOKE_FRAMES.stop - 1,
            "pixels_per_unit": RASTER_SCALE, "pivot": [PIVOT[0] - left, PIVOT[1] - top],
            "tile_width": width, "tile_height": height, "columns": columns, "rows": rows,
            "atlas_paths": [path], "tiles_by_source_frame": [-1] * SMOKE_FRAMES.start + list(range(len(images))),
        },
    }


def export_sounds(ffdec, ffmpeg, swf, definitions, scratch, output):
    exported = scratch / "sounds"
    symbols = ",".join(str(cue["source_symbol"]) for cue in SOUNDS)
    checked_call(ffdec + ["-selectid", symbols, "-export", "sound", str(exported), str(swf)])
    sounds = {struct.unpack_from("<H", data)[0]: data for tag, data in definitions if tag == 14}
    for cue in SOUNDS:
        symbol = cue["source_symbol"]
        source, = exported.glob(f"{symbol}.*")
        # FFDec's raw MP3 retains the encoder delay and trailing samples. Apply the SWF sample window.
        sample_count, seek = struct.unpack_from("<Ih", sounds[symbol], 3)
        if source.suffix != ".mp3" or seek < 0:
            raise ValueError(f"Unexpected source audio encoding for sound {symbol}")
        trim = f"atrim=start_sample={seek}:end_sample={seek + sample_count}"
        checked_call([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-y", "-i", str(source),
                      "-af", trim, "-map_metadata", "-1", "-c:a", "pcm_s16le", str(output / cue["path"])])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, default=os.environ.get("FFDEC_JAR"))
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    if args.ffdec is None:
        parser.error("Supply the FFDec JAR path")
    swf = args.swf.read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        parser.error("The extraction applies to the supplied RaidenX revision")

    output = args.output.resolve()
    (output / "gfx").mkdir(parents=True, exist_ok=True)
    (output / "audio").mkdir(parents=True, exist_ok=True)
    definitions = visual_definitions(swf)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-satellite-art-") as temporary:
        scratch = Path(temporary)
        # The new depth 5 door on the corpse stays on its blank stopped first frame.
        destruction = pack_destruction(output, *render(ffdec, definitions, scratch, 189, DESTRUCTION_FRAMES, (5,)))
        smoke = pack_smoke(output, *render(ffdec, definitions, scratch, 19, SMOKE_FRAMES))
        export_sounds(ffdec, args.ffmpeg, args.swf, definitions, scratch, output)

    manifest = {
        "source_sha256": SOURCE_DIGEST, "source_sprite": 189, "enemy_symbols": [190, 191],
        "source_frame_rate": 60, "damage_threshold_at_normal": 87.5,
        "damage_emitters": DAMAGE_EMITTERS, "destruction": destruction, "smoke": smoke,
    }
    path = output / "satellite-art-manifest.json"
    path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Wrote {len(DESTRUCTION_FRAMES)} destruction and {len(SMOKE_FRAMES)} smoke frames, and two source cues.")


if __name__ == "__main__":
    main()
