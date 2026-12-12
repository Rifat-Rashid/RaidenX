"""Export the Mildew Forest tank's pivoted barrel, defeat, and detached wreck."""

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


TANK, HEALTH, COLLIDER, CHASSIS, BARREL = 198, 197, 196, 195, 194
BARREL_ORIGIN = (-4, -1)
DEFEAT_FIRST_FRAME = 6
DEFEAT_LAST_FRAME = 11
DEFEAT_SOUND = 147
DEFEAT_AUDIO = "audio/stage1-tank-defeat.wav"
WRECK, WRECK_BODY, WRECK_FLASH = 95, 94, 92
WRECK_LOOP_START = 4
ATLAS = "gfx/stage1-tank.png"


def verify_placements(poses):
    # The moving translation in sprite 198 belongs to the actor, not the art.
    expectations = {
        (TANK, 1): {1: (HEALTH, 0, 0, 1, 1)},
        (HEALTH, 1): {3: (COLLIDER, -0.2, 0.1, 1, 1)},
        (COLLIDER, 1): {3: (CHASSIS, -0.05, 0.05, 1, 1)},
        (CHASSIS, 1): {3: (192, 0, 0, 1, 1), 4: (9, 2.55, -5.45, 1, 1), 6: (BARREL, -3.75, -1.15, 1, 1)},
        (BARREL, 1): {1: (193, 0, 0, 1, 1)},
        (BARREL, 2): {2: (174, 1.5, 16.3, -1, -1)},
        (HEALTH, DEFEAT_FIRST_FRAME): {14: (20, 0, 0, 0.703125, 0.703125)},
        (WRECK, 1): {1: (WRECK_BODY, 0, 0, 1, 1)},
        (WRECK_BODY, 1): {2: (WRECK_FLASH, 0, 0, 1, 1)},
    }
    for (symbol, frame), expected in expectations.items():
        if placements(poses.sprites[symbol], frame, expected.keys()) != expected:
            raise ValueError(f"Tank sprite {symbol} frame {frame} has changed registration")
    hit = [part for frame, kind, part in timeline(poses.sprites[COLLIDER])
           if frame == 3 and kind == 26 and part[:3] == b"\x09\x03\x00"]
    if hit != [bytes.fromhex("090300a5fea07f8000")]:
        raise ValueError("The tank's hit color transform has changed")
    if not any(frame == 2 and kind == 28 and part == b"\x01\x00"
               for frame, kind, part in timeline(poses.sprites[WRECK])):
        raise ValueError("The blank tank wreck frame has changed")


def defeat_opacity(poses):
    frames = {DEFEAT_FIRST_FRAME: 1}
    for frame, kind, part in timeline(poses.sprites[HEALTH]):
        if kind == 26 and frame > DEFEAT_FIRST_FRAME and part[:3] == b"\x09\x03\x00":
            frames[frame] = BitReader(part[3:]).opacity()
        elif kind == 28 and frame > DEFEAT_FIRST_FRAME and part == b"\x03\x00":
            frames[frame] = 0
    if frames != {6: 1, 7: 0.75, 8: 0.5, 9: 0.25, 10: 0, 11: 0}:
        raise ValueError("The tank's retained body fade has changed")
    return list(frames.values())


def wreck_pose(poses, frame):
    flash = poses.pose(WRECK_FLASH, min(12, frame))
    body = poses.pose(WRECK_BODY, frame, replace=(WRECK_FLASH, flash))
    return poses.pose(WRECK, 1, replace=(WRECK_BODY, body))


def export_defeat_audio(ffdec, ffmpeg, swf, poses, scratch, output):
    authored = [(frame, part) for frame, kind, part in timeline(poses.sprites[HEALTH]) if kind == 15]
    if authored != [(DEFEAT_FIRST_FRAME, struct.pack("<HB", DEFEAT_SOUND, 0))]:
        raise ValueError("The tank's authored defeat cue has changed")
    exported = scratch / "sounds"
    checked_call(ffdec + ["-selectid", str(DEFEAT_SOUND), "-export", "sound", str(exported), str(swf)])
    raw, = [part for tag, part in poses.definitions if tag == 14 and part[:2] == struct.pack("<H", DEFEAT_SOUND)]
    source, samples, seek = source_audio(raw, exported, DEFEAT_SOUND)
    if raw[2] != 0x26:
        raise ValueError("The tank's defeat cue no longer uses 11.025 kHz mono MP3")
    pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                   "-f", "s16le", "-c:a", "pcm_s16le", "-"])
    end = (seek + samples) * 2
    if len(pcm) < end:
        raise ValueError("The decoded tank defeat cue is shorter than the authored sample window")
    destination = output / DEFEAT_AUDIO
    destination.parent.mkdir(parents=True, exist_ok=True)
    with wave.open(str(destination), "wb") as sound:
        sound.setparams((1, 2, 11025, samples, "NONE", "not compressed"))
        sound.writeframes(pcm[seek * 2:end])


def pose(poses, depths, hit, barrel_frame=None, health_frame=1):
    barrel = (BARREL, poses.pose(BARREL, barrel_frame)) if barrel_frame else None
    chassis = poses.pose(CHASSIS, 1, depths, replace=barrel)
    hit_clip = poses.pose(COLLIDER, 3 if hit else 1, {3}, replace=(CHASSIS, chassis))
    return poses.pose(HEALTH, health_frame, {3}, replace=(COLLIDER, hit_clip))


def pose_groups(poses):
    sequences = {}
    for hit in (False, True):
        suffix = "_hit" if hit else ""
        sequences["hull" + suffix] = [pose(poses, {3, 4}, hit)]
        sequences["turret" + suffix] = [pose(poses, {6}, hit, frame) for frame in (1, 2)]
    defeat_frames = range(DEFEAT_FIRST_FRAME, DEFEAT_LAST_FRAME + 1)
    sequences["defeat"] = [poses.pose(HEALTH, frame, {14}) for frame in defeat_frames]
    # Export the retained vector fills through their authored alpha transforms.
    # Fading the already-composited full-opacity textures changes overlapping fills.
    sequences["defeat_hull"] = [pose(poses, {3, 4}, False, health_frame=frame) for frame in defeat_frames]
    sequences["defeat_turret"] = [pose(poses, {6}, False, 1, frame) for frame in defeat_frames]
    sequences["wreck"] = [wreck_pose(poses, frame) for frame in range(1, 31)]
    return sequences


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
        parser.error("The tank mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    verify_placements(poses)
    sequences = pose_groups(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage1-tank-", dir=args.scratch_dir) as work:
        scratch = Path(work)
        rendered = render(ffdec, poses, sequences, scratch)
        export_defeat_audio(ffdec, args.ffmpeg, args.swf, poses, scratch, args.output)
    blank = [(group, index) for group, frames in rendered.items() for index, frame in enumerate(frames)
             if frame is None]
    expected_blank = [("defeat", 5), ("defeat_hull", 4), ("defeat_hull", 5),
                      ("defeat_turret", 4), ("defeat_turret", 5)]
    if blank != expected_blank:
        raise ValueError(f"The tank atlas has unexpected blank frames: {blank}")
    wreck = rendered["wreck"]
    if wreck[0] == wreck[1] or wreck[0] == wreck[11] or wreck[11:] != [wreck[11]] * 19:
        raise ValueError("The tank wreck did not preserve the opening flash and parked hull")
    atlas = pack(args.output, "tank", rendered, path=ATLAS)
    # Source wrappers preserve the shell placement. Give the turret its own rotation center.
    for key in ("turret", "turret_hit", "defeat_turret"):
        for index, row in enumerate(atlas["frames"][key]):
            if row is not None:
                x, y, w, h, px, py = row
                atlas["frames"][key][index] = [x, y, w, h, px + BARREL_ORIGIN[0] * RASTER_SCALE,
                                               py + BARREL_ORIGIN[1] * RASTER_SCALE]
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_symbol": TANK,
        "source_frame_rate": 60,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "turret_origin": BARREL_ORIGIN,
        "turret_rotation_offset": 180,
        "defeat_first_frame": DEFEAT_FIRST_FRAME,
        "defeat_body_opacity": defeat_opacity(poses),
        "defeat_audio": DEFEAT_AUDIO,
        "wreck_source_symbol": WRECK,
        "wreck_loop_start": WRECK_LOOP_START,
        "wreck_root_depth": 37,
        "wreck_hide_at_zero_x": True,
        "wreck_scroll_step": 5 / 6,
        "wreck_exit_y": 372,
        "atlas": atlas,
    }
    (args.output / "stage1-tank-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
