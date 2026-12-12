"""Witness weapon pickup and score transitions in a temporary copy of the original SWF."""

import argparse
from functools import partial
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as ref


FIELDS = ("fixture", "vulcan", "laser", "plasma", "nuclear", "homing", "bombs", "items", "score")
CASES = (
    "Primary pickup with Vulcan 1", "Primary pickup with Vulcan 3", "Primary pickup with Laser 4",
    "Primary pickup with Vulcan 8", "Missile pickup with Vulcan 1", "Missile pickup with Homing 2 and Plasma 5",
    "Missile pickup with Homing 3 and Plasma 5", "Missile pickup with Nuclear 4 and Plasma 5",
    "Bomb stock pickup", "Full power with Vulcan 1 and Nuclear 1",
)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--swf", type=Path, default=ref.ROOT / "r.swf")
    parser.add_argument("--output", type=Path, default=ref.ROOT / "reverse_engineering/reference/weapon-pickups")
    options = parser.parse_args()
    options.output.mkdir(parents=True, exist_ok=True)
    ref.PROBE = Path(__file__).with_name("weapon_probe.as")
    with tempfile.TemporaryDirectory(prefix="raidenx-weapon-") as temporary:
        directory = Path(temporary)
        ref.instrument_swf(options.swf, directory / "reference.swf", options.ffdec_jar, directory)
        shutil.copytree(options.ruffle_dir, directory / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (directory / "index.html").write_text(ref.HTML, encoding="utf-8")
        handler = partial(ref.QuietHandler, directory=directory)
        with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
            Thread(target=server.serve_forever, daemon=True).start()
            origin = f"http://127.0.0.1:{server.server_port}"
            with sync_playwright() as playwright:
                chrome = str(options.chrome) if options.chrome else None
                browser = playwright.chromium.launch(executable_path=chrome, args=["--mute-audio"])
                page = browser.new_page(viewport={"width": 600, "height": 700})
                page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(origin + "/") else route.abort())
                page.goto(origin)
                page.evaluate("window.loadPromise")
                ref.enter_main_menu(page, options.output)
                ref.tap_key(page, "Enter")
                page.keyboard.down("g")
                try:
                    page.wait_for_function("count => window.stageTrace.length === count", arg=len(CASES), timeout=16000)
                finally:
                    page.keyboard.up("g")
                    rows = page.evaluate("window.stageTrace")
                    results = [dict(description=CASES[int(row[0])], **dict(zip(FIELDS, row))) for row in rows]
                    (options.output / "trace.json").write_text(json.dumps(results, indent=2) + "\n", encoding="utf-8")
                    page.screenshot(path=str(options.output / "last-fixture.png"))
                    browser.close()
                    server.shutdown()
    print(json.dumps(results, indent=2))


if __name__ == "__main__":
    main()
