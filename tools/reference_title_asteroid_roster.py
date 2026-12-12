"""Trace AVM1 title asteroid registration, death, restart and missile target selection."""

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


ROOT_OBSERVER = """
var rosterProbe = _root.createEmptyMovieClip("rosterProbe", 1048000);
rosterProbe.tick = 0;
rosterProbe.actors = {};
rosterProbe.emit = function(kind, data)
{
   trace("RAIDENX_PROBE," + [kind, this.tick].concat(data).join(","));
};
rosterProbe.members = function()
{
   var array = _root.eArray;
   var result = [array.length];
   for(var index = 0; index < array.length; index++)
   {
      var clip = array[index];
      result.push(clip == undefined ? null : clip.getDepth() + 16384);
   }
   return result;
};
rosterProbe.onEnterFrame = function()
{
   this.tick++;
   this.emit(0, this.members());
   if(this.tick <= 2)
   {
      for(var depth = 912; depth <= 932; depth += 4)
      {
         var actor = this.actors[depth];
         this.emit(9, [depth, actor._currentframe, actor.adt, actor._x, actor._y,
            actor.xp, actor.yp, actor.hp, actor.gone]);
      }
   }
   CONTROLLED_CASE
};
"""

CONTROLLED_CASE = """
   if(this.tick >= 36 && this.forced == undefined)
   {
      var candidate = _root.eArray[0];
      if(candidate != undefined && candidate.gone == 0 && candidate._currentframe == 2)
      {
         this.forced = candidate;
         this.forceTick = this.tick;
         this.emit(7, [1, candidate.getDepth() + 16384, candidate.adt,
            candidate._x, candidate._y].concat(this.members()));
         candidate._x = 340;
      }
   }
   if(this.forceTick != undefined && this.tick == this.forceTick + 2
         && this.forced.gone == 0 && this.forced._currentframe == 2)
   {
      var candidate = this.forced;
      this.emit(7, [2, candidate.getDepth() + 16384, candidate.adt,
         candidate._x, candidate._y].concat(this.members()));
      candidate.hp = 0;
   }
"""

FIELDS = {
    0: "kind,observer_tick,array_length,array_depths_in_numeric_order...",
    1: "kind,raw_tick,depth,array_index,old_cache_x,old_cache_y,width_draw,x_draw,vx_draw,vy_draw,"
       "x,y,width,height,vx,vy,hp,array_length,array_depths_in_numeric_order...",
    2: "kind,raw_tick,depth,frame,adt,cache_x,cache_y,x,y,vx,vy,hp,gone",
    3: "kind,raw_tick,depth,weapon,old_hp,new_hp,x,y,target_x,target_y,asteroid_frame,weapon_frame,"
       "asteroid_left,asteroid_top,asteroid_right,asteroid_bottom,weapon_left,weapon_top,weapon_right,weapon_bottom",
    4: "kind,raw_tick,array_initialized,array_length,array_depths_in_numeric_order...",
    5: "kind,raw_tick,depth,phase,frame,adt,hp,gone,lv1_exists,array_length,array_depths_in_numeric_order...",
    6: "kind,raw_tick,depth,phase,frame,adt,hp,gone,array_length,array_depths_in_numeric_order...",
    7: "kind,observer_tick,intervention,depth,adt,old_x,old_y,array_length,array_depths_in_numeric_order...",
    8: "kind,raw_tick,missile_slot,initial_launch,array_length,draw,target_depth,target_adt,"
       "target_gone,target_x,target_y",
    9: "kind,observer_tick,depth,frame,adt,x,y,cache_x,cache_y,hp,gone",
}


def instrument(source, target, ffdec, work, controlled):
    scripts = ROOT / "reverse_engineering/actionscript/scripts"
    export = work / "export/scripts"

    def read(path):
        return (scripts / path).read_text(encoding="utf-8")

    def save(path, action):
        destination = export / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    path = "frame_1/DoAction.as"
    save(path, read(path) + ROOT_OBSERVER.replace("CONTROLLED_CASE", CONTROLLED_CASE if controlled else ""))
    path = "frame_1/PlaceObject2_84_995/CLIPACTIONRECORD onClipEvent(load).as"
    initialization = "   _root.eArray = new Array();"
    save(path, replace_once(read(path), initialization, """
   _root.rosterProbe.emit(4, [0].concat(_root.rosterProbe.members()));
""" + initialization + """
   _root.rosterProbe.emit(4, [1].concat(_root.rosterProbe.members()));"""))

    path = "DefineSprite_40/frame_1/DoAction.as"
    action = read(path)
    draws = (
        ("widthDraw", "_width = (random(3) + 1) * 13;", "random(3)"),
        ("xDraw", "_X = Math.random() * 200 + 50;", "Math.random()"),
        ("vxDraw", "xspd = Math.random() * 4 - 2;", "Math.random()"),
        ("vyDraw", "yspd = Math.random() * 4 + 1;", "Math.random()"),
    )
    for name, original, expression in draws:
        action = replace_once(action, original,
                              f"var {name} = {expression};\n" + original.replace(expression, name))
    action = replace_once(action, "gone = 0;", """gone = 0;
var observer = _root.rosterProbe;
var depth = getDepth() + 16384;
observer.actors[depth] = this;
observer.emit(1, [depth, adt, xp, yp, widthDraw, xDraw, vxDraw, vyDraw,
   _x, _y, _width, _height, xspd, yspd, hp].concat(observer.members()));""")
    action = replace_once(action, "   _Y = _Y + yspd;", """   _Y = _Y + yspd;
   var observer = _root.rosterProbe;
   var depth = getDepth() + 16384;
   observer.emit(2, [depth, _currentframe, adt, xp, yp, _x, _y, xspd, yspd, hp, gone]);""")
    for weapon in range(1, 11):
        # Keep the same hitTest call and log only clips the original callback contacts.
        name = f"gun{weapon}" if weapon <= 6 else f"h{weapon - 6}"
        original = f"      if(hitTest(_loc1_.{name}))"
        first = action.index(original)
        last = action.index("\n      }", first)
        callback = action[first:last]
        callback = replace_once(callback, "      {", f"""      {{
         var target = _loc1_.{name};
         var weaponBounds = target.getBounds(_root);
         var rockBounds = getBounds(_root);""")
        dealt = "hp -= 3;" if weapon <= 6 else "hp--;"
        damage = 3 if weapon <= 6 else 1
        save_hit = f"""
         observer.emit(3, [depth, {weapon}, hp + {damage}, hp, _x, _y,
            target._x, target._y, _currentframe, target._currentframe,
            rockBounds.xMin, rockBounds.yMin, rockBounds.xMax, rockBounds.yMax,
            weaponBounds.xMin, weaponBounds.yMin, weaponBounds.xMax, weaponBounds.yMax]);"""
        callback = replace_once(callback, dealt, dealt + save_hit)
        action = action[:first] + callback + action[last:]
    action = replace_once(action, "   if(_X < -30 || _X > 330 || _Y > 390)\n   {",
                          """   if(_X < -30 || _X > 330 || _Y > 390)
   {
      observer.emit(5, [depth, 0, _currentframe, adt, hp, gone, Number(_loc1_.lv1 != undefined)]
         .concat(observer.members()));""")
    action = replace_once(action, "      gotoAndStop(1);",
                          """      observer.emit(5, [depth, 1, _currentframe, adt, hp, gone, Number(_loc1_.lv1 != undefined)]
         .concat(observer.members()));
      gotoAndStop(1);
      observer.emit(5, [depth, 2, _currentframe, adt, hp, gone, Number(_loc1_.lv1 != undefined)]
         .concat(observer.members()));""")
    save(path, action)

    path = "DefineSprite_40/frame_6/DoAction.as"
    original = read(path)
    death = """
observer.emit(6, [depth, PHASE, _currentframe, adt, hp, gone].concat(observer.members()));
"""
    save(path, "var observer = _root.rosterProbe;\nvar depth = getDepth() + 16384;"
         + death.replace("PHASE", "0") + original + death.replace("PHASE", "1"))

    selection = "targ = _root.eArray[random(_root.eArray.length)];"
    for frame in (1, 2):
        path = f"DefineSprite_48/frame_{frame}/DoAction.as"
        save(path, replace_once(read(path), selection, f"""var count = _root.eArray.length;
      var draw = random(count);
      targ = _root.eArray[draw];
      _root.rosterProbe.emit(8, [Number(_name.slice(1)), {int(frame == 2)}, count, draw,
         targ == undefined ? null : targ.getDepth() + 16384, targ.adt, targ.gone, targ.xp, targ.yp]);"""))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent], check=True)
    original_header, original_tags = root_tags(source)
    changed_header, changed_tags = root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload, int(tag == 26))[0] if tag in (26, 39) else None)
               for (frame, tag, payload), after in zip(original_tags, changed_tags, strict=True)
               if (frame, tag, payload) != after]
    expected = {(1, 12, None), (1, 26, 995), (1, 39, 40), (1, 39, 48)}
    if original_header != changed_header or set(changes) != expected:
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
    parser.add_argument("--ticks", type=int, default=135)
    parser.add_argument("--force-border", action="store_true")
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)

    with TemporaryDirectory(prefix="title-asteroid-roster-", dir=args.scratch_root) as tmp:
        work = Path(tmp)
        served = work / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, work, args.force_border)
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

    kinds = {row[0] for row in rows}
    required = set(FIELDS) - (set() if args.force_border else {5, 7})
    if not required <= kinds:
        raise ValueError(f"Missing observations: {sorted(required - kinds)}")
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(), "ruffle": ruffle_version,
               "browser": browser_version, "root_tag_changes": changes, "controlled_border": args.force_border,
               "fields": FIELDS, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} ordered title asteroid and missile observations in {args.output}")


if __name__ == "__main__":
    main()
