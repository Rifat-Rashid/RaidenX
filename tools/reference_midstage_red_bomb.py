"""Capture mixed red-bomb and ship-explosion callbacks in original stages 2–4."""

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
from reference_stage1_red_bomb import SOURCE, ROOT_ACTION, replace_once


# A slot is an authored zero-based attachment index in the wave action.
WAVES = {2: [38, [0, 1]], 3: [12, [0, 1]], 4: [27, [0, 1, 2]]}
DETECTORS = {2: [12, 145], 3: [12, 12], 4: [106, 12, 12]}
FIELDS = {
    0: ("kind", "tick", "stage", "wave", "ship_frame", "bomb_frame", "damage", "score", "ready"),
    1: ("kind", "tick", "slot", "id", "depth", "detector", "registration"),
    2: ("kind", "tick", "slot", "id", "detector", "registration", "ship_frame", "bomb_frame",
        "bound", "roll", "hp_before", "score_before", "owner_frame"),
    3: ("kind", "tick", "slot", "id", "detector", "registration", "ship_frame", "bomb_frame",
        "damage", "hp_before", "score_before", "hp_after", "score_after", "owner_frame"),
    4: ("kind", "tick", "stage_one_controls"),
    5: ("kind", "tick", "stage", "wave", "prior_id", "last_id"),
    6: ("kind", "tick", "slot", "root_x", "root_y", "red_hit_test"),
    7: ("kind", "tick", "ship_frame", "bomb_frame", "ship_hit_area"),
}

CONTROLLER = """
var observer = _root.createEmptyMovieClip("__midstageRedBomb", 1048000);
observer.tick = 0;
observer.launch = -1;
observer.registrations = [];
observer.waves = WAVE_CONFIG;
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.register = function(clip, symbol)
{
   var actor = clip._parent._parent._parent;
   var id = Number(actor._name.slice(2));
   var slot = id - this.prior - 1;
   var target = this.waves[this.stage][1];
   for(var i = 0; i < target.length; i++)
   {
      if(slot == target[i])
      {
         var rec = {slot:slot,id:id,symbol:symbol,index:this.registrations.length,
            detector:clip,actor:actor};
         this.registrations.push(rec);
         this.emit(1, [slot,id,actor.getDepth(),symbol,rec.index]);
         return rec;
      }
   }
   return undefined;
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(this.stage == undefined && game._currentframe == 369 && game.ctrl == 1)
   {
      this.emit(4, [game.ctrl]);
      for(var stage = 2; stage <= 4; stage++)
      {
         if(Key.isDown(48 + stage))
         {
            this.stage = stage;
            game.gotoAndStop("lev" + stage);
            return;
         }
      }
   }
   if(game._currentframe != 366 + 3 * this.stage) return;
   var wave = this.waves[this.stage][0];
   if(this.prior == undefined)
   {
      if(game.ctrl != 1) return;
      this.prior = game.id;
      game.lv1.gotoAndStop(wave);
      game.plane._x = 150;
      game.plane._y = 250;
      this.emit(5, [this.stage,wave,this.prior,game.id]);
   }
   var bomb = game.b1._currentframe;
   if(this.launch < 0 && bomb == 2) this.launch = this.tick;
   if(this.launch >= 0 && this.tick == this.launch + 3)
   {
      var shipCenter = {x:0,y:0};
      game.plane.localToGlobal(shipCenter);
      var hitArea = game.plane.ha.hitTest(shipCenter.x,shipCenter.y,false);
      this.emit(7, [game.plane._currentframe,bomb,Number(hitArea)]);
      if(hitArea) game.plane.dd = 1;
   }
   var ship = game.plane._currentframe;
   if(ship < 14)
   {
      for(var i = 0; i < this.registrations.length; i++)
      {
         var rec = this.registrations[i];
         if(!rec.positioned) rec.actor._x = 1200;
      }
   }
   if(ship >= 14 && ship <= 54 && bomb > 3)
   {
      var bombArea = game.b1.getBounds(game);
      if(bombArea.xMax > bombArea.xMin && bombArea.yMax > bombArea.yMin)
      {
         for(var i = 0; i < this.registrations.length; i++)
         {
            var rec = this.registrations[i];
            var actor = rec.actor;
            var detector = rec.detector;
            var bounds = detector.getBounds(game);
            if(bounds.xMax <= bounds.xMin) continue;
            var x = (bombArea.xMin + bombArea.xMax) / 2 + (rec.slot - 1) * 6;
            var y = (bombArea.yMin + bombArea.yMax) / 2;
            var position = {x:0,y:0};
            actor.localToGlobal(position);
            game.globalToLocal(position);
            position.x += x - (bounds.xMin + bounds.xMax) / 2;
            position.y += y - (bounds.yMin + bounds.yMax) / 2;
            game.localToGlobal(position);
            actor._parent.globalToLocal(position);
            actor._x = position.x;
            actor._y = position.y;
            if(!rec.positioned)
            {
               rec.positioned = true;
               this.emit(6, [rec.slot,x,y,Number(detector.hitTest(game.b1))]);
            }
         }
      }
   }
   this.emit(0, [this.stage,wave,ship,bomb,game.b1.dm,game.score,
      Number(this.registrations.length == this.waves[this.stage][1].length)]);
   this.tick++;
};
"""


def detector_action(symbol):
    path = f"DefineSprite_{symbol}/frame_1/DoAction.as"
    action = (SOURCE / path).read_text(encoding="utf-8")
    action = f"""
var redObserver = _root.__midstageRedBomb;
if(redObserver.stage != undefined) this.__midstageRedRegistration = redObserver.register(this, {symbol});
""" + action
    action = replace_once(action, "var _loc2_ = _parent;", """var _loc2_ = _parent;
   var probe = _loc1_.__midstageRedBomb;
   var rec = this.__midstageRedRegistration;""")
    has_hp = symbol != 145
    bound = 8 if has_hp else 16
    hp = "_loc2_._parent.hp" if has_hp else "-1"
    action = replace_once(action, f"rd = random({bound});", f"""rd = random({bound});
         if(rec != undefined)
            probe.emit(2, [rec.slot,rec.id,rec.symbol,rec.index,_loc1_.plane._currentframe,
               _loc1_.b1._currentframe,{bound},rd,{hp},_loc1_.score,_loc2_._parent._currentframe]);""")
    if has_hp:
        contact = """         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;"""
        action = replace_once(action, contact, f"""         var oldHp = {hp};
         var oldScore = _loc1_.score;
{contact}
         if(rec != undefined)
            probe.emit(3, [rec.slot,rec.id,rec.symbol,rec.index,_loc1_.plane._currentframe,
               _loc1_.b1._currentframe,_loc1_.b1.dm,oldHp,oldScore,{hp},
               _loc1_.score,_loc2_._parent._currentframe]);""")
    else:
        contact = """      if(hitTest(_loc1_.b1) || hitTest(_loc1_.b2) || hitTest(_loc1_.b3))
      {
         _loc2_._parent.play();
      }"""
        action = replace_once(action, contact, """      if(hitTest(_loc1_.b1) || hitTest(_loc1_.b2) || hitTest(_loc1_.b3))
      {
         _loc2_._parent.play();
         if(rec != undefined && hitTest(_loc1_.b1))
            probe.emit(3, [rec.slot,rec.id,rec.symbol,rec.index,_loc1_.plane._currentframe,
               _loc1_.b1._currentframe,_loc1_.b1.dm,-1,_loc1_.score,-1,
               _loc1_.score,_loc2_._parent._currentframe]);
      }""")
    return path, action


def instrument(swf, modified, ffdec, scratch):
    scripts = scratch / "export/scripts"
    root = (SOURCE / ROOT_ACTION).read_text(encoding="utf-8")
    config = json.dumps([None, None, *WAVES.values()])
    actions = [(ROOT_ACTION, root + CONTROLLER.replace("WAVE_CONFIG", config))]
    actions.extend(detector_action(symbol) for symbol in (12, 106, 145))
    for path, action in actions:
        target = scripts / path
        target.parent.mkdir(parents=True, exist_ok=True)
        target.write_text(action, encoding="utf-8")
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), modified, scripts.parent],
                   check=True)
    source_header, source_tags = base.root_tags(swf)
    target_header, target_tags = base.root_tags(modified)
    changes = {(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(source_tags, target_tags, strict=True)
               if (frame, tag, payload) != after}
    expected = {(369, 12, None), (1, 39, 12), (3, 39, 106), (3, 39, 145)}
    if source_header != target_header or changes != expected:
        raise ValueError(f"Unexpected modified root tags: {changes}")


def capture(browser, origin, stage):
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
        base.wait_for_state(page, "row[0] === 4")
        base.tap_key(page, str(stage))
        base.wait_for_state(page, "row[0] === 0 && row[8] === 1")
        base.tap_key(page, "x")
        base.wait_for_state(page, "row[0] === 0 && row[1] >= 85")
        return page.evaluate("window.stageTrace.filter(row => row[0] !== 4)")
    except Exception:
        print(f"Stage {stage} latest observations: {page.evaluate('window.stageTrace.slice(-10)')}", flush=True)
        raise
    finally:
        page.close()


def validate(stage, rows):
    registrations = [row for row in rows if row[0] == 1]
    sought, = [row for row in rows if row[0] == 5]
    assert sorted(row[2] for row in registrations) == WAVES[stage][1], registrations
    assert all(row[3] == sought[4] + row[2] + 1 for row in registrations), registrations
    assert [row[5] for row in sorted(registrations, key=lambda row: row[2])] == DETECTORS[stage], registrations
    launch_hit, = [row for row in rows if row[0] == 7]
    assert launch_hit[4] == 1, launch_hit
    hits = {}
    rolls = {}
    last_contact_score = {}
    for index, row in enumerate(rows):
        if row[0] == 2:
            rolls.setdefault(row[1], []).append(row[5])
            if row[1] in last_contact_score:
                assert row[11] == last_contact_score[row[1]], row
        if row[0] != 3 or row[6] < 15:
            continue
        before = rows[index - 1]
        assert before[0] == 2 and before[1:8] == row[1:8], (before, row)
        if row[4] != 145:
            proc = 10 if before[9] == 0 else 0
            assert row[9:11] == [before[10] - proc, before[11] + proc], (before, row)
            assert row[11:13] == [row[9] - row[8], row[10] + 10], row
        else:
            assert row[9:13] == [-1, before[11], -1, before[11]], row
        hits.setdefault(row[1], []).append(row[2])
        last_contact_score[row[1]] = row[12]
    for order in rolls.values():
        assert order == sorted(order, reverse=True), order
    assert any(sorted(slots) == WAVES[stage][1] for slots in hits.values()), hits
    armor_damage = {row[8] for row in rows if row[0] == 3 and row[4] != 145 and row[6] >= 15}
    assert 0.5 in armor_damage, armor_damage
    damage_phase = {row[5]: row[6] for row in rows if row[0] == 0 and row[5] in (33, 34)}
    assert damage_phase == {33: 0.5, 34: 2}, damage_phase


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--stage", type=int, choices=WAVES, action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-midstage-red-bomb-") as name:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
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
                    for stage in args.stage or WAVES:
                        rows = capture(browser, origin, stage)
                        payload = {"source_sha256": digest, "browser": browser.version,
                                   "ruffle": ruffle, "fields": FIELDS, "trace": rows}
                        (args.output / f"stage-{stage}.json").write_text(
                            json.dumps(payload, separators=(",", ":")) + "\n", encoding="utf-8")
                        validate(stage, rows)
                        print(f"Captured Stage {stage}: {len(rows)} observations.", flush=True)
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    assert digest == hashlib.sha256(args.swf.read_bytes()).hexdigest()


if __name__ == "__main__":
    main()
