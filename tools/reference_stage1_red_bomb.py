"""Trace authored red bomb contacts during a ship explosion in Mildew Forest."""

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


SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
TANK_DETECTOR = "DefineSprite_12/frame_1/DoAction.as"
FLYER_DETECTOR = "DefineSprite_166/frame_1/PlaceObject2_82_4/CLIPACTIONRECORD onClipEvent(enterFrame).as"
ROOT_ACTION = "frame_369/DoAction.as"
FIELDS = {
    0: ("kind", "tick", "ship_frame", "ship_hit", "bomb_frame", "root_x", "bomb_damage",
        "bomb_x", "bomb_y", "bomb_stock", "score", "credit", "tank_a_hp", "tank_b_hp",
        "tank_a_x", "tank_a_y", "tank_b_x", "tank_b_y", "pause"),
    1: ("kind", "tick", "tank_slot", "ship_frame", "bomb_frame", "roll", "hp_before", "score_before"),
    2: ("kind", "tick", "tank_slot", "ship_frame", "bomb_frame", "damage",
        "hp_before", "score_before", "hp_after", "score_after", "tank_x", "tank_y",
        "bomb_left", "bomb_top", "bomb_right", "bomb_bottom"),
    3: ("kind", "tick", "ship_frame", "bomb_frame", "red_hit", "flyer_x", "flyer_y"),
}

ROOT_PROBE = """
var observer = _root.createEmptyMovieClip("__redBombObserver", 1048000);
observer.tick = 0;
observer.launch = -1;
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe != 369) return;
   if(this.a == undefined && game.ctrl == 1)
   {
      game.lv1.stop();
      game.plane._x = 150;
      game.plane._y = 250;
      this.a = game.lv1.attachMovie("gtank", "__redProbeTankA", ++game.id, {_x:150,__redProbeSlot:1});
      this.b = game.lv1.attachMovie("gtank", "__redProbeTankB", ++game.id, {_x:160,__redProbeSlot:2});
      this.setup = this.tick;
   }
   if(this.tick == this.setup + 2)
   {
      this.a._y = 108;
      this.b._y = 108;
      this.a.fly.hp = 500;
      this.b.fly.hp = 500;
   }
   if(this.launch < 0 && game.b1._currentframe == 2)
   {
      this.launch = this.tick;
   }
IMPACT_SETUP
   this.emit(0, [game.plane._currentframe,game.plane.dd,game.b1._currentframe,game._x,
      game.b1.dm,game.b1._x,game.b1._y,game.bbno,game.score,game.credit,
      this.a.fly.hp,this.b.fly.hp,this.a.xp,this.a.yp,this.b.xp,this.b.yp,game.pause]);
   this.tick++;
};
"""

FORCE_HIT = """   if(this.launch >= 0 && this.tick == this.launch + 3)
   {
      var shipCenter = {x:0,y:0};
      game.plane.localToGlobal(shipCenter);
      if(game.plane.ha.hitTest(shipCenter.x,shipCenter.y,false)) game.plane.dd = 1;
   }"""

FLYER_RAM = """   if(this.launch >= 0 && this.tick == this.launch + 3)
   {
      this.ram = game.lv1.attachMovie("fly", "__redProbeRam", ++game.id);
   }
   if(this.ram != undefined && game.plane.dd == 0)
   {
      this.ram._x = 150;
      this.ram._y = 245 - this.ram.fly._y;
   }"""


def replace_once(action, old, new):
    if action.count(old) != 1:
        raise ValueError(f"Expected one source occurrence of {old!r}")
    return action.replace(old, new)


def instrument(swf, modified, ffdec, scratch, ram, pause):
    scripts = scratch / "export/scripts"

    def write(path, action):
        target = scripts / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(action, encoding="utf-8")

    impact_setup = "" if pause else FLYER_RAM if ram else FORCE_HIT
    probe = ROOT_PROBE.replace("IMPACT_SETUP", impact_setup)
    write(ROOT_ACTION, (SOURCE / ROOT_ACTION).read_text(encoding="utf-8") + probe)
    tank = (SOURCE / TANK_DETECTOR).read_text(encoding="utf-8")
    tank = replace_once(tank, "var _loc2_ = _parent;", """var _loc2_ = _parent;
   var probe = _loc1_.__redBombObserver;
   var probeSlot = _loc2_._parent._parent.__redProbeSlot;""")
    tank = replace_once(tank, "rd = random(8);", """rd = random(8);
            if(probeSlot != undefined)
               probe.emit(1, [probeSlot,_loc1_.plane._currentframe,_loc1_.b1._currentframe,
                  rd,_loc2_._parent.hp,_loc1_.score]);""")
    old_bomb = """      if(hitTest(_loc1_.b1))
      {
         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;
      }"""
    tank = replace_once(tank, old_bomb, """      if(hitTest(_loc1_.b1))
      {
         var oldHp = _loc2_._parent.hp;
         var oldScore = _loc1_.score;
         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;
         if(probeSlot != undefined)
         {
            var area = _loc1_.b1.getBounds(_loc1_);
            probe.emit(2, [probeSlot,_loc1_.plane._currentframe,_loc1_.b1._currentframe,
               _loc1_.b1.dm,oldHp,oldScore,_loc2_._parent.hp,_loc1_.score,
               _loc2_._parent._parent.xp,_loc2_._parent._parent.yp,
               area.xMin,area.yMin,area.xMax,area.yMax]);
         }
      }""")
    write(TANK_DETECTOR, tank)

    expected = {(1, 39, 12), (369, 12, None)}
    if ram:
        flyer = (SOURCE / FLYER_DETECTOR).read_text(encoding="utf-8")
        flyer = replace_once(flyer, "_root.plane.dd = 1;", """if(_root.__redBombObserver != undefined)
         {
            var outer = _parent._parent._parent;
            _root.__redBombObserver.emit(3, [_root.plane._currentframe,_root.b1._currentframe,
               Number(hitTest(_root.b1)),outer.xp,outer.yp]);
         }
         _root.plane.dd = 1;""")
        write(FLYER_DETECTOR, flyer)
        expected.add((3, 39, 166))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), modified, scripts.parent],
                   check=True)
    original_header, original_tags = base.root_tags(swf)
    modified_header, modified_tags = base.root_tags(modified)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original_tags, modified_tags, strict=True)
               if (frame, tag, payload) != after]
    if original_header != modified_header or set(changes) != expected:
        raise ValueError(f"Unexpected modified root tags: {changes}")
    return changes


def capture(browser, origin, pause=False):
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
        base.wait_for_state(page, "row[0] === 0 && row[12] === 500 && row[13] === 500")
        base.tap_key(page, "x")
        if pause:
            base.wait_for_state(page, "row[0] === 0 && row[4] >= 8")
            page.keyboard.down("Space")
            base.wait_for_state(page, "row[0] === 0 && row[18] === 1")
            page.keyboard.up("Space")
            pause_tick = page.evaluate("window.stageTrace.find(row => row[0] === 0 && row[18] === 1)[1]")
            base.wait_for_state(page, "row[0] === 0 && row[1] >= arg + 40 && row[18] === 1", arg=pause_tick)
            page.keyboard.down("Space")
            base.wait_for_state(page, "row[0] === 0 && row[1] > arg + 40 && row[18] === 0", arg=pause_tick)
            page.keyboard.up("Space")
            base.wait_for_state(page, "row[0] === 0 && row[1] > arg + 40 && row[4] === 1", arg=pause_tick)
        else:
            base.wait_for_state(page, "row[0] === 0 && row[4] === 1 && row[11] === 14")
        rows = page.evaluate("window.stageTrace")
        launch = next(row[1] for row in rows if row[0] == 0 and row[4] == 2)
        return [row for row in rows if row[1] >= launch - 1]
    finally:
        page.close()


def validate(rows, ram):
    overlap = []
    for i, row in enumerate(rows):
        if row[0] != 2 or row[3] not in (15, 16):
            continue
        before = rows[i - 1]
        if before[0] != 1 or before[1:5] != row[1:5]:
            raise ValueError(f"Expected a tank ship-blast roll before its red bomb hit: {before}, {row}")
        proc = 10 if before[5] == 0 else 0
        if row[6] != before[6] - proc or row[7] != before[7] + proc:
            raise ValueError(f"Unexpected intermediate HP or score: {before}, {row}")
        if row[8] != row[6] - row[5] or row[9] != row[7] + 10:
            raise ValueError(f"Unexpected red bomb damage or score: {row}")
        overlap.append(row)
    if not overlap or {row[2] for row in overlap} != {1, 2}:
        raise ValueError("Expected both original tank detectors to roll while taking red bomb damage")
    if ram and not any(row[0] == 3 and row[2] == 3 and row[4] == 1 for row in rows):
        raise ValueError(f"Expected a simultaneous flyer body and bomb contact: {[row for row in rows if row[0] == 3]}")
    snapshots = {row[4]: row for row in rows if row[0] == 0 and 2 <= row[4] <= 34}
    if len(snapshots) != 33 or not all(
            snapshots[frame][5] == (2 if frame % 2 == 0 else -2) for frame in range(4, 33)):
        raise ValueError("The original bomb did not publish the expected alternating stage X")
    if any(snapshots[frame][5] != 0 for frame in (2, 3, 33, 34)):
        raise ValueError("The original bomb did not publish the expected stage X reset")
    return len(overlap)


def validate_pause(rows):
    paused = [row for row in rows if row[0] == 0 and row[18] == 1]
    if len(paused) < 40:
        raise ValueError("Expected the Pause menu to stay open for at least 40 observer ticks")
    resumed = [row for row in rows if row[0] == 0 and row[1] > paused[-1][1] and row[18] == 0]
    if not resumed:
        raise ValueError("Expected both an authored Pause and Resume during the red bomb trace")
    frame = paused[0][4]
    if not all(row[4] == frame and row[10] == paused[0][10] for row in paused):
        raise ValueError("Expected the red bomb and score to freeze during Pause")
    if any(row[5] != 0 for row in paused[2:]):
        raise ValueError("Expected the pause panel to restore the root X after the queued action")
    snapshots = {row[4]: row[5] for row in resumed if frame + 1 <= row[4] <= 33}
    for visible_frame in range(frame + 1, 34):
        shake = sum(4 if action % 2 else -4 for action in range(frame + 1, visible_frame))
        expected = 0 if visible_frame == 33 else shake
        if snapshots.get(visible_frame) != expected:
            raise ValueError(f"Unexpected stage X at resumed bomb frame {visible_frame}: {snapshots}")
    return paused


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--ram", action="store_true", help="Use an authored flyer hull collision for the ship hit")
    mode.add_argument("--pause", action="store_true", help="Pause and resume the original game during the red bomb")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-original-red-bomb-") as name:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.ram, args.pause)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(
                        executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    rows = capture(browser, origin, args.pause)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    impact = None if args.pause else "flyer_ram" if args.ram else "ship_hit_flag"
    fixture = {"source_sha256": digest, "ruffle": ruffle_version, "browser": browser_version,
               "root_tag_changes": changes, "ship_impact": impact, "fields": FIELDS, "trace": rows}
    if args.pause:
        paused = validate_pause(rows)
        print(f"Bomb frame {paused[0][4]} to {paused[-1][4]} over {len(paused)} paused snapshots.")
    else:
        overlap = validate(rows, args.ram)
        print(f"Captured {len(rows)} rows and {overlap} overlapping ship-blast and red bomb contacts.")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")


if __name__ == "__main__":
    main()
