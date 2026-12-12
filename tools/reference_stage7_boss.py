"""Capture Dread Battleship combat and the Stage 7 opening in Ruffle."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base
from reference_stage2_boss import linkage_ids


ROOT_PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__battleship",1048000);
probe.mode = 0;
probe.clock = -1;
probe.pulse = 0;
probe.readyTicks = 0;
probe.loops = 0;
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 20 == 0)
      trace("RAIDENX_BATTLESHIP_STATUS," + [game._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 &&
      (Key.isDown(49) || Key.isDown(50) || Key.isDown(51)))
   {
      this.earlyLethal = Key.isDown(50);
      this.opening = Key.isDown(51);
      this.mode = 1;
      game.gotoAndStop("lev7");
      return;
   }
   if(game._currentframe != 387 || this.mode < 1) return;
   var wave = game.lv1;
   if(this.mode == 1)
   {
      if(wave._currentframe < 2 || game.ctrl != 1) return;
      if(!this.opening && ++this.readyTicks < 8) return;
      this.mode = 2;
      if(this.opening)
      {
         game.plane._x = 150;
         game.plane._y = 250;
      }
      else
      {
         game.plane._x = 277;
         game.plane._y = 337;
         game.plane.ha._x = -10000;
         this.background._y = this.earlyLethal ? -350 : -1.85;
         this.waveClock.count = 0;
         wave.d = 3.5;
         game.id = Math.max(game.id,1000);
         wave.gotoAndStop(90);
      }
   }
   this.clock++;
   var boss = wave.grn.boss;
   var frame = boss._currentframe;
   if(!this.opening) game.plane.ha._x = -10000;
   var hp;
   if(boss.gone == 0 && this.earlyLethal && boss.mt >= 50 && this.lethalAt == undefined)
   {
      hp = 0;
      this.lethalAt = this.clock;
   }
   if(this.lastFrame > 350 && frame == 122) this.loops++;
   if(boss.gone == 0 && this.loops == 1 && frame >= 140 && frame < 200 && this.halfAt == undefined)
   {
      hp = game.dif * 3000;
      this.halfAt = this.clock;
   }
   if(boss.gone == 0 && this.loops == 2 && frame >= 150 && frame < 200 && this.lethalAt == undefined)
   {
      hp = 0;
      this.lethalAt = this.clock;
   }
   if(hp != undefined)
   {
      boss.fly.hp = hp;
      trace("RAIDENX_BATTLESHIP_HP," + [this.clock,frame,boss.mt,hp].join(","));
   }
   this.lastFrame = frame;
   trace("RAIDENX_PROBE," + [this.clock,wave._currentframe,game.scroll,this.background._y,this.background._currentframe,
      this.background.getDepth(),wave.d,this.waveClock.count,wave.shotno,game.score,game.el.ebonus._currentframe,
      game.plane._x,game.plane._y,game.ctrl,game.bbno,game.credit,frame,boss._x,boss._y,
      frame == undefined ? undefined : boss._x + boss.fly._x,
      frame == undefined ? undefined : boss._y + boss.fly._y,boss.xp,boss.yp,
      boss.fly._currentframe,boss.fly.hp,boss.fly.fly._currentframe,boss.fly.fly.fly._currentframe,boss.gone,
      boss.mt,boss.tm,boss.total,boss.sht,boss.rt1,boss.rt2,boss.rota,game.plane._currentframe,game.plane.dd,
      game.plane.ha.getBounds(_root).xMin,game.plane.ha.getBounds(_root).yMin,
      game.plane.ha.getBounds(_root).xMax,game.plane.ha.getBounds(_root).yMax,wave.grn.lastbox._currentframe].join(","));
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "background_frame", "background_depth", "wave_delay",
          "wave_clock", "shot_pool", "score", "results_frame", "ship_x", "ship_y", "controls", "bombs", "credits",
          "boss_frame", "x", "y", "display_x", "display_y", "xp", "yp", "hp_frame", "hp", "detector_parent_frame",
          "hull_frame", "gone", "age", "drop_timer", "drop_limit", "approach_draw", "aim_left", "aim_right",
          "turret_rotation", "ship_frame", "ship_damage", "ship_x_min", "ship_y_min", "ship_x_max", "ship_y_max",
          "last_box_frame")
GROUP_FIELDS = {
    "casts": ("tick", "boss_frame", "boss_age", "symbol", "id", "x", "y", "direction", "linkage", "callback"),
    "detectors": ("tick", "boss_frame", "boss_age", "detector_parent_frame", "hp", "x_min", "y_min", "x_max", "y_max",
                  "rotation_before", "rotation_after", "ship_ram"),
    "lottery": ("tick", "boss_age", "draw", "xp", "yp", "aim_left", "aim_right"),
    "initial_draw": ("tick", "boss_age", "original", "replacement"),
    "awards": ("tick", "boss_frame", "boss_age", "score_before", "score_after", "combo", "x", "y"),
    "hp": ("tick", "boss_frame", "boss_age", "hp"),
    "audio": ("tick", "boss_frame", "boss_age"),
    "cross": ("tick", "boss_frame", "boss_age", "child_gone", "boss_gone", "xp", "yp"),
    "backdrop": ("tick", "frame", "background_y", "scroll"),
    "meteor_emitter": ("tick", "delay", "id"),
    "meteors": ("tick", "id", "x", "y", "width", "height", "vx", "vy", "hp"),
    "meteor_contacts": ("tick", "id", "x", "y", "x_min", "y_min", "x_max", "y_max",
                        "ship_x_min", "ship_y_min", "ship_x_max", "ship_y_max"),
}
BOSS = Path("DefineSprite_960_boss7")
DEFEAT = Path("DefineSprite_959/frame_6/DoAction.as")
DEBRIS = Path("DefineSprite_959/frame_1/DoAction.as")
HITBOX = Path("DefineSprite_106/frame_1/DoAction.as")
BACKGROUND = Path("DefineSprite_1696/frame_1/DoAction.as")
BACKGROUND_STOP = Path("DefineSprite_1696/frame_2/DoAction.as")
WAVE_CLOCK = Path("DefineSprite_1658/frame_1/DoAction.as")
METEOR_EMITTER = Path("DefineSprite_1697/frame_1/DoAction.as")
METEOR = Path("DefineSprite_907_asteroid/frame_1/DoAction.as")
CAST = re.compile(r'(\s*)(?:_root|_loc1_)\.itemc\.attachMovie\(("[-\w]+"|_loc1_\.ictrl\.ty)[^;]+;')
HTML = base.HTML.replace(
    "window.stageTrace = [];",
    "window.stageTrace = []; window.battleship = {status: [], "
    + ", ".join(f"{group}: []" for group in GROUP_FIELDS) + "};",
).replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {",
    """    const [kind, ...values] = text.split(',');
    if (kind.startsWith('RAIDENX_BATTLESHIP_')) {
      const group = kind.slice('RAIDENX_BATTLESHIP_'.length).toLowerCase();
      window.battleship[group].push(values.map((value, index) =>
        group === 'casts' && index === 7 ? value :
        value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""",
)


def marker(group, fields):
    return ('if(_root.__battleship.mode == 2) { '
            f'trace("RAIDENX_BATTLESHIP_{group.upper()}," + [_root.__battleship.clock,{fields}].join(",")); }}')


def cast_marker(match, boss, source):
    indent, linkage = match.groups()
    fields = (f"{boss}._currentframe,{boss}.mt,_root.id,initObject._x,initObject._y,"
              f"initObject._rotation,{linkage},{source}")
    return match.group() + indent + marker("casts", fields)


def instrument(source, target, ffdec, scratch, original_header, original_tags, opening, initial_draw_one):
    scripts = scratch / "export" / "scripts"
    repository = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    def instrument_opening():
        action = (repository / METEOR_EMITTER).read_text(encoding="utf-8")
        attach = '_loc1_.lv1.air.attachMovie("asteroid","en" + _loc1_.id,_loc1_.id);'
        marked = action.replace(attach, marker("meteor_emitter", "delay,_loc1_.id") + "\n         " + attach)
        write(METEOR_EMITTER, marked)
        action = (repository / METEOR).read_text(encoding="utf-8")
        begin = "maxhp = hp;"
        contact = "      if(hitTest(_loc1_.plane.ha))\n      {"
        if action.count(begin) != 1 or action.count(contact) != 1:
            raise ValueError("Missing asteroid initialization or contact")
        spawn = marker("meteors", "this.getDepth(),_x,_y,_width,_height,xspd,yspd,hp")
        fields = ("this.getDepth(),_x,_y,bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,"
                  "shipBounds.xMin,shipBounds.yMin,shipBounds.xMax,shipBounds.yMax")
        write(METEOR, action.replace(begin, begin + "\n" + spawn).replace(contact, contact + f"""
         var bounds = this.getBounds(_root);
         var shipBounds = _loc1_.plane.ha.getBounds(_root);
         {marker("meteor_contacts", fields)}"""))

    def instrument_boss():
        for path in sorted((repository / BOSS).rglob("*.as")):
            action = path.read_text(encoding="utf-8")
            helper = path.name.startswith("CLIPACTIONRECORD")
            marked = CAST.sub(lambda match: cast_marker(match, "_parent" if helper else "this", int(helper)), action)
            marked = marked.replace("   bsound.start(0,0);",
                                    "   bsound.start(0,0);\n   " + marker("audio", "_currentframe,mt"))
            if path.parent.name == "frame_2":
                if initial_draw_one:
                    draw = "sht = random(9);"
                    supplement = marker("initial_draw", "mt,sht,1")
                    marked = marked.replace(draw, draw + f"""
if(_root.__battleship.clock == 0)
{{
   {supplement}
   sht = 1;
}}""")
                marked += "\n" + marker("lottery", "mt,sht,xp,yp,rt1,rt2")
            if helper and "sc > 45" in marked:
                fields = "_parent._currentframe,_parent.mt,gone,_parent.gone,_parent.xp,_parent.yp"
                marked = marked.replace("         sc = 0;", "         sc = 0;\n         " + marker("cross", fields))
            if marked != action:
                write(path.relative_to(repository), marked)
        action = (repository / DEFEAT).read_text(encoding="utf-8")
        action = CAST.sub(lambda match: cast_marker(match, "_parent", 2), action)
        score = re.search(r"^_root\.score \+= [^;]+;", action, re.MULTILINE)
        if not score:
            raise ValueError("Missing boss defeat score action")
        fields = "_parent._currentframe,_parent.mt,previousScore,_root.score,combo,_parent.xp,_parent.yp"
        write(DEFEAT, action[:score.start()] + "var previousScore = _root.score;\n" + score.group()
              + "\n" + marker("awards", fields) + "\n" + action[score.end():])
        write(DEBRIS, CAST.sub(lambda match: cast_marker(match, "_parent", 2),
                              (repository / DEBRIS).read_text(encoding="utf-8")))

        action = (repository / HITBOX).read_text(encoding="utf-8")
        before = "   var _loc2_ = _parent;"
        trigger = "   if(_loc1_.pause == 0)\n   {"
        if action.count(before) != 1 or action.count(trigger) != 1:
            raise ValueError("Missing active battleship detector callback")
        fields = ("boss._currentframe,boss.mt,_loc2_._currentframe,boss.fly.hp,"
                  "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,rotationBefore,boss.rota,"
                  "(hitTest(_loc1_.plane.ha) ? 1 : 0)")
        write(HITBOX, action.replace(before, before + "\n   var boss = _loc2_._parent._parent;\n"
                      "   var rotationBefore = boss.rota;").replace(trigger, trigger + f"""
      if(boss == _root.lv1.grn.boss && _root.__battleship.mode == 2)
      {{
         var bounds = this.getBounds(_root);
         {marker("detectors", fields)}
      }}"""))

    write("frame_369/DoAction.as", ROOT_PROBE)
    write(BACKGROUND, "_root.__battleship.background = this;\n"
          + (repository / BACKGROUND).read_text(encoding="utf-8"))
    write(BACKGROUND_STOP, marker("backdrop", "2,_y,_root.scroll") + "\n"
          + (repository / BACKGROUND_STOP).read_text(encoding="utf-8"))
    write(WAVE_CLOCK, "if(_root._currentframe == 387) _root.__battleship.waveClock = this;\n"
          + (repository / WAVE_CLOCK).read_text(encoding="utf-8"))
    if opening:
        instrument_opening()
    else:
        instrument_boss()
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    header, tags = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(original_tags, tags) if (frame, tag, data) != patched]
    sprites = {1658, 1696} | ({907, 1697} if opening else {106, 959, 960})
    if (header != original_header or len(original_tags) != len(tags) or len(changes) != len(sprites) + 1
            or {change for change in changes if change[1] != 39} != {(369, 12, None)}
            or {symbol for _, tag, symbol in changes if tag == 39} != sprites):
        raise ValueError(f"Unexpected tag changes in temporary source: {changes}")
    return changes


def capture(browser, origin, early_lethal, opening):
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
        page.wait_for_function("window.battleship.status.some(row => row[0] === 369 && row[1] === 1)", timeout=21000)
        base.tap_key(page, "3" if opening else "2" if early_lethal else "1")
        base.wait_for_state(page, "row[0] === 0", timeout=8000)
        first = page.evaluate("window.stageTrace[0]")
        if (first[5] != -16357 or not opening and
                (first[1] != 90 or first[3] != (-350 if early_lethal else -1.85) or first[7] != 0)):
            raise ValueError(f"Dread Battleship backdrop or native clock did not initialize: {first}")
        if opening:
            base.wait_for_state(page, "row[0] >= 220", timeout=16000)
        else:
            base.wait_for_state(page, "row[10] >= 4 && row[2] === 0", timeout=80000)
        return page.evaluate("({trace: window.stageTrace, ...window.battleship})")
    except base.PlaywrightTimeout:
        print("Latest battleship sample:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        print("Battleship states:", page.evaluate("window.battleship.status.slice(-5)"), flush=True)
        print("Battleship boundaries:", page.evaluate(
            "({hp: window.battleship.hp, awards: window.battleship.awards, cross: window.battleship.cross.slice(-6)})"),
            flush=True)
        raise
    finally:
        page.close()


def validate(observations, early_lethal, opening):
    rows = observations["trace"]
    if [row[0] for row in rows] != list(range(len(rows))):
        raise ValueError("Nonconsecutive root samples")
    if opening:
        if {row[1] for row in rows} != {2, 3} or not observations["meteors"]:
            raise ValueError("Missing native Stage 7 opening or asteroid initialization")
        return
    families = {row[7] for row in observations["casts"]}
    if not {"shot", "ruby", "pdebris", "combo"} <= families or len(observations["awards"]) != 1:
        raise ValueError(f"Missing original attachments or award: {families}")
    if not observations["detectors"] or not observations["lottery"]:
        raise ValueError("Missing active detector or approach lottery")
    waves = {row[1] for row in rows}
    if early_lethal:
        if 92 in waves or 91 in waves or not any(row[24] == 0 and row[18] < 0 and row[27] == 1 for row in rows):
            raise ValueError("Missing lethal damage bypass of the approach and wave hold")
        return
    bosses = [row[16] for row in rows]
    if not {91, 92, 93, 94, 95} <= waves or list(zip(bosses, bosses[1:])).count((361, 122)) != 2:
        raise ValueError("Missing native boss-wave or in-phase loop")
    if not {"shot6", "shot7", "gup"} <= families or not observations["cross"]:
        raise ValueError(f"Missing live attack families, periodic drop, or cross helper: {families}")
    if not any(row[3] > 350 and row[4] == 2 for row in rows):
        raise ValueError("Missing positive backdrop overshoot")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    route = parser.add_mutually_exclusive_group()
    route.add_argument("--early-lethal", action="store_true")
    route.add_argument("--opening", action="store_true")
    route.add_argument("--initial-draw-one", action="store_true",
                       help="Repeat the early-lethal route with the first approach draw replaced by 1")
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage7-boss")
    args = parser.parse_args()
    early_lethal = args.early_lethal or args.initial_draw_one
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    original_header, original_tags = base.root_tags(args.swf)
    links = linkage_ids(original_tags)
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage7-", dir=args.scratch_root) as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch,
                             original_header, original_tags, args.opening, args.initial_draw_one)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    observations = capture(browser, f"http://127.0.0.1:{server.server_port}", early_lethal,
                                           args.opening)
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed during capture")
    observations.pop("status")
    validate(observations, early_lethal, args.opening)
    if args.initial_draw_one and (len(observations["initial_draw"]) != 1 or observations["lottery"][0][2] != 1):
        raise ValueError("The first approach lottery intervention was not observed")
    observations["casts"] = [row[:3] + [links[row[7]]] + row[3:] for row in observations["casts"]]
    seed = ({"ship_x": 150, "ship_y": 250} if args.opening else
            {"wave": 90, "wave_clock": 0, "wave_delay": 3.5, "background_y": -350 if early_lethal else -1.85,
             "ship_x": 277, "ship_y": 337, "ship_hitbox_x": -10000})
    fixture = {"source_sha256": digest, "ruffle": version, "browser": browser_version, "root_tag_changes": changes,
               "seek": seed, "fields": FIELDS, **{f"{key}_fields": fields for key, fields in GROUP_FIELDS.items()},
               **observations}
    args.output.mkdir(parents=True, exist_ok=True)
    filename = ("opening-trace.json" if args.opening else "initial-draw-one-trace.json" if args.initial_draw_one
                else "early-lethal-trace.json" if early_lethal else "trace.json")
    (args.output / filename).write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(observations['trace'])} ticks, {len(observations['casts'])} attachments, "
          f"{len(observations['detectors'])} detector and {len(observations['meteor_contacts'])} asteroid contacts.")


if __name__ == "__main__":
    main()
