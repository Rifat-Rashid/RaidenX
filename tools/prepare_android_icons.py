"""Package the blue fighter illustration based on the SWF's shape 1109."""

from pathlib import Path
from PIL import Image, ImageDraw, ImageOps


BACKGROUND = "#080927"
GLOW = "#603AB7"
DENSITIES = {"mdpi": 48, "hdpi": 72, "xhdpi": 96, "xxhdpi": 144, "xxxhdpi": 192}


def paste_center(canvas, icon, size):
    foreground = icon.resize((size, size), Image.Resampling.LANCZOS)
    offset = (canvas.width - size) // 2
    canvas.alpha_composite(foreground, (offset, offset))


def main():
    project = Path(__file__).resolve().parents[1]
    resources = project / "app" / "src" / "main" / "res"
    icon = Image.open(project / "reverse_engineering/staging/launcher/blue-fighter.png").convert("RGBA")

    layers = resources / "drawable-nodpi"
    layers.mkdir(parents=True, exist_ok=True)
    adaptive = Image.new("RGBA", (432, 432))
    paste_center(adaptive, icon, 252)
    adaptive.save(layers / "ic_launcher_foreground.png", optimize=True)
    monochrome = Image.new("RGBA", adaptive.size, "white")
    monochrome.putalpha(adaptive.getchannel("A"))
    monochrome.save(layers / "ic_launcher_monochrome.png", optimize=True)

    background = resources / "drawable" / "ic_launcher_background.xml"
    background.write_text(
        '<?xml version="1.0" encoding="utf-8"?>\n'
        '<shape xmlns:android="http://schemas.android.com/apk/res/android" android:shape="rectangle">\n'
        '    <gradient android:type="radial" android:gradientRadius="38%"\n'
        f'        android:startColor="{GLOW}" android:endColor="{BACKGROUND}" />\n'
        '</shape>\n', encoding="utf-8")

    for density, edge in DENSITIES.items():
        destination = resources / f"mipmap-{density}"
        for round_icon in (False, True):
            canvas = Image.new("RGBA", (edge * 4, edge * 4))
            draw = ImageDraw.Draw(canvas)
            bounds = (0, 0, canvas.width - 1, canvas.height - 1)
            if round_icon:
                draw.ellipse(bounds, fill=BACKGROUND)
            else:
                draw.rounded_rectangle(bounds, radius=round(canvas.width * 0.2), fill=BACKGROUND)
            mask = canvas.getchannel("A")
            canvas = ImageOps.colorize(Image.radial_gradient("L").resize(canvas.size), GLOW, BACKGROUND)
            canvas.putalpha(mask)
            paste_center(canvas, icon, round(canvas.width * 0.86))
            canvas.putalpha(mask)
            canvas = canvas.resize((edge, edge), Image.Resampling.LANCZOS)
            name = "ic_launcher_round.webp" if round_icon else "ic_launcher.webp"
            canvas.save(destination / name, lossless=True)


if __name__ == "__main__":
    main()
