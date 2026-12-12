"""Capture original Plasma, Homing, and purple-bomb contact order on two satellites."""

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
from reference_stage1_mixed_contacts import SOURCE, capture
from reference_stage1_red_bomb import replace_once


FIELDS = {
    0: "kind tick bomb_frame ready score hp1 hp2 roster plasma_damage homing_frame",
    1: "kind tick bomb_frame plasma_damage hp1 hp2 homing_damage roster target_x target_y beam_left beam_top beam_right beam_bottom bomb_left bomb_top bomb_right bomb_bottom homing_x homing_y homing_rotation",
    2: "kind tick slot hp_before score_before hp_after score_after damage assignment score_draw_1 score_draw_2 target_x_min target_y_min target_x_max target_y_max",
    3: "kind tick slot hp_before score_before hp_after score_after damage bomb_frame",
    4: "kind tick slot hp score x y",
    5: "kind tick slot hp_before score_before hp_after score_after damage missile_frame impact_frame",
    6: "kind tick score jitter target_slot target_x target_y ship_x ship_y aim damage",
}

OBSERVER = """
var observer = _root.createEmptyMovieClip("__plasmaProbe",1048000);
observer.tick = 0;
observer.detectors = [];
observer.emit = function(kind,values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.place = function(game)
{
   var bomb = game.b3;
   if(this.placed || !this.ready || bomb._currentframe < 17) return;
   var beam = game.plaz.plazma.getBounds(game);
   var purple = bomb.getBounds(game);
   var x = 150;
   var y = 180;
   if(beam.xMin > 155 || beam.xMax < 145 || beam.yMin > y || beam.yMax < y) return;
   if(purple.xMin > x || purple.xMax < x || purple.yMin > y || purple.yMax < y) return;
   var plasma = game.plane.plane.pctrl.plz;
   if(!(plasma.dm > 0)) return;
   var homing = 0;
   if(this.withHoming)
   {
      if(game.h1.hm._currentframe < 6 || !(game.h1.hm.dm > 0)) return;
      var missile = game.h1.hm.getBounds(game);
      game.h1._x += x - (missile.xMin + missile.xMax) / 2;
      game.h1._y += y - (missile.yMin + missile.yMax) / 2;
      game.h2._x = -180;
      game.h2._y = -180;
      homing = game.h1.hm.dm;
   }
   this.placed = true;
   var first = this.detectors[1].getBounds(game);
   var second = this.detectors[2].getBounds(game);
   this.first._x += x - (first.xMin + first.xMax) / 2;
   this.second._x += x - (second.xMin + second.xMax) / 2;
   this.first._y += (y - (first.yMin + first.yMax) / 2) / 0.9953155517578125;
   this.second._y += (y - (second.yMin + second.yMax) / 2) / 0.9953155517578125;
   this.first.fly.hp = this.lowSlot == 1 ? plasma.dm + homing : 500;
   this.second.fly.hp = this.lowSlot == 2 ? plasma.dm + homing : 500;
   this.emit(1,[bomb._currentframe,plasma.dm,this.first.fly.hp,this.second.fly.hp,homing,
      game.lv1.planeArray.length,x,y,beam.xMin,beam.yMin,beam.xMax,beam.yMax,
      purple.xMin,purple.yMin,purple.xMax,purple.yMax,game.h1._x,game.h1._y,game.h1._rotation]);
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
      game.gvc = 0;
      game.gls = 0;
      game.gps = this.plasmaLevel;
      game.mnc = 0;
      game.mhm = this.withHoming ? 1 : 0;
      this.first = game.lv1.attachMovie("satellite", "__plasmaFirst", 1210, {_x:-300,__mixedSlot:1});
      this.second = game.lv1.attachMovie("satellite", "__plasmaSecond", 1211, {_x:-300,__mixedSlot:2});
   }
   if(!this.placed && this.detectors[1] != undefined && this.detectors[2] != undefined)
   {
      this.first._x = -300;
      this.second._x = -300;
      this.ready = 1;
   }
   this.emit(0,[game.b3._currentframe,this.ready,game.score,this.first.fly.hp,this.second.fly.hp,
      game.lv1.planeArray.length,game.plane.plane.pctrl.plz.dm,game.h1.hm._currentframe]);
   this.tick++;
};
"""


def instrument(swf, modified, jar, scratch, low_slot, with_homing, plasma_level, beam_write=False):
    sources = scratch / "export/scripts"

    def write(filename, content):
        path = sources / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    root = "frame_369/DoAction.as"
    config = f"observer.lowSlot = {low_slot};\nobserver.withHoming = {int(with_homing)};\nobserver.plasmaLevel = {plasma_level};"
    write(root, (SOURCE / root).read_text(encoding="utf-8") + replace_once(OBSERVER, "observer.tick = 0;", "observer.tick = 0;\n" + config))
    detector = "DefineSprite_106/frame_1/DoAction.as"
    action = (SOURCE / detector).read_text(encoding="utf-8")
    registration = """var markedSlot = _parent._parent._parent.__mixedSlot;
if(markedSlot != undefined) _root.__plasmaProbe.detectors[markedSlot] = this;
"""
    action = replace_once(action, "   var _loc2_ = _parent;", """   var _loc2_ = _parent;
   var probe = _loc1_.__plasmaProbe;
   var slot = _loc2_._parent._parent.__mixedSlot;
   if(slot != undefined) probe.place(_loc1_);""")
    plasma = """            _loc2_._parent.hp -= _loc1_.plane.plane.pctrl.plz.dm;
            _loc1_.score += Math.round(Math.random() * Math.random() + 0.1) * 10;"""
    action = replace_once(action, plasma, """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
            _loc2_._parent.hp -= _loc1_.plane.plane.pctrl.plz.dm;
            var scoreDraw1 = Math.random();
            var scoreDraw2 = Math.random();
            _loc1_.score += Math.round(scoreDraw1 * scoreDraw2 + 0.1) * 10;
            if(slot != undefined && probe.placed)
            {
               var target = this.getBounds(_loc1_);
               probe.emit(2,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.plane.plane.pctrl.plz.dm,
                  assign,scoreDraw1,scoreDraw2,target.xMin,target.yMin,target.xMax,target.yMax]);
            }""")
    bomb = """         _loc2_._parent.hp -= _loc1_.b3.dm;
         _loc2_.play();
         _loc1_.score += 10;"""
    action = replace_once(action, bomb, """         var hpBefore = _loc2_._parent.hp;
         var scoreBefore = _loc1_.score;
""" + bomb + """
         if(slot != undefined && probe.placed)
            probe.emit(3,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.b3.dm,_loc1_.b3._currentframe]);""")
    homing = """            _loc1_.h1.hm.hm.play();
            _loc2_.play();
            _loc2_._parent.hp -= _loc1_.h1.hm.dm;
            _loc1_.score += 10;"""
    action = replace_once(action, homing, """            var hpBefore = _loc2_._parent.hp;
            var scoreBefore = _loc1_.score;
""" + homing + """
            if(slot != undefined && probe.placed)
               probe.emit(5,[slot,hpBefore,scoreBefore,_loc2_._parent.hp,_loc1_.score,_loc1_.h1.hm.dm,
                  _loc1_.h1.hm._currentframe,_loc1_.h1.hm.hm._currentframe]);""")
    write(detector, registration + action)
    defeat = "DefineSprite_189/frame_6/DoAction.as"
    write(defeat, (SOURCE / defeat).read_text(encoding="utf-8") + """
if(_parent.__mixedSlot != undefined)
   _root.__plasmaProbe.emit(4,[_parent.__mixedSlot,hp,_root.score,_parent.xp,_parent.yp]);
""")
    expected_tags = {(369, 12, None), (3, 39, 106), (3, 39, 189)}
    if beam_write:
        for frame in (2, 4):
            controller = f"DefineSprite_1465/frame_{frame}/DoAction.as"
            plasma_action = (SOURCE / controller).read_text(encoding="utf-8")
            plasma_action = replace_once(plasma_action, "         _root.lightning.gotoAndStop(1);", """         _root.lightning.gotoAndStop(1);
         if(_root.__plasmaProbe.placed)
            _root.__plasmaProbe.emit(6,[_root.score,rd,0,_root.plane._x + bound,_root.plane._y - 400,_root.plane._x,_root.plane._y,bound,dm]);""")
            write(controller, replace_once(plasma_action, "         _root.lightning._x = ene1.xp;", """         _root.lightning._x = ene1.xp;
      if(_root.__plasmaProbe.placed)
      {
         var probe = _root.__plasmaProbe;
         var targetSlot = ene1 == probe.first ? 1 : (ene1 == probe.second ? 2 : 0);
         probe.emit(6,[_root.score,rd,targetSlot,ene1.xp,ene1.yp,_root.plane._x,_root.plane._y,bound,dm]);
      }"""))
        expected_tags.add((368, 39, 1465))
    subprocess.run(["java", "-jar", jar.resolve(), "-importScript", swf.resolve(), modified, sources.parent], check=True)
    original_header, old_tags = base.root_tags(swf)
    modified_header, new_tags = base.root_tags(modified)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), new in zip(old_tags, new_tags, strict=True) if (frame, tag, data) != new]
    if original_header != modified_header or set(changes) != expected_tags:
        raise ValueError(f"Unexpected source changes: {changes}")
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--low-slot", type=int, choices=(1, 2), default=1)
    parser.add_argument("--plasma-level", type=int, choices=range(1, 9), default=1)
    parser.add_argument("--homing", action="store_true")
    parser.add_argument("--beam-write", action="store_true", help="Trace the level-one controller's locked beam write")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.beam_write and args.plasma_level != 1:
        parser.error("--beam-write requires --plasma-level 1")
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-plasma-purple-") as name, sync_playwright() as playwright:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.low_slot,
                             args.homing, args.plasma_level, args.beam_write)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
            args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                rows = capture(browser, f"http://127.0.0.1:{server.server_port}", True, hold_fire=args.beam_write)
            finally:
                server.shutdown()
                worker.join()
        browser_version = browser.version
        browser.close()
    anchor = next(row for row in rows if row[0] == 1)
    tick = anchor[1]
    contacts = [row for row in rows if row[1] == tick and row[0] in (2, 3, 5)]
    kinds = [2, 5, 3] if args.homing else [2, 3]
    expected = [(kind, slot) for slot in (1, 2) for kind in kinds]
    if [(row[0], row[2]) for row in contacts] != expected:
        raise ValueError(f"Expected all contacts near {anchor}: {contacts}")
    hp = {1: anchor[4], 2: anchor[5]}
    score = contacts[0][4]
    for row in contacts:
        slot = row[2]
        if row[3:5] != [hp[slot], score]:
            raise ValueError(f"An untracked contact changed scores or HP: {row}")
        hp[slot], score = row[5:7]
    snapshot = next(row for row in rows if row[0] == 0 and row[1] == tick)
    if snapshot[4:7] != [score, hp[1], hp[2]]:
        raise ValueError(f"Snapshot differs from sampled HP and score: {snapshot}")
    if args.beam_write and not any(row[0] == 6 for row in rows):
        raise ValueError("No level-one beam write was captured")
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    data = {"source_sha256": digest, "ruffle": version, "browser": browser_version, "root_tag_changes": changes,
            "low_slot": args.low_slot, "homing": args.homing, "plasma_level": args.plasma_level,
            "fields": {key: value.split() for key, value in FIELDS.items()}, "trace": rows}
    args.output.write_text(json.dumps(data, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Anchor: {anchor}. First contacts: {contacts}. Snapshot: {snapshot}")


if __name__ == "__main__":
    main()
