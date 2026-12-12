"""Export the hull fade, burst, and sound of Mildew Forest's standard flyers."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, visual_definitions
from prepare_stage2_boss import source_audio
from prepare_stage4_effects import EffectFrames
from prepare_stage5_boss import pack, render
from prepare_stage6_boss import placements, timeline


HEALTH, COLLIDER, HULL = 168, 166, 164
FIRST_FRAME, LAST_FRAME = 2, 6
HULL_ORIGIN = (-0.25, 0.15)
ATLAS = "gfx/stage1-flyer.png"
SOUND = 167
WAVE = "audio/stage1-flyer-defeat.wav"


def check_source(poses):
    expected = {
        (169, 1, 1): (HEALTH, 0, 0, 1, 1),
        (170, 1, 1): (HEALTH, 0, 0, 1, 1),
        (HEALTH, 1, 3): (COLLIDER, -0.2, 0.1, 1, 1),
        (COLLIDER, 1, 1): (HULL, -0.05, 0.05, 1, 1),
        (HEALTH, FIRST_FRAME, 8): (20, 0, 0, 0.75, 0.75),
    }
    for (symbol, frame, depth), transform in expected.items():
        if placements(poses.sprites[symbol], frame, {depth}) != {depth: transform}:
            raise ValueError(f"Flyer sprite {symbol} changed its registration at depth {depth}")
    starts = [(frame, part) for frame, tag, part in timeline(poses.sprites[HEALTH]) if tag == 15]
    if starts != [(FIRST_FRAME, struct.pack("<HB", SOUND, 0))]:
        raise ValueError("The standard flyer defeat sound has changed")


def raster_sources(poses):
    body = poses.pose(COLLIDER, 1, {1})
    frames = range(FIRST_FRAME, LAST_FRAME + 1)
    return {
        "hull": [poses.pose(HEALTH, frame, {3}, replace=(COLLIDER, body)) for frame in frames],
        "burst": [poses.pose(HEALTH, frame, {8}) for frame in frames],
    }


def export_sound(ffdec, ffmpeg, swf, poses, scratch, output):
    exported = scratch / "sound"
    checked_call(ffdec + ["-selectid", str(SOUND), "-export", "sound", str(exported), str(swf)])
    raw, = [part for tag, part in poses.definitions if tag == 14 and part[:2] == struct.pack("<H", SOUND)]
    file, samples, seek = source_audio(raw, exported, SOUND)
    if (raw[2], samples, seek) != (0x66, 8607, 0):
        raise ValueError("The standard flyer sound must be 8,607 11.025 kHz mono samples")
    pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(file),
                                   "-f", "s16le", "-c:a", "pcm_s16le", "-"])
    if len(pcm) < samples * 2:
        raise ValueError("The decoded flyer cue is shorter than its authored sample window")
    destination = output / WAVE
    destination.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(destination), "wb") as sound:
        sound.setparams((1, 2, 11025, samples, "NONE", "not compressed"))
        sound.writeframes(pcm[:samples * 2])


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--ffmpeg", type=Path, default=Path("ffmpeg"))
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The standard flyer mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    check_source(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage1-flyer-", dir=args.scratch_dir) as work:
        scratch = Path(work)
        raster = render(ffdec, poses, raster_sources(poses), scratch)
        export_sound(ffdec, args.ffmpeg, args.swf, poses, scratch, args.output)
    if [frame is not None for frame in raster["hull"]] != [True, True, False, False, False]:
        raise ValueError("The standard flyer hull fade has changed")
    if [frame is not None for frame in raster["burst"]] != [True, True, True, True, False]:
        raise ValueError("The standard flyer burst sequence has changed")
    atlas = pack(args.output, "flyer", raster, path=ATLAS)
    for index, row in enumerate(atlas["frames"]["hull"]):
        if row is not None:
            x, y, w, h, px, py = row
            atlas["frames"]["hull"][index] = [x, y, w, h, px + HULL_ORIGIN[0] * RASTER_SCALE,
                                             py + HULL_ORIGIN[1] * RASTER_SCALE]
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_symbols": [169, 170],
        "health_symbol": HEALTH,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "defeat_first_frame": FIRST_FRAME,
        "defeat_audio": WAVE,
        "hull_origin": HULL_ORIGIN,
        "atlas": atlas,
    }
    (args.output / "stage1-flyer-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
