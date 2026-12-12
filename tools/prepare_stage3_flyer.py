"""Export Rocky Harbour's tinted standard flyer and registered defeat layers."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, visual_definitions
from prepare_stage1_flyer import (COLLIDER, FIRST_FRAME, HEALTH, HULL_ORIGIN, LAST_FRAME,
                                  SOUND, WAVE, check_source)
from prepare_stage4_effects import EffectFrames
from prepare_stage5_boss import pack, render
from prepare_stage6_boss import timeline


FLYER = 634
ATLAS = "gfx/stage3-flyer.png"


def artwork(poses):
    check_source(poses)
    health_placement, = [part for frame, kind, part in timeline(poses.sprites[FLYER])
                         if frame == 1 and kind == 26 and part[1:3] == b"\x01\x00"]
    # The first health clip has an identity matrix, additive G +32 and B +24, and the name fly.
    if health_placement != bytes.fromhex("2e0100a800009c02030000666c7900"):
        raise ValueError("The Rocky Harbour flyer no longer has its original health clip tint")

    def tinted_health(frame, depths, body=None):
        health = poses.pose(HEALTH, frame, depths, replace=(COLLIDER, body) if body is not None else None)
        return poses.pose(FLYER, 1, {1}, replace=(HEALTH, health))

    hull = poses.pose(COLLIDER, 1, {1})
    frames = range(FIRST_FRAME, LAST_FRAME + 1)
    return {
        "live": [tinted_health(1, {3}, hull)],
        "hull": [tinted_health(frame, {3}, hull if frame < 5 else None) for frame in frames],
        "burst": [tinted_health(frame, {8}) for frame in frames],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Rocky Harbour flyer mappings apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    poses = EffectFrames(visual_definitions(source))
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage3-flyer-", dir=args.scratch_dir) as work:
        raster = render(ffdec, poses, artwork(poses), Path(work))
    if raster["live"][0] is None or raster["live"][0][1].tobytes() != raster["hull"][0][1].tobytes():
        raise ValueError("The Rocky Harbour live hull must remain on the first defeat frame")
    if [frame is not None for frame in raster["hull"]] != [True, True, False, False, False]:
        raise ValueError("The Rocky Harbour hull fade has changed")
    if [frame is not None for frame in raster["burst"]] != [True, True, True, True, False]:
        raise ValueError("The Rocky Harbour burst sequence has changed")

    atlas = pack(args.output, "rocky-flyer", raster, path=ATLAS)
    for track in ("live", "hull"):
        for i, row in enumerate(atlas["frames"][track]):
            if row is not None:
                x, y, width, height, pivot_x, pivot_y = row
                atlas["frames"][track][i] = [x, y, width, height, pivot_x + HULL_ORIGIN[0] * RASTER_SCALE,
                                              pivot_y + HULL_ORIGIN[1] * RASTER_SCALE]
    manifest = {
        "source_sha256": SOURCE_DIGEST,
        "source_symbol": FLYER,
        "health_symbol": HEALTH,
        "pixels_per_unit": RASTER_SCALE,
        "stage_scale_y": 65229 / 65536,
        "defeat_first_frame": FIRST_FRAME,
        "defeat_audio_symbol": SOUND,
        "defeat_audio": WAVE,
        "hull_origin": HULL_ORIGIN,
        "atlas": atlas,
    }
    (args.output / "stage3-flyer-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
