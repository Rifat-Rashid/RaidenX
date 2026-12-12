"""Export the original ranked game-over artwork for native portrait rendering."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
from io import BytesIO
import json
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from PIL import Image

from prepare_assets import checked_call, placement, tagged, tags, visual_definitions
from prepare_start_screen import extend_galaxy, write_title_movie
from reference_stage1 import QuietHandler, root_tags


ROOT = Path(__file__).resolve().parents[1]
BACKGROUND = {1, 9, 14}
RETRY = {19}
LOGO = {38, 40, 41, 42, 43}
LABELS = {22, 35, 36, 44}
FADE_ALPHA = [1, 3, 5, 7, 10, 14, 18, 23, 28, 34, 41, 48, 56, 64, 73, 82,
              92, 102, 113, 125, 137, 150, 163, 177, 192, 207, 222, 238, 255]


def action_free_labels(definition):
    result = bytearray(definition[:4])
    for kind, data in tags(definition, 4):
        if kind == 26 and struct.unpack_from("<H", data, 1)[0] % 2:
            result.extend(tagged(kind, data))
        elif kind in (0, 1):
            result.extend(tagged(kind, data))
    return bytes(result)


def active_button(definition):
    idle = struct.pack("<BHH", 1, 1822, 2)
    active = struct.pack("<BHH", 14, 1823, 2)
    assert definition.count(idle) == definition.count(active) == 1
    return definition.replace(idle, b"\x0e" + idle[1:]).replace(active, b"\x01" + active[1:])


def ranking_placements(source, depths):
    return b"".join(tagged(kind, data) for frame, kind, data in root_tags(source)[1]
                    if frame == 395 and kind == 26 and struct.unpack_from("<H", data, 1)[0] in depths)


def ranking_art(source, definitions, ffdec, staging, name, depths, margin=0):
    display = ranking_placements(source, depths)
    if margin:
        alias = 60000
        definitions = [*definitions, (39, struct.pack("<HH", alias, 1) + display + tagged(1) + tagged(0))]
        display = placement(alias, 0, margin * 20)
    movie = staging / f"{name}.swf"
    output = staging / name
    write_title_movie(movie, definitions, display, 350 + 2 * margin)
    checked_call(ffdec + ["-zoom", "2", "-export", "frame", str(output), str(movie)])
    with Image.open(output / "1.png") as art:
        return art.convert("RGBA")

def ranking_labels(source, definitions, staging, ruffle_dir, chrome):
    """Render the original device fonts and HTML on a transparent stage."""
    from playwright.sync_api import sync_playwright

    content = staging / "ranking-labels"
    content.mkdir()
    shutil.copytree(ruffle_dir, content / "ruffle", ignore=shutil.ignore_patterns("*.map"))
    labels = [(kind, action_free_labels(data) if kind == 39 and data[:2] == struct.pack("<H", 1837) else data)
              for kind, data in definitions]
    write_title_movie(content / "labels.swf", labels, ranking_placements(source, LABELS), 350)
    (content / "index.html").write_text("""<!doctype html><meta charset="utf-8">
<style>html,body{margin:0;background:transparent}ruffle-player{display:block;width:600px;height:700px}</style>
<script>window.RufflePlayer={config:{autoplay:"on",unmuteOverlay:"hidden",wmode:"transparent",
  allowNetworking:"none",allowScriptAccess:false,openUrlMode:"deny"}};</script>
<script src="/ruffle/ruffle.js"></script><body><script>
const player=window.RufflePlayer.newest().createPlayer();
document.body.appendChild(player);
window.ready=player.load("/labels.swf").then(() =>
  new Promise(resolve => requestAnimationFrame(() => requestAnimationFrame(resolve))));
</script>""", encoding="utf-8")
    handler = partial(QuietHandler, directory=content)
    with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
        worker = Thread(target=server.serve_forever, daemon=True)
        worker.start()
        try:
            with sync_playwright() as playwright:
                executable = {"executable_path": str(chrome)} if chrome else {}
                browser = playwright.chromium.launch(headless=True, **executable)
                page = browser.new_page(viewport={"width": 600, "height": 700})
                url = f"http://127.0.0.1:{server.server_port}"
                page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(url + "/")
                           else route.abort())
                page.goto(url)
                page.evaluate("window.ready")
                for _ in range(12):
                    image = Image.open(BytesIO(page.screenshot(omit_background=True))).convert("RGBA")
                    if image.getbbox() is not None and image.getpixel((0, 0))[3] == 0:
                        browser.close()
                        return image
                    page.wait_for_timeout(100)
                browser.close()
        finally:
            server.shutdown()
            worker.join()
    raise ValueError("The ranking labels did not render on a transparent stage")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ffmpeg", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=ROOT / "core/assets")
    options = parser.parse_args()
    source = ROOT / "r.swf"
    assets = options.output.resolve()
    (assets / "gfx").mkdir(parents=True, exist_ok=True)
    (assets / "audio").mkdir(parents=True, exist_ok=True)
    ffdec = ["java", "-jar", str(options.ffdec_jar)]
    definitions = visual_definitions(source.read_bytes())
    announcement = "gfx/game-over-announcement.png"
    backdrop = "gfx/game-over-ranking-backdrop.png"
    foreground = "gfx/game-over-ranking-foreground.png"
    idle = "gfx/game-over-retry-idle.png"
    active = "gfx/game-over-retry-active.png"
    with tempfile.TemporaryDirectory(prefix="raidenx-game-over-art-") as temporary:
        staging = Path(temporary)
        picture = staging / "announcement"
        checked_call(ffdec + ["-zoom", "2", "-selectid", "1623", "-select", "1623:6",
                              "-export", "sprite", str(picture), str(source)])
        with Image.open(picture / "DefineSprite_1623" / "6.png") as art:
            width, height = art.size
            dimmer = (0, 0, 0, 128)
            edges = ((0, 0, width, 1), (0, height - 1, width, height),
                     (0, 0, 1, height), (width - 1, 0, width, height))
            if art.size != (600, 700) or any(set(art.crop(edge).getdata()) != {dimmer} for edge in edges):
                raise ValueError("The original Game Over announcement no longer has a uniform dimmer at its edges")
            art.save(assets / announcement, optimize=True)
        art = ranking_art(source, definitions, ffdec, staging, "sky", BACKGROUND, 160)
        extend_galaxy(art).save(assets / backdrop, optimize=True)
        art = ranking_art(source, definitions, ffdec, staging, "ui", LOGO)
        art.alpha_composite(ranking_labels(source, definitions, staging, options.ruffle_dir, options.chrome))
        art.save(assets / foreground, optimize=True)
        button_idle = ranking_art(source, definitions, ffdec, staging, "idle", RETRY)
        highlight = [(kind, active_button(data) if kind == 34 and data[:2] == struct.pack("<H", 1824)
                      else data) for kind, data in definitions]
        button_active = ranking_art(source, highlight, ffdec, staging, "active", RETRY)
        boxes = [art.getchannel("A").getbbox() for art in (button_idle, button_active)]
        x, y = [min(box[index] for box in boxes) for index in (0, 1)]
        right, bottom = [max(box[index] for box in boxes) for index in (2, 3)]
        button_idle.crop((x, y, right, bottom)).save(assets / idle, optimize=True)
        button_active.crop((x, y, right, bottom)).save(assets / active, optimize=True)
    cue = "audio/game-over-cue.wav"
    subprocess.run([str(options.ffmpeg), "-hide_banner", "-loglevel", "error", "-y", "-i",
                    ROOT / "reverse_engineering/resources/sounds/1622.flv", "-c:a", "pcm_s16le", assets / cue],
                   check=True)
    manifest = {
        "source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
        "announcement_path": announcement, "announcement_dimmer_alpha": dimmer[3], "ranking_backdrop_path": backdrop,
        "ranking_foreground_path": foreground, "cue_path": cue,
        "retry": {"idle_path": idle, "active_path": active,
                  "rect": [x / 2, y / 2, (right - x) / 2, (bottom - y) / 2],
                  "hit_rect": [59.4284, 288.0652, 181.7432, 23.4696]},
        "stats": {"right_x": 266, "first_center_y": 155, "row_spacing": 20},
        "announcement_tick": 91, "fade_start_tick": 241, "ranking_tick": 270, "fade_alpha_255": FADE_ALPHA,
    }
    (assets / "game-over-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Installed announcement, ranked result screen and both original retry states")


if __name__ == "__main__":
    main()
