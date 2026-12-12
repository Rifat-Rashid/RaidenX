"""Capture the Rocky Harbour boss approach, combat callback, shots and exit in Ruffle."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base


PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__stage3Boss",1048000);
probe.mode = 0;
probe.tick = -1;
probe.pulse = 0;
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 10 == 0)
      trace("RAIDENX_STAGE3_STATUS," + [game._currentframe,game.lv1._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && Key.isDown(49))
   {
      this.mode = 1;
      game.gotoAndStop("lev3");
   }
   if(this.mode == 0 || game._currentframe != 375 || game.lv1._currentframe < 2) return;
   this.tick++;
   var wave = game.lv1;
   if(this.start == undefined && game.ctrl == 1)
   {
      this.start = this.tick;
      game.plane._x = 277;
      game.plane._y = 337;
      game.back._y = -1200;
      game.id = Math.max(game.id,1000);
      wave.gotoAndStop(145);
   }
   if(this.start == undefined) return;
   var boss = wave.grn.boss3;
   if(boss.gone == 0 && this.tick - this.start == 510)
   {
      boss.fly.hp = 0;
      this.seed = this.tick - this.start;
   }
   trace("RAIDENX_PROBE," + [this.tick - this.start, wave._currentframe, game.scroll,
       game.back._y, game.score, wave.bossdead, boss._currentframe, boss._x, boss._y, boss.xp, boss.yp,
       boss.fly._currentframe, boss.fly.hp, boss.fly.fly._currentframe, boss.gone, boss.mt, boss.sc,
       boss.rota, boss.fly.fly.fly.fly._rotation, game.plane._x, game.plane._y, game.plane._currentframe,
       wave.grn.lastbox._currentframe, game.el.ebonus._currentframe, this.seed].join(","));
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "score", "boss_dead", "boss_frame", "x", "y", "xp", "yp",
          "hp_frame", "hp", "detector_parent_frame", "gone", "age", "shot_clock", "aim", "turret_rotation",
          "ship_x", "ship_y", "ship_frame", "last_box_frame", "results_frame", "forced_death_tick")
DETECTOR_FIELDS = ("tick", "boss_frame", "detector_parent_frame", "x_min", "y_min", "x_max", "y_max", "hp", "aim",
                   "boss_x", "boss_y")
SHOT_FIELDS = ("tick", "boss_frame", "boss_age", "symbol", "id", "x", "y", "direction")
SHOT_IDS = {"shot": 223, "shot2": 224, "shot6": 567, "shot8": 650, "shot9": 659}
SHOT_ACTION = re.compile(r'(\s*)(?:_root|_loc1_)\.itemc\.attachMovie\("(shot\d*)"[^;]+;')
HTML = base.HTML.replace("window.stageTrace = [];", "window.stageTrace = []; window.bossShots = [];"
                         " window.bossDetectors = []; window.bossStatus = [];").replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {", """    const targets = {
      RAIDENX_STAGE3_SHOT: window.bossShots,
      RAIDENX_STAGE3_DETECTOR: window.bossDetectors,
      RAIDENX_STAGE3_STATUS: window.bossStatus,
    };
    const [kind, ...values] = text.split(',');
    if (targets[kind]) targets[kind].push(values.map(value =>
      value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    if (text.startsWith('RAIDENX_PROBE,')) {""")


def instrument(source, target, ffdec, scratch):
    scripts = scratch / "export" / "scripts"
    original = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    write(Path("frame_369/DoAction.as"), PROBE)

    def mark_shot(match):
        pad, name = match.groups()
        return (match.group() + pad + 'if(_root.__stage3Boss.start != undefined) {' + pad
                + 'trace("RAIDENX_STAGE3_SHOT," + [_root.__stage3Boss.tick - _root.__stage3Boss.start,'
                + f'_currentframe,mt,{SHOT_IDS[name]},_root.id,initObject._x,initObject._y,initObject._rotation'
                + '].join(","));' + pad + '}')

    for frame in (1, 31, 62, 86, 91, 122, 142, 182, 187, 192, 197, 202, 207):
        path = Path(f"DefineSprite_658_boss3/frame_{frame}/DoAction.as")
        action, count = SHOT_ACTION.subn(mark_shot, (original / path).read_text(encoding="utf-8"))
        if not count:
            raise RuntimeError(f"No shot found in {path}")
        write(path, action)

    path = Path("DefineSprite_12/frame_1/DoAction.as")
    trigger = "   if(_loc1_.pause == 0)\n   {"
    action = (original / path).read_text(encoding="utf-8")
    if action.count(trigger) != 1:
        raise RuntimeError("Expected one active detector branch")
    write(path, action.replace(trigger, trigger + """
      var boss = _root.lv1.grn.boss3;
      if(_root.__stage3Boss.start != undefined && boss != undefined && boss == _parent._parent._parent)
      {
         var bounds = this.getBounds(_root);
         trace("RAIDENX_STAGE3_DETECTOR," + [_root.__stage3Boss.tick - _root.__stage3Boss.start,
            boss._currentframe, _parent._currentframe, bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax,
            boss.fly.hp, boss.rota, boss._x, boss._y].join(","));
      }"""))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent], check=True)
    before_header, before = base.root_tags(source)
    after_header, after = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(before, after) if (frame, tag, data) != patched]
    if (before_header != after_header or len(before) != len(after) or len(changes) != 3
            or (369, 12, None) not in changes or {sprite for _, tag, sprite in changes if tag == 39} != {12, 658}):
        raise RuntimeError(f"Unexpected tag changes in the reference copy: {changes}")
    return changes


def capture(browser, origin):
    page = browser.new_page(viewport={"width": 600, "height": 700})
    try:
        page.route("**/*", lambda route: route.continue_()
                   if route.request.url.startswith(origin + "/") else route.abort())
        page.goto(origin)
        page.evaluate("window.loadPromise")
        page.wait_for_timeout(900)
        page.mouse.click(300, 590)
        page.wait_for_timeout(10300)
        base.tap_key(page, "Enter")
        page.wait_for_function("window.bossStatus.some(row => row[0] === 369 && row[2] === 1)", timeout=21000)
        base.tap_key(page, "1")
        base.wait_for_state(page, "row[23] >= 4", timeout=52000)
        return page.evaluate("({trace: window.stageTrace, shots: window.bossShots, detector: window.bossDetectors})")
    except base.PlaywrightTimeout:
        print("Latest Rocky Harbour status:", page.evaluate("window.bossStatus.slice(-5)"), flush=True)
        print("Latest Rocky Harbour rows:", page.evaluate("window.stageTrace.slice(-2)"), flush=True)
        raise
    finally:
        page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage3-boss")
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage3-boss-") as tmp:
        scratch = Path(tmp)
        served = scratch / "served"
        served.mkdir()
        tags = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    captures = capture(browser, f"http://127.0.0.1:{server.server_port}")
                    result = {"source_sha256": digest, "browser": browser.version, "ruffle": version,
                              "root_tag_changes": tags, "fields": FIELDS, "detector_fields": DETECTOR_FIELDS,
                              "shot_fields": SHOT_FIELDS, **captures}
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise RuntimeError("Original SWF changed during capture")
    if not captures["shots"] or not captures["detector"]:
        raise RuntimeError("No firing or detector callbacks were recorded")
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "trace.json").write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(captures['trace'])} ticks, {len(captures['detector'])} callbacks, and {len(captures['shots'])} shot launches.")


if __name__ == "__main__":
    main()
