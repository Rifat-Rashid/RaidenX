"""Observe each original title asteroid defeat frame crossing the right border."""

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

from reference_stage1 import HTML, ROOT, QuietHandler, root_tags
from reference_title_motion import replace_once


OBSERVER = """
var explosionProbe = _root.createEmptyMovieClip("explosionProbe", 1048000);
explosionProbe.tick = 0;
explosionProbe.actors = {};
explosionProbe.emit = function(kind, data)
{
   trace("RAIDENX_PROBE," + [kind, this.tick].concat(data).join(","));
};
explosionProbe.sample = function(kind, actor, phase, extra)
{
   var spin = actor.getInstanceAtDepth(-16383);
   if(spin == undefined)
   {
      for(var key in actor)
      {
         var item = actor[key];
         if(typeof item == "movieclip" && item._parent == actor && item._totalframes == 22) spin = item;
      }
   }
   var local = actor.getBounds(actor);
   var stage = actor.getBounds(_root);
   var entries = _root.eArray;
   var roster = [entries.length];
   for(var index = 0; index < entries.length; index++)
   {
      var entry = entries[index];
      roster.push(entry == undefined ? null : entry.getDepth() + 16384);
   }
   this.emit(kind, [actor.getDepth() + 16384, actor.explosionCase, phase,
      actor._currentframe, spin._currentframe, actor.gone, actor.adt, actor.hp,
      actor._x, actor._y, actor.xp, actor.yp, actor.xspd, actor.yspd,
      actor._width, actor._height, actor._xscale, actor._yscale,
      local.xMin, local.yMin, local.xMax, local.yMax, stage.xMin, stage.yMin, stage.xMax, stage.yMax,
      extra.length].concat(extra).concat(roster));
};
explosionProbe.onEnterFrame = function()
{
   this.tick++;
   this.emit(0, [_root._currentframe]);
   for(var depth = 912; depth <= 932; depth += 4)
   {
      var actor = this.actors[depth];
      if(actor.explosionRun == 2 || actor.explosionRun == 4) this.sample(9, actor, 0, []);
   }
};
"""

INTERVENTION = """
   var probe = _root.explosionProbe;
   var depth = getDepth() + 16384;
   if(probe.tick == 3 && explosionRun == undefined)
   {
      explosionCase = CASE_BY_DEPTH;
      explosionRun = explosionCase == 6 ? -1 : 1;
      probe.sample(7, this, 0, []);
      hp = 0;
   }
   else if(explosionRun == -1 && gone == 0 && _currentframe == 2 && adt != undefined)
   {
      explosionRun = 1;
      probe.sample(7, this, 0, []);
      hp = 0;
      probe.sample(7, this, 1, []);
      _X = 340;
   }
   if(explosionRun == 1 && gone == 1 && _currentframe == explosionCase)
   {
      probe.sample(7, this, 1, []);
      _X = 340;
   }
"""

SNAPSHOT_FIELDS = (
    "kind,raw_tick,depth,case_frame,phase,outer_frame,spin_frame,gone,array_index,hp,"
    "x,y,cached_x,cached_y,vx,vy,width,height,x_scale_percent,y_scale_percent,"
    "local_left,local_top,local_right,local_bottom,stage_left,stage_top,stage_right,stage_bottom,"
    "extra_count,extra_values...,array_length,array_depths_in_numeric_order..."
)
FIELDS = {0: "kind,observer_tick,root_frame", **dict.fromkeys((1, 2, 5, 6, 7, 8, 9), SNAPSHOT_FIELDS)}
PHASES = {
    1: "0 before registration and sizing, 1 after width (width draw), 2 after height,"
       " 3 after pose and velocity draws (width, x, vx, vy draws), 4 after gotoAndStop(2)",
    2: "0 after movement, 1 after scheduled gotoAndPlay(6)",
    5: "0 detected border, 1 after gotoAndStop(1), 2 after terminal hp fallback",
    6: "0 before authored defeat compaction, 1 after compaction and gone flag",
    7: "0 set HP to 0 after sample, 1 set X to 340 after sample",
    8: "0 scheduled frame-14 actions begin, 1 after frame-14 gotoAndStop(1)",
    9: "0 published rock after a border reset",
}


def instrument(source, target, ffdec, work, late_frames):
    scripts = ROOT / "reverse_engineering/actionscript/scripts"
    export = work / "export/scripts"

    def read(path):
        return (scripts / path).read_text(encoding="utf-8")

    def save(path, action):
        destination = export / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    path = "frame_1/DoAction.as"
    save(path, read(path) + OBSERVER)
    path = "DefineSprite_40/frame_1/DoAction.as"
    action = """
var probe = _root.explosionProbe;
probe.actors[getDepth() + 16384] = this;
probe.sample(1, this, 0, []);
""" + read(path)
    draws = (
        ("widthDraw", "_width = (random(3) + 1) * 13;", "random(3)"),
        ("xDraw", "_X = Math.random() * 200 + 50;", "Math.random()"),
        ("vxDraw", "xspd = Math.random() * 4 - 2;", "Math.random()"),
        ("vyDraw", "yspd = Math.random() * 4 + 1;", "Math.random()"),
    )
    for name, original, expression in draws:
        suffix = "\nprobe.sample(1, this, 1, [widthDraw]);" if name == "widthDraw" else ""
        action = replace_once(action, original,
                              f"var {name} = {expression};\n" + original.replace(expression, name) + suffix)
    height = "_height = 0.7384615384615385 * _width;"
    action = replace_once(action, height, height + "\nprobe.sample(1, this, 2, []);")
    action = replace_once(action, "gone = 0;", "gone = 0;\nprobe.sample(1, this, 3, [widthDraw, xDraw, vxDraw, vyDraw]);")
    action = replace_once(action, "gotoAndStop(2);", "gotoAndStop(2);\nprobe.sample(1, this, 4, []);")
    case_by_depth = "depth == 912 ? 6 : (depth % 8 == 4 ? 13 : 14)" if late_frames else "7 + (depth - 912) / 4"
    action = replace_once(action, "   var _loc1_ = _root;", "   var _loc1_ = _root;"
                          + INTERVENTION.replace("CASE_BY_DEPTH", case_by_depth))
    action = replace_once(action, "   _Y = _Y + yspd;", """   _Y = _Y + yspd;
   if(explosionRun == 1) probe.sample(2, this, 0, []);""")
    action = replace_once(action, "         gotoAndPlay(6);", """         gotoAndPlay(6);
         if(explosionRun == 1) probe.sample(2, this, 1, []);""")
    action = replace_once(action, "   if(_X < -30 || _X > 330 || _Y > 390)\n   {",
                          """   var border = _X < -30 || _X > 330 || _Y > 390;
   if(border)
   {
      probe.sample(5, this, 0, []);
      if(explosionRun == 1) explosionRun = 2;""")
    action = replace_once(action, "      gotoAndStop(1);", "      gotoAndStop(1);\n      probe.sample(5, this, 1, []);")
    action = replace_once(action, "   if(hp <= 0 && _currentframe < 6)\n   {\n      gotoAndPlay(6);\n   }",
                          """   if(hp <= 0 && _currentframe < 6)
   {
      gotoAndPlay(6);
      if(border) probe.sample(5, this, 2, []);
   }""")
    save(path, action)
    for frame, kind in ((6, 6), (14, 8)):
        path = f"DefineSprite_40/frame_{frame}/DoAction.as"
        sample = f"_root.explosionProbe.sample({kind}, this, PHASE, []);\n"
        save(path, sample.replace("PHASE", "0") + read(path) + sample.replace("PHASE", "1"))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent], check=True)
    original_header, original_tags = root_tags(source)
    changed_header, changed_tags = root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original_tags, changed_tags, strict=True)
               if (frame, tag, payload) != after]
    if original_header != changed_header or set(changes) != {(1, 12, None), (1, 39, 40)}:
        raise ValueError(f"Unexpected changes in FFDec output: {changes}")
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--ticks", type=int, default=32)
    parser.add_argument("--late-frames", action="store_true", help="Capture simultaneous defeat and border, and frames 13–14")
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)

    with TemporaryDirectory(prefix="title-explosion-border-", dir=args.scratch_root) as tmp:
        work = Path(tmp)
        served = work / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, work, args.late_frames)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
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
                    page.wait_for_function("ticks => window.stageTrace.findLast(row => row[0] === 0)?.[1] > ticks",
                                           arg=args.ticks)
                    rows = page.evaluate("ticks => window.stageTrace.filter(row => row[1] <= ticks)", args.ticks)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()

    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(), "ruffle": ruffle_version,
               "browser": browser_version, "root_tag_changes": changes, "late_frames": args.late_frames, "fields": FIELDS,
               "phases": PHASES, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    captured = {row[3] for row in rows if row[0] == 5 and row[4] == 0 and row[3] == row[5]}
    expected = {6, 13, 14} if args.late_frames else set(range(7, 13))
    if not expected <= captured:
        raise ValueError(f"Missing requested border frames: {sorted(expected - captured)}")
    print(f"Captured {len(rows)} title asteroid frame and border observations in {args.output}")


if __name__ == "__main__":
    main()
