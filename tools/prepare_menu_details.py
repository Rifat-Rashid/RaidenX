"""Export the original results heading and glyphs used by the live menus."""

import argparse
from functools import partial
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
import sys
from tempfile import TemporaryDirectory
from threading import Thread

from PIL import Image, ImageOps
from playwright.sync_api import sync_playwright

from prepare_assets import PROJECT, checked_call, pack_bits, rectangle, render_source_movie, tagged, tags, visual_definitions, visual_frame
from prepare_hud_counter_font import QuietHandler, named_placement, text_width_trace
from reference_stage1 import root_tags

sys.path.insert(0, str(PROJECT / "reverse_engineering" / "staging" / "menu"))
from extract import OPTION_STATES, export_ui, registered, root_placements
from secondary_menus import PAUSE_FRAMES, SAVE_FRAMES


SCALE = 4
TILE = 112
COLUMNS = 16
GLYPHS = " ABCDEFGHIJKLMNOPQRSTUVWXYZ0123456789-!pts."
TEXT_SOURCES = {"load": 1247, "small": 359, "information": 1584, "initials": 534, "ending": 1745}


class Bits:
    def __init__(self, data):
        self.bits = "".join(f"{value:08b}" for value in data)
        self.offset = 0

    def get(self, size, signed=False):
        if not size:
            return 0
        chars = self.bits[self.offset:self.offset + size]
        self.offset += size
        value = int(chars, 2)
        return value - (1 << size) if signed and chars[0] == "1" else value


def matrix(data):
    bits = Bits(data)
    scale = (1.0, 1.0)
    if bits.get(1):
        size = bits.get(5)
        scale = (bits.get(size, True) / 65536, bits.get(size, True) / 65536)
    if bits.get(1):
        size = bits.get(5)
        skew = (bits.get(size, True), bits.get(size, True))
        if any(skew):
            raise ValueError("Unexpected rotation in the menu fields")
    size = bits.get(5)
    return (*(bits.get(size, True) / 20 for _ in range(2)), *scale)


def text_bounds(definition):
    bits = Bits(definition[2:20])
    size = bits.get(5)
    return [bits.get(size, True) / 20 for _ in range(4)]


def placements(definition, last_frame, selected_depths=None):
    frame = 1
    display = {}
    for kind, data in tags(definition, 4):
        if kind == 1:
            if frame == last_frame:
                return display
            frame += 1
        elif kind == 26:
            flags, depth = struct.unpack_from("<BH", data)
            if selected_depths is not None and depth not in selected_depths:
                continue
            symbol, transform = display.get(depth, (None, (0, 0, 1, 1)))
            offset = 3
            if flags & 2:
                symbol, = struct.unpack_from("<H", data, offset)
                offset += 2
            if flags & 4:
                transform = matrix(data[offset:])
            display[depth] = (symbol, transform)
        elif kind == 28:
            display.pop(struct.unpack_from("<H", data)[0], None)
    raise ValueError(f"Timeline ends before frame {last_frame}")


def heading(definitions, lookup, ffdec, staging, output):
    paintings = []
    for stage in range(1, 9):
        label = 59000 + stage
        panel = 59010 + stage
        alias = visual_frame(lookup[333], stage + 1, label)
        art, = [data for kind, data in tags(alias) if kind == 39]
        definitions.append((39, art))
        alias = visual_frame(lookup[541], 228, panel, {4, 8})
        art, = [data for kind, data in tags(alias) if kind == 39]
        original = struct.pack("<H", 333)
        overlay = bytearray(art[:4])
        for kind, data in tags(art, 4):
            if kind == 26 and data[0] & 2 and data[3:5] == original:
                data = data[:3] + struct.pack("<H", label) + data[5:]
            overlay.extend(tagged(kind, data))
        definitions.append((39, bytes(overlay)))
        paintings.append((panel, 1, 0, 0))
    movie = staging / "stage-headings.swf"
    frames = staging / "stage-headings"
    render_source_movie(definitions, paintings, movie, width=300, height=350, origin=(300, 350))
    checked_call(ffdec + ["-zoom", "2", "-export", "frame", str(frames), str(movie)])
    icons = [Image.open(frames / f"{stage}.png").convert("RGBA") for stage in range(1, 9)]
    bounds = [icon.getbbox() for icon in icons]
    region = tuple((min if i < 2 else max)(box[i] for box in bounds) for i in range(4))
    w, h = region[2] - region[0], region[3] - region[1]
    atlas = Image.new("RGBA", (w, h * 8))
    for index, icon in enumerate(icons):
        atlas.paste(icon.crop(region), (0, index * h))
    path = "gfx/stage-clear-headings.png"
    atlas.save(output / path, optimize=True)
    return {"path": path, "rect": [region[0] / 2, region[1] / 2, w / 2, h / 2]}


def selection_glint(definitions, lookup, ffdec, staging, output):
    movie = staging / "selection-glint.swf"
    frames = staging / "selection-glint"
    source_frames = (1, 46, 50, 62, 66)
    render_source_movie(definitions, [(375, frame, 0, 0) for frame in source_frames], movie)
    checked_call(ffdec + ["-zoom", "2", "-export", "frame", str(frames), str(movie)])
    images = [Image.open(frames / f"{i}.png").convert("RGBA") for i in range(1, 6)]
    if images[1].tobytes() != images[3].tobytes() or images[2].tobytes() != images[4].tobytes():
        raise ValueError("Unexpected visual state in the source glint")
    art = []
    for i, image in enumerate(images[:3], 1):
        if image.getbbox() is None:
            art.append(None)
            continue
        path = f"gfx/menu-selection-glint-{i}.png"
        art.append({"path": path, **registered(frames / f"{i}.png", output / path)})
    if all(frame is None for frame in art):
        raise ValueError("Missing selection artwork")

    glints = {}
    for name, sprite, options in (("main", 1289, OPTION_STATES), ("pause", 1613, PAUSE_FRAMES),
                                  ("save", 540, SAVE_FRAMES)):
        glints[name] = {}
        for frame in options:
            for symbol, (x, y, sx, sy) in placements(lookup[sprite], frame).values():
                if symbol == 375:
                    assert (sx, sy) == (1.0, 1.0)
                    glints[name][frame] = [x, y]
    return {"frames": art, "starts": source_frames, "map": [0, 1, 2, 1, 2], "duration": 66, "origins": glints}


def clone_text(source, identifier, char):
    rect_bytes = (5 + 4 * (source[2] >> 3) + 7) // 8
    offset = 2 + rect_bytes
    # The source fields have font, RGBA color, and a nine-byte layout.
    fixed = source[offset:offset + 10]
    assert fixed[:2] == b"\x8d\x30" or fixed[:2] == b"\x8d\x31"
    bounds = rectangle(34 * 20, 26 * 20)
    layout = b"\0" * 9
    return struct.pack("<H", identifier) + bounds + fixed[:6] + b"\0\0\0\xff" + layout + b"\0" + char.encode("ascii") + b"\0"


def glyph_movie(definitions, lookup, destination, width, height):
    body = bytearray(rectangle(width * 20 // SCALE, height * 20 // SCALE))
    body.extend(struct.pack("<HH", 60 * 256, 2))
    body.extend(tagged(9, b"\xff\xff\xff"))
    for kind, payload in definitions:
        if kind in (10, 48, 75):
            body.extend(tagged(kind, payload))
    for bank, source in enumerate(TEXT_SOURCES.values()):
        for index, char in enumerate(GLYPHS):
            tile = bank * len(GLYPHS) + index
            identifier = 55000 + tile
            body.extend(tagged(37, clone_text(lookup[source], identifier, char)))
            x, y = tile % COLUMNS * TILE, tile // COLUMNS * TILE
            body.extend(named_placement(identifier, tile + 1, f"glyph{tile}", x, y))
    body.extend(tagged(1))
    body.extend(tagged(12, b"".join(text_width_trace(tile) for tile in range(len(TEXT_SOURCES) * len(GLYPHS))) + b"\0"))
    body.extend(tagged(1))
    body.extend(tagged(0))
    destination.write_bytes(b"FWS\x06" + struct.pack("<I", len(body) + 8) + body)


def rasterize(staging, ruffle, chrome, width, height):
    shutil.copytree(ruffle, staging / "ruffle")
    (staging / "index.html").write_text(f"""<!doctype html><meta charset="utf-8">
<style>html,body {{ margin:0 }} ruffle-player {{ display:block; width:{width}px; height:{height}px }}</style>
<script>window.RufflePlayer={{config:{{autoplay:"on",unmuteOverlay:"hidden",
  allowNetworking:"none",allowScriptAccess:false,openUrlMode:"deny"}}}};</script>
<script src="/ruffle/ruffle.js"></script><body><script>
const player=window.RufflePlayer.newest().createPlayer();
document.body.appendChild(player);
window.widths={{}};
window.ready=player.load("/glyphs.swf").then(() => {{
  player.traceObserver=(text)=>{{
    if(text.startsWith("RAIDENX_HUD,")) {{
      const [_,tile,width]=text.split(",");
      const measurement=Number(width);
      if(Number.isFinite(measurement)) widths[tile]=measurement;
    }}
  }};
}});
</script>""", encoding="utf-8")
    handler = partial(QuietHandler, directory=staging)
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            with sync_playwright() as playwright:
                browser = playwright.chromium.launch(headless=True, executable_path=str(chrome))
                page = browser.new_page(viewport={"width": width, "height": height}, device_scale_factor=1)
                url = f"http://127.0.0.1:{server.server_port}"
                page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(url + "/") else route.abort())
                page.goto(url)
                page.evaluate("window.ready")
                count = len(TEXT_SOURCES) * len(GLYPHS)
                page.wait_for_function(f"Object.keys(window.widths).length === {count}", timeout=12000)
                path = staging / "glyphs.png"
                page.screenshot(path=path)
                widths = page.evaluate("window.widths")
                browser.close()
        finally:
            server.shutdown()
            worker.join()
    return Image.open(path), widths


def font_atlas(staging, output, lookup, definitions, options):
    width, height = COLUMNS * TILE, (len(TEXT_SOURCES) * len(GLYPHS) + COLUMNS - 1) // COLUMNS * TILE
    glyph_movie(definitions, lookup, staging / "glyphs.swf", width, height)
    frame, widths = rasterize(staging, options.ruffle_dir, options.chrome, width, height)
    alpha = ImageOps.invert(frame.convert("L"))
    path = "gfx/menu-field-font.png"
    atlas = Image.new("RGBA", frame.size, (255, 255, 255))
    atlas.putalpha(alpha)
    atlas.save(output / path, optimize=True)
    banks = {bank: [widths[str(index * len(GLYPHS) + i)] for i in range(len(GLYPHS))]
             for index, bank in enumerate(TEXT_SOURCES)}
    return {"path": path, "scale": SCALE, "tile": TILE, "columns": COLUMNS, "glyphs": GLYPHS, "banks": banks}


def fields(lookup, swf_path):
    def field(symbol, transform, parent, anchor="left"):
        x, y, sx, sy = transform
        x0, x1, y0, _ = text_bounds(lookup[symbol])
        anchor_x = {"left": x0, "right": x1, "center": (x0 + x1) / 2}[anchor]
        return [round(parent[0] + x + sx * anchor_x, 6), round(parent[1] + y + sy * y0, 6), sx, sy]

    def rows(sprite, frame, parent, foreground, shadow=None, anchor="left"):
        display = placements(lookup[sprite], frame)
        return [{name: field(*display[depth], parent, anchor)
                 for name, depth in (("ink", foreground[i]), ("shadow", shadow[i]))}
                if shadow else {"ink": field(*display[foreground[i]], parent, anchor)} for i in range(len(foreground))]

    ranking = next(data for frame, kind, data in root_tags(swf_path)[1]
                   if frame == 395 and kind == 26 and int.from_bytes(data[3:5], "little") == 1837)
    result = rows(541, 228, (300, 350), [19, 20, 21, 18], [15, 16, 17, 14], "right")
    letter = placements(lookup[538], 2)
    letter_positions = placements(lookup[540], 17)
    initial_parents = [(154.1 + letter_positions[depth][1][0], 261.35 + letter_positions[depth][1][1])
                       for depth in (12, 19, 26, 33, 40)]
    ending_origin = placements(lookup[1819], 410, {1267})[1267][1][:2]
    return {
        "load": rows(1289, 34, (155.4, 309.2), [16, 14, 12, 21, 18], [5, 3, 1, 10, 7]),
        "save": rows(540, 5, (154.1, 261.35), [12, 14, 16, 18, 20], [1, 3, 5, 7, 9]),
        "information": rows(1613, 33, (155.6, 148.7), [10, 9, 8, 7], [5, 4, 3, 2]),
        "results": result,
        "ranking": rows(1837, 1, matrix(ranking[5:])[:2], [2, 4, 6, 8, 10, 12], anchor="right"),
        "ending_bonus": rows(1748, 16, ending_origin, [4], [2], "center")[0],
        "initials": [{"ink": field(*letter[2], parent, "center"), "shadow": field(*letter[1], parent, "center")}
                     for parent in initial_parents],
    }


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path, required=True)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--refresh-menu-options", action="store_true")
    options = parser.parse_args()
    definitions = visual_definitions(options.swf.read_bytes())
    lookup = {int.from_bytes(data[:2], "little"): data for _, data in definitions}
    with TemporaryDirectory(prefix="raidenx-menu-details-") as temporary:
        staging = Path(temporary)
        ffdec = ["java", "-jar", str(options.ffdec)]
        atlas = font_atlas(staging, options.output, lookup, definitions, options)
        headings = heading(definitions, lookup, ffdec, staging, options.output)
        glint = selection_glint(definitions, lookup, ffdec, staging, options.output)
        if options.refresh_menu_options:
            manifest_path = options.output / "menu-animation-manifest.json"
            manifest = json.loads(manifest_path.read_text(encoding="utf-8"))
            _, states, _ = export_ui(ffdec, definitions, root_placements(options.swf.read_bytes()),
                                     staging, options.output)
            manifest["options"] = states
            manifest_path.write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    manifest = {"fonts": atlas, "headings": headings, "fields": fields(lookup, options.swf), "glint": glint}
    (options.output / "menu-detail-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
