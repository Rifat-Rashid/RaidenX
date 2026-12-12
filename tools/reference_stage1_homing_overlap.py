"""Trace one original level-one Homing missile through two overlapping satellite detectors."""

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
from reference_stage1_mixed_contacts import EDGE_FIELDS, SOURCE, capture, place_edge_detectors
from reference_stage1_red_bomb import replace_once


FIELDS = {
    0: "kind tick bomb_frame ready score hp1 hp2 shot_frame",
    1: "kind tick shot_x shot_y target_x1 target_y1 target_x2 target_y2 hp1 hp2 damage bomb_frame",
    2: "kind tick slot hp_before score_before hp_after score_after damage shot_x shot_y shot_frame impact_frame target_x target_y bomb_frame target_x_min target_y_min target_x_max target_y_max shot_x_min shot_y_min shot_x_max shot_y_max shot_rotation",
    3: "kind tick slot hp_before score_before hp_after score_after damage bomb_frame",
    4: "kind tick slot hp score x y",
    5: "kind tick slot hp_before score_before hp_after score_after damage shot_frame impact_frame",
}


OBSERVER = """
var observer = _root.createEmptyMovieClip("__mixed", 1048000);
observer.detectors = [];
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.place = function(game)
{
   var shot = game.h1.hm;
   if(this.placed || !this.ready || (this.withBomb && game.b1._currentframe < 17) || shot._currentframe != 6) return;
   var gun = shot.getBounds(game);
   var x = (gun.xMin + gun.xMax) / 2;
   var y = (gun.yMin + gun.yMax) / 2;
   if(y < 30 || y > 295) return;
   var primaryDamage = 0;
   if(this.withVulcan)
   {
      var primary = game.v1.vc;
      if(primary._currentframe != 3) return;
      var vulcan = primary.getBounds(game);
      game.v1._x += x - (vulcan.xMin + vulcan.xMax) / 2;
      game.v1._y += y - (vulcan.yMin + vulcan.yMax) / 2;
      game.v2._x = -180;
      game.v2._y = -180;
      game.v3._x = -180;
      game.v3._y = -180;
      primaryDamage = primary.dm;
   }
   this.placed = true;
   game.shoot = 0;
   game.plane._y = 332;
   game.h2._x = -180;
   game.h2._y = -180;
   var first = this.detectors[1].getBounds(game);
   var second = this.detectors[2].getBounds(game);
   this.first._x += x - (first.xMin + first.xMax) / 2;
   this.second._x += x - (second.xMin + second.xMax) / 2;
   this.first._y += (y - (first.yMin + first.yMax) / 2) / 0.9953155517578125;
   this.second._y += (y - (second.yMin + second.yMax) / 2) / 0.9953155517578125;
   this.first.fly.hp = this.lowSlot == 1 ? shot.dm + primaryDamage : 500;
   this.second.fly.hp = this.lowSlot == 2 ? shot.dm + primaryDamage : 500;
   this.emit(1,[game.h1._x,game.h1._y,this.first._x,this.first._y,this.second._x,this.second._y,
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
      if(!this.withVulcan) game.gvc = 0;
      game.mnc = 0;
      game.mhm = 1;
      this.first = game.lv1.attachMovie("satellite", "__mixedFirst", 1200, {_x:-100,__mixedSlot:1});
      this.second = game.lv1.attachMovie("satellite", "__mixedSecond", 1201, {_x:-100,__mixedSlot:2});
   }
   if(!this.placed && this.detectors[1] != undefined && this.detectors[2] != undefined)
   {
      this.first._x = -100;
      this.second._x = -100;
      this.ready = 1;
   }
   this.emit(0,[game.b1._currentframe,this.ready,game.score,this.first.fly.hp,this.second.fly.hp,game.h1.hm._currentframe]);
   this.tick++;
};
"""


def sample_homing_hit_test(observer, axis):
    coordinate = "_x" if axis == "x" else "_y"
    direction = "(slot == 1 ? 1 : -1)" if axis == "x" else "1"
    return replace_once(observer, "   for(var slot = 1; slot <= 2; slot++)\n   {\n      var placed =", f"""   for(var slot = 1; slot <= 2; slot++)
   {{
      var satellite = slot == 1 ? this.first : this.second;
      var detector = this.detectors[slot];
      var direction = {direction};
      var origin = Math.round(satellite.{coordinate} * 20);
      var lastHit = undefined;
      var firstMiss = undefined;
      for(var step = -4; step <= 4; step++)
      {{
         var candidate = origin + direction * step;
         satellite.{coordinate} = (candidate + 0.01) / 20;
         if(detector.hitTest(shot)) lastHit = candidate;
         else if(lastHit != undefined)
         {{
            firstMiss = candidate;
            break;
         }}
      }}
      var chosen = slot == 1 ? lastHit : firstMiss;
      satellite.{coordinate} = (chosen + 0.01) / 20;
      this.emit(7,[slot,lastHit,firstMiss,chosen,Number(detector.hitTest(shot)),game.h1._rotation]);
   }}
   for(var slot = 1; slot <= 2; slot++)
   {{
      var placed =""")


def instrument(swf, modified, jar, scratch, low_slot, with_bomb, with_vulcan, edge_axis=None, edge_angle=None,
               edge_level=1):
    sources = scratch / "export/scripts"

    def write(filename, content):
        path = sources / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    root = "frame_369/DoAction.as"
    config = f"observer.tick = 0;\nobserver.lowSlot = {low_slot};\nobserver.withBomb = {int(with_bomb)};\nobserver.withVulcan = {int(with_vulcan)};"
    observer = replace_once(OBSERVER, "observer.detectors = [];", config + "\nobserver.detectors = [];")
    if edge_axis:
        observer = place_edge_detectors(observer, edge_axis)
        observer = sample_homing_hit_test(observer, edge_axis)
        observer = replace_once(observer, "      game.mhm = 1;", f"      game.mhm = {edge_level};")
        observer = replace_once(observer, "   game.h2._x = -180;\n   game.h2._y = -180;", """   for(var lane = 2; lane <= 8; lane++)
   {
      var sibling = game["h" + lane];
      sibling._x = -180;
      sibling._y = -180;
   }""")
    if edge_angle is not None:
        observer = replace_once(observer, "   var gun = shot.getBounds(game);",
                                f"   game.h1._rotation = {edge_angle};\n   var gun = shot.getBounds(game);")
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
   if(slot != undefined) probe.place(_loc1_);""")
    shot = """            _loc1_.h1.hm.hm.play();
            _loc2_.play();
            _loc2_._parent.hp -= _loc1_.h1.hm.dm;
            _loc1_.score += 10;"""
    action = replace_once(action, shot, """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
""" + shot + """
            if(slot != undefined && probe.placed)
            {
               var targetBounds = this.getBounds(_loc1_);
               var shotBounds = _loc1_.h1.hm.getBounds(_loc1_);
               probe.emit(2,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.h1.hm.dm,
                  _loc1_.h1._x,_loc1_.h1._y,_loc1_.h1.hm._currentframe,_loc1_.h1.hm.hm._currentframe,
                  ship._x,ship._y,_loc1_.b1._currentframe,
                  targetBounds.xMin,targetBounds.yMin,targetBounds.xMax,targetBounds.yMax,
                  shotBounds.xMin,shotBounds.yMin,shotBounds.xMax,shotBounds.yMax,_loc1_.h1._rotation]);
            }""")
    if with_vulcan:
        primary = """            _loc1_.v1.vc.vc.play();
            _loc2_.play();
            _loc2_._parent.hp -= _loc1_.v1.vc.dm;
            _loc1_.score += Math.floor(_loc1_.v1.vc.dm / 10) * 10 + 10;"""
        action = replace_once(action, primary, """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
""" + primary + """
            if(slot != undefined && probe.placed)
               probe.emit(5,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.v1.vc.dm,
                  _loc1_.v1.vc._currentframe,_loc1_.v1.vc.vc._currentframe]);""")
    bomb = """         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;"""
    action = replace_once(action, bomb, """         var hpBefore = _loc2_._parent.hp;
         var scoreBefore = _loc1_.score;
""" + bomb + """
         if(slot != undefined && probe.placed)
            probe.emit(3,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.b1.dm,_loc1_.b1._currentframe]);""")
    write(detector, registration + action)

    defeat = "DefineSprite_189/frame_6/DoAction.as"
    write(defeat, (SOURCE / defeat).read_text(encoding="utf-8") + """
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


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--low-slot", type=int, choices=(0, 1, 2), default=1)
    parser.add_argument("--no-bomb", action="store_true")
    parser.add_argument("--vulcan", action="store_true")
    parser.add_argument("--edge-axis", choices=("x", "y"), help="Compare a shared edge with a one-twip gap")
    parser.add_argument("--edge-angle", type=int, choices=range(-180, 181), metavar="DEGREES",
                        help="Set a controlled Homing heading before the edge sample")
    parser.add_argument("--edge-level", type=int, choices=range(1, 5), default=1)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with_bomb = not args.no_bomb
    if args.edge_axis and (with_bomb or args.vulcan or args.low_slot != 1):
        parser.error("--edge-axis requires --no-bomb --low-slot 1 and a single Homing weapon")
    if (args.edge_angle is not None or args.edge_level != 1) and not args.edge_axis:
        parser.error("--edge-angle and higher --edge-level values require --edge-axis")
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-homing-overlap-") as name, sync_playwright() as playwright:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.low_slot, with_bomb,
                             args.vulcan, args.edge_axis, args.edge_angle, args.edge_level)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
            args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                rows = capture(browser, f"http://127.0.0.1:{server.server_port}", with_bomb)
            finally:
                server.shutdown()
                worker.join()
        version = browser.version
        browser.close()
    anchor = next(row for row in rows if row[0] == 1)
    tick = anchor[1]
    contacts = [row for row in rows if row[1] == tick and row[0] in (2, 3, 5)]
    kinds = ([5] if args.vulcan else []) + [2] + ([3] if with_bomb else [])
    expected = [(kind, slot) for slot in ((1,) if args.edge_axis else (1, 2)) for kind in kinds]
    if [(row[0], row[2]) for row in contacts] != expected:
        raise ValueError(f"Expected mixed contacts near {anchor}: {[row for row in rows if row[1] >= tick]}")
    if args.edge_axis:
        samples = [row for row in rows if row[0] == 7 and row[1] == tick]
        if [sample[2] for sample in samples] != [1, 2]:
            raise ValueError(f"Expected both detector sweeps: {samples}")
        for sample in samples:
            slot, last_hit, first_miss, chosen, hit, _ = sample[2:]
            if (last_hit is None or first_miss is None or abs(last_hit - first_miss) != 1
                    or (chosen, hit) != ((last_hit, 1) if slot == 1 else (first_miss, 0))):
                raise ValueError(f"Expected adjacent hit and miss positions: {sample}")
    final_hp = {1: anchor[8], 2: anchor[9]}
    score = contacts[0][4]
    for row in contacts:
        slot = row[2]
        if row[3:5] != [final_hp[slot], score]:
            raise ValueError(f"An extra contact changed the HP or score before a sampled hit: {row}")
        final_hp[slot], score = row[5:7]
    snapshot = next(row for row in rows if row[0] == 0 and row[1] == tick)
    if snapshot[4:7] != [score, final_hp[1], final_hp[2]]:
        raise ValueError(f"An extra contact changed the sampled HP or score: {snapshot}")
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = {"source_sha256": digest, "ruffle": ruffle, "browser": version, "root_tag_changes": changes,
              "low_slot": args.low_slot, "red_bomb": with_bomb, "vulcan": args.vulcan,
              "fields": {key: value.split() for key, value in FIELDS.items()}, "trace": rows}
    if args.edge_axis:
        result["edge_axis"] = args.edge_axis
        result["edge_level"] = args.edge_level
        result["fields"][6] = EDGE_FIELDS
        result["fields"][7] = "kind tick slot last_hit_twips first_miss_twips chosen_twips direct_hit heading".split()
        if args.edge_angle is not None:
            result["edge_angle"] = args.edge_angle
    args.output.write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print("Anchor and contacts:", anchor, contacts)


if __name__ == "__main__":
    main()
