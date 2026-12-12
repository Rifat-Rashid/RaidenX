"""Trace actual SWF Homing launch targets with controlled Stage 1 target rosters."""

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

from playwright.sync_api import TimeoutError as PlaywrightTimeout, sync_playwright

import reference_stage1 as base
from reference_stage1_mixed_contacts import SOURCE
from reference_stage1_red_bomb import replace_once


OBSERVER = """
var probe = _root.createEmptyMovieClip("__homingLaunch",1048000);
probe.tick = 0;
probe.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
probe.setRoster = function(count)
{
   _root.lv1.planeArray = [];
   for(var i = 0; i < count; i++)
      _root.lv1.planeArray.push({index:i,xp:50 + i * 24,yp:100});
};
probe.onEnterFrame = function()
{
   this.tick++;
   if(this.ready || _root._currentframe != 369 || _root.ctrl != 1) return;
   _root.lv1.d = 1000;
   _root.gvc = 0;
   _root.mnc = 0;
   _root.mhm = LEVEL;
   this.setRoster(ROSTER);
   this.ready = true;
   this.emit(0,[LEVEL,ROSTER]);
};
"""

RETARGET_PROBE = """
probe.cases = [];
probe.setupFlight = function(clip)
{
   var holder = clip._parent;
   var frame = clip._currentframe;
   if(holder.hid != 1 || this.frame == frame) return false;
   this.frame = frame;
   this.sample = this.cases[frame];
   if(LEVEL == 4 && frame == 4) return true;
   holder._x = 150;
   holder._y = 150;
   if(this.sample == undefined) return false;
   var sample = this.sample;
   holder._x = sample[0];
   holder._y = sample[1];
   holder._rotation = sample[2];
   var candidate = {index:0,xp:sample[3],yp:sample[4]};
   _root.lv1.planeArray = sample[6] == 1 ? [candidate] : [];
   clip.targ = sample[5] == 1 ? candidate : (sample[5] == 2 ? {index:1,xp:150,yp:100,gone:1} : undefined);
   clip.xSpeed = 0;
   clip.ySpeed = 0;
   if(sample[7] == 0) _root.mhm = 0;
   return true;
};
probe.finishFlight = function(clip)
{
   if(clip._parent.hid != 1 || this.sample == undefined) return;
   var holder = clip._parent;
   this.emit(3,[this.frame].concat(this.sample).concat([
      clip.targ.index,holder._x,holder._y,holder._rotation]));
   this.sample = undefined;
   _root.mhm = LEVEL;
};
"""

CONTACT_PROBE = """
probe.combat = function()
{
   if(DETECTOR_FIRST && this.tick == this.readyTick + 17) _root.shoot = 1;
   var holder = _root.h1;
   var missile = holder.hm;
   if(this.armed == undefined && missile._currentframe >= 4)
   {
      _root.shoot = 0;
      for(var slot = 2; slot <= 8; slot++) _root["h" + slot]._x = -250;
      holder._x = 150;
      holder._y = 150;
      holder._rotation = 0;
      missile.xSpeed = 0;
      missile.ySpeed = 0;
      missile.targ = undefined;
      this.setRoster(0);
   }
   if(this.armed == undefined && this.detector != undefined && missile._currentframe >= 5)
   {
      var bounds = missile.getBounds(_root);
      this.edge = bounds.yMin - 0.05;
      this.armed = this.tick;
      this.satellite.fly.hp = CONTACT_HP;
      this.emit(6,[missile._currentframe,holder._x,holder._y,holder._rotation,bounds.yMin,this.edge]);
   }
   if(this.armed != undefined)
      this.emit(7,[missile._currentframe,holder._x,holder._y,holder._rotation,this.satellite.fly.hp,_root.score]);
};
"""

CONTACT_DETECTOR = """
   var probe = _loc1_.__homingLaunch;
   var target = _loc2_._parent._parent;
   if(target.__homingTarget)
   {
      if(probe.detector == undefined)
      {
         probe.detector = this;
         probe.emit(10,[]);
      }
      if(probe.armed != undefined)
      {
         var bounds = this.getBounds(_loc1_);
         target._x += 150 - (bounds.xMin + bounds.xMax) / 2;
         target._y += (probe.edge - bounds.yMax) / 0.9953155517578125;
         bounds = this.getBounds(_loc1_);
         probe.emit(8,[bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax]);
      }
      else target._x = -450;
   }
"""


def retarget_cases(level):
    # x, y, heading, candidate x and y, prior target state, roster populated, Homing equipped.
    rear = [150, 150, 0, 150, 230, 0, 1, 1]
    held = [150, 150, 0, 150, 230, 1, 1, 1]
    gone = [150, 150, 0, 150, 230, 2, 1, 1]
    empty = [150, 150, 0, 150, 230, 0, 0, 1]
    switched = [150, 150, 0, 150, 230, 1, 1, 0]
    if level == 1:
        return {8: rear, 9: held, 10: switched, 11: [150, 150, 0, 150, 150, 1, 1, 1],
                32: empty, 33: gone, 34: gone, 63: held, 64: held}
    if level == 2:
        return {7: rear, 15: gone, 16: rear, 17: [50, 150, -30, 40, 135, 0, 1, 1],
                18: [40, 60, 0, 185, 55, 0, 1, 1], 19: [150, 150, 0, 150, 44, 0, 1, 1],
                20: [150, 150, 0, 220, 150, 0, 1, 1], 21: [150, 150, 0, 225, 151, 0, 1, 1],
                22: [150, 150, 180, 150, 261, 0, 1, 1], 23: [150, 150, 0, 150, 50, 0, 1, 1],
                33: gone, 34: gone, 63: held, 64: held}
    cases = {10: gone, 11: rear, 12: [150, 150, -15, 220, 150, 0, 1, 1],
             13: [150, 150, -16, 220, 150, 0, 1, 1], 14: held, 62: empty,
             63: [150, 150, 0, 150, 110, 2, 1, 1], 64: held}
    if level == 4:
        initial = [150, 150, 0, 230, 150, 1, 1, 1]
        cases.update({3: initial, 4: initial, 5: rear})
    else:
        cases[6] = rear
    return cases


def instrument(swf, modified, ffdec, scratch, level, roster, next_roster, cases=None, hold_second=0, contact=None,
               contact_heading=0, contact_actor="satellite", contact_hp=500):
    sources = scratch / "export/scripts"

    def write(name, content):
        path = sources / name
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(content, encoding="utf-8")

    root = "frame_369/DoAction.as"
    observer = OBSERVER.replace("LEVEL", str(level)).replace("ROSTER", str(roster))
    if contact:
        observer = replace_once(observer, "   if(this.ready ||", "   if(this.ready) this.combat();\n   if(this.ready ||")
        setup = """
   this.readyTick = this.tick;
   this.satellite = _root.lv1.attachMovie("satellite","__homingTarget",1200,{_x:-100,__homingTarget:true});
"""
        if contact == "detector-first":
            setup += "   _root.shoot = 0;\n"
        setup = setup.replace('attachMovie("satellite"', f'attachMovie("{contact_actor}"')
        observer = replace_once(observer, "   this.ready = true;", setup + "   this.ready = true;")
        observer += (CONTACT_PROBE.replace("DETECTOR_FIRST", "true" if contact == "detector-first" else "false")
                     .replace("holder._rotation = 0;", f"holder._rotation = {contact_heading};")
                     .replace("CONTACT_HP", str(contact_hp)))
        detector_id = {"fly": 165, "satellite": 106, "tank": 12}[contact_actor]
        detector = f"DefineSprite_{detector_id}/frame_1/DoAction.as"
        action = replace_once((SOURCE / detector).read_text(encoding="utf-8"), "   var _loc2_ = _parent;",
                              "   var _loc2_ = _parent;" + CONTACT_DETECTOR)
        for slot in range(1, 9):
            marker = (f"            _loc1_.h{slot}.hm.hm.play();" if contact_actor == "fly"
                      else f"            _loc2_._parent.hp -= _loc1_.h{slot}.hm.dm;")
            action = replace_once(action, marker, marker + f"""
            if(target.__homingTarget)
               probe.emit(9,[{slot},_loc1_.h{slot}.hm._currentframe,_loc1_.h{slot}._x,_loc1_.h{slot}._y,
                  _loc1_.h{slot}._rotation,_loc2_._parent.hp]);""")
        write(detector, action)
        impact = "DefineSprite_1431/frame_2/DoAction.as"
        action = replace_once((SOURCE / impact).read_text(encoding="utf-8"),
                              '_root.itemc.attachMovie("hblast","hblast" + _root.id,_root.id,initObject);',
                              """_root.itemc.attachMovie("hblast","hblast" + _root.id,_root.id,initObject);
if(_parent._parent.hid == 1)
   _root.__homingLaunch.emit(11,[initObject._x,initObject._y]);""")
        write(impact, action)
    if cases:
        observer += RETARGET_PROBE.replace("LEVEL", str(level))
        observer += "\n".join(f"probe.cases[{frame}] = {json.dumps(sample)};" for frame, sample in cases.items())
    write(root, (SOURCE / root).read_text(encoding="utf-8") + observer)
    launch = f"DefineSprite_{1431 + level}/frame_2/DoAction.as"
    action = (SOURCE / launch).read_text(encoding="utf-8")
    write(launch, replace_once(action, "gotoAndPlay(3);", """_root.__homingLaunch.emit(2,[_parent.hid,
   _root.lv1.planeArray.length,targ.index,_parent._rotation]);
gotoAndPlay(3);"""))

    if cases:
        functions = f"DefineSprite_{1431 + level}/frame_1/DoAction.as"
        action = (SOURCE / functions).read_text(encoding="utf-8")
        for method in ("getMovement", "getdir", "getdir2"):
            marker = f"function {method}()\n{{"
            if marker in action:
                action = replace_once(action, marker, marker + "\n   _root.__homingLaunch.setupFlight(this);")
        owner = "_loc1_" if level == 1 else "_loc2_"
        draw = f"targ = {owner}.lv1.planeArray[random({owner}.lv1.planeArray.length)];"
        action = replace_once(action, draw, draw + """
      if(_parent.hid == 1 && _root.__homingLaunch.sample != undefined)
         _root.__homingLaunch.emit(4,[_currentframe,_root.lv1.planeArray.length,targ.index]);""")
        marker = "   _loc1_._y -= ySpeed;"
        write(functions, replace_once(action, marker, marker + "\n   _root.__homingLaunch.finishFlight(this);"))

    controller = SOURCE / f"DefineSprite_{1493 + level}"
    if hold_second:
        action = controller / "frame_9/DoAction.as"
        write(action.relative_to(SOURCE), f"""var observer = _root.__homingLaunch;
var wasShooting = _root.shoot;
observer.secondChecks = (observer.secondChecks || 0) + 1;
if(observer.secondChecks <= {hold_second}) _root.shoot = 0;
observer.emit(5,[observer.secondChecks,_root.shoot]);
""" + action.read_text(encoding="utf-8") + "\n_root.shoot = wasShooting;\n")
    for path in sorted(controller.glob("frame_*/DoAction*.as")):
        action = path.read_text(encoding="utf-8")
        if "_parent.tg = random(" not in action:
            continue
        group = 1 if "_root.h5.hm.play()" in action else 0
        swap = f"_root.__homingLaunch.setRoster({next_roster});" if next_roster is not None and group == 0 else ""
        write(path.relative_to(SOURCE), action + f"\n_root.__homingLaunch.emit(1,[{group},"
              "_root.lv1.planeArray.length,_parent.tg]);\n" + swap)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), modified, sources.parent], check=True)
    header, original = base.root_tags(swf)
    modified_header, patched = base.root_tags(modified)
    changes = [(frame, tag, struct.unpack_from("<H", body)[0] if tag == 39 else None)
               for (frame, tag, body), new in zip(original, patched, strict=True) if (frame, tag, body) != new]
    expected = {None, 1431 + level, 1493 + level}
    if contact:
        expected.update((detector_id, 1431))
    if header != modified_header or {change[2] for change in changes} != expected:
        raise ValueError(f"Unexpected SWF fixture changes: {changes}")
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--level", type=int, choices=range(1, 5), required=True)
    parser.add_argument("--roster", type=int, choices=range(9), default=0)
    parser.add_argument("--next-roster", type=int, choices=range(9))
    parser.add_argument("--volleys", type=int, choices=(1, 2), default=1)
    parser.add_argument("--retarget", action="store_true", help="Capture controlled in-flight steering decisions")
    parser.add_argument("--hold-second", type=int, default=0,
                        help="Close the level 4 firing gate for this many second-group polling callbacks")
    parser.add_argument("--contact", choices=("missile-first", "detector-first"))
    parser.add_argument("--contact-heading", type=float, default=0, help="Missile heading for the controlled contact")
    parser.add_argument("--contact-actor", choices=("satellite", "fly", "tank"), default="satellite")
    parser.add_argument("--contact-hp", type=int, default=500)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    if args.hold_second < 0:
        parser.error("--hold-second must be nonnegative")
    if args.hold_second and (args.level != 4 or args.retarget):
        parser.error("--hold-second requires a level 4 launch capture")
    slots = 2 if args.level == 1 else 8 if args.level == 4 else 4
    cases = retarget_cases(args.level) if args.retarget else None
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()

    with tempfile.TemporaryDirectory(prefix="raidenx-homing-targets-") as tmp, sync_playwright() as playwright:
        scratch = Path(tmp)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.level,
                             args.roster, args.next_roster, cases, args.hold_second, args.contact, args.contact_heading,
                             args.contact_actor, args.contact_hp)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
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
                base.wait_for_state(page, "row[0] === 0")
                page.keyboard.down("z")
                last_slot = 5 if args.level == 4 else 1
                if args.contact:
                    try:
                        base.wait_for_state(page, "row[0] === 7 && window.stageTrace.filter(r => r[0] === 7).length >= 7")
                    except PlaywrightTimeout:
                        print(page.evaluate("window.stageTrace.slice(-30)"), flush=True)
                        raise
                elif cases:
                    base.wait_for_state(page, "row[0] === 3 && row[2] === arg", arg=max(cases))
                else:
                    base.wait_for_state(page, "row[0] === 2 && row[2] === arg[0] && "
                                        "window.stageTrace.filter(e => e[0] === 2 && e[2] === arg[0]).length >= arg[1]",
                                        arg=[last_slot, args.volleys])
                rows = page.evaluate("window.stageTrace")
            finally:
                server.shutdown()
                browser.close()
    launches = [row for row in rows if row[0] == 2][:slots * args.volleys]
    group_size = min(slots, 4)
    callback_order = [slot for end in range(group_size, slots + 1, group_size)
                      for slot in range(end, end - group_size, -1)]
    if not args.contact and [row[2] for row in launches] != callback_order * args.volleys:
        raise ValueError(f"Unexpected launch slots: {rows}")
    if cases and [row[2] for row in rows if row[0] == 3] != sorted(cases):
        raise ValueError(f"Incomplete retarget capture: {rows}")
    if args.hold_second:
        checks = [row[3] for row in rows if row[0] == 5]
        if checks[:args.hold_second + 1] != [0] * args.hold_second + [1]:
            raise ValueError(f"Unexpected second-group firing gate: {checks}")
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = {"source_sha256": digest, "level": args.level, "roster": args.roster, "next_roster": args.next_roster,
              "root_tag_changes": changes, "fields": {0: "kind tick level roster", 1: "kind tick group roster start",
                                                      2: "kind tick slot roster target heading"}, "trace": rows}
    if cases:
        result["fields"][3] = "kind tick frame x y heading candidate_x candidate_y prior roster equipped target moved_x moved_y rotated"
        result["fields"][4] = "kind tick frame roster drawn_index"
    if args.hold_second:
        result["fields"][5] = "kind tick second_group_check firing_gate"
    if args.contact:
        result["contact"] = args.contact
        result["contact_actor"] = args.contact_actor
        result["contact_hp"] = args.contact_hp
        result["fields"].update({6: "kind tick flight_frame x y heading missile_top target_bottom",
                                 7: "kind tick flight_frame x y heading target_hp score",
                                 8: "kind tick detector_left top right bottom",
                                 9: "kind tick slot flight_frame x y heading target_hp",
                                 10: "kind tick detector_registered", 11: "kind tick impact_x impact_y"})
        if sum(r[0] == 9 and r[2] == 1 for r in rows) != 1 or sum(r[0] == 11 for r in rows) != 1:
            raise ValueError("Expected one contact and impact for the marked Homing missile")
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    print(launches)


if __name__ == "__main__":
    main()
