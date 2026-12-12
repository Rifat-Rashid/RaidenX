"""Capture Laser and Vulcan flight, detector, and impact order in the original Stage 1 scripts."""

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
from reference_homing_targets import CONTACT_DETECTOR
from reference_stage1_mixed_contacts import SOURCE, capture
from reference_stage1_red_bomb import replace_once


OBSERVER = """
var probe = _root.createEmptyMovieClip("__laser",1048000);
probe.tick = 0;
probe.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
probe.attach = function()
{
   this.target = _root.lv1.attachMovie("ACTOR","__laserTarget",1200,{_x:-100,__laserTarget:true});
};
probe.onEnterFrame = function()
{
   this.tick++;
   if(_root._currentframe != 369 || _root.ctrl != 1) return;
   if(!this.ready)
   {
      this.ready = true;
      _root.lv1.d = 1000;
      _root.gvc = VULCAN_LEVEL;
      _root.gls = LASER_LEVEL;
      _root.mnc = 0;
      _root.mhm = 0;
      if(DETECTOR_FIRST) this.attach();
   }
   var holder = _root.l1;
   var beam = holder.ls;
   if(beam._currentframe == 3 && this.armed == undefined)
   {
      if(this.target == undefined) this.attach();
      _root.shoot = 0;
      holder._x = 150;
      holder._y = 204;
      beam.ls._y = -54;
      if(this.detector != undefined)
      {
         this.armed = this.tick;
         var bounds = beam.getBounds(_root);
         this.edge = bounds.yMin - 0.05;
         this.target.fly.hp = beam.dm;
         this.emit(1,[]);
         this.emit(6,[beam._currentframe,holder._x,150,0,bounds.yMin,this.edge,beam.dm]);
      }
   }
   if(this.armed != undefined)
      this.emit(7,[beam._currentframe,holder._x,holder._y + beam.ls._y,0,this.target.fly.hp,_root.score]);
   this.emit(0,[0,(!DETECTOR_FIRST || this.detector != undefined) ? 1 : 0]);
};
"""


def spread_observer(observer):
    observer = observer.replace("holder._y = 204;", "holder._y = 300;").replace("beam.vc._y = -54;", "beam.vc._y = 0;")
    observer = replace_once(observer, "this.edge = bounds.yMin - 0.05;", """
         var aim = {x:0,y:-180};
         holder.localToGlobal(aim);
         this.aimX = aim.x;
         this.edge = aim.y;
""")
    observer = replace_once(observer, "holder._x,150,0,bounds.yMin", "holder._x,300,holder._rotation,bounds.yMin")
    return replace_once(observer, "      this.emit(7,[beam._currentframe,holder._x,holder._y + beam.vc._y,0,this.target.fly.hp,_root.score]);", """
   {
      var point = {x:0,y:0};
      if(beam._currentframe == 3) beam.vc.localToGlobal(point);
      this.emit(7,[beam._currentframe,point.x,point.y,holder._rotation,this.target.fly.hp,_root.score,beam.vc._y]);
   }""")


def instrument(args, scratch, output):
    scripts = scratch / "export/scripts"

    def patch(name, transform):
        path = scripts / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(transform((SOURCE / name).read_text(encoding="utf-8")), encoding="utf-8")

    detector = 165 if args.actor == "fly" else 12
    vulcan = args.weapon == "vulcan"
    symbol = ({1: 1386, 8: 1389} if vulcan else {1: 1373, 8: 1382})[args.level]
    slot, clip = ("v1", "vc") if vulcan else ("l1", "ls")
    if args.lane:
        symbol = 1393
        slot += "bcde"[args.lane - 1]
    observer = (OBSERVER.replace("ACTOR", args.actor).replace("VULCAN_LEVEL", str(args.level if vulcan else 0))
                .replace("LASER_LEVEL", str(0 if vulcan else args.level))
                .replace("_root.l1", "_root." + slot).replace(".ls", "." + clip)
                .replace("DETECTOR_FIRST", str(args.order == "detector-first").lower()))
    if args.lane:
        observer = spread_observer(observer)
    patch("frame_369/DoAction.as", lambda text: text + observer)
    placement = CONTACT_DETECTOR.replace("__homingLaunch", "__laser").replace("__homingTarget", "__laserTarget")
    if args.lane:
        placement = replace_once(placement, "target._x += 150", "target._x += probe.aimX")

    def observe_detector(text):
        marker = "   var _loc2_ = _parent;"
        lanes = ([f"v{group}{suffix}" for group in range(1, 4) for suffix in ("", "b", "c", "d", "e")]
                 if vulcan else [f"l{lane}" for lane in range(1, 7)])
        isolate = "".join(f"   _loc1_.{lane}._x = -250;\n" for lane in lanes if lane != slot)
        text = replace_once(text, marker, marker + placement + isolate)
        hit = f"            _loc1_.{slot}.{clip}.{clip}.play();"
        return replace_once(text, hit, hit + f"""
            if(target.__laserTarget) probe.emit(9,[_loc1_.{slot}._y + _loc1_.{slot}.{clip}.{clip}._y]);""")

    patch(f"DefineSprite_{detector}/frame_1/DoAction.as", observe_detector)
    patch(f"DefineSprite_{symbol + 1}/frame_2/DoAction.as", lambda text: text + f"""
if(_parent == _root.{slot}) _root.__laser.emit(2,[1]);
""")
    patch(f"DefineSprite_{symbol}/frame_2/DoAction.as", lambda text: replace_once(text, "_parent.gotoAndStop(1);", """
if(_parent._parent == _root.SLOT)
{
   var blast = _root.itemc["hit" + _root.id];
   _root.__laser.emit(11,[_parent._parent._x + _X,blast._y,blast._x,blast._rotation]);
}
_parent.gotoAndStop(1);""".replace("SLOT", slot)))
    subprocess.run(["java", "-jar", args.ffdec_jar, "-importScript", args.swf, output, scripts.parent], check=True)
    header, original = base.root_tags(args.swf)
    updated_header, updated = base.root_tags(output)
    changes = [(frame, tag, struct.unpack_from("<H", body)[0] if tag == 39 else None)
               for (frame, tag, body), new in zip(original, updated, strict=True) if (frame, tag, body) != new]
    if header != updated_header or len(changes) != 4 or {row[2] for row in changes} != {None, detector, symbol, symbol + 1}:
        raise ValueError(changes)
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--weapon", choices=("laser", "vulcan"), default="laser")
    parser.add_argument("--actor", choices=("fly", "tank"), required=True)
    parser.add_argument("--level", type=int, choices=(1, 8), required=True)
    parser.add_argument("--lane", type=int, choices=range(5), default=0)
    parser.add_argument("--order", choices=("laser-first", "vulcan-first", "detector-first"), required=True)
    args = parser.parse_args()
    if args.lane and (args.weapon != "vulcan" or args.level != 8):
        parser.error("Spread lanes require level 8 Vulcan")
    if args.order not in ("detector-first", args.weapon + "-first"):
        parser.error("Order must match the selected weapon")
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="laser-contact-") as name, sync_playwright() as playwright:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args, scratch, served / "reference.swf")
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=args.chrome, args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            Thread(target=server.serve_forever, daemon=True).start()
            try:
                rows = capture(browser, f"http://127.0.0.1:{server.server_port}", False, 14 if args.lane else 6, True)
            finally:
                server.shutdown()
                browser.close()
    rows = [r for r in rows if r[0] not in (0, 1)]
    print(rows[:20])
    if any(sum(row[0] == kind for row in rows) != 1 for kind in (2, 6, 9, 10, 11)):
        raise ValueError("Expected a single launch, detector, placement, hit, and blast")
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    result = {"source_sha256": digest, "level": args.level, "contact_actor": args.actor, "contact": args.order,
              "contact_hp": next(r[8] for r in rows if r[0] == 6), "root_tag_changes": changes,
              "fields": {2: "kind tick slot", 6: "kind tick frame x y rotation beam_top target_bottom damage",
                         7: "kind tick frame x y rotation hp score", 8: "kind tick left top right bottom",
                         9: "kind tick holder_plus_local_y", 10: "kind tick", 11: "kind tick holder_plus_local_x blast_y final_blast_x rotation"},
              "trace": rows}
    folder = base.ROOT / f"reverse_engineering/reference/{args.weapon}-detector-order"
    folder.mkdir(exist_ok=True)
    label = f"{args.actor}-{args.level}-{args.order}"
    if args.lane:
        label += f"-lane{args.lane}"
        result["lane"] = args.lane
        result["fields"][7] += " local_y"
    (folder / f"{label}.json").write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
