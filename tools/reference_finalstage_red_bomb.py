"""Capture red bomb and ship-death overlap on authored Stage 5–8 waves."""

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
from reference_finalstage_death_ties import ATTACH, PLANS, SOURCE
from reference_stage1_red_bomb import FORCE_HIT, replace_once


WAVES = {
    5: (24, {"satellite", "ttank"}),
    6: (26, {"etank"}),
    7: (4, {"centry2"}),
    8: (53, {"gtank"}),
}
DETECTORS = (12, 106)
FIELDS = {
    0: "kind tick ship_frame ship_hit bomb_frame bomb_stock score credit",
    1: "kind tick depth attachment_slot detector actor_x actor_y",
    2: "kind tick depth attachment_slot detector hp before_x before_y after_x after_y",
    3: "kind tick depth attachment_slot detector ship_frame bomb_frame roll hp_before score_before",
    4: ("kind tick depth attachment_slot detector ship_frame bomb_frame damage hp_before score_before "
        "hp_after score_after hitbox_left hitbox_top hitbox_right hitbox_bottom "
        "bomb_left bomb_top bomb_right bomb_bottom"),
    5: "kind tick root_frame wave_frame",
}

ROOT_PROBE = """
var observer = _root.createEmptyMovieClip("__lateRedBomb", 1048000);
observer.tick = 0;
observer.launch = -1;
observer.clips = [];
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.mark = function(detector, slot, type)
{
   var actor = detector._parent._parent._parent;
   this.clips.push([detector,slot,type]);
   this.emit(1,[actor.getDepth(),slot,type,actor._x,actor._y]);
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe == 369 && game.ctrl == 1)
   {
      game.gotoAndStop("lev" + TARGET_STAGE);
      return;
   }
   if(game._currentframe != 366 + TARGET_STAGE * 3) return;
   game.lv1.d = 1000;
   if(!this.ready)
   {
      if(game.ctrl != 1 || game.lv1._currentframe < 2) return;
      this.ready = true;
      game.plane._x = 150;
      game.plane._y = 250;
      game.lv1.gotoAndStop(TARGET_WAVE);
      this.emit(5,[game._currentframe,game.lv1._currentframe]);
   }
   if(!this.placed && this.clips.length == TARGET_ACTORS)
   {
      this.placed = true;
      for(var i = 0; i < this.clips.length; i++)
      {
         var part = this.clips[i];
         var box = part[0].getBounds(game);
         var parent = part[0]._parent._parent;
         var actor = parent._parent;
         var x = actor._x;
         var y = actor._y;
         actor._x += 130 + part[1] * 10 - (box.xMin + box.xMax) / 2;
         actor._y += 118 - (box.yMin + box.yMax) / 2;
         parent.hp = 500;
         this.emit(2,[actor.getDepth(),part[1],part[2],parent.hp,x,y,actor._x,actor._y]);
      }
   }
   if(this.launch < 0 && game.b1._currentframe == 2) this.launch = this.tick;
IMPACT_SETUP
   this.emit(0,[game.plane._currentframe,game.plane.dd,game.b1._currentframe,game.bbno,game.score,game.credit]);
   this.tick++;
};
"""


def instrument(source, target, ffdec, scratch, stage):
    scripts = scratch / "export/scripts"
    wave, names = WAVES[stage]
    timeline = PLANS[stage][0]

    def save(filename, action):
        destination = scripts / filename
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    wave_file = f"DefineSprite_{timeline}/frame_{wave}/DoAction.as"
    wave_source = (SOURCE / wave_file).read_text(encoding="utf-8")
    marked = []

    def mark(match):
        layer, name = match.groups()
        if name not in names:
            return match[0]
        marked.append(name)
        return match[0] + f'\n{layer}["en" + _root.id].__lateRedSlot = {len(marked)};'

    save(wave_file, ATTACH.sub(mark, wave_source))
    if set(marked) != names or len(marked) < 2:
        raise ValueError(f"Unexpected authored actors in Stage {stage} wave {wave}: {marked}")
    probe = (ROOT_PROBE.replace("TARGET_STAGE", str(stage)).replace("TARGET_WAVE", str(wave))
             .replace("TARGET_ACTORS", str(len(marked))).replace("IMPACT_SETUP", FORCE_HIT))
    root_file = "frame_369/DoAction.as"
    save(root_file, (SOURCE / root_file).read_text(encoding="utf-8") + probe)
    for symbol in DETECTORS:
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SOURCE / filename).read_text(encoding="utf-8")
        action = (
            "var observed = _parent._parent._parent;\n"
            "if(observed.__lateRedSlot != undefined)\n"
            f"   _root.__lateRedBomb.mark(this,observed.__lateRedSlot,{symbol});\n"
        ) + action
        action = replace_once(action, "var _loc2_ = _parent;", """var _loc2_ = _parent;
   var probe = _loc1_.__lateRedBomb;
   var actor = _loc2_._parent._parent;
   var slot = actor.__lateRedSlot;""")
        action = replace_once(action, "rd = random(8);", f"""rd = random(8);
            if(slot != undefined)
               probe.emit(3,[actor.getDepth(),slot,{symbol},_loc1_.plane._currentframe,
                  _loc1_.b1._currentframe,rd,_loc2_._parent.hp,_loc1_.score]);""")
        bomb_action = """      if(hitTest(_loc1_.b1))
      {
         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;
      }"""
        action = replace_once(action, bomb_action, f"""      if(hitTest(_loc1_.b1))
      {{
         var beforeHp = _loc2_._parent.hp;
         var beforeScore = _loc1_.score;
         _loc2_._parent.hp -= _loc1_.b1.dm;
         _loc2_.play();
         _loc1_.score += 10;
         if(slot != undefined)
         {{
            var area = _loc1_.b1.getBounds(_loc1_);
            var hitbox = this.getBounds(_loc1_);
            probe.emit(4,[actor.getDepth(),slot,{symbol},_loc1_.plane._currentframe,
               _loc1_.b1._currentframe,_loc1_.b1.dm,beforeHp,beforeScore,_loc2_._parent.hp,_loc1_.score,
               hitbox.xMin,hitbox.yMin,hitbox.xMax,hitbox.yMax,area.xMin,area.yMin,area.xMax,area.yMax]);
         }}
      }}""")
        save(filename, action)
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    original_header, original = base.root_tags(source)
    modified_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original, modified, strict=True)
               if (frame, tag, payload) != after]
    expected = {(369, 12, None), *((frame, tag, struct.unpack_from("<H", payload)[0])
                for frame, tag, payload in original
                if tag == 39 and struct.unpack_from("<H", payload)[0] in (*DETECTORS, timeline))}
    if original_header != modified_header or set(changes) != expected:
        raise ValueError(f"Unexpected modified root tags: {changes}")
    return marked, changes


def capture(browser, origin, actor_count):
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
        base.wait_for_state(page, f"window.stageTrace.filter(item => item[0] === 2).length === {actor_count}")
        base.tap_key(page, "x")
        base.wait_for_state(page, "row[0] === 0 && row[4] === 1 && row[7] === 14")
        return page.evaluate("window.stageTrace")
    except Exception:
        print("Last source events:", page.evaluate("window.stageTrace.slice(-20)"), flush=True)
        raise
    finally:
        page.close()


def summarize(rows, actor_count):
    slots = list(range(1, actor_count + 1))
    if [row[3] for row in rows if row[0] == 1] != slots[::-1]:
        raise ValueError("Expected the marked delayed detectors to initialize in reverse attachment order")
    groups = {}
    for index, row in enumerate(rows):
        if row[0] != 4 or row[5] <= 14:
            continue
        roll = rows[index - 1]
        if roll[0] != 3 or roll[1:7] != row[1:7]:
            raise ValueError(f"Expected a paired death roll and red bomb contact: {roll}, {row}")
        proc = 10 if roll[7] == 0 else 0
        if (row[8:10] != [roll[8] - proc, roll[9] + proc]
                or row[10:12] != [row[8] - row[7], row[9] + 10]):
            raise ValueError(f"Unexpected health or score delta: {roll}, {row}")
        groups.setdefault((row[1], row[6]), []).append((roll, row))
    full = [pairs for pairs in groups.values() if [hit[3] for _, hit in pairs] == slots]
    chained = [pairs for pairs in full if all(before[1][11] == after[0][9]
               for before, after in zip(pairs, pairs[1:]))]
    if not chained:
        raise ValueError(f"No complete same-tick chain for all {actor_count} actors: "
                         f"{[(key, [hit[3] for _, hit in pairs]) for key, pairs in groups.items()]}")
    winner = next((pairs for pairs in chained if any(roll[7] == 0 for roll, _ in pairs[:-1])), None)
    if winner is None:
        raise ValueError("Expected a zero death roll before another actor reads the score")
    return {"paired_contacts": sum(len(pairs) for pairs in groups.values()),
            "full_chains": len(chained), "sample": [row for pair in winner for row in pair]}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--stage", type=int, choices=WAVES, action="append")
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    stages = args.stage or WAVES
    args.output.mkdir(parents=True, exist_ok=True)
    with sync_playwright() as playwright:
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
            args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        for stage in stages:
            with tempfile.TemporaryDirectory(prefix="raidenx-late-red-bomb-") as name:
                scratch = Path(name)
                served = scratch / "served"
                served.mkdir()
                actors, changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, stage)
                shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
                (served / "index.html").write_text(base.HTML, encoding="utf-8")
                with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
                    worker = Thread(target=server.serve_forever, daemon=True)
                    worker.start()
                    try:
                        rows = capture(browser, f"http://127.0.0.1:{server.server_port}", len(actors))
                    finally:
                        server.shutdown()
                        worker.join()
            summary = summarize(rows, len(actors))
            fixture = {"source_sha256": digest, "ruffle": ruffle, "browser": browser.version,
                       "root_tag_changes": changes, "stage": stage, "wave": WAVES[stage][0], "actors": actors,
                       "fields": {kind: names.split() for kind, names in FIELDS.items()},
                       "summary": summary, "trace": rows}
            (args.output / f"stage-{stage}.json").write_text(
                json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
            print(f"Stage {stage}: {summary}", flush=True)
        browser.close()


if __name__ == "__main__":
    main()
