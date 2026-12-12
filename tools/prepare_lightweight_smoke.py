"""Extract sprite 135 once for the Basalt City and Rocky Harbour damage effects."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
from tempfile import TemporaryDirectory
import xml.etree.ElementTree as ET

from PIL import Image

from prepare_assets import PROJECT, SOURCE_DIGEST, checked_call, render_source_movie, visual_definitions
from prepare_combat_hitboxes import placements
from prepare_stage1_boss import smoke


DENSITY = 4
PARTICLE = 17
CLIP = 135
ATLAS = "gfx/boss-damage-smoke.png"


def timeline(xml):
    root = ET.parse(xml).getroot()
    sprites = {int(tag.get("spriteId")): tag.find("subTags")
               for tag in root.find("tags") if tag.get("spriteId")}
    parents = {}
    for boss, depth in ((596, 34), (657, 15)):
        # Both boss timelines first place the damaged hull on frame 4.
        clip = placements(sprites[boss], depth)[3]
        sx, b, c, sy, tx, ty = clip.matrix
        if clip.symbol != CLIP or b or c or sx != sy:
            raise ValueError(f"Unexpected damage transform at {boss}/{depth}")
        parents[str(boss)] = [tx / 20, ty / 20, sx]

    # Use the same depth-ordered display list as the Stage 1 walkers. Retain
    # the empty final tick even though all particles are transparent there.
    frames = []
    for row in smoke(sprites[CLIP], PARTICLE):
        visible = []
        for i in range(0, len(row), 4):
            x, y, scale, alpha = row[i:i + 4]
            if alpha:
                visible.extend((x, y, round(scale * 65536) / 65536, alpha))
        frames.append(visible)
    if len(frames) != 41 or frames[-1] or float(root.get("frameRate")) != 60:
        raise ValueError("Unexpected sprite 135 loop")
    return {"source_sha256": SOURCE_DIGEST, "source_frame_rate": 60, "pixels_per_unit": DENSITY,
            "parents": parents, "particles": frames}


def particle(ffdec, source, scratch, output):
    movie = scratch / "shape.swf"
    render_source_movie(visual_definitions(source), [(PARTICLE, 1, 0, 0)], movie,
                        width=40, height=40, origin=(20, 20))
    checked_call(ffdec + ["-zoom", str(DENSITY), "-export", "frame", str(scratch / "frame"), str(movie)])
    with Image.open(scratch / "frame/1.png") as rendered:
        image = rendered.convert("RGBA")
    x, y, right, bottom = image.getchannel("A").getbbox()
    if min(x, y, image.width - right, image.height - bottom) < 1:
        raise ValueError("Smoke touches the edge of its source canvas")
    # Keep a transparent texel around the radial gradient for linear filtering.
    tile = image.crop((x - 1, y - 1, right + 1, bottom + 1))
    # FFDec exports one colour per alpha level for this single gradient.
    entries = tile.getcolors(256)
    if entries is None:
        raise ValueError("Unexpected colour count in the smoke gradient")
    colors = {rgba[3]: rgba[:3] for _, rgba in entries}
    indexed = tile.getchannel("A")
    indexed.putpalette([channel for i in range(256) for channel in colors.get(i, (0, 0, 0))])
    indexed.info["transparency"] = bytes(range(256))
    if indexed.convert("RGBA").tobytes() != tile.tobytes():
        raise ValueError("Palette conversion changed the smoke particle")
    indexed.save(output / ATLAS, optimize=True)
    origin = 20 * DENSITY
    region = [1, 1, right - x, bottom - y, origin - x, origin - y]
    return {"path": ATLAS, "frames": {"smoke": [region]}}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("These placements apply to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)
    with TemporaryDirectory(prefix="raidenx-boss-smoke-") as temporary:
        scratch = Path(temporary)
        ffdec = ["java", f"-Djava.io.tmpdir={scratch}", "-jar", str(args.ffdec.resolve())]
        xml = scratch / "source.xml"
        checked_call(ffdec + ["-swf2xml", str(args.swf.resolve()), str(xml)])
        data = timeline(xml)
        data["atlas"] = particle(ffdec, source, scratch, args.output)
    (args.output / "boss-damage-smoke.json").write_text(json.dumps(data, separators=(",", ":")) + "\n",
                                                         encoding="utf-8")
    print("Exported shape 17 and the 41-frame sprite 135 loop for both bosses")


if __name__ == "__main__":
    main()
