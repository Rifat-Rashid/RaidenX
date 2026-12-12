"""Trace the first Stage 1 flyer contact and its separate award callback."""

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
from reference_stage1_tank_aim import OBSERVER, OPENING_X, SCRIPTS, replace_once


FIELDS = {
    40: "kind, raw_tick, flyer_depth, outer_frame, health_frame, ship_frame, ship_x, ship_y, dd, cached_x, cached_y, "
        "body_left, body_top, body_right, body_bottom, ship_left, ship_top, ship_right, ship_bottom, hit, score, detector",
    41: "kind, raw_tick, flyer_depth, outer_frame, health_frame, gone, ship_frame, dd, score_before, score_after",
    42: "kind, raw_tick, index, ship_frame, ship_x, ship_y, dd, control_before, bombs_before",
    43: "kind, raw_tick, flyer_depth, outer_frame, health_frame, slot, wrapper_frame, shot_frame, hit, "
        "flyer_left, flyer_top, flyer_right, flyer_bottom, shot_left, shot_top, shot_right, shot_bottom",
    44: "kind, raw_tick, flyer_depth, outer_frame, health_frame, detector, red_hit, blue_hit, purple_hit, score",
    45: "kind, raw_tick, flyer_depth, outer_frame, health_frame, ship_frame, ship_x, ship_y, cached_x, cached_y, "
        "target_dx, target_dy, target_angle, rotation_before, turn_before, rotation_after, turn_after",
}


def instrument(swf, target, ffdec, directory):
    scripts = directory / "export/scripts"

    def save(name, action):
        destination = scripts / name
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    save("frame_369/DoAction.as", OBSERVER.read_text(encoding="utf-8"))
    for symbol, depths in (("169_fly", (1, 2, 3)), ("191_satellite1", (0,)), ("190_satellite", (-1,))):
        name = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SCRIPTS / name).read_text(encoding="utf-8")
        roll = "_X = random(201) + 50;"
        anchors = "\n".join(f"   if(getDepth() == {depth}) _X = {OPENING_X[depth]};" for depth in depths)
        save(name, replace_once(action, roll, f"{roll}\nif(_root._currentframe == 369)\n{{\n{anchors}\n}}"))

    early = "DefineSprite_166/frame_1/PlaceObject2_82_4/CLIPACTIONRECORD onClipEvent(enterFrame).as"
    for name, owner, detector in ((early, "_parent._parent._parent", 82),
                                  ("DefineSprite_165/frame_1/DoAction.as", "_loc2_._parent._parent", 165)):
        action = (SCRIPTS / name).read_text(encoding="utf-8")
        ship = "_root.plane.ha" if detector == 82 else "_loc1_.plane.ha"
        hook = f"      if(hitTest({ship}))"
        marker = f"""      var ramActor = {owner};
      if(_root._currentframe == 369 && ramActor.getDepth() == 1)
      {{
         var ramBounds = getBounds(_root);
         var ramShip = _root.plane.ha.getBounds(_root);
         _root.__combatObserver.emit(40, ramActor.getDepth(), [ramActor._currentframe, ramActor.fly._currentframe,
            _root.plane._currentframe, _root.plane._x, _root.plane._y, _root.plane.dd, ramActor.xp, ramActor.yp,
            ramBounds.xMin, ramBounds.yMin, ramBounds.xMax, ramBounds.yMax,
            ramShip.xMin, ramShip.yMin, ramShip.xMax, ramShip.yMax, Number(hitTest({ship})), _root.score, {detector}]);
      }}
"""
        action = replace_once(action, hook, marker + hook)
        owner_setup = f"""      var contactActor = {owner};
      var logContact = _root._currentframe == 369 && contactActor.getDepth() == 1;
"""
        bomb_marker = owner_setup + f"""      if(logContact)
      {{
         _root.__combatObserver.emit(44, contactActor.getDepth(), [contactActor._currentframe,
            contactActor.fly._currentframe, {detector}, Number(hitTest(_root.b1)),
            Number(hitTest(_root.b2)), Number(hitTest(_root.b3)), _root.score]);
      }}
"""
        if detector == 165:
            action = replace_once(action, "      if(_loc1_.gvc > 0)", owner_setup + "      if(_loc1_.gvc > 0)")
            action = replace_once(action, "         if(hitTest(_loc1_.v1.vc))", """         if(logContact)
         {
            var flyBounds = getBounds(_root);
            for(var slot = 1; slot <= 3; slot++)
            {
               var group = _root["v" + slot];
               var shot = group.vc;
               var shotBounds = shot.getBounds(_root);
               _root.__combatObserver.emit(43, contactActor.getDepth(), [contactActor._currentframe,
                  contactActor.fly._currentframe, slot, group._currentframe, shot.vc._currentframe,
                  Number(hitTest(shot)), flyBounds.xMin, flyBounds.yMin, flyBounds.xMax, flyBounds.yMax,
                  shotBounds.xMin, shotBounds.yMin, shotBounds.xMax, shotBounds.yMax]);
            }
         }
         if(hitTest(_loc1_.v1.vc))""")
            bomb_gate = "      if(hitTest(_loc1_.b1) || hitTest(_loc1_.b2) || hitTest(_loc1_.b3))"
            bomb_marker = bomb_marker.removeprefix(owner_setup)
        else:
            bomb_gate = "      if(hitTest(_root.b1))"
        save(name, replace_once(action, bomb_gate, bomb_marker + bomb_gate))

    bank = "DefineSprite_166/frame_1/PlaceObject2_164_1/CLIPACTIONRECORD onClipEvent(enterFrame).as"
    action = (SCRIPTS / bank).read_text(encoding="utf-8")
    gate = "      if(_parent._parent.leave == 0)"
    action = replace_once(action, gate, """      var bankActor = _parent._parent._parent;
      var bankBefore = _rotation;
      var turnBefore = turning;
""" + gate)
    steer = "         _rotation = _rotation + turning;"
    save(bank, replace_once(action, steer, steer + """
         if(_root._currentframe == 369 && bankActor.getDepth() == 1)
         {
            _root.__combatObserver.emit(45, bankActor.getDepth(), [bankActor._currentframe,
               bankActor.fly._currentframe, _root.plane._currentframe, _root.plane._x, _root.plane._y,
               bankActor.xp, bankActor.yp, targetVectorX, targetVectorY, targetTheta,
               bankBefore, turnBefore, _rotation, turning]);
         }"""))

    award = "DefineSprite_168/frame_2/DoAction.as"
    action = (SCRIPTS / award).read_text(encoding="utf-8")
    save(award, "var ramScoreBefore = _root.score;\n" + action + """
if(_root._currentframe == 369 && _parent.getDepth() == 1)
{
   _root.__combatObserver.emit(41, _parent.getDepth(), [_parent._currentframe, _currentframe,
      _parent.gone, _root.plane._currentframe, _root.plane.dd, ramScoreBefore, _root.score]);
}
""")
    shutdown = "DefineSprite_1519/frame_4/DoAction.as"
    action = (SCRIPTS / shutdown).read_text(encoding="utf-8")
    save(shutdown, """if(_root._currentframe == 369)
{
   _root.__combatObserver.emit(42, 0, [_currentframe, _X, _Y, dd, _root.ctrl, _root.bbno]);
}
""" + action)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), target, scripts.parent], check=True)
    header, original = base.root_tags(swf)
    final_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(original, modified, strict=True)
               if (frame, tag, data) != after]
    if header != final_header or len(changes) != 8 or (369, 12, None) not in changes \
            or {symbol for _, tag, symbol in changes if tag == 39} != {165, 166, 168, 169, 190, 191, 1519}:
        raise ValueError(f"Unexpected root tags changed by the flyer probe: {changes}")
    return changes


def capture(page, route):
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(900)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10300)
    base.tap_key(page, "Enter")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= 218")
    if route in ("vulcan", "vulcan-late", "bomb"):
        base.wait_on_key(page, "ArrowLeft", "row[0] === 0 && row[5] <= 90")
        if route == "bomb":
            base.wait_for_state(page, "row[0] === 0 && row[1] >= 353")
        if route == "vulcan-late":
            base.wait_for_state(page, "row[0] === 0 && row[1] >= 363")
        key = "x" if route == "bomb" else "z"
        page.keyboard.down(key)
        base.wait_for_state(page, "row[0] === 41 || (row[0] === 0 && row[1] >= 420)")
        page.keyboard.up(key)
        base.wait_for_state(page, "row[0] === 0 && row[1] >= 435")
        return page.evaluate("window.stageTrace")
    if route in ("flyer", "edge"):
        base.wait_on_key(page, "ArrowLeft", "row[0] === 0 && row[5] <= 80")
        threshold = 131 if route == "edge" else 164
        base.wait_on_key(page, "ArrowUp", f"row[0] === 0 && row[6] <= {threshold}")
        approach, stop = 371, 430
    else:
        page.keyboard.down("z")
        approach, stop = 923, 960
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=approach, timeout=30000)
    if route != "edge":
        page.keyboard.down("ArrowUp")
        base.wait_for_state(page, "row[0] === 0 && (row[11] === 1 || row[1] >= arg)", arg=stop)
        page.keyboard.up("ArrowUp")
    page.keyboard.up("z")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=stop + 5)
    return page.evaluate("window.stageTrace")


def summarize(rows, route):
    state = {r[1]: r for r in rows if r[0] == 0}
    masks = []
    for tick, row in state.items():
        if not masks or row[4] != masks[-1][1]:
            masks.append([tick, row[4]])
    if route in ("vulcan", "vulcan-late", "bomb"):
        if route == "bomb":
            hit = next(r for r in rows if r[0] == 44 and any(r[6:9]))
        else:
            hit = next(r for r in rows if r[0] == 43 and r[8] == 1)
        impact = hit[1]
        callbacks = [r for r in rows if r[0] in FIELDS and impact - 3 <= r[1] <= impact + 6]
        award = next(r for r in callbacks if r[0] == 41)
        if award[1] != impact + 1 or award[9] - award[8] != 150:
            raise ValueError(f"The flyer did not follow the expected hit and award sequence: {hit}, {award}")
        poses = [r for r in rows if impact - 3 <= r[1] <= impact + 6 and
                 (r[0] == 0 or r[0] == 2 or r[0] == 1 and r[20] == 1)]
        return impact, masks, callbacks, poses

    impact = next(r[1] for r in state.values() if r[11] == 1)
    callbacks = [r for r in rows if r[0] in FIELDS and impact - 3 <= r[1] <= impact + 6]
    shutdown = next(r for r in callbacks if r[0] == 42)
    if shutdown[1] != impact + 1 or (route != "edge" and shutdown[4:6] == state[impact][5:7]):
        raise ValueError(f"The test did not move through the ship shutdown: {shutdown}")
    if route in ("flyer", "edge"):
        hit = next(r for r in callbacks if r[0] == 40 and r[19] == 1)
        award = next(r for r in callbacks if r[0] == 41)
        if hit[1] != impact or award[1] != impact + 1 or award[9] - award[8] != 150:
            raise ValueError(f"The flyer did not follow the expected ram and award sequence: {hit}, {award}")
        if route == "edge" and (hit[7] != 126 or impact != 380):
            raise ValueError(f"The edge route did not settle at ship y126 before meeting the first flyer: {hit}")
    poses = [row for row in rows if impact - 3 <= row[1] <= impact + 6 and
             (row[0] == 0 or row[0] == 1 and row[20] == 1)]
    return impact, masks, callbacks, poses


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--route", choices=("flyer", "edge", "projectile", "vulcan", "vulcan-late", "bomb"),
                        default="flyer")
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-flyer-ram-", dir=args.scratch_root) as name:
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
                    page.route("**/*", lambda request: request.continue_()
                               if request.request.url.startswith(origin + "/") else request.abort())
                    page.goto(origin)
                    impact, masks, callbacks, poses = summarize(capture(page, args.route), args.route)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(), "browser": browser_version,
               "ruffle": json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"],
               "root_tag_changes": changes, "opening_actor_x": OPENING_X, "route": args.route, "impact_tick": impact,
               "mask_fields": "first_observer_tick, input_mask", "masks": masks, "row_fields": FIELDS,
               "observer_fields": {
                   0: "state, tick, index, wave, input_mask, ship_x, ship_y, score, bombs, credits, ship_frame, dd, "
                      "primary, pause, background_y, bombs_used, items, ship_left, ship_top, ship_right, ship_bottom, "
                      "vulcan_level_frame, vulcan_controller_frame",
                   1: "enemy, tick, suffix, origin_x, origin_y, cached_x, cached_y, outer_frame, pose_frame, hp, gone, "
                      "art_rotation, art_left, art_top, art_right, art_bottom, body_left, body_top, body_right, body_bottom, depth",
                   2: "shot, tick, slot, slot_frame, shot_x, shot_y, shot_frame, left, top, right, bottom"},
               "callbacks": callbacks, "observer": poses}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {args.route} impact at original tick {impact} in {args.output}")


if __name__ == "__main__":
    main()
