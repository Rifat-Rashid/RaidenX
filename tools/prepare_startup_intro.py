"""Build the portrait startup atlases from the original SWF and its source art."""

import argparse
import hashlib
import json
from pathlib import Path
import struct
import subprocess
import tempfile
import zlib

from PIL import Image, ImageEnhance

from reference_stage1 import root_tags


ROOT = Path(__file__).resolve().parents[1]
WIDTH, HEIGHT, MARGIN = 300, 350, 160
FIRST_FRAME, MUSIC_FRAME, LAST_FRAME = 6, 136, 350
FIRST_STARS, LAST_STARS = 115, 347
COLUMNS, ROWS = 6, 3


def export(ffdec, output, source, kind, selection, expression):
    result = subprocess.run(
        ["java", "-jar", ffdec, "-ignorebackground", selection, expression, "-format", f"{kind}:png",
         "-export", kind, output, source], capture_output=True, text=True,
    )
    if result.returncode:
        raise RuntimeError(result.stdout + result.stderr)


def title_credit_for_ffdec(data):
    # The HTML link is inactive in the texture. Avoid FFDec losing its source color.
    flags = 2 + (5 + (data[2] >> 3) * 4 + 7) // 8
    initial_text = data.index(b"<p align=")
    return (data[:flags + 1] + bytes([data[flags + 1] & ~2])
            + data[flags + 2:initial_text] + b"Go0gley 2005 - RaidenX Official Site\r\x00")


def original_art_without_frozen_stars(source, target):
    header, tags = root_tags(source)
    body = bytearray(header[1:])
    removed_placements = 0
    for frame, code, data in tags:
        if frame == FIRST_STARS and code == 1:
            # The native black field and stars replace root depth 1 behind the sponsor art.
            body.extend(struct.pack("<HH", 28 * 64 + 2, 1))
        if FIRST_STARS <= frame <= LAST_STARS + 1 and code in (26, 28):
            depth = struct.unpack_from("<H", data, 1 if code == 26 else 0)[0]
            if 2 <= depth <= 48 and depth % 2 == 0:
                if code == 26 and data[0] & 2:
                    assert struct.unpack_from("<H", data, 3)[0] == 27
                    removed_placements += 1
                continue
        if frame == LAST_STARS + 1 and code == 26 and struct.unpack_from("<H", data, 1)[0] == 1:
            # The terminal flash was a move-and-replace at the background depth.
            data = bytes([data[0] & ~1]) + data[1:]
        if code == 37 and data[:2] == struct.pack("<H", 80):
            data = title_credit_for_ffdec(data)
        if len(data) < 63:
            body.extend(struct.pack("<H", code * 64 + len(data)))
        else:
            body.extend(struct.pack("<HI", code * 64 + 63, len(data)))
        body.extend(data)
    assert removed_placements == 24
    target.write_bytes(b"CWS" + header[:1] + struct.pack("<I", len(body) + 8) + zlib.compress(body))


def strip_export_border(image):
    # FFDec includes the stage outline and a trailing pixel. Keep the artwork registered.
    image.paste(image.crop((1, 0, 2, HEIGHT)), (0, 0))
    edge_column = image.crop((WIDTH - 3, 0, WIDTH - 2, HEIGHT))
    image.paste(edge_column.resize((2, HEIGHT)), (WIDTH - 2, 0))
    image.paste(image.crop((0, 1, WIDTH, 2)), (0, 0))
    edge_row = image.crop((0, HEIGHT - 3, WIDTH, HEIGHT - 2))
    image.paste(edge_row.resize((WIDTH, 2)), (0, HEIGHT - 2))


def title_margins(source):
    art = Image.open(source).convert("RGB")
    margin = (art.height - 700) // 2
    above = art.crop((0, margin - 320, art.width, margin))
    below = art.crop((0, margin + 700, art.width, margin + 1020))
    return tuple(strip.resize((WIDTH, MARGIN), Image.Resampling.LANCZOS) for strip in (above, below))


def build_atlases(staging, asset_dir, title, source):
    graphics = asset_dir / "gfx"
    graphics.mkdir(parents=True, exist_ok=True)
    top, bottom = title_margins(title)
    tile_height = HEIGHT + 2 * MARGIN
    canvas_size = WIDTH, tile_height
    atlas_size = WIDTH * COLUMNS, tile_height * ROWS
    atlas = Image.new("RGBA", atlas_size, (0, 0, 0, 255))
    frame_tiles = [-1] * (LAST_FRAME + 1)
    atlas_paths = []
    known = {}

    def save_page():
        label = f"gfx/startup-intro-{len(atlas_paths):02}.png"
        if atlas.getchannel("A").getextrema() == (255, 255):
            atlas.convert("RGB").quantize(colors=256, dither=Image.Dither.NONE).save(asset_dir / label, optimize=True)
        else:
            atlas.save(asset_dir / label, optimize=True)
        atlas_paths.append(label)

    for frame in range(FIRST_FRAME, LAST_FRAME + 1):
        center = Image.open(staging / "frame" / f"{frame}.png").convert("RGBA")
        if center.size != (WIDTH, HEIGHT):
            raise ValueError(f"Unexpected SWF frame size {center.size}")
        strip_export_border(center)
        margin_color = center.getpixel((1, 1)) if frame >= 35 else (0, 0, 0, 255)
        if FIRST_STARS <= frame <= LAST_STARS:
            margin_color = (0, 0, 0, 0)
        canvas = Image.new("RGBA", canvas_size, margin_color)
        if frame < 35:
            alpha = (35 - frame) / (35 - FIRST_FRAME)
            canvas.paste(ImageEnhance.Brightness(top).enhance(alpha).convert("RGBA"), (0, 0))
            canvas.paste(ImageEnhance.Brightness(bottom).enhance(alpha).convert("RGBA"), (0, MARGIN + HEIGHT))
        canvas.paste(center, (0, MARGIN))
        digest = hashlib.sha256(canvas.tobytes()).digest()
        if digest not in known:
            tile = len(known)
            cell = tile % (COLUMNS * ROWS)
            if tile and not cell:
                save_page()
                atlas = Image.new("RGBA", atlas_size, (0, 0, 0, 255))
            atlas.paste(canvas, (cell % COLUMNS * WIDTH, cell // COLUMNS * tile_height))
            known[digest] = tile
        frame_tiles[frame] = known[digest]
    save_page()
    for path in graphics.glob("startup-intro-*.png"):
        if path.relative_to(asset_dir).as_posix() not in atlas_paths:
            path.unlink()
    manifest = {
        "first_frame": FIRST_FRAME, "last_frame": LAST_FRAME, "source_frame_rate": 60,
        "audio_start_frame": MUSIC_FRAME, "audio_duration_ms": 7183,
        "starfield_first_frame": FIRST_STARS, "starfield_last_frame": LAST_STARS,
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "tile_width": WIDTH, "tile_height": tile_height, "columns": COLUMNS, "rows": ROWS,
        "tiles_by_source_frame": frame_tiles, "atlas_paths": atlas_paths,
    }
    (asset_dir / "startup-intro-manifest.json").write_text(
        json.dumps(manifest, indent=2) + "\n", encoding="utf-8",
    )
    print(f"Exported {len(known)} native-size tiles across {len(atlas_paths)} portrait atlases")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--title-portrait", type=Path, default=ROOT / "core/assets/gfx/menu-title-portrait.png")
    parser.add_argument("--output", type=Path, default=ROOT / "core/assets")
    options = parser.parse_args()
    source = ROOT / "r.swf"
    with tempfile.TemporaryDirectory(prefix="raidenx-startup-intro-") as temporary:
        staging = Path(temporary)
        layered = staging / "starless.swf"
        original_art_without_frozen_stars(source, layered)
        export(options.ffdec_jar, staging / "frame", layered, "frame", "-select", "6-350")
        build_atlases(staging, options.output, options.title_portrait, source)


if __name__ == "__main__":
    main()
