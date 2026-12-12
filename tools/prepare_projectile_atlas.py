"""Pack the original projectile art into one texture without changing its pixels."""

import argparse
import json
from pathlib import Path

from PIL import Image

from prepare_assets import PROJECT


WIDTH = 1024
LIMIT = 2048
GUTTER = 1
FALLBACK = "gfx/enemy-shot.png"


def registered_paths(value, registrations):
    if isinstance(value, str) and value in registrations:
        yield value
    elif isinstance(value, dict):
        for child in value.values():
            yield from registered_paths(child, registrations)
    elif isinstance(value, list):
        for child in value:
            yield from registered_paths(child, registrations)


def pack(assets):
    weapons = json.loads((assets / "weapon-manifest.json").read_text(encoding="utf-8"))
    paths = {FALLBACK, *(path.relative_to(assets).as_posix() for path in (assets / "gfx/shots").glob("*.png"))}
    for group in ("vulcan", "laser", "nuclear_missile", "homing_missile", "ships"):
        paths.update(registered_paths(weapons[group], weapons["graphics"]))
    images = {}
    for path in sorted(paths):
        with Image.open(assets / path) as image:
            images[path] = image.convert("RGBA")

    regions = {}
    x = y = row_height = 0
    for name in sorted(images, key=lambda name: (-images[name].height, -images[name].width)):
        w, h = images[name].size
        padded_width, padded_height = w + 2 * GUTTER, h + 2 * GUTTER
        if padded_width > WIDTH:
            raise ValueError(f"Projectile art exceeds the atlas width: {name}")
        if x + padded_width > WIDTH:
            x, y, row_height = 0, y + row_height, 0
        regions[name] = [x + GUTTER, y + GUTTER, w, h]
        x += padded_width
        row_height = max(row_height, padded_height)

    height = y + row_height
    if height > LIMIT:
        raise ValueError(f"Projectile atlas exceeds {LIMIT} pixels: {WIDTH}×{height}")
    page = Image.new("RGBA", (WIDTH, height))
    for name, (x, y, w, h) in regions.items():
        page.paste(images[name], (x, y))

    texture_path = "gfx/projectile-atlas.png"
    page.save(assets / texture_path, optimize=True)
    manifest = {"texture": texture_path, "enemy_fallback": FALLBACK, "regions": regions}
    (assets / "projectile-atlas.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print(f"Packed {len(regions)} original sprites into a {WIDTH}×{height} projectile atlas.")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--assets", type=Path, default=PROJECT / "core/assets")
    pack(parser.parse_args().assets)
