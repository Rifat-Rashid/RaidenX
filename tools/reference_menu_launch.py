"""Trace the menu-to-stage transition and its nested artwork in Ruffle."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread
import zlib

from playwright.sync_api import TimeoutError as PlaywrightTimeout, sync_playwright

import reference_stage1 as reference
from prepare_assets import tagged, tags


FIELDS = ("tick", "root_frame", "level", "score", "scenery", "confirm", "mosaic", "wait", "pause", "pause_menu", "doors")
PROBE = """
if(__menuLaunch == undefined)
{
   var save = SharedObject.getLocal("01RAIDE3NX445E27BY74GO0GLEY16ID04");
   save.data.idname = "TRACE";
   save.data.missionno = 1;
   save.data.levelno = 2;
   save.data.dif = 1;
   save.data.score = 900;
   save.data.bbno = 3;
   save.data.fairyno = 0;
   save.data.gvc = 1;
   save.data.gls = 0;
   save.data.gps = 0;
   save.data.mnc = 0;
   save.data.mhm = 0;
   save.data.credit = 15;
   save.data.life = 2;
   save.data.busedno = 0;
   save.data.itemno = 0;
   save.flush();
   var observer = _root.createEmptyMovieClip("__menuLaunch",1048000);
   observer.tick = 0;
   observer.onEnterFrame = function()
   {
      var game = _root;
      var row = [this.tick,game._currentframe,game.levelno,game.score,
         game.ia._currentframe,game.fixtureConfirm._currentframe,game.fixtureMosaic._currentframe,game.sc,
         game.pause,game.pausectrl.fixtureMenu._currentframe,game.fixtureDoors._currentframe];
      trace("RAIDENX_PROBE," + row.join(","));
      this.tick++;
   };
}
"""


def instrument(source, target, ffdec, work):
    fragment = Path("frame_351/DoAction.as")
    exported = reference.ROOT / "reverse_engineering/actionscript/scripts" / fragment
    destination = work / "export/scripts" / fragment
    destination.parent.mkdir(parents=True)
    destination.write_text(PROBE + exported.read_text(encoding="utf-8"), encoding="utf-8")
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(),
                    target, work / "export"], check=True)
    header, source_tags = reference.root_tags(source)
    modified_header, modified_tags = reference.root_tags(target)
    changed = [(frame, kind) for (frame, kind, data), actual in zip(source_tags, modified_tags)
               if (frame, kind, data) != actual]
    if header != modified_header or len(source_tags) != len(modified_tags) or changed != [(351, 12)]:
        raise ValueError(f"Unexpected fixture changes: {changed}")
    # These original instances have known, fixed depths and no name record.
    placements = {(355, 343): b"fixtureConfirm", (359, 392): b"fixtureMosaic", (368, 1614): b"fixtureDoors"}
    body = bytearray(modified_header[1:])
    for frame, kind, data in modified_tags:
        if kind == 26:
            depth, = struct.unpack_from("<H", data, 1)
            name = placements.get((frame, depth))
            if name is not None:
                data = named_placement(data, name)
        elif kind == 39 and data[:2] == struct.pack("<H", 1614):
            controller = bytearray(data[:4])
            for tag, part in tags(data, 4):
                if tag == 26 and struct.unpack_from("<HH", part, 1) == (2, 1613):
                    registration = bytes.fromhex("9602004d061b4b85cf000500")
                    if not part.startswith(registration):
                        raise ValueError("Missing source pause-menu matrix")
                    offset = len(registration)
                    part = bytes([part[0] | 0x20]) + part[1:offset] + b"fixtureMenu\0" + part[offset:]
                controller.extend(tagged(tag, part))
            data = bytes(controller)
        body.extend(tagged(kind, data))
    target.write_bytes(b"CWS" + modified_header[:1] + struct.pack("<I", len(body) + 8) + zlib.compress(body))


def named_placement(data, name):
    if data[0] & 0xE0:
        raise ValueError(f"Expected unnamed placement with no clip actions: {data[0]:#x}")
    return bytes([data[0] | 0x20]) + data[1:] + name + b"\0"


def wait_latest(page, expression, timeout=15000):
    try:
        page.wait_for_function("() => { const row=window.stageTrace.at(-1); return row && (" + expression + "); }",
                               timeout=timeout)
    except PlaywrightTimeout:
        print(f"Timed out on {expression}. Last row: {page.evaluate('window.stageTrace.at(-1)')}", flush=True)
        print(page.evaluate("Array.from(new Set(window.stageTrace.map(row => row[1])))"), flush=True)
        raise


def capture(page, origin, load_stage):
    page.route("**/*", lambda route: route.continue_()
               if route.request.url.startswith(origin + "/") else route.abort())
    page.goto(origin)
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(800)
    page.mouse.click(300, 590)
    wait_latest(page, "row[1] === 353 || row[1] === 354")
    page.wait_for_timeout(150)
    if load_stage:
        press(page, "ArrowDown")
        press(page, "Enter")
    press(page, "Enter")
    wait_latest(page, "row[1] === " + ("372" if load_stage else "369"))
    if load_stage:
        page.wait_for_timeout(3800)
        press(page, "Enter")
        wait_latest(page, "row[9] === 1")
        press(page, "ArrowDown")
        press(page, "ArrowDown")
        press(page, "Enter")
        wait_latest(page, "row[9] === 41")
        press(page, "ArrowUp")
        press(page, "Enter")
        wait_latest(page, "row[1] === 369 && row[3] === 0")
    return page.evaluate("window.stageTrace")


def press(page, key):
    reference.tap_key(page, key)
    page.wait_for_timeout(100)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=reference.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path,
                        default=reference.ROOT / "reverse_engineering/reference/menu-fidelity/launch-trace.json")
    options = parser.parse_args()
    with TemporaryDirectory(prefix="raidenx-menu-launch-") as temporary:
        work = Path(temporary)
        served = work / "served"
        served.mkdir()
        instrument(options.swf, served / "reference.swf", options.ffdec_jar, work)
        shutil.copytree(options.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(reference.HTML, encoding="utf-8")
        handler = partial(reference.QuietHandler, directory=served)
        with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as browser:
                    chromium = browser.chromium.launch(
                        executable_path=str(options.chrome) if options.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"],
                    )
                    traces = {}
                    for name, load in (("new-game", False), ("load-and-restart", True)):
                        print(f"Observing {name}", flush=True)
                        page = chromium.new_page(viewport={"width": 600, "height": 700})
                        rows = capture(page, origin, load)
                        last_launch = -10
                        traces[name] = []
                        for row in rows:
                            if 355 <= row[1] <= 368:
                                last_launch = row[0]
                            if row[0] <= last_launch + 2:
                                traces[name].append(row)
                        page.close()
                    data = {"source_sha256": hashlib.sha256(options.swf.read_bytes()).hexdigest(),
                            "ruffle": json.loads((options.ruffle_dir / "package.json").read_text())["version"],
                            "chromium": chromium.version, "fields": FIELDS, "trace": traces}
                    options.output.write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8")
            finally:
                server.shutdown()
                thread.join()
    print(f"Captured launch paths in {options.output}")


if __name__ == "__main__":
    main()
