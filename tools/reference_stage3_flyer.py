"""Capture Rocky Harbour's first flyer through an approach kill, dive ram, or border exit."""

import argparse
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
from reference_stage1_tank_aim import SCRIPTS, replace_once


ROOT_OBSERVER = """
levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__rockyFlyerProbe", 1048000);
probe.tick = -1;
probe.count = 0;
probe.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind, this.tick].concat(values).join(","));
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe == 369 && game.ctrl == 1)
   {
      this.emit(69, [game._currentframe, game.ctrl]);
      if(Key.isDown(49)) game.gotoAndStop("lev3");
   }
   if(game._currentframe != 375) return;
   PROTECT_SHIP
   var actor = this.actor;
   var hull = actor.fly;
   var keys = Key.isDown(37) + 2 * Key.isDown(39) + 4 * Key.isDown(38) + 8 * Key.isDown(40)
      + 16 * Key.isDown(game.shtopt) + 32 * Key.isDown(game.bbopt);
   this.emit(70, [game.lv1._currentframe, game.ctrl, game.plane._x, game.plane._y, game.score, keys,
      actor.getDepth(), actor._currentframe, hull._currentframe, actor.xp, actor.yp,
      hull._x, hull._y, hull.fly._currentframe, hull.fly.fly._rotation, actor.speed, hull.leave]);
   if(actor._currentframe == 62 && hull.leave == undefined)
   {
      var bounds = hull.getBounds(_root);
      this.emit(77, [Number(actor._visible), Number(hull._visible), hull._alpha,
         bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax]);
   }
   this.tick++;
};
"""

FIELDS = {
    69: "kind,tick,root_frame,controls",
    70: "kind,tick,wave,controls,ship_x,ship_y,score,keys,depth,outer_frame,health_frame,"
        "cache_x,cache_y,health_local_x,health_local_y,detector_frame,rotation,speed,leave",
    71: "kind,tick,depth,pair_slot,unmodified_x",
    73: "kind,tick,depth,outer_frame,health_frame,cache_x,cache_y,score_before,score_after",
    74: "kind,tick,mover_age,cache_x,cache_y,health_local_x,health_local_y,rotation,speed,ship_x,ship_y",
    75: "kind,tick,mover_age,cache_x,cache_y,health_local_x,health_local_y,rotation,speed,"
        "left,top,right,bottom,hit_top,hit_right,hit_bottom,hit_left",
    76: "kind,tick,side,left,top,right,bottom",
    77: "kind,tick,outer_visible,health_visible,health_alpha,left,top,right,bottom",
}


def instrument(source, target, ffdec, directory, protect_ship):
    scripts = directory / "export/scripts"

    def save(filename, action):
        destination = scripts / filename
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    def action(filename):
        return (SCRIPTS / filename).read_text(encoding="utf-8")

    # The border case moves the ship's collision clip aside so that the flyer can pass it.
    protection = "if(this.tick >= 600 && game.plane.ha != undefined) game.plane.ha._x = 1000;"
    save("frame_369/DoAction.as", ROOT_OBSERVER.replace("PROTECT_SHIP", protection if protect_ship else ""))

    filename = "DefineSprite_634_fly3/frame_1/DoAction.as"
    roll = "_X = random(201) + 50;"
    save(filename, replace_once(action(filename), roll, roll + """
if(_root._currentframe == 375 && _root.lv1._currentframe == 8 && _root.__rockyFlyerProbe.count < 2)
{
   var observer = _root.__rockyFlyerProbe;
   observer.count++;
   observer.emit(71, [getDepth(), observer.count, _X]);
   _X = observer.count == 1 ? 150 : 245;
   if(observer.count == 1) observer.actor = this;
}"""))

    filename = "DefineSprite_168/frame_2/DoAction.as"
    save(filename, "var scoreBefore = _root.score;\n" + action(filename) + """
var observer = _root.__rockyFlyerProbe;
if(_root._currentframe == 375 && observer.actor == _parent)
{
   observer.emit(73, [_parent.getDepth(), _parent._currentframe, _currentframe,
      _parent.xp, _parent.yp, scoreBefore, _root.score]);
}
""")

    filename = "DefineSprite_634_fly3/frame_62/PlaceObject2_82_10/CLIPACTIONRECORD onClipEvent(enterFrame).as"
    mover = replace_once(action(filename), "      tm++;", """
      var observer = _root.__rockyFlyerProbe;
      var watching = _root._currentframe == 375 && observer.actor == _parent;
      if(watching)
      {
         observer.emit(74, [tm, _parent.xp, _parent.yp, _parent.fly._x, _parent.fly._y,
            _parent.fly.fly.fly._rotation, _parent.speed, _root.plane._x, _root.plane._y]);
      }
      tm++;""")
    border = "      if(_parent.fly.hitTest(_root.tborder)"
    save(filename, replace_once(mover, border, """
      if(watching)
      {
         var hull = _parent.fly;
         var bounds = hull.getBounds(_root);
         var names = ["tborder", "rborder", "bborder", "lborder"];
         if(tm == 1)
         {
            for(var side = 0; side < names.length; side++)
            {
               var box = _root[names[side]].getBounds(_root);
               observer.emit(76, [side, box.xMin, box.yMin, box.xMax, box.yMax]);
            }
         }
         observer.emit(75, [tm, _parent.xp, _parent.yp, hull._x, hull._y,
            hull.fly.fly._rotation, _parent.speed, bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax,
            Number(hull.hitTest(_root.tborder)), Number(hull.hitTest(_root.rborder)),
            Number(hull.hitTest(_root.bborder)), Number(hull.hitTest(_root.lborder))]);
      }
""" + border))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript",
                    source.resolve(), target, scripts.parent], check=True)
    header, original = base.root_tags(source)
    modified_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original, modified, strict=True)
               if (frame, tag, payload) != after]
    if header != modified_header or changes != [(3, 39, 168), (3, 39, 634), (369, 12, None)]:
        raise ValueError(f"Unexpected FFDec changes: {changes}")
    return changes


def capture(page, case):
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(900)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10300)
    base.tap_key(page, "Enter")
    base.wait_for_state(page, "row[0] === 69")
    base.tap_key(page, "1")
    base.wait_for_state(page, "row[0] === 70 && row[2] === 7", timeout=27000)

    def wait(tick):
        base.wait_for_state(page, "row[0] === 70 && row[1] >= arg", arg=tick)

    def hold(key, until):
        page.keyboard.down(key)
        wait(until)
        page.keyboard.up(key)

    if case == "approach":
        wait(635)
        page.keyboard.down("z")
        wait(647)
        hold("ArrowRight", 649)
        wait(651)
        page.keyboard.up("z")
        last = 655
    else:
        wait(620)
        if case == "border":
            hold("ArrowDown", 636)
        else:
            hold("ArrowLeft", 639)
        last = 755
    wait(last)
    return [row for row in page.evaluate("window.stageTrace") if row[1] >= 619]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("case", choices=("approach", "ram", "border"))
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="rocky-flyer-", dir=args.scratch_root) as name:
        directory = Path(name)
        changes = instrument(args.swf, directory / "reference.swf", args.ffdec_jar, directory, args.case == "border")
        shutil.copytree(args.ruffle_dir, directory / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (directory / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=directory)) as server:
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
                    rows = capture(page, args.case)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    evidence = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(), "case": args.case,
                "browser": browser_version, "ruffle": ruffle_version, "root_tag_changes": changes,
                "fields": FIELDS, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(evidence, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} flyer observer and callback rows in {args.output}")


if __name__ == "__main__":
    main()
