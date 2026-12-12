"""Rasterize the original bomb and life text fields at 4× with Ruffle Web."""

import argparse
from functools import partial
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
from tempfile import TemporaryDirectory
from threading import Thread

from PIL import Image, ImageOps
from playwright.sync_api import sync_playwright

from prepare_assets import PROJECT, pack_bits, rectangle, tagged, visual_definitions


SCALE = 4
TILE_WIDTH = 80
TILE_HEIGHT = 88
COLUMNS = 8
ORIGIN = (32, 8)
DIGITS = "0123456789"
TILES = (
    *((1533, digit) for digit in DIGITS),
    *((1537, digit) for digit in DIGITS),
    (1534, None), (1529, None), (1528, None),
)
ATLAS_WIDTH = TILE_WIDTH * COLUMNS
ATLAS_HEIGHT = TILE_HEIGHT * ((len(TILES) + COLUMNS - 1) // COLUMNS)


class QuietHandler(SimpleHTTPRequestHandler):
    def log_message(self, format, *args):
        pass


def clone_digit(original, identifier, symbol, digit):
    variable = b"bbno\0" + b"9" * 30 if symbol == 1533 else b"credit\0" + b"9" * 5
    source_suffix = variable + b"\0"
    if not original.endswith(source_suffix):
        raise ValueError(f"Original HUD text format differs for SWF symbol {symbol}")
    return struct.pack("<H", identifier) + original[2:-len(source_suffix)] + b"\0" + digit.encode("ascii") + b"\0"


def named_placement(symbol, depth, name, x, y):
    x, y = x * 20 // SCALE, y * 20 // SCALE
    bits = max(abs(x), abs(y)).bit_length() + 1
    matrix = pack_bits([(0, 2), (bits, 5), (x, bits), (y, bits)])
    return tagged(26, struct.pack("<BHH", 38, depth, symbol) + matrix + name.encode("ascii") + b"\0")


def push_string(value):
    return tagged_action(0x96, b"\0" + value.encode("ascii") + b"\0")


def tagged_action(opcode, operands):
    return bytes([opcode]) + struct.pack("<H", len(operands)) + operands


def text_width_trace(tile):
    return (push_string(f"RAIDENX_HUD,{tile},") + push_string(f"glyph{tile}") + b"\x1c"
            + push_string("textWidth") + b"\x4e\x21\x26")


def make_specimen(source, destination):
    definitions = visual_definitions(source.read_bytes())
    indexed = {struct.unpack_from("<H", body)[0]: body
               for kind, body in definitions if kind in (11, 37)}
    swf = bytearray(rectangle(ATLAS_WIDTH * 20 // SCALE, ATLAS_HEIGHT * 20 // SCALE))
    swf.extend(struct.pack("<HH", 60 * 256, 2))
    swf.extend(tagged(9, b"\xff\xff\xff"))
    for kind, body in definitions:
        if kind in (10, 11, 37, 48):
            swf.extend(tagged(kind, body))
    for tile, (symbol, digit) in enumerate(TILES):
        character = 30000 + tile if digit is not None else symbol
        if digit is not None:
            swf.extend(tagged(37, clone_digit(indexed[symbol], character, symbol, digit)))
        x = tile % COLUMNS * TILE_WIDTH + ORIGIN[0]
        y = tile // COLUMNS * TILE_HEIGHT + ORIGIN[1]
        swf.extend(named_placement(character, tile + 1, f"glyph{tile}", x, y))
    swf.extend(tagged(1))
    swf.extend(tagged(12, b"".join(text_width_trace(tile) for tile in range(20)) + b"\0"))
    swf.extend(tagged(1))
    swf.extend(tagged(0))
    destination.write_bytes(b"FWS\x06" + struct.pack("<I", len(swf) + 8) + swf)


def rasterize(ruffle, chrome, temp):
    shutil.copytree(ruffle, temp / "ruffle")
    html = """<!doctype html><meta charset="utf-8">
<style>html,body { margin:0 } ruffle-player { display:block; width:%dpx; height:%dpx }</style>
<script>
window.RufflePlayer={config:{autoplay:"on",unmuteOverlay:"hidden",
  allowNetworking:"none",allowScriptAccess:false,openUrlMode:"deny"}};
</script><script src="/ruffle/ruffle.js"></script>
<body><script>
const player=window.RufflePlayer.newest().createPlayer();
document.body.appendChild(player);
window.measurements={};
window.ready=player.load("/hud.swf").then(() => {
  player.traceObserver=(text)=>{
    if(text.startsWith("RAIDENX_HUD,")) {
      const [_,tile,width]=text.split(",");
      const measurement=Number(width);
      if(Number.isFinite(measurement)) measurements[tile]=measurement;
    }
  };
});
</script>""" % (ATLAS_WIDTH, ATLAS_HEIGHT)
    (temp / "index.html").write_text(html, encoding="utf-8")
    handler = partial(QuietHandler, directory=temp)
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            with sync_playwright() as playwright:
                executable = {"executable_path": str(chrome)} if chrome else {}
                browser = playwright.chromium.launch(headless=True, **executable)
                page = browser.new_page(viewport={"width": ATLAS_WIDTH, "height": ATLAS_HEIGHT},
                                        device_scale_factor=1)
                url = f"http://127.0.0.1:{server.server_port}"
                page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(url + "/")
                           else route.abort())
                page.goto(url)
                page.evaluate("window.ready")
                page.wait_for_function("Object.keys(window.measurements).length === 20", timeout=12000)
                raw = temp / "glyphs.png"
                page.screenshot(path=raw)
                measurements = page.evaluate("window.measurements")
                browser.close()
        finally:
            server.shutdown()
            worker.join()
    return raw, measurements


def hud_manifest(measurements):
    return {
        "path": "gfx/hud-counter-font.png", "pixels_per_unit": SCALE,
        "tile_width": TILE_WIDTH, "tile_height": TILE_HEIGHT, "columns": COLUMNS,
        "origin_px": list(ORIGIN), "digit_order": DIGITS,
        "bombs": {
            "first_tile": 0,
            "advance_twips": [round(measurements[str(n)] * 20, 4) for n in range(10)],
            "number_twips": [931, 6079], "shadow_number_twips": [971, 6119], "scale_x": 1.0,
            "x_tile": 20, "shadow_x_tile": 21, "x_twips": [560, 6080], "shadow_x_twips": [600, 6120],
            "source_tags": [1533, 1527, 1536, 1529],
        },
        "lives": {
            "first_tile": 10,
            "advance_twips": [round(measurements[str(n)] * 20, 4) for n in range(10, 20)],
            "number_twips": [840, 6580], "shadow_number_twips": [880, 6620], "scale_x": 65797 / 65536,
            "x_tile": 20, "shadow_x_tile": 22, "x_twips": [560, 6579], "shadow_x_twips": [600, 6619],
            "source_tags": [1537, 1530, 1534, 1528],
        },
        "source_font": {"font_id": 61, "family": "_sans", "use_outlines": False,
                        "digit_height_twips": 300, "x_height_twips": 280,
                        "reference_renderer": "Ruffle device-font fallback", "embedded_shadow_font_id": 344},
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=PROJECT / "core" / "assets")
    options = parser.parse_args()
    with TemporaryDirectory(prefix="raidenx-hud-") as workspace:
        workspace = Path(workspace)
        make_specimen(options.swf, workspace / "hud.swf")
        raw, measurements = rasterize(options.ruffle_dir, options.chrome, workspace)
        with Image.open(raw) as screenshot:
            alpha = ImageOps.invert(screenshot.convert("RGB").getchannel("R"))
        for tile in range(len(TILES)):
            x = tile % COLUMNS * TILE_WIDTH
            y = tile // COLUMNS * TILE_HEIGHT
            if not alpha.crop((x, y, x + TILE_WIDTH, y + TILE_HEIGHT)).getbbox():
                raise ValueError(f"Ruffle glyph tile {tile} is empty")
        monochrome = Image.new("RGBA", alpha.size, "white")
        monochrome.putalpha(alpha)
        entry = hud_manifest(measurements)
        path = options.output / entry["path"]
        path.parent.mkdir(parents=True, exist_ok=True)
        monochrome.save(path, optimize=True)
        manifest = options.output / "asset-manifest.json"
        data = json.loads(manifest.read_text(encoding="utf-8"))
        data["hud_counter_font"] = entry
        draft = manifest.with_suffix(".json.hud-font")
        draft.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")
        draft.replace(manifest)
        print(f"Exported {len(TILES)} original HUD glyph tiles with Ruffle device-font advances.")


if __name__ == "__main__":
    main()
