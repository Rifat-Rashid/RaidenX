"""Capture Basalt City's authored box hit and delayed medal award in Ruffle."""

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

from playwright.sync_api import sync_playwright

import reference_stage1 as base


SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
FIELDS = {
    0: ("kind", "tick", "bomb_frame", "box_health_frame", "score", "box_cached_x", "box_cached_y"),
    1: ("kind", "tick", "bomb_frame", "box_health_frame", "score", "box_cached_x", "box_cached_y"),
    2: ("kind", "tick", "bomb_frame", "box_health_frame", "score", "medal_x", "medal_y"),
}

ROOT_PROBE = """
var probe = _root.createEmptyMovieClip("__basaltBox", 1048000);
probe.tick = 0;
probe.emit = function(kind, coordinates)
{
   trace("RAIDENX_PROBE," + [kind,this.tick,_root.b1._currentframe,this.box.fly._currentframe,
      _root.score].concat(coordinates).join(","));
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe == 369 && game.ctrl == 1 && Key.isDown(49))
   {
      game.gotoAndStop("lev2");
      return;
   }
   if(game._currentframe != 372 || game.lv1._currentframe < 2) return;
   if(this.boxName == undefined && game.ctrl == 1)
   {
      this.tankName = "en" + (game.id + 1);
      this.boxName = "en" + (game.id + 2);
      game.lv1.gotoAndStop(47);
   }
   if(this.box == undefined)
   {
      this.box = game.lv1.grn[this.boxName];
      var tank = game.lv1.grn[this.tankName];
      if(tank != undefined) tank.removeMovieClip();
   }
   this.emit(0, [this.box.xp,this.box.yp]);
   this.tick++;
};
"""


def instrument(source, target, ffdec, directory):
    export = directory / "export/scripts"

    def append(path, extra):
        destination = export / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text((SOURCE / path).read_text(encoding="utf-8") + extra, encoding="utf-8")

    append("frame_369/DoAction.as", ROOT_PROBE)
    path = "DefineSprite_145/frame_1/DoAction.as"
    trigger = "      if(hitTest(_loc1_.b1) || hitTest(_loc1_.b2) || hitTest(_loc1_.b3))\n      {"
    action = (SOURCE / path).read_text(encoding="utf-8")
    if action.count(trigger) != 1:
        raise ValueError("Expected the original box's combined bomb contact")
    file = export / path
    file.parent.mkdir(parents=True, exist_ok=True)
    file.write_text(action.replace(trigger, trigger + """
         var probe = _root.__basaltBox;
         if(probe.box == _loc2_._parent._parent && !probe.hit)
         {
            probe.hit = true;
            probe.emit(1, [probe.box.xp,probe.box.yp]);
         }"""), encoding="utf-8")
    append("DefineSprite_148/frame_2/DoAction.as", """
var probe = _root.__basaltBox;
if(probe.box == _parent)
{
   var medal = _root.debris["medal" + _root.id];
   probe.emit(2, [medal._x,medal._y]);
}
""")
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent],
                   check=True)
    header, tags = base.root_tags(source)
    patched_header, patched_tags = base.root_tags(target)
    changes = {(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(tags, patched_tags, strict=True) if (frame, tag, data) != after}
    if header != patched_header or changes != {(369, 12, None), (3, 39, 145), (3, 39, 148)}:
        raise ValueError(f"Unexpected changes to instrumented SWF: {changes}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    source = base.ROOT / "r.swf"
    with TemporaryDirectory(prefix="raidenx-basalt-box-") as temporary:
        work = Path(temporary)
        served = work / "served"
        served.mkdir()
        instrument(source, served / "reference.swf", args.ffdec_jar, work)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                                                         args=["--mute-audio"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    page.evaluate("window.loadPromise")
                    page.wait_for_timeout(900)
                    page.mouse.click(300, 590)
                    page.wait_for_timeout(10300)
                    base.tap_key(page, "Enter")
                    page.keyboard.down("Digit1")
                    base.wait_for_state(page, "row[0] === 0 && row[3] === 1 && row[5] === 16")
                    page.keyboard.up("Digit1")
                    base.tap_key(page, "x")
                    base.wait_for_state(page, "row[0] === 2")
                    rows = page.evaluate("window.stageTrace")
                    browser.close()
            finally:
                server.shutdown()
                thread.join()
    hit, = [row for row in rows if row[0] == 1]
    award, = [row for row in rows if row[0] == 2]
    if award[1] != hit[1] + 1 or award[4] - hit[4] != 300 or award[5] != hit[5]:
        raise ValueError(f"Unexpected box award: {hit}, {award}")
    fixture = {"source_sha256": hashlib.sha256(source.read_bytes()).hexdigest(),
               "ruffle": json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"],
               "fields": FIELDS, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Box contact at tick {hit[1]}, medal and +300 points at {award[1]}: {award[5:7]}")


if __name__ == "__main__":
    main()
