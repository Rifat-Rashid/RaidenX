"""Compare all shared effect placements against their registered FFDec reference sheets."""
import json
from pathlib import Path
import unittest

from PIL import Image, ImageChops, ImageStat

ASSETS = Path(__file__).resolve().parents[1] / "core/assets"


def read(name):
    return json.loads((ASSETS / name).read_bytes())


def compose(page, parts, layers, size):
    image = Image.new("RGBA", (size, size))
    assert len(layers) % 6 == 0
    for i in range(0, len(layers), 6):
        index, dx, dy, sx, sy, opacity = layers[i:i + 6]
        u, v, w, h, px, py = parts[index]
        tile = page.crop((u, v, u + w, v + h))
        if sx < 0:
            tile = tile.transpose(Image.Transpose.FLIP_LEFT_RIGHT)
            px, sx = w - px, -sx
        if not (sx > 0 and sy > 0 and 0 < opacity <= 1):
            raise ValueError("Invalid scale or opacity")
        x, y = size/2 + 2*dx - sx*px, size/2 + 2*dy - sy*py
        left, top = round(x), round(y)
        tile = tile.resize((max(1, round(x+w*sx) - left), max(1, round(y+h*sy) - top)),
                           Image.Resampling.BILINEAR)
        tile.putalpha(tile.getchannel("A").point(lambda a: a * opacity))
        image.alpha_composite(tile, (left, top))
    return image


class BossLayersTest(unittest.TestCase):
    def test_repacked_tiles_keep_pixels_and_registration(self):
        data = read("boss-effects.json")
        with Image.open(ASSETS / data["path"]) as page:
            for key, tiles in data["frames"].items():
                if key == "parts":
                    continue
                stage, group = key.split("/")
                suffix = "effects" if stage == "4" else "boss"
                manifest = read(f"stage{stage}-{suffix}-manifest.json")
                original = manifest[group] if stage == "4" else manifest["effects"]
                rows = original["frames"] if stage == "4" else original["frames"][group]
                self.assertEqual(len(tiles), len(rows))
                with Image.open(ASSETS / original["path"]) as baseline:
                    for tick, (row, tile) in enumerate(zip(rows, tiles)):
                        self.assertEqual(bool(row), bool(tile), (key, tick))
                        if not row:
                            continue
                        self.assertEqual(row[2:], tile[2:])
                        x, y, w, h = row[:4]
                        u, v = tile[:2]
                        expected = baseline.crop((x, y, x+w, y+h)).convert("RGBA")
                        self.assertTrue(expected.tobytes() == page.crop((u, v, u+w, v+h)).tobytes(), (key, tick))

    def test_original_placements(self):
        data = read("boss-effects.json")
        self.assertEqual(263, sum(map(len, data["bursts"].values())))
        self.assertEqual({2, 3, 4, 5, 8}, {int(k[0]) for k in data["bursts"]})
        with Image.open(ASSETS / data["path"]) as page:
            self.assertLessEqual(max(page.size), 2048)
            for key, sequence in data["bursts"].items():
                stage, group = key.split("/")
                suffix = "effects" if stage == "4" else "boss"
                manifest = read(f"stage{stage}-{suffix}-manifest.json")
                original = manifest[group] if stage == "4" else manifest["effects"]
                rows = original["frames"] if stage == "4" else original["frames"][group]
                self.assertEqual(len(sequence), len(rows))
                errors = []
                with Image.open(ASSETS / original["path"]) as baseline:
                    for tick, (row, layers) in enumerate(zip(rows, sequence)):
                        self.assertEqual(bool(row), bool(layers), (key, tick))
                        if not row:
                            continue
                        u, v, w, h, px, py = row
                        reference = Image.new("RGBA", (1024, 1024))
                        reference.paste(baseline.crop((u, v, u+w, v+h)), (512-px, 512-py))
                        actual = compose(page, data["frames"]["parts"], layers, 1024)
                        # Measure only the union of both images. Ignore RGB in transparent pixels.
                        bounds = ImageChops.lighter(reference.getchannel("A"), actual.getchannel("A")).getbbox()
                        delta = ImageChops.difference(reference.crop(bounds).convert("RGBa"),
                                                      actual.crop(bounds).convert("RGBa"))
                        errors.append(max(ImageStat.Stat(delta).mean))
                mean = sum(errors)/len(errors)
                print(f"{key} mean {mean:.3f}, worst {max(errors):.3f} / 255")
                with self.subTest(group=key):
                    self.assertLess(mean, 2)
                    self.assertLess(max(errors), 10)


if __name__ == "__main__":
    unittest.main()
