"""Export the original Stage 8 diamonds' hulls, hit poses, and timeline effects."""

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
from prepare_stage5_boss import BitReader, pack, render
from prepare_stage6_boss import placements, timeline


DEFEAT_FIRST_FRAME = 4
DEFEATS = {998: (15, {10, 11, 12}), 1003: (10, {11})}
ATLAS = "gfx/stage8-diamonds.png"
SOUND = 21
SOUND_PATH = "audio/stage8-diamond-defeat.wav"


def verify_layout(poses):
    expected = {
        (999, 1, 1): (998, 0, 0, 1, 1),
        (998, 1, 3): (997, -0.2, 0.1, 1, 1),
        (997, 1, 3): (996, 0.1, -0.2, 1, 1),
        (996, 1, 2): (995, 0, 0, 1, 1),
        (1004, 1, 1): (1000, 0, 0, 0.5, 0.5),
        (1004, 11, 1): (1003, 0, 0, 1, 1),
        (1003, 1, 3): (1002, 0, 0, 1, 1),
        (1002, 1, 3): (1001, 0, 0, 1, 1),
        (1002, 2, 5): (1001, 0, 0, 1, 1),
    }
    for (symbol, frame, depth), transform in expected.items():
        if placements(poses.sprites[symbol], frame, {depth}) != {depth: transform}:
            raise ValueError(f"Diamond sprite {symbol} frame {frame} depth {depth} has changed")


def body_opacity(poses, symbol):
    frames = {DEFEAT_FIRST_FRAME: 1}
    for frame, kind, part in timeline(poses.sprites[symbol]):
        if kind == 26 and frame > DEFEAT_FIRST_FRAME and part[:3] == b"\x09\x03\x00":
            frames[frame] = BitReader(part[3:]).opacity()
    expected = {4: 1, 5: 0.75, 6: 0.5, 7: 0.25, 8: 0}
    if frames != expected:
        raise ValueError(f"Diamond sprite {symbol} has an unexpected shell fade")
    return list(frames.values())


def artwork(poses):
    outer = [poses.pose(998, 1, {3}, replace=(997, poses.pose(997, frame, {3}))) for frame in (1, 3)]
    inner = [poses.pose(1003, 1, {3}, replace=(1002, poses.pose(1002, frame, {3, 5}))) for frame in (1, 2)]
    groups = {
        "999_hull": outer[:1],
        "999_hit": outer[1:],
        "1004_hull": inner[:1],
        "1004_hit": inner[1:],
        "1004_arrival": [poses.pose(1004, frame, {1}) for frame in range(1, 11)],
    }
    for symbol, (last_frame, depths) in DEFEATS.items():
        groups[f"{symbol}_defeat"] = [poses.pose(symbol, frame, depths)
                                      for frame in range(DEFEAT_FIRST_FRAME, last_frame + 1)]
    return groups


def verify_rasters(groups):
    blank = {name: [i + 1 for i, item in enumerate(frames) if item is None] for name, frames in groups.items()}
    expected = {"999_hull": [], "999_hit": [], "1004_hull": [], "1004_hit": [],
                "1004_arrival": [1], "998_defeat": [12], "1003_defeat": [6, 7]}
    if blank != expected:
        raise ValueError(f"Unexpected invisible diamond frames: {blank}")
    for symbol in (999, 1004):
        base, = groups[f"{symbol}_hull"]
        hit, = groups[f"{symbol}_hit"]
        if base[0] != hit[0] or base[1].tobytes() == hit[1].tobytes():
            raise ValueError(f"Diamond sprite {symbol} did not preserve its registered hit effect")


def defeat_sound(ffdec, ffmpeg, swf, poses, scratch, output):
    placements = []
    out_point = 0
    for symbol in DEFEATS:
        authored = [(frame, part) for frame, kind, part in timeline(poses.sprites[symbol]) if kind == 15]
        if len(authored) != 1:
            raise ValueError(f"Diamond sprite {symbol} has unexpected sound placements")
        frame, part = authored[0]
        sound, flags, end = struct.unpack("<HBI", part)
        if (frame, sound, flags, end) != (DEFEAT_FIRST_FRAME, SOUND, 2, 48656):
            raise ValueError(f"Diamond sprite {symbol} has an unexpected StartSound")
        placements.append([symbol, frame])
        out_point = end

    exported = scratch / "sounds"
    checked_call(ffdec + ["-selectid", str(SOUND), "-export", "sound", str(exported), str(swf)])
    source, = [part for kind, part in poses.definitions if kind == 14 and part[:2] == struct.pack("<H", SOUND)]
    mp3, samples, seek = source_audio(source, exported, SOUND)
    pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(mp3),
                                   "-f", "s16le", "-c:a", "pcm_s16le", "-"])
    # StartSound positions are 44.1 kHz ticks. This DefineSound is mono at 11.025 kHz.
    length = out_point // 4
    if length > samples or len(pcm) < (seek + samples) * 2:
        raise ValueError("The diamond defeat sample does not contain the authored interval")
    destination = output / SOUND_PATH
    destination.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(destination), "wb") as sound:
        sound.setparams((1, 2, 11025, length, "NONE", "not compressed"))
        sound.writeframes(pcm[seek * 2:(seek + length) * 2])
    return {"path": SOUND_PATH, "symbol": SOUND, "source_placements": placements, "sample_rate": 11025,
            "samples": length, "seek_samples": seek, "out_point": out_point}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--ffmpeg", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The diamond mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    verify_layout(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage8-diamonds-", dir=args.scratch_dir) as work:
        scratch = Path(work)
        groups = render(ffdec, poses, artwork(poses), scratch)
        verify_rasters(groups)
        sound = defeat_sound(ffdec, args.ffmpeg, args.swf, poses, scratch, args.output)
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_frame_rate": 60,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "defeat_first_frame": DEFEAT_FIRST_FRAME,
        "body_opacity": {str(symbol): body_opacity(poses, symbol) for symbol in DEFEATS},
        "atlas": pack(args.output, "diamonds", groups, path=ATLAS),
        "defeat_sound": sound,
    }
    (args.output / "stage8-diamonds-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
