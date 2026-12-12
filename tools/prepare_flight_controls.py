"""Build transparent Android control sprites using the SWF's Smudger LET menu typeface."""
from pathlib import Path

from PIL import Image, ImageDraw, ImageFont

ROOT = Path(__file__).resolve().parents[1]
TILE = 320
# Sprite order is shared with FlightControls.java. Leave the spaces between strokes clear.
INK = (255, 255, 255, 255)
EDGE = (4, 5, 13, 215)


def main():
    sheet = Image.new("RGBA", (TILE * 4, TILE * 2))
    draw = ImageDraw.Draw(sheet)
    # Broken outer arcs, followed by small registration marks in the four gaps.
    for color, weight in [(EDGE, 11), (INK, 5)]:
        r = 147 + weight / 2
        for angle in range(0, 360, 90):
            draw.arc((160-r, 160-r, 160+r, 160+r), angle+13, angle+77, fill=color, width=weight)
    for x, y, dx, dy in [(480, 160, 1, 0), (480, 160, 0, 1)]:
        for side in (-1, 1):
            for weight, color in [(16, EDGE), (9, INK)]:
                draw.line([(x + side * dx * 130, y + side * dy * 130),
                           (x + side * dx * 156, y + side * dy * 156)], fill=color, width=weight)

    def icon(cx, cy, points):
        outline = [(cx + x, cy + y) for x, y in points]
        draw.line(outline + [outline[0]], fill=EDGE, width=11, joint="curve")
        draw.polygon(outline, fill=INK)

    # One swept arrow is rotated into all four directions at runtime.
    icon(800, 160, [(-39, 18), (0, -21), (39, 18), (0, 2)])
    diamond = [(1120, 53), (1227, 160), (1120, 267), (1013, 160), (1120, 53)]
    for width, color in [(60, EDGE), (30, INK)]:
        draw.line(diamond, fill=color, width=width, joint="curve")
    for x in (754, 814):
        icon(x, 480, [(-5, -63), (26, -63), (6, 63), (-25, 63)])

    file = next((ROOT / "reverse_engineering/resources/fonts").glob("236_*.ttf"))
    for cell, word in enumerate(("BOMB", "FIRE")):
        face = ImageFont.truetype(str(file), 84 if cell == 0 else 96)
        x, y, right, bottom = face.getbbox(word)
        assert right - x < 254
        left = cell * TILE + (TILE - right - x) / 2
        top = TILE + (TILE - bottom - y) / 2
        draw.text((left + 3, top + 6), word, font=face, fill=EDGE, stroke_width=5, stroke_fill=EDGE)
        draw.text((left, top), word, font=face, fill=INK, stroke_width=3, stroke_fill=EDGE)
    sheet.save(ROOT / "core/assets/gfx/flight-controls.png", optimize=True)


if __name__ == "__main__":
    main()
