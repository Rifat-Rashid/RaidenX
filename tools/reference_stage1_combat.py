"""Capture the natural opening battle with a read-only observer in the temporary SWF."""

import hashlib
import json
from functools import partial
from http.server import ThreadingHTTPServer
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base


def instrument_vulcan(swf, target, ffdec_jar, scratch):
    """Temporarily trace controller decisions in addition to the root observer."""
    scripts = scratch / "export/scripts"
    root = scripts / "frame_369/DoAction.as"
    fire = scripts / "DefineSprite_1485/frame_1/DoAction.as"
    for source, action in ((base.PROBE, root),
                           (Path(__file__).with_name("reference_stage1_vulcan_trace.as"), fire)):
        action.parent.mkdir(parents=True, exist_ok=True)
        shutil.copyfile(source, action)
    subprocess.run(["java", "-jar", ffdec_jar.resolve(), "-importScript",
                    swf.resolve(), target, scripts.parent], check=True)
    source_header, original = base.root_tags(swf)
    final_header, modified = base.root_tags(target)
    if source_header != final_header or len(original) != len(modified):
        raise ValueError("The probe unexpectedly changed the source header or root tag count")
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(original, modified)
               if (frame, tag, data) != after]
    if len(changes) != 2 or sum(tag == 39 and sprite == 1485 for _, tag, sprite in changes) != 1 \
            or (369, 12, None) not in changes:
        raise ValueError(f"Unexpected root tags changed by the probe: {changes}")


def capture(page, ticks):
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(900)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10300)
    base.tap_key(page, "Enter")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= 218")
    page.keyboard.down("z")
    base.wait_for_state(page, "row[0] === 0 && row[4] === 16")
    # Hold the original fire input through the first credit loss and respawn.
    if ticks is None:
        base.wait_for_state(page, "row[0] === 0 && row[9] < 15", timeout=70000)
        ticks = page.evaluate("window.stageTrace.findLast(row => row[0] === 0)[1]") + 20
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=ticks, timeout=70000)
    page.keyboard.up("z")


def main():
    import argparse

    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--ticks", type=int, help="Stop on this tick instead of waiting through the first respawn")
    parser.add_argument("--observe-firing", action="store_true", help="Also sample sprite 1485 shot decisions")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    base.PROBE = Path(__file__).with_name("reference_stage1_combat_probe.as")
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-combat-") as name:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        if args.observe_firing:
            instrument_vulcan(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        else:
            base.instrument_swf(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    try:
                        capture(page, args.ticks)
                    finally:
                        observed = page.evaluate("window.stageTrace")
                        (args.output / "trace.json").write_text(
                            json.dumps({"source_sha256": digest, "browser": browser.version,
                                "ruffle": json.loads((args.ruffle_dir / "package.json").read_text())["version"],
                                "kinds": [
                                    "state, tick, 0, wave, mask, ship_x, ship_y, score, bombs, credits, ship_frame, dd, primary, pause, background_y, bombs_used, items, ship_left, ship_top, ship_right, ship_bottom, vulcan_level_frame, vulcan_controller_frame",
                                    "enemy, tick, enemy_name_suffix, origin_x, origin_y, aim_x, aim_y, outside_frame, pose_frame, hp, gone, art_rotation, art_left, art_top, art_right, art_bottom, body_left, body_top, body_right, body_bottom, depth",
                                    "shot, tick, slot, slot_frame, shot_x, shot_y, shot_frame, left, top, right, bottom",
                                    "enemy shot near ship row, tick, shot_name_suffix, origin_x, origin_y, rotation, frame, left, top, right, bottom, overlaps_ship",
                                    "fire decision, tick, 0, slot1_currentframe, slot2_currentframe, slot3_currentframe; additional row with chosen slot if any"
                                ], "trace": observed}, separators=(",", ":")) + "\n", encoding="utf-8")
                        page.screenshot(path=args.output / "last-screen.png")
                        browser.close()
            finally:
                server.shutdown()
                worker.join()
    print(f"Captured {len(observed)} rows from native Stage 1 inputs into {args.output}")


if __name__ == "__main__":
    main()
