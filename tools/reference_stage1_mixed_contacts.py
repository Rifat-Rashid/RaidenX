"""Record original primary, Nuclear, and bomb contacts on two overlapping satellites."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base
from reference_stage1_red_bomb import replace_once


SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
FIELDS = {
    0: "kind tick bomb_frame ready score hp1 hp2 shot_frame nuclear_frame nuclear_impact",
    1: "kind tick shot_x shot_y target_x1 target_y1 target_x2 target_y2 hp1 hp2 damage bomb_frame",
    2: "kind tick slot hp_before score_before hp_after score_after damage shot_x shot_y shot_frame impact_frame target_x target_y bomb_frame target_x_min target_y_min target_x_max target_y_max shot_x_min shot_y_min shot_x_max shot_y_max",
    3: "kind tick slot hp_before score_before hp_after score_after damage bomb_frame",
    4: "kind tick slot hp score x y",
    5: "kind tick slot hp_before score_before hp_after score_after damage missile_frame impact_frame bomb_frame missile_x_min missile_y_min missile_x_max missile_y_max",
}
EDGE_FIELDS = "kind tick slot target_left target_top target_right target_bottom shot_left shot_top shot_right shot_bottom".split()

OBSERVER = """
var observer = _root.createEmptyMovieClip("__mixed", 1048000);
observer.tick = 0;
observer.detectors = [];
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.place = function(game)
{
   var shot = game.v1.vc;
   if(this.placed || !this.ready || (this.withBomb && game.b1._currentframe < 17) || shot._currentframe != 3) return;
   var gun = shot.getBounds(game);
   var x = (gun.xMin + gun.xMax) / 2;
   var y = (gun.yMin + gun.yMax) / 2;
   if(y < 30 || y > 295) return;
   var missileDamage = 0;
   if(this.withNuclear)
   {
      var missile = game.n1.nc;
      if(missile._currentframe < 3 || missile.dm <= 0) return;
      var nuke = missile.getBounds(game);
      game.n1._x += x - (nuke.xMin + nuke.xMax) / 2;
      game.n1._y += y - (nuke.yMin + nuke.yMax) / 2;
      missileDamage = missile.dm;
   }
   game.shoot = 0;
   this.placed = true;
   var first = this.detectors[1].getBounds(game);
   var second = this.detectors[2].getBounds(game);
   this.first._x += x - (first.xMin + first.xMax) / 2;
   this.second._x += x - (second.xMin + second.xMax) / 2;
   this.first._y += (y - (first.yMin + first.yMax) / 2) / 0.9953155517578125;
   this.second._y += (y - (second.yMin + second.yMax) / 2) / 0.9953155517578125;
   this.first.fly.hp = this.lowSlot == 1 ? shot.dm + missileDamage : 500;
   this.second.fly.hp = this.lowSlot == 2 ? shot.dm + missileDamage : 500;
   this.emit(1,[game.v1._x + shot._x,game.v1._y + shot._y,this.first._x,this.first._y,this.second._x,this.second._y,
      this.first.fly.hp,this.second.fly.hp,shot.dm,game.b1._currentframe]);
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe != 369 || game.ctrl != 1) return;
   if(this.first == undefined)
   {
      game.lv1.d = 1000;
      game.plane._x = 150;
      game.plane._y = 250;
      if(this.withNuclear)
      {
         game.mnc = 1;
         game.mhm = 0;
      }
      this.first = game.lv1.attachMovie("satellite", "__mixedFirst", 1200, {_x:-100,__mixedSlot:1});
      this.second = game.lv1.attachMovie("satellite", "__mixedSecond", 1201, {_x:-100,__mixedSlot:2});
   }
   var shot = game.v1.vc;
   if(!this.placed && this.detectors[1] != undefined && this.detectors[2] != undefined)
   {
      this.first._x = -100;
      this.second._x = -100;
      this.ready = 1;
   }
   this.emit(0,[game.b1._currentframe,this.ready,game.score,this.first.fly.hp,this.second.fly.hp,shot._currentframe,
      game.n1.nc._currentframe,game.n1.nc.nc._currentframe]);
   this.tick++;
};
"""


def place_edge_detectors(observer, edge_axis):
    if edge_axis == "x":
        observer = replace_once(observer, "   this.first._x += x - (first.xMin + first.xMax) / 2;",
                                "   this.first._x += gun.xMax - first.xMin;")
        observer = replace_once(observer, "   this.second._x += x - (second.xMin + second.xMax) / 2;",
                                "   this.second._x += gun.xMin - second.xMax - 0.05;")
        observer = replace_once(observer, "   this.first.fly.hp =", """   for(var slot = 1; slot <= 2; slot++)
   {
      var satellite = slot == 1 ? this.first : this.second;
      var targetEdge = slot == 1 ? Math.round(gun.xMax * 20) : Math.round(gun.xMin * 20) - 1;
      for(var attempt = 0; attempt < 4; attempt++)
      {
         var bounds = this.detectors[slot].getBounds(game);
         var actualEdge = Math.round((slot == 1 ? bounds.xMin : bounds.xMax) * 20);
         if(actualEdge == targetEdge) break;
         var origin = Math.round(satellite._x * 20);
         satellite._x = (origin + (actualEdge < targetEdge ? 1 : -1) + 0.01) / 20;
      }
   }
   this.first.fly.hp =""")
    if edge_axis == "y":
        observer = replace_once(observer, "(y - (first.yMin + first.yMax) / 2)", "(gun.yMax - first.yMin)")
        observer = replace_once(observer, "(y - (second.yMin + second.yMax) / 2)", "(gun.yMax - second.yMin + 0.05)")
        observer = replace_once(observer, "   this.first.fly.hp =", """   for(var slot = 1; slot <= 2; slot++)
   {
      var satellite = slot == 1 ? this.first : this.second;
      var targetTop = Math.round(gun.yMax * 20) + slot - 1;
      for(var attempt = 0; attempt < 4; attempt++)
      {
         var actualTop = Math.round(this.detectors[slot].getBounds(game).yMin * 20);
         if(actualTop == targetTop) break;
         var origin = Math.round(satellite._y * 20);
         satellite._y = (origin + (actualTop < targetTop ? 1 : -1) + 0.01) / 20;
      }
   }
   this.first.fly.hp =""")
        observer = replace_once(observer, "   game.shoot = 0;", "   game.shoot = 0;\n   game.plane._x = 275;")
    return replace_once(observer, "   this.emit(1,", """   for(var slot = 1; slot <= 2; slot++)
   {
      var placed = this.detectors[slot].getBounds(game);
      this.emit(6,[slot,placed.xMin,placed.yMin,placed.xMax,placed.yMax,gun.xMin,gun.yMin,gun.xMax,gun.yMax]);
   }
   this.emit(1,""")


def validate_edge_detectors(rows, tick, axis):
    touching, separate = (row for row in rows if row[0] == 6 and row[1] == tick)
    if axis == "x":
        delta = touching[3] - touching[9]
        gap = separate[7] - separate[5]
    else:
        delta = touching[4] - touching[10]
        gap = separate[4] - separate[10]
    if abs(delta) > 1e-9 or abs(gap - 0.05) > 1e-9:
        raise ValueError(f"Expected an exact edge and one-twip separation: {touching}, {separate}")


def instrument(swf, modified, jar, scratch, low_slot, with_bomb, with_nuclear, with_laser=False, edge_axis=None,
               laser_first=False):
    sources = scratch / "export/scripts"

    def write(filename, content):
        path = sources / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    root = "frame_369/DoAction.as"
    observer = OBSERVER.replace("observer.tick = 0;",
        f"observer.tick = 0;\nobserver.lowSlot = {low_slot};\nobserver.withBomb = {int(with_bomb)};"
        f"\nobserver.withNuclear = {int(with_nuclear)};")
    if with_laser:
        observer = (observer.replace("game.v1.vc", "game.l1.ls").replace("game.v1._", "game.l1._")
                    .replace("game.b1", "game.b2").replace("      game.lv1.d = 1000;", """      game.lv1.d = 1000;
      game.gvc = 0;
      game.gls = 1;
      game.gps = 0;"""))
    if laser_first:
        observer = replace_once(observer, "      this.first = game.lv1.attachMovie", """
      if(game.l1.ls._currentframe != 3)
      {
         this.emit(0,[game.b2._currentframe,1,game.score]);
         this.tick++;
         return;
      }
      this.emit(7,[game.l1._y,game.l1.ls.ls._y]);
      this.first = game.lv1.attachMovie""")
        observer = replace_once(observer, "   if(!this.placed && this.detectors", """
   if(!this.placed) shot.ls._y = -54;
   if(!this.placed && this.detectors""")
    if with_laser and edge_axis:
        observer = replace_once(observer, "   if(!this.placed && this.detectors", """
   var blast = game.itemc["hit" + game.id];
   this.emit(8,[game.l1._y,shot.ls._y,blast._x,blast._y]);
   if(!this.placed && this.detectors""")
    if edge_axis:
        observer = place_edge_detectors(observer, edge_axis)
    write(root, (SOURCE / root).read_text(encoding="utf-8") + observer)
    detector = "DefineSprite_106/frame_1/DoAction.as"
    action = (SOURCE / detector).read_text(encoding="utf-8")
    registration = """var markedSlot = _parent._parent._parent.__mixedSlot;
if(markedSlot != undefined) _root.__mixed.detectors[markedSlot] = this;
"""
    action = replace_once(action, "   var _loc2_ = _parent;", """   var _loc2_ = _parent;
   var probe = _loc1_.__mixed;
   var ship = _loc2_._parent._parent;
   var slot = ship.__mixedSlot;
   if(slot != undefined) probe.place(_loc1_);""" + ("""
   if(slot != undefined && probe.placed)
   {
      for(var lane = 2; lane <= 6; lane++) _loc1_["l" + lane]._x = -180;
   }""" if with_laser else ""))
    shot = """            _loc1_.v1.vc.vc.play();
            _loc2_.play();
            _loc2_._parent.hp -= _loc1_.v1.vc.dm;
            _loc1_.score += Math.floor(_loc1_.v1.vc.dm / 10) * 10 + 10;"""
    if with_laser:
        shot = (shot.replace("v1.vc.vc", "l1.ls.ls").replace("v1.vc", "l1.ls")
                .replace("Math.floor", "Math.ceil").replace(" * 10 + 10", " * 10"))
    log_shot = """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
""" + shot + """
            if(slot != undefined && probe.placed)
            {
               var targetBounds = this.getBounds(_loc1_);
               var shotBounds = _loc1_.v1.vc.getBounds(_loc1_);
               probe.emit(2,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.v1.vc.dm,
                  _loc1_.v1._x + _loc1_.v1.vc._x,_loc1_.v1._y + _loc1_.v1.vc._y,
                  _loc1_.v1.vc._currentframe,_loc1_.v1.vc.vc._currentframe,
                  ship._x,ship._y,_loc1_.b1._currentframe,
                  targetBounds.xMin,targetBounds.yMin,targetBounds.xMax,targetBounds.yMax,
                  shotBounds.xMin,shotBounds.yMin,shotBounds.xMax,shotBounds.yMax]);
            }"""
    if with_laser:
        log_shot = log_shot.replace("v1.vc.vc", "l1.ls.ls").replace("v1.vc", "l1.ls").replace("v1._", "l1._").replace("b1._", "b2._")
    action = replace_once(action, shot, log_shot)
    bomb = """         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;"""
    if with_laser:
        bomb = bomb.replace("b1.dm", "b2.dm")
    log_bomb = """         var hpBefore = _loc2_._parent.hp;
         var scoreBefore = _loc1_.score;
""" + bomb + """
         if(slot != undefined && probe.placed)
            probe.emit(3,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.b1.dm,_loc1_.b1._currentframe]);"""
    action = replace_once(action, bomb, log_bomb.replace("b1.", "b2.") if with_laser else log_bomb)
    nuclear = """            _loc1_.n1.nc.nc.play();
            _loc2_.play();
            _loc2_._parent.hp -= _loc1_.n1.nc.dm;
            _loc1_.score += Math.ceil(_loc1_.n1.nc.dm / 10) * 10;"""
    log_nuclear = """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
""" + nuclear + """
            if(slot != undefined && probe.placed)
            {
               var bounds = _loc1_.n1.nc.getBounds(_loc1_);
               probe.emit(5,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.n1.nc.dm,
                  _loc1_.n1.nc._currentframe,_loc1_.n1.nc.nc._currentframe,_loc1_.b1._currentframe,
                  bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax]);
            }"""
    action = replace_once(action, nuclear, log_nuclear.replace("b1.", "b2.") if with_laser else log_nuclear)
    write(detector, registration + action)
    defeat = "DefineSprite_189/frame_6/DoAction.as"
    action = (SOURCE / defeat).read_text(encoding="utf-8")
    write(defeat, action + """
if(_parent.__mixedSlot != undefined)
   _root.__mixed.emit(4,[_parent.__mixedSlot,hp,_root.score,_parent.xp,_parent.yp]);
""")
    subprocess.run(["java", "-jar", jar.resolve(), "-importScript", swf.resolve(), modified, sources.parent], check=True)
    original_header, old_tags = base.root_tags(swf)
    modified_header, new_tags = base.root_tags(modified)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), new in zip(old_tags, new_tags, strict=True) if (frame, tag, data) != new]
    expected = {(369, 12, None), *((frame, tag, struct.unpack_from("<H", data)[0])
                for frame, tag, data in old_tags if tag == 39 and struct.unpack_from("<H", data)[0] in {106, 189})}
    if original_header != modified_header or set(changes) != expected:
        raise ValueError(f"Unexpected source changes: {changes}")
    return changes


def capture(browser, origin, with_bomb, sample_ticks=11, hold_fire=False):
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
        base.wait_for_state(page, "row[0] === 0 && row[3] === 1")
        if with_bomb:
            base.tap_key(page, "x")
            base.wait_for_state(page, "row[0] === 0 && row[2] >= 17")
        if hold_fire:
            page.keyboard.down("z")
            base.wait_for_state(page, "row[0] === 1")
        else:
            base.wait_on_key(page, "z", "row[0] === 1")
        tick = page.evaluate("window.stageTrace.find(row => row[0] === 1)[1]")
        base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=tick + sample_ticks)
        return page.evaluate("window.stageTrace")
    except Exception:
        print("Last source events:", page.evaluate("window.stageTrace.slice(-20)"), flush=True)
        raise
    finally:
        page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--low-slot", type=int, choices=(0, 1, 2), required=True)
    parser.add_argument("--no-bomb", action="store_true")
    parser.add_argument("--nuclear", action="store_true")
    parser.add_argument("--laser", action="store_true")
    parser.add_argument("--laser-first", action="store_true", help="Spawn satellites after the first beam launches")
    parser.add_argument("--edge-axis", choices=("x", "y"), help="Compare a shared edge with a one-twip gap")
    parser.add_argument("--sample-ticks", type=int, default=11)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with_bomb = not args.no_bomb
    if args.laser_first and (not args.laser or args.edge_axis != "y"):
        parser.error("--laser-first requires --laser --edge-axis y")
    if args.edge_axis and (with_bomb or args.nuclear or args.low_slot != 1):
        parser.error("--edge-axis requires --no-bomb --low-slot 1 and a single primary weapon")
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-mixed-contacts-") as name, sync_playwright() as playwright:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.low_slot, with_bomb,
                             args.nuclear, args.laser, args.edge_axis, args.laser_first)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
            args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                rows = capture(browser, f"http://127.0.0.1:{server.server_port}", with_bomb, args.sample_ticks)
            finally:
                server.shutdown()
                worker.join()
        version = browser.version
        browser.close()
    anchor = next(row for row in rows if row[0] == 1)
    tick = anchor[1]
    contacts = [row for row in rows if row[1] == tick and row[0] in (2, 3, 5)]
    kinds = [2] + ([5] if args.nuclear else []) + ([3] if with_bomb else [])
    expected = [(kind, slot) for slot in ((1,) if args.edge_axis else (1, 2)) for kind in kinds]
    if [(row[0], row[2]) for row in contacts] != expected:
        raise ValueError(f"Expected mixed contacts near {anchor}: {[row for row in rows if row[1] >= anchor[1]]}")
    if args.edge_axis:
        validate_edge_detectors(rows, tick, args.edge_axis)
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = {"source_sha256": digest, "ruffle": ruffle, "browser": version, "root_tag_changes": changes, "low_slot": args.low_slot,
              "red_bomb": with_bomb and not args.laser, "blue_bomb": with_bomb and args.laser,
              "nuclear": args.nuclear, "laser": args.laser,
              "fields": {key: value.split() for key, value in FIELDS.items()}, "trace": rows}
    if args.edge_axis:
        result["edge_axis"] = args.edge_axis
        result["fields"][6] = EDGE_FIELDS
    if args.laser_first:
        result["laser_first"] = True
        result["fields"][7] = "kind tick holder_y launch_local_y".split()
    if args.laser and args.edge_axis:
        result["fields"][8] = "kind tick holder_y local_y hit_x hit_y".split()
    args.output.write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print("Anchor and contacts:", anchor, contacts)


if __name__ == "__main__":
    main()
