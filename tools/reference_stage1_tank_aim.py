"""Trace the original Stage 1 tank detector and visible barrel through the first ship hit."""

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
from reference_stage1_combat import capture


SCRIPTS = base.ROOT / "reverse_engineering/actionscript/scripts"
OBSERVER = Path(__file__).with_name("reference_stage1_combat_probe.as")
OPENING_X = {1: 83, 2: 221, 3: 247, 0: 179, -1: 136}
TANK_DEPTHS = (-1000, -1001, -1002)
FIRST_TICK = 850
LAST_TICK = 952
FIELDS = {
    20: "kind, raw_tick, tank_depth, tank_frame, ship_frame, ship_x, ship_y, cached_x, cached_y, "
        "target_dx, target_dy, target_heading, heading_before, turn_before, heading_after, turn_after",
    21: "kind, raw_tick, tank_depth, tank_frame, tank_heading, barrel_before, barrel_after, "
        "barrel_left, barrel_top, barrel_right, barrel_bottom",
    22: "kind, raw_tick, tank_depth, tank_frame, ship_frame, gone, cached_x, cached_y, heading",
    23: "kind, raw_tick, tank_depth, shot_id, raw_x, raw_y, raw_heading, display_x, display_y, display_heading",
    24: "kind, raw_tick, tank_depth, tank_frame, barrel_frame",
}


def replace_once(action, old, new):
    if action.count(old) != 1:
        raise ValueError(f"Expected one ActionScript anchor {old!r}")
    return action.replace(old, new)


def tracking(tank):
    depths = " || ".join(f"aimDepth == {depth}" for depth in TANK_DEPTHS)
    return f"""
      var aimTank = {tank};
      var aimDepth = aimTank.getDepth();
      var aimObserver = _root.__combatObserver;
      var traceAim = _root._currentframe == 369 && aimObserver.tick >= {FIRST_TICK}
         && aimObserver.tick < {LAST_TICK} && ({depths});"""


def instrument(source, target, ffdec, directory):
    scripts = directory / "export/scripts"

    def save(filename, action):
        destination = scripts / filename
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    save("frame_369/DoAction.as", OBSERVER.read_text(encoding="utf-8"))
    for symbol, depths in (("169_fly", (1, 2, 3)), ("191_satellite1", (0,)), ("190_satellite", (-1,))):
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SCRIPTS / filename).read_text(encoding="utf-8")
        roll = "_X = random(201) + 50;"
        anchors = "\n".join(f"   if(getDepth() == {depth}) _X = {OPENING_X[depth]};" for depth in depths)
        save(filename, replace_once(action, roll, f"{roll}\nif(_root._currentframe == 369)\n{{\n{anchors}\n}}"))

    detector = "DefineSprite_12/frame_1/DoAction.as"
    action = (SCRIPTS / detector).read_text(encoding="utf-8")
    gate = "if(_loc1_.plane._currentframe > 14)"
    action = replace_once(action, gate, tracking("_loc2_._parent._parent") + """
      var headingBefore = aimTank.rota;
      var turnBefore = turning;
      """ + gate)
    steer = "_loc2_._parent._parent.rota += turning;"
    save(detector, replace_once(action, steer, steer + """
      if(traceAim)
      {
         aimObserver.emit(20, aimDepth, [aimTank._currentframe, _loc1_.plane._currentframe,
            _loc1_.plane._x, _loc1_.plane._y, aimTank.xp, aimTank.yp,
            targetVectorX, targetVectorY, targetTheta, headingBefore, turnBefore, aimTank.rota, turning]);
      }"""))

    barrel = "DefineSprite_195/frame_1/PlaceObject2_194_6/CLIPACTIONRECORD onClipEvent(enterFrame).as"
    action = (SCRIPTS / barrel).read_text(encoding="utf-8")
    rotate = "_rotation = _parent._parent._parent._parent.rota + 180;"
    save(barrel, replace_once(action, rotate, tracking("_parent._parent._parent._parent") + """
      var barrelBefore = _rotation;
      """ + rotate + """
      if(traceAim)
      {
         var aimBounds = getBounds(_root);
         aimObserver.emit(21, aimDepth, [aimTank._currentframe, aimTank.rota, barrelBefore, _rotation,
            aimBounds.xMin, aimBounds.yMin, aimBounds.xMax, aimBounds.yMax]);
         if(aimDepth == -1000 && aimTank._currentframe >= 41 && aimTank._currentframe <= 43)
         {
            aimObserver.emit(24, aimDepth, [aimTank._currentframe, _currentframe]);
         }
      }"""))

    launch = "DefineSprite_198_tank/frame_41/DoAction.as"
    action = (SCRIPTS / launch).read_text(encoding="utf-8")
    action = tracking("this") + """
if(traceAim)
{
   aimObserver.emit(22, aimDepth, [_currentframe, _root.plane._currentframe, gone, xp, yp, rota]);
}
""" + action
    attach = '_root.itemc.attachMovie("shot","shot" + _root.id,_root.id,initObject);'
    save(launch, replace_once(action, attach, attach + """
   if(traceAim)
   {
      var aimShot = _root.itemc["shot" + _root.id];
      aimObserver.emit(23, aimDepth, [_root.id, initObject._x, initObject._y, initObject._rotation,
         aimShot._x, aimShot._y, aimShot._rotation]);
   }"""))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript",
                    source.resolve(), target, scripts.parent], check=True)
    header, original = base.root_tags(source)
    final_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(original, modified, strict=True)
               if (frame, tag, data) != after]
    if header != final_header or (369, 12, None) not in changes or len(changes) != 7 \
            or {sprite for _, tag, sprite in changes if tag == 39} != {12, 169, 190, 191, 195, 198}:
        raise ValueError(f"Unexpected root tags changed by the tank probe: {changes}")
    return changes


def summarize(rows):
    opening = {}
    for row in rows:
        if row[0] == 1 and row[20] in OPENING_X:
            opening.setdefault(row[20], row[3])
    if opening != OPENING_X:
        raise ValueError(f"Stage 1 opening actors differ: {opening}")
    states = {row[1]: row for row in rows if row[0] == 0}
    hit = next(row[1] for row in states.values() if row[11] == 1)
    fire = next(row[1] for row in states.values() if row[4] & 16)
    if hit != 925 or states[935][10] != 14 or states[936][10] != 15:
        raise ValueError("The held-fire route did not reproduce the first ship hit and frame-15 transition")
    trace = [row for row in rows if row[0] in FIELDS]
    for kind in (20, 21):
        first_tank = {row[1] for row in trace if row[0] == kind and row[2] == TANK_DEPTHS[0]}
        if not set(range(855, 947)).issubset(first_tank):
            raise ValueError(f"The first tank's turning interval is incomplete for trace kind {kind}. Rerun the random route.")
    launch = [row[0] for row in trace if row[1:3] == [884, TANK_DEPTHS[0]]]
    if 22 not in launch or 23 not in launch:
        raise ValueError(f"The first tank did not launch on tick 884: {launch}")
    if [row[3:] for row in trace if row[0] == 24] != [[41, 1], [42, 2], [43, 1]]:
        raise ValueError("The first tank's three muzzle poses are incomplete")
    return trace, fire, [[tick, states[tick][10], states[tick][4]] for tick in range(923, 938)]


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path,
                        default=base.ROOT / "reverse_engineering/reference/stage1-combat/tank-death-aim.json")
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage1-tank-aim-", dir=args.scratch_root) as name:
        directory = Path(name)
        served = directory / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, directory)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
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
                    capture(page, LAST_TICK)
                    rows, first_fire, ship_frames = summarize(page.evaluate("window.stageTrace"))
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
               "browser": browser_version,
               "ruffle": json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"],
               "root_tag_changes": changes, "opening_actor_x": OPENING_X, "first_fire_tick": first_fire,
               "ship_frame_fields": "observer_tick, ship_frame, input_mask", "ship_frames": ship_frames,
               "row_fields": FIELDS, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} original tank callbacks in {args.output}")


if __name__ == "__main__":
    main()
