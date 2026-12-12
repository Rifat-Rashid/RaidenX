"""Observe Stage 4's two boss encounters and engine launch callbacks in Ruffle."""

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
var probe = _root.createEmptyMovieClip("__stage4Boss",1048000);
probe.mode = 0;
probe.tick = -1;
probe.start = undefined;
probe.ready = undefined;
probe.seed = undefined;
probe.bLoops = 0;
probe.pulse = 0;
probe.pendingShots = {};
probe.actor = function(actor)
{
   return [actor._currentframe, actor._y, actor.yp, actor.fly._currentframe,
           actor.fly.hp, actor.fly.fly._currentframe, actor.gone,
           actor.mt == undefined ? actor.tm : actor.mt, actor.fly.combo,
           actor._y + actor.fly._y];
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 10 == 0)
      trace("RAIDENX_STAGE4_STATUS," + [game._currentframe,game.lv1._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && (Key.isDown(49) || Key.isDown(50)))
   {
      this.mode = Key.isDown(49) ? 1 : 2;
      game.gotoAndStop("lev4");
   }
   if(this.mode == 0 || game._currentframe != 378 || game.lv1._currentframe < 2) return;
   this.tick++;
   var wave = game.lv1;
   if(this.start == undefined && game.ctrl == 1)
   {
      this.start = this.tick;
      game.plane._x = 277;
      game.plane._y = 337;
      if(this.mode == 2)
      {
         // Boss B occupies depth 1. In a full run the dynamic IDs are already past that depth.
         game.id = Math.max(game.id,1000);
         this.leftName = "en" + (game.id + 1);
         this.rightName = "en" + (game.id + 2);
      }
      wave.gotoAndStop(this.mode == 1 ? 106 : 115);
   }
   if(this.start == undefined) return;
   for(var id in this.pendingShots)
   {
      var shot = game.itemc["shot" + id];
      if(shot._currentframe != undefined)
      {
         trace("RAIDENX_STAGE4_ATTACHED," + [id,this.tick - this.start,shot._x,shot._y,shot._rotation].join(","));
         delete this.pendingShots[id];
      }
   }
   var a = game.boz.boz;
   var b = wave.grn.boss;
   var left = wave.grn[this.leftName];
   var right = wave.grn[this.rightName];
   if(b._currentframe == 4) this.bLoops++;
   if(this.ready == undefined && (this.mode == 1 ? a.fly.fly._currentframe == 2
                  : left.fly.fly._currentframe == 2 && right.fly.fly._currentframe == 2))
   {
      this.ready = this.tick;
   }
   if(this.seed == undefined && this.ready != undefined
         && (this.mode == 1 ? this.tick >= this.ready + 105 : wave._currentframe == 119 && this.bLoops >= 2))
   {
      if(this.mode == 1) a.fly.hp = 0;
      else b.fly.hp = 0;
      this.seed = this.tick - this.start;
   }
   trace("RAIDENX_PROBE," + [this.tick - this.start, wave._currentframe, game.scroll, game.back._y,
       game.score, wave.bossdead, this.seed, game.el.ebonus._currentframe,
       game.plane._x, game.plane._y, game.plane._currentframe,
       wave.grn.lastbox._currentframe].concat(this.actor(a), this.actor(b),
       this.actor(left), this.actor(right)).join(","));
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "score", "boss_dead", "seed_tick", "results_frame",
          "ship_x", "ship_y", "ship_frame", "last_box_frame") + tuple(
    f"{actor}_{field}" for actor in ("a", "b", "left", "right")
    for field in ("frame", "y", "body_y", "pose", "hp", "detector", "gone", "age", "combo", "display_y"))
SHOT_FIELDS = ("tick", "actor", "frame", "symbol", "id", "x", "y", "direction",
               "visible_tick", "attached_x", "attached_y", "attached_direction")
AWARD_FIELDS = ("tick", "actor", "score_before", "score_after", "combo", "escore", "escore0")
HTML = base.HTML.replace("window.stageTrace = [];", "window.stageTrace = []; window.shots = []; window.attached = {}; window.stage4Status = []; window.awards = [];").replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {", """    if (text.startsWith('RAIDENX_STAGE4_SHOT,')) {
      window.shots.push(text.split(',').slice(1).map((value, i) => i === 1 || i === 3 ? value :
        value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_STAGE4_ATTACHED,')) {
      const [id, ...observed] = text.split(',').slice(1).map(value => Number(value));
      window.attached[id] = observed;
    }
    if (text.startsWith('RAIDENX_STAGE4_STATUS,')) {
      window.stage4Status.push(text.split(',').slice(1).map(value => Number(value)));
    }
    if (text.startsWith('RAIDENX_STAGE4_AWARD,')) {
      window.awards.push(text.split(',').slice(1).map((value, i) => i === 1 || value === 'NaN' ? value :
        value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""").replace(
    "return value === '' || !Number.isFinite(parsed) ? null : parsed;",
    "return value === 'NaN' ? value : value === '' || !Number.isFinite(parsed) ? null : parsed;")


def instrument(source, target, ffdec, scratch):
    scripts = scratch / "export" / "scripts"
    root = scripts / "frame_369" / "DoAction.as"
    root.parent.mkdir(parents=True)
    root.write_text(PROBE, encoding="utf-8")
    export = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"
    emitters = (
        ("DefineSprite_756_boss4a", "A", True, (4,)),
        ("DefineSprite_773_engine", "engine", True, (4,)),
        ("DefineSprite_768_boss4b", "B", False, (4, 10, 16, 22, 28, 34, 40, 46)),
    )
    shot_pattern = re.compile(r'(\s*)_root\.itemc\.attachMovie\("(shot\w*)"[^;]+;')
    for sprite, name, child, frames in emitters:
        for frame in frames:
            fragment = Path(sprite) / f"frame_{frame}"
            if child:
                placement = "PlaceObject2_49_34" if name == "A" else "PlaceObject2_49_24"
                fragment /= Path(placement) / "CLIPACTIONRECORD onClipEvent(enterFrame).as"
            else:
                fragment /= "DoAction.as"
            original = (export / fragment).read_text(encoding="utf-8")
            actor_frame = "_parent._currentframe" if child else "this._currentframe"
            actor_name = '(_parent._x == 35 ? "left" : "right")' if name == "engine" else f'"{name}"'

            def mark(match):
                pad, symbol = match.groups()
                return (match.group() + pad + 'if(_root.__stage4Boss.start != undefined) {' + pad
                        + '_root.__stage4Boss.pendingShots[_root.id] = 1;' + pad
                        + 'trace("RAIDENX_STAGE4_SHOT," + [_root.__stage4Boss.tick - _root.__stage4Boss.start,'
                        + f'{actor_name},{actor_frame},"{symbol}",_root.id,initObject._x,initObject._y,initObject._rotation'
                        + '].join(","));' + pad + '}')

            observed, count = shot_pattern.subn(mark, original)
            if not count:
                raise ValueError(f"Missing shot action in {fragment}")
            dest = scripts / fragment
            dest.parent.mkdir(parents=True, exist_ok=True)
            dest.write_text(observed, encoding="utf-8")

    for sprite, name in ((754, '"A"'), (767, '"B"'), (772, '(_parent._x == 35 ? "left" : "right")')):
        fragment = Path(f"DefineSprite_{sprite}") / "frame_6" / "DoAction.as"
        original = (export / fragment).read_text(encoding="utf-8")
        score = re.search(r'^_root\.score \+= [^;]+;', original, re.MULTILINE)
        if score is None:
            raise ValueError(f"Missing score action in {fragment}")
        marker = ('var stage4ScoreBefore = _root.score;\n' + score.group() + '\n'
                  + 'if(_root.__stage4Boss.start != undefined) {\n'
                  + 'trace("RAIDENX_STAGE4_AWARD," + [_root.__stage4Boss.tick - _root.__stage4Boss.start,'
                  + f'{name},stage4ScoreBefore,_root.score,combo,escore,escore0].join(","));\n' + '}')
        dest = scripts / fragment
        dest.parent.mkdir(parents=True, exist_ok=True)
        dest.write_text(original[:score.start()] + marker + original[score.end():], encoding="utf-8")

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent], check=True)
    before_header, before = base.root_tags(source)
    after_header, after = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(before, after) if (frame, tag, data) != patched]
    if (before_header != after_header or len(before) != len(after) or (369, 12, None) not in changes
            or {sprite for _, tag, sprite in changes if tag == 39} != {754, 756, 767, 768, 772, 773} or len(changes) != 7):
        raise ValueError(f"Unexpected fixture tags changed: {changes}")
    return changes


def capture(browser, origin, mode):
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
        page.wait_for_function("window.stage4Status.some(row => row[0] === 369 && row[2] === 1)", timeout=21000)
        base.tap_key(page, str(mode))
        base.wait_for_state(page, "row[0] > 560" if mode == 1 else "row[7] >= 4", timeout=42000)
        traces = page.evaluate("({rows: window.stageTrace, shots: window.shots, attached: window.attached, awards: window.awards})")
        shots = [row + traces["attached"].get(str(row[4]), [None] * 4) for row in traces["shots"]]
        return traces["rows"], shots, traces["awards"]
    except base.PlaywrightTimeout:
        print("Latest Stage 4 fixture status:", page.evaluate("window.stage4Status.slice(-8)"), flush=True)
        print("Latest Stage 4 fixture rows:", page.evaluate("window.stageTrace.slice(-2)"), flush=True)
        raise
    finally:
        page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage4-boss")
    parser.add_argument("--fixture", choices=("first", "final"), action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    original_hash = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage4-boss-") as tmp:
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
                    modes = {"first": 1, "final": 2}
                    for name in args.fixture or modes:
                        mode = modes[name]
                        rows, shots, awards = capture(browser, f"http://127.0.0.1:{server.server_port}", mode)
                        result = {"source_sha256": original_hash, "browser": browser.version, "ruffle": version,
                                  "root_tag_changes": tags, "fields": FIELDS, "shot_fields": SHOT_FIELDS,
                                  "award_fields": AWARD_FIELDS, "trace": rows, "shots": shots, "awards": awards}
                        (args.output / f"{name}.json").write_text(json.dumps(result, separators=(",", ":")) + "\n",
                                                                   encoding="utf-8")
                        print(f"{name}: captured {len(rows)} ticks and {len(shots)} shot launches", flush=True)
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != original_hash:
        raise ValueError("Original SWF changed during capture")


if __name__ == "__main__":
    main()
