"""Extract the authored Stage Clear reveal and counting sounds from sprite 541."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import (
    PROJECT, SOURCE_DIGEST, checked_call, render_source_movie, tagged, tags,
    visual_definitions, visual_frame,
)


RASTER_SCALE = 2
FINAL_FRAME = 228
SOUNDS = {
    "reveal": {"source_symbol": 334, "source_frame": 4, "plays": 1},
    "row": {"source_symbol": 347, "source_frames": [145, 155, 165], "plays": 1},
    "count": {"source_symbol": 1060, "source_frame": 195, "plays": 15},
    "transfer": {"source_symbol": 1062, "source_frame": 224, "stop_frame": 227},
    "save_complete": {"source_symbol": 539, "source_sprite": 540, "source_frame": 23, "plays": 1},
}


def add_pose(definitions, source, frame, alias, depths=None, replacement=None):
    (_, body), = tags(visual_frame(source, frame, alias, depths))
    if replacement is not None:
        old, new = (struct.pack("<H", symbol) for symbol in replacement)
        revised = bytearray(body[:4])
        for kind, data in tags(body, 4):
            if kind == 26 and data[0] & 2 and data[3:5] == old:
                data = data[:3] + new + data[5:]
            revised.extend(tagged(kind, data))
        body = bytes(revised)
    definitions.append((39, body))
    return alias, 1, 0, 0


def frame_map(*starts):
    frames = [-1] * (FINAL_FRAME + 1)
    for tile, start in enumerate(starts):
        stop = starts[tile + 1] if tile + 1 < len(starts) else len(frames)
        frames[start:stop] = [tile] * (stop - start)
    return frames


def layer_atlas(output, name, images, starts):
    bounds = [art.getchannel("A").getbbox() for art in images]
    if any(box is None for box in bounds):
        raise ValueError(f"An authored Stage Clear {name} pose is empty")
    # A transparent pixel at each edge keeps linear samples inside their tile.
    left = max(0, min(box[0] for box in bounds) - 1)
    top = max(0, min(box[1] for box in bounds) - 1)
    right = min(images[0].width, max(box[2] for box in bounds) + 1)
    bottom = min(images[0].height, max(box[3] for box in bounds) + 1)
    width, height = right - left, bottom - top
    columns = len(images)
    atlas = Image.new("RGBA", (columns * width, height))
    for tile, art in enumerate(images):
        atlas.paste(art.crop((left, top, right, bottom)), (tile * width, 0))
    path = f"gfx/stage-clear-reveal-{name}.png"
    atlas.save(output / path, optimize=True)
    return {
        "path": path,
        "rect": [value / RASTER_SCALE for value in (left, top, width, height)],
        "tile": [width, height],
        "columns": columns,
        "frames": frame_map(*starts),
    }


def artwork(definitions, ffdec, scratch, output):
    sprites = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 39}
    results = sprites[541]
    poses = []
    for weapon in range(3):
        art_id = 58000 + weapon
        add_pose(definitions, sprites[340], weapon + 1, art_id)
        poses.append(add_pose(definitions, results, 29, 58010 + weapon, {1, 2}, (340, art_id)))
    for tile, frame in enumerate((42, 67, 92)):
        poses.append(add_pose(definitions, results, frame, 58020 + tile, {13}))
    for stage in range(1, 9):
        art_id = 58030 + stage
        add_pose(definitions, sprites[333], stage + 1, art_id)
        poses.append(add_pose(definitions, results, 4, 58040 + stage, {4, 8}, (333, art_id)))

    movie = scratch / "stage-clear-reveal.swf"
    exported = scratch / "reveal-poses"
    render_source_movie(definitions, poses, movie, width=300, height=350, origin=(300, 350))
    checked_call(ffdec + ["-zoom", str(RASTER_SCALE), "-export", "frame", str(exported), str(movie)])
    images = []
    for index in range(1, len(poses) + 1):
        with Image.open(exported / f"{index}.png") as pose:
            images.append(pose.convert("RGBA"))
    plate = layer_atlas(output, "plate", images[:3], (29,))
    medals = layer_atlas(output, "medals", images[3:6], (42, 67, 92))

    # The held heading is the exact same display list as the frame-4 reveal.
    assets = PROJECT / "core/assets"
    existing = json.loads((assets / "menu-detail-manifest.json").read_text(encoding="utf-8"))["headings"]
    with Image.open(assets / existing["path"]) as atlas:
        left, top, width, height = [round(value * RASTER_SCALE) for value in existing["rect"]]
        if atlas.size != (width, height * 8):
            raise ValueError("The existing Stage Clear heading atlas has unexpected dimensions")
        for stage, art in enumerate(images[6:]):
            expected = atlas.crop((0, stage * height, width, (stage + 1) * height)).convert("RGBA")
            if expected.tobytes() != art.crop((left, top, left + width, top + height)).tobytes():
                raise ValueError(f"Stage {stage + 1} reveal heading differs from the held artwork")
    headings = {**existing, "tile": [width, height], "columns": 1, "frames": frame_map(4)}
    return {"plate": plate, "headings": headings, "medals": medals}


def audio(definitions, swf, ffdec, ffmpeg, scratch, output):
    save = SOUNDS["save_complete"]
    sprite = next(body for kind, body in definitions
                  if kind == 39 and body[:2] == struct.pack("<H", save["source_sprite"]))
    frame = 1
    save_frames = []
    for kind, body in tags(sprite, 4):
        if kind == 1:
            frame += 1
        elif kind == 15 and body[:2] == struct.pack("<H", save["source_symbol"]):
            if body[2:] != b"\0":
                raise ValueError("Unexpected Stage Clear save sound envelope")
            save_frames.append(frame)
    if save_frames != [save["source_frame"]]:
        raise ValueError("The Stage Clear save confirmation cue moved")

    exported = scratch / "reveal-sounds"
    ids = ",".join(str(cue["source_symbol"]) for cue in SOUNDS.values())
    checked_call(ffdec + ["-selectid", ids, "-export", "sound", str(exported), str(swf)])
    sources = {file.stem.split("_", 1)[0]: file for file in exported.iterdir() if file.is_file()}
    sounds = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 14}
    result = {}
    for name, cue in SOUNDS.items():
        symbol = cue["source_symbol"]
        flags, samples = struct.unpack_from("<BI", sounds[symbol], 2)
        sample_rate = (5512, 11025, 22050, 44100)[(flags >> 2) & 3]
        channels = (flags & 1) + 1
        offset = struct.unpack_from("<h", sounds[symbol], 7)[0] if flags >> 4 == 2 else 0
        if offset < 0:
            raise ValueError(f"Unexpected negative MP3 seek for Stage Clear sound {symbol}")
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error",
                                       "-i", str(sources[str(symbol)]), "-vn", "-f", "s16le",
                                       "-c:a", "pcm_s16le", "-ar", str(sample_rate),
                                       "-ac", str(channels), "-"])
        sample_width = channels * 2
        last_byte = (offset + samples) * sample_width
        if last_byte > len(pcm):
            raise ValueError(f"Decoded Stage Clear sound {symbol} is shorter than its source range")
        original = pcm[offset * sample_width:last_byte]
        plays = cue.get("plays", 1) if name == "count" else 1
        path = f"audio/stage-clear-{name.replace('_', '-')}.wav"
        with wave.open(str(output / path), "wb") as clip:
            clip.setnchannels(channels)
            clip.setsampwidth(2)
            clip.setframerate(sample_rate)
            clip.writeframes(original * plays)
        result[name] = {**cue, "path": path, "sample_rate": sample_rate, "source_samples": samples,
                        "packed_samples": samples * plays}
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--ffmpeg", required=True, type=Path)
    parser.add_argument("--output", default=PROJECT / "core/assets", type=Path)
    args = parser.parse_args()

    swf = PROJECT / "r.swf"
    swf_bytes = swf.read_bytes()
    if sha256(swf_bytes).hexdigest() != SOURCE_DIGEST:
        parser.error("The Stage Clear mappings are specific to the supplied RaidenX revision")
    definitions = visual_definitions(swf_bytes)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    for directory in ("gfx", "audio"):
        (args.output / directory).mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix="raidenx-stage-clear-") as temporary:
        scratch = Path(temporary)
        data = {"source_sha256": SOURCE_DIGEST, "source_sprite": 541}
        data.update(artwork(definitions, ffdec, scratch, args.output))
        data["audio"] = audio(definitions, swf, ffdec, args.ffmpeg, scratch, args.output)
    (args.output / "stage-clear-manifest.json").write_text(
        json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8")
    print("Exported the Stage Clear plate, medal reveal and five source sound cues")


if __name__ == "__main__":
    main()
