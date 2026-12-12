"""Export the original title battle's asteroid, impact, and muzzle artwork."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, visual_definitions
from prepare_stage4_effects import EffectFrames
from prepare_stage5_boss import pack, render
from prepare_stage6_boss import placements as sprite_placements
from reference_stage1 import root_tags


TRACKS = {"laser_impact": (3, range(1, 7)), "missile_impact": (6, range(1, 9)),
          "muzzle": (52, range(3, 4))}
ATLAS = "gfx/start-screen-effects.png"
ASTEROID = 40
ASTEROID_HULL = 39
ASTEROID_FIRST_FRAME = 2
ASTEROID_LAST_FRAME = 14
ASTEROID_INVISIBLE_HULL_FRAME = 10


def asteroid_poses(poses):
    spin_frames = range(1, 22, 2)
    for shape, frame in enumerate(spin_frames, start=28):
        if sprite_placements(poses.sprites[ASTEROID_HULL], frame, {1})[1][0] != shape:
            raise ValueError(f"Unexpected asteroid shape on hull frame {frame}")
    hulls = [poses.pose(ASTEROID_HULL, frame) for frame in spin_frames]
    sequence = []
    offsets = []
    for frame in range(ASTEROID_FIRST_FRAME, ASTEROID_LAST_FRAME + 1):
        # Frames 3–5 share the same tint and frames 10–14 only show the centered burst.
        if frame in (4, 5):
            offsets.append(offsets[-1])
            continue
        offsets.append(len(sequence))
        if frame < ASTEROID_INVISIBLE_HULL_FRAME:
            sequence.extend(poses.pose(ASTEROID, frame, {1, 3}, replace=(ASTEROID_HULL, hull)) for hull in hulls)
        else:
            sequence.append(poses.pose(ASTEROID, frame, {3}))
    return sequence, offsets


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The title mappings apply to the supplied RaidenX revision")
    placements = [part for frame, tag, part in root_tags(args.swf)[1] if frame == 1 and tag == 26]
    if bytes.fromhex("26bc0331000ea140636f6e7400") not in placements:
        raise ValueError("The title's impact container registration has changed")

    poses = EffectFrames(visual_definitions(source))
    muzzle = {1: (51, -5, -5, 1, 1), 3: (51, 5, -5, 1, 1)}
    if sprite_placements(poses.sprites[52], 3, muzzle.keys()) != muzzle:
        raise ValueError("The title's paired muzzle registration has changed")
    asteroid, frame_offsets = asteroid_poses(poses)
    sequences = {"asteroid": asteroid, **{name: [poses.pose(symbol, frame) for frame in frames]
                                          for name, (symbol, frames) in TRACKS.items()}}
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-title-effects-", dir=args.scratch_dir) as work:
        raster = render(ffdec, poses, sequences, Path(work))
    for name, frames in raster.items():
        blank = [index for index, frame in enumerate(frames) if frame is None]
        expected_blank = [] if name == "muzzle" else [len(frames) - 1]
        if blank != expected_blank:
            raise ValueError(f"Unexpected blank frames in the title timeline {name}")

    (args.output / "gfx").mkdir(parents=True, exist_ok=True)
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "pixels_per_unit": RASTER_SCALE,
        "source_symbols": {"asteroid": ASTEROID, **{name: symbol for name, (symbol, _) in TRACKS.items()}},
        "source_first_frames": {"asteroid": ASTEROID_FIRST_FRAME,
                                **{name: frames.start for name, (_, frames) in TRACKS.items()}},
        "asteroid_hull_symbol": ASTEROID_HULL,
        "asteroid_invisible_hull_frame": ASTEROID_INVISIBLE_HULL_FRAME,
        "asteroid_frame_offsets": frame_offsets,
        "atlas": pack(args.output, "title-effects", raster, path=ATLAS),
    }
    (args.output / "start-screen-effects-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
