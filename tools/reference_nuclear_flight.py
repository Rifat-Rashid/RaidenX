"""Record the original Nuclear slot and missile poses in an empty Stage 1."""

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
from reference_stage1_mixed_contacts import SOURCE, replace_once


PROBE = """
var nuclearProbe = _root.createEmptyMovieClip("__nuclearFlight",1048000);
nuclearProbe.tick = 0;
nuclearProbe.onEnterFrame = function()
{
   if(_root._currentframe != 369 || _root.ctrl != 1) return;
   if(this.tick == 0)
   {
      _root.lv1.d = 1000;
      _root.gvc = 0;
      _root.mhm = 0;
      _root.mnc = LEVEL;
      _root.plane._y = 256.35;
   }
   var row = [this.tick++,_root.plane._x,_root.plane._y];
   for(var i = 1; i <= 2; i++)
   {
      var holder = _root["n" + i];
      var missile = holder.nc;
      var art = missile.nc;
      row = row.concat([missile._currentframe,holder._x,holder._y,art._y,missile.velocity]);
   }
   trace("RAIDENX_PROBE," + row.join(","));
};
"""

TARGET_SETUP = """
      this.target = _root.lv1.attachMovie("satellite", "__nuclearTarget", 1200, {_x:-100,__nuclearTarget:true});
"""

TARGET_OBSERVER = """
   if(this.tick == 12) this.target.fly.hp = IMPACT_HP;
"""

TARGET_SAMPLE = """
   trace("RAIDENX_PROBE," + [row[0],_root.score,this.target.fly.hp,
      _root.n1.nc.nc._currentframe,_root.n2.nc.nc._currentframe,0].join(","));
"""

FLIGHT_BOUNDS_SAMPLE = """
   var firstHolder = _root.n1;
   var firstMissile = firstHolder.nc;
   if(firstMissile._currentframe > 1)
   {
      var art = firstMissile.nc;
      var box = firstMissile.getBounds(_root);
      var x = firstHolder._x + art._x;
      var y = firstHolder._y + art._y;
      trace("RAIDENX_PROBE," + [row[0],Math.round((box.xMin - x) * 20),Math.round((box.yMin - y) * 20),
         Math.round((box.xMax - x) * 20),Math.round((box.yMax - y) * 20),0,0,0,0].join(","));
      art._y = 0;
   }
"""

TARGET_DETECTOR = """
   var target = _loc2_._parent._parent;
   var probe = _loc1_.__nuclearFlight;
   if(target.__nuclearTarget && probe.tick >= 14)
   {
      var bounds = this.getBounds(_loc1_);
      target._x += 150 - (bounds.xMin + bounds.xMax) / 2;
      target._y += (208 - (bounds.yMin + bounds.yMax) / 2) / 0.9953155517578125;
      bounds = this.getBounds(_loc1_);
      trace("RAIDENX_PROBE," + [probe.tick,bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,0,0].join(","));
   }
"""


def capture(args, level):
    source = base.ROOT / "r.swf"
    digest = hashlib.sha256(source.read_bytes()).hexdigest()
    with TemporaryDirectory(prefix="raidenx-nuclear-flight-") as tmp, sync_playwright() as playwright:
        work = Path(tmp)
        served = work / "served"
        served.mkdir()
        action_path = Path("scripts/frame_369/DoAction.as")
        export = work / "export" / action_path
        export.parent.mkdir(parents=True)
        initial = (SOURCE / action_path.relative_to("scripts")).read_text(encoding="utf-8")
        observer = PROBE.replace("LEVEL", str(level)).replace("256.35", str(args.anchor_y))
        if args.prime_holders:
            observer = observer.replace("_root.mnc = " + str(level) + ";",
                                        f"_root.mnc = {level};\n      _root.n1.gotoAndStop({level});"
                                        f"\n      _root.n2.gotoAndStop({level});")
        gate = ""
        if args.fire_gap:
            start, end = args.fire_gap
            gate += f"\n   _root.shoot = this.tick >= {start} && this.tick < {end} ? 0 : 1;"
        observer = observer.replace("   var row = [this.tick++", gate + "\n   var row = [this.tick++")
        if args.impact:
            setup = TARGET_SETUP.replace('attachMovie("satellite"', f'attachMovie("{args.impact_actor}"')
            observer = replace_once(observer, "      _root.gvc = 0;", "      _root.gvc = 0;" + setup)
            if args.impact_actor != "fly":
                observer = replace_once(observer, "   var row =",
                                        TARGET_OBSERVER.replace("IMPACT_HP", str(args.impact_hp)) + "   var row =")
            if args.impact_actor == "tank":
                observer = replace_once(observer, "   var row =", """
   for(var name in _root.itemc)
      if(name.substr(0,4) == "shot") _root.itemc[name].removeMovieClip();
   var row =""")
            observer = replace_once(observer, '   trace("RAIDENX_PROBE," + row.join(","));',
                                    '   trace("RAIDENX_PROBE," + row.join(","));' + TARGET_SAMPLE)
        if args.flight_bounds:
            observer = replace_once(observer, '   trace("RAIDENX_PROBE," + row.join(","));',
                                    '   trace("RAIDENX_PROBE," + row.join(","));' + FLIGHT_BOUNDS_SAMPLE)
        export.write_text(initial + observer, encoding="utf-8")
        controller = Path(f"DefineSprite_{1498 + level}/frame_1/DoAction.as")
        controller_path = export.parents[1] / controller
        controller_path.parent.mkdir(parents=True)
        poll = """
if(_root.__nuclearFlight.tick != undefined)
{
   trace("RAIDENX_PROBE," + [_root.__nuclearFlight.tick,_root.n1.nc._currentframe,
      _root.n2.nc._currentframe,Key.isDown(_root.shtopt) && _root.shoot == 1 ? 1 : 0].join(","));
}
"""
        controller_action = (SOURCE / controller).read_text(encoding="utf-8")
        for slot in (1, 2):
            holder = f"_root.n{slot}"
            marker = f"{holder}.gotoAndStop({level});"
            controller_action = controller_action.replace(
                marker, f'trace("RAIDENX_PROBE," + [_root.__nuclearFlight.tick,{slot},'
                f'{holder}._currentframe,{holder}.nc._currentframe].join(",") + ",0");\n      ' + marker)
        controller_path.write_text(poll + controller_action, encoding="utf-8")
        if args.impact:
            detector_id = {"fly": 165, "satellite": 106, "tank": 12}[args.impact_actor]
            detector = Path(f"DefineSprite_{detector_id}/frame_1/DoAction.as")
            detector_path = export.parents[1] / detector
            detector_path.parent.mkdir(parents=True)
            detector_action = replace_once((SOURCE / detector).read_text(encoding="utf-8"),
                                           "   var _loc2_ = _parent;", "   var _loc2_ = _parent;" + TARGET_DETECTOR)
            for slot in (1, 2):
                marker = (f"            _loc1_.n{slot}.nc.nc.play();" if args.impact_actor == "fly"
                          else f"            _loc2_._parent.hp -= _loc1_.n{slot}.nc.dm;")
                detector_action = replace_once(detector_action, marker, marker + f"""
            if(target.__nuclearTarget)
            {{
               trace("RAIDENX_PROBE," + [probe.tick,{slot},_loc2_._parent.hp,_loc1_.n{slot}.nc.dm,
                  _loc1_.n{slot}.nc.nc._currentframe,_loc1_.n{slot}._y,_loc1_.n{slot}.nc.nc._y,0].join(","));
               var shotBounds = _loc1_.n{slot}.nc.getBounds(_loc1_);
               if(_loc1_.n{slot}.nc.nc._currentframe == 1)
                  trace("RAIDENX_PROBE," + [probe.tick,{slot},shotBounds.xMin,shotBounds.yMin,
                     shotBounds.xMax,shotBounds.yMax,_loc1_.n{slot}._y + _loc1_.n{slot}.nc.nc._y,0,0,0].join(","));
            }}
""")
            detector_path.write_text(detector_action, encoding="utf-8")
        patched = served / "reference.swf"
        subprocess.run(["java", "-jar", args.ffdec_jar.resolve(), "-importScript", source,
                        patched, work / "export"], check=True)
        header, tags = base.root_tags(source)
        sample_header, sample_tags = base.root_tags(patched)
        changed = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
                   for (frame, tag, data), new in zip(tags, sample_tags, strict=True) if (frame, tag, data) != new]
        expected = {(368, 39, 1498 + level), (369, 12, None)}
        if args.impact:
            expected.add((1 if detector_id == 12 else 3, 39, detector_id))
        if header != sample_header or set(changed) != expected:
            raise ValueError(f"Unexpected fixture changes: {changed}")
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome),
                                             args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            Thread(target=server.serve_forever, daemon=True).start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                page = browser.new_page(viewport={"width": 600, "height": 700})
                page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(origin + "/") else route.abort())
                page.goto(origin)
                page.evaluate("window.loadPromise")
                page.wait_for_timeout(900)
                page.mouse.click(300, 590)
                page.wait_for_timeout(10300)
                base.tap_key(page, "Enter")
                base.wait_for_state(page, "row.length === 13 && row[0] >= 2 && row[3] === 1 && row[8] === 1")
                if args.move_ship:
                    page.keyboard.down("ArrowRight")
                page.keyboard.down("z")
                last_tick = 75 if args.impact else 100
                base.wait_for_state(page, "row.length === 13 && row[0] >= arg", arg=last_tick)
                recorded = page.evaluate("last => window.stageTrace.filter(row => row[0] <= last)", last_tick)
            finally:
                server.shutdown()
                browser.close()
    if hashlib.sha256(source.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    rows = [row for row in recorded if len(row) == 13]
    if len(rows) != last_tick + 1 or rows[-1][0] != last_tick:
        raise ValueError("Incomplete flight trace")
    capture = {"source_sha256": digest, "level": level, "primed_holders": args.prime_holders,
            "fields": "tick ship_x ship_y [slot_frame holder_x holder_y local_y speed] x2",
            "trace": rows, "fire_gap": args.fire_gap,
            "poll_fields": "next_observer_tick slot_1_frame slot_2_frame fire_enabled_and_held",
            "polls": [row for row in recorded if len(row) == 4],
            "dispatch_fields": "next_observer_tick slot holder_frame missile_frame marker",
            "dispatches": [row for row in recorded if len(row) == 5]}
    if args.impact:
        capture.update(impact_actor=args.impact_actor, impact_hp=args.impact_hp,
                       combat=[row for row in recorded if len(row) == 6],
                       detector=[row for row in recorded if len(row) == 7],
                       contacts=[row for row in recorded if len(row) == 8],
                       contact_bounds=[row[:7] for row in recorded if len(row) == 10])
        if not capture["contacts"] or not capture["detector"]:
            raise ValueError("The source combat fixture did not hit the marked enemy")
    if args.flight_bounds:
        capture["flight_bounds_twips"] = [row[:5] for row in recorded if len(row) == 9]
        if len(capture["flight_bounds_twips"]) < 34:
            raise ValueError("The first slot did not complete its authored flight cycle")
    return capture


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path, required=True)
    parser.add_argument("--level", type=int, choices=range(1, 5), required=True)
    parser.add_argument("--prime-holders", action="store_true", help="Set both idle slot holders to the equipped level")
    parser.add_argument("--anchor-y", type=float, default=256.35, help="Stationary ship Y at the start of the replay")
    parser.add_argument("--fire-gap", type=int, nargs=2, metavar=("START", "END"),
                        help="Close the firing gate for this range of observer ticks")
    parser.add_argument("--move-ship", action="store_true", help="Move the ship sideways during the first volley")
    parser.add_argument("--impact", action="store_true", help="Place a high-HP satellite in both missile paths")
    parser.add_argument("--impact-actor", choices=("satellite", "fly", "tank"), default="satellite")
    parser.add_argument("--impact-hp", type=int, default=5000)
    parser.add_argument("--flight-bounds", action="store_true", help="Hold the first missile on-screen and record its nested art bounds")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.flight_bounds and args.impact:
        parser.error("--flight-bounds requires an empty stage")
    result = capture(args, args.level)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
