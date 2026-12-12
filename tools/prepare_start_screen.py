"""Export the original title backdrop, controls and registered miniature actors."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
import tempfile

from PIL import Image, ImageOps

from prepare_assets import (checked_call, placement, rectangle, registered, render_source_movie,
                            tagged, visual_definitions)
from prepare_startup_intro import title_credit_for_ffdec
from reference_stage1 import root_tags


ROOT = Path(__file__).resolve().parents[1]
WIDTH, HEIGHT, MARGIN = 300, 350, 240
TITLE_UI_DEPTHS = {*range(977, 981), *range(982, 990), 992}
PICTURES = [("plane", 59, 1), ("asteroid", 40, 2), ("laser", 43, 1),
            ("homing", 48, 3), ("star", 27, 2)]


def write_title_movie(path, definitions, display, height, frames=1):
    data = bytearray(rectangle(WIDTH * 20, height * 20))
    data.extend(struct.pack("<HH", 60 * 256, frames))
    for kind, body in definitions:
        data.extend(tagged(kind, body))
    data.extend(display)
    data.extend(tagged(1) * frames)
    data.extend(tagged(0))
    path.write_bytes(b"FWS\x06" + struct.pack("<I", len(data) + 8) + data)


def export_static_layer(ffdec, staging, source, definitions, name, depths, margin):
    _, tags = root_tags(source)
    display = bytearray()
    for frame, kind, data in tags:
        if frame > 4:
            break
        if kind in (26, 28) and struct.unpack_from("<H", data, 1 if kind == 26 else 0)[0] in depths:
            display.extend(tagged(kind, data))
    if margin:
        alias = 60000
        sprite = struct.pack("<HH", alias, 1) + display + tagged(1) + tagged(0)
        definitions = [*definitions, (39, sprite)]
        display = placement(alias, 0, margin * 20)
    movie = staging / f"{name}.swf"
    output = staging / name
    write_title_movie(movie, definitions, display, HEIGHT + 2 * margin)
    checked_call(ffdec + ["-zoom", "2", "-export", "frame", str(output), str(movie)])
    with Image.open(output / "1.png") as raw:
        return raw.convert("RGBA")


def extend_galaxy(galaxy):
    margin = MARGIN * 2
    width, height = WIDTH * 2, HEIGHT * 2
    center = galaxy.crop((0, margin, width, margin + height))
    # Bake the overlap once. Android samples a single opaque image, including
    # across the former stage edges, without changing the native center.
    center = center.convert("RGB")
    adjacent = ImageOps.mirror(center)
    portrait = Image.new("RGB", galaxy.size)
    portrait.paste(center, (0, margin))
    overlap = 58
    fade = Image.linear_gradient("L").resize((width, overlap))
    for top in (True, False):
        edge = 0 if top else height - overlap
        strip = adjacent.crop((0, height - margin if top else 0, width, height if top else margin))
        strip.paste(ImageOps.flip(center.crop((0, edge, width, edge + overlap))),
                    (0, margin - overlap if top else 0), fade if top else ImageOps.flip(fade))
        portrait.paste(strip, (0, 0 if top else margin + height))
    return portrait


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    options = parser.parse_args()
    source = ROOT / "r.swf"
    assets = ROOT / "core/assets"
    credit_id = struct.pack("<H", 80)
    definitions = [(kind, title_credit_for_ffdec(data) if kind == 37 and data[:2] == credit_id else data)
                   for kind, data in visual_definitions(source.read_bytes())]
    ffdec = ["java", "-jar", str(options.ffdec_jar)]
    backdrop_path = "gfx/start-screen-backdrop.png"
    foreground_path = "gfx/start-screen-foreground.png"
    with tempfile.TemporaryDirectory(prefix="raidenx-start-screen-") as temporary:
        staging = Path(temporary)
        galaxy = export_static_layer(ffdec, staging, source, definitions, "galaxy", {1}, MARGIN)
        extend_galaxy(galaxy).save(assets / backdrop_path, optimize=True)
        foreground = export_static_layer(ffdec, staging, source, definitions, "foreground", TITLE_UI_DEPTHS, 0)
        foreground.save(assets / foreground_path, optimize=True)
        movie = staging / "actors.swf"
        output = staging / "actors"
        render_source_movie(definitions, [(symbol, frame, 0, 0) for _, symbol, frame in PICTURES], movie)
        checked_call(ffdec + ["-zoom", "2", "-export", "frame", str(output), str(movie)])
        sprites = {}
        for index, (name, symbol, frame) in enumerate(PICTURES, 1):
            if name == "plane":
                plane_registration = registered(output / f"{index}.png", staging / "plane-registered.png")
                continue
            path = f"gfx/start-screen-{name}.png"
            sprites[name] = {"path": path, "source_sprite": symbol, "source_frame": frame,
                             **registered(output / f"{index}.png", assets / path)}
        animated_plane = staging / "plane-motion"
        checked_call(ffdec + ["-zoom", "2", "-selectid", "59", "-select", "59:1-5", "-export", "sprite",
                              str(animated_plane), str(source)])
        plane_frames = []
        for frame in range(1, 6):
            path = f"gfx/start-screen-plane-{frame}.png"
            with Image.open(animated_plane / "DefineSprite_59" / f"{frame}.png") as art:
                art.save(assets / path, optimize=True)
            plane_frames.append({"path": path, "source_sprite": 59, "source_frame": frame, **plane_registration})
    manifest = {
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "backdrop_path": backdrop_path, "foreground_path": foreground_path,
        "central_rect": [0, MARGIN * 2, WIDTH * 2, HEIGHT * 2], "pixels_per_unit": 2,
        "start_hit_rect": [85.25, 243.15, 150, 75], "plane_origin": [150.05, 245],
        "plane_frames": plane_frames,
        **sprites,
    }
    (assets / "start-screen-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported the original title's portrait backdrop, UI and 9 registered actor textures")


if __name__ == "__main__":
    main()
