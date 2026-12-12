"""Rasterize the menu labels with the original Smudger LET font exported by FFDec."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont


ROOT = Path(__file__).resolve().parents[1]
LABELS = ("NEW GAME", "LOAD GAME", "HIGH SCORES", "SETTING", "BACK", "NEW RECORD",
          "ENTER NAME", "SAVE", "SKIP", "EASY", "NORMAL", "HARD", "ADD NAME")


def main():
    face = ImageFont.truetype(str(next((ROOT / "reverse_engineering/resources/fonts").glob("236_*.ttf"))), 90)
    atlas = Image.new("RGBA", (640, 128 * len(LABELS)), (255, 255, 255, 0))
    draw = ImageDraw.Draw(atlas)
    for index, label in enumerate(LABELS):
        _, y, _, bottom = face.getbbox(label)
        words = label.split()
        width = sum(face.getlength(word) for word in words) + 29 * (len(words) - 1)
        assert width <= 640 and bottom - y <= 128
        left = (640 - width) / 2
        for word in words:
            draw.text((left, 128 * index + (128 - bottom - y) // 2), word, font=face, fill="white")
            left += face.getlength(word) + 29
    atlas.save(ROOT / "core/assets/gfx/score-labels.png", optimize=True)


if __name__ == "__main__":
    main()
