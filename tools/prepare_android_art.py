"""Select smaller lossless encodings for Android without changing logical PNG paths."""
from hashlib import sha256
from io import BytesIO
from pathlib import Path
from PIL import Image

ROOT = Path(__file__).resolve().parents[1]
SOURCE = ROOT / 'core/assets/gfx'
OUTPUT = ROOT / 'app/src/main/assets/gfx'
TESTS = ROOT / 'app/src/androidTest/assets/texture-hashes.txt'

# Only textures using the synchronous artwork loader. Async lookahead sheets stay PNG.
CANDIDATES = (
    'stage1-boss', 'stage1-tank', 'stage2-boss-live', 'stage3-boss-live', 'stage5-boss-live',
    'stage6-boss', 'stage7-boss', 'stage8-boss-live', 'boss-effects-0', 'projectile-atlas',
    'factory-underlay', 'intro-doors', 'galaxy', 'galaxy-2', 'galaxy-3', 'galaxy-4',
    'satellite-smoke', 'satellite-destruction', 'launcher', 'menu-launch-mosaic-0',
)


def indexed(image):
    colors = image.getcolors(256)
    if not colors:
        return None
    lookup = {pixel: i for i, (_, pixel) in enumerate(sorted(colors, reverse=True))}
    pixels = bytes(map(lookup.__getitem__, image.get_flattened_data() if hasattr(image, 'get_flattened_data')
                       else image.getdata()))
    result = Image.frombytes('P', image.size, pixels)
    result.putpalette(bytes(v for color in lookup for v in color[:3]))
    result.info['transparency'] = bytes(color[3] for color in lookup)
    output = BytesIO()
    result.save(output, format='PNG', optimize=True)
    return output.getvalue()


def main():
    OUTPUT.mkdir(parents=True, exist_ok=True)
    TESTS.parent.mkdir(parents=True, exist_ok=True)
    hashes = []
    saved = 0
    for stem in CANDIDATES:
        source = SOURCE / (stem + '.png')
        original = source.stat().st_size
        with Image.open(source) as im:
            image = im.convert('RGBA')
        webp = BytesIO()
        image.save(webp, format='WEBP', lossless=True, exact=True, method=6)
        palette = indexed(image)
        candidates = {'.webp': webp.getvalue()}
        if palette:
            candidates['.pal.png'] = palette
        suffix, data = min(candidates.items(), key=lambda entry: len(entry[1]))
        # Prefer the native libGDX PNG path when the costs are close.
        if palette and len(palette) <= len(data) * 1.1:
            suffix, data = '.pal.png', palette
        for extension in ('.webp', '.pal.png'):
            if suffix != extension or len(data) >= original:
                (OUTPUT / (stem + extension)).unlink(missing_ok=True)
        if len(data) >= original:
            continue
        with Image.open(BytesIO(data)) as decoded:
            if decoded.size != image.size or decoded.convert('RGBA').tobytes() != image.tobytes():
                raise ValueError('Lossy conversion of ' + stem)
        target = OUTPUT / (stem + suffix)
        target.write_bytes(data)
        saved += original - len(data)
        hashes.append(f'{sha256(image.tobytes()).hexdigest()} gfx/{target.name}\n')
        print(f'{target.name}: {original} -> {len(data)}')
    TESTS.write_text(''.join(hashes), encoding='ascii', newline='\n')
    print(f'Saved {saved:,} bytes across {len(hashes)} textures')


if __name__ == '__main__':
    main()
