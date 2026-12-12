"""Extend the original RaidenX title card using the extracted space artwork."""

from pathlib import Path
from PIL import Image, ImageEnhance, ImageOps


def main():
    graphics = Path(__file__).resolve().parents[1] / "core" / "assets" / "gfx"
    stage = Image.open(graphics / "title.png").convert("RGB")
    width, height = stage.size
    # Strip the Ruffle focus outline and the trailing capture-window pixels.
    stage = stage.crop((1, 1, width - 3, height - 3)).resize((width, height), Image.Resampling.LANCZOS)
    margin = 400
    sky = Image.open(graphics / "galaxy.png").convert("RGB")
    sky = ImageOps.fit(sky, (width, height + margin * 2), Image.Resampling.LANCZOS)
    sky = ImageEnhance.Color(sky).enhance(1.2)
    sky = ImageEnhance.Brightness(sky).enhance(0.74)

    blend_height = 44
    mask = Image.new("L", (1, blend_height))
    mask.putdata([round(255 * (y / (blend_height - 1)) ** 2) for y in range(blend_height)])
    mask = mask.resize((width, blend_height), Image.Resampling.NEAREST)
    above = stage.crop((0, 0, width, 1)).resize((width, blend_height))
    below = stage.crop((0, height - 1, width, height)).resize((width, blend_height))
    sky.paste(above, (0, margin - blend_height), mask)
    sky.paste(below, (0, margin + height), ImageOps.flip(mask))
    sky.paste(stage, (0, margin))
    sky.save(graphics / "title-portrait.png", optimize=True)


if __name__ == "__main__":
    main()
