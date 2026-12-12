"""Record the original Asteroid Belt boss and scroll handoff in Ruffle."""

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
var probe = _root.createEmptyMovieClip("__asteroidBoss",1048000);
probe.mode = 0;
probe.clock = -1;
probe.pulse = 0;
probe.readyTicks = 0;
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 20 == 0)
      trace("RAIDENX_ASTEROID_STATUS," + [game._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && (Key.isDown(49) || Key.isDown(50)))
   {
      this.earlyLethal = Key.isDown(50);
      this.mode = 1;
      game.gotoAndStop("lev6");
      return;
   }
   if(game._currentframe != 384 || this.mode < 1) return;
   var wave = game.lv1;
   if(this.mode == 1)
   {
      if(wave.str != 1 || game.ctrl != 1 || ++this.readyTicks < 8) return;
      this.mode = 2;
      game.plane._x = 277;
      game.plane._y = 337;
      game.plane.ha._x = -10000;
      this.background._y = -550;
      this.waveClock.count = 0;
      game.id = Math.max(game.id,1000);
      wave.gotoAndStop(195);
   }
   this.clock++;
   var boss = wave.grn.boss6;
   var frame = boss._currentframe;
   game.plane.ha._x = -10000;
   var hp;
   if(boss.gone == 0 && this.earlyLethal && boss.mt >= 50 && this.lethalAt == undefined)
   {
      hp = 0;
      this.lethalAt = this.clock;
   }
   if(this.lastFrame > 160 && frame == 36) this.highLoop = 1;
   if(boss.gone == 0 && this.highLoop == 1 && frame >= 80 && frame < 120 && this.halfAt == undefined)
   {
      hp = game.dif * 3500;
      this.halfAt = this.clock;
   }
   if(this.lastFrame >= 400 && frame == 259) this.lowLoop = 1;
   if(boss.gone == 0 && this.lowLoop == 1 && frame >= 280 && frame < 320 && this.lethalAt == undefined)
   {
      hp = 0;
      this.lethalAt = this.clock;
   }
   if(hp != undefined)
   {
      boss.fly.hp = hp;
      trace("RAIDENX_ASTEROID_HP," + [this.clock,frame,boss.mt,hp].join(","));
   }
   this.lastFrame = frame;
   trace("RAIDENX_PROBE," + [this.clock,wave._currentframe,game.scroll,this.background._y,this.background._currentframe,
      this.background.getDepth(),wave.d,wave.lv6warp,wave.shotno,game.score,game.el.ebonus._currentframe,
      game.plane._x,game.plane._y,game.ctrl,frame,boss._x,boss._y,
      frame == undefined ? undefined : boss._y + boss.fly._y,boss.xp,boss.yp,
      boss.fly._currentframe,boss.fly.hp,boss.fly.fly._currentframe,boss.fly.fly.fly._currentframe,boss.gone,
      boss.mt,boss.tm,boss.total,boss.fscroll,boss.sc,boss.sht,boss.rt1,boss.rt2,this.waveClock.count,
      this.wreck._currentframe,this.wreck._x,this.wreck._y,boss.rota,boss.rt].join(","));
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "background_frame", "background_depth", "wave_delay",
          "warp", "shot_pool", "score", "results_frame", "ship_x", "ship_y", "controls", "boss_frame",
          "x", "y", "display_y", "xp", "yp", "hp_frame", "hp", "detector_parent_frame", "hull_frame", "gone",
          "age", "drop_timer", "drop_limit", "fscroll", "opening_repeat", "approach_draw", "aim_left", "aim_right",
          "wave_clock", "wreck_frame", "wreck_x", "wreck_y", "turret_rotation", "fan_rotation")
GROUP_FIELDS = {
    "casts": ("tick", "boss_frame", "boss_age", "symbol", "id", "x", "y", "direction", "linkage"),
    "detectors": ("tick", "boss_frame", "boss_age", "detector_parent_frame", "hp", "x_min", "y_min", "x_max", "y_max",
                  "rotation_before", "turning_before", "target_rotation", "rotation_after", "turning_after"),
    "lottery": ("tick", "boss_age", "draw"),
    "awards": ("tick", "boss_frame", "boss_age", "score_before", "score_after", "combo", "x", "y"),
    "hp": ("tick", "boss_frame", "boss_age", "hp"),
    "audio": ("tick", "boss_frame", "boss_age"),
}
BOSS = Path("DefineSprite_887_boss6")
DEFEAT = Path("DefineSprite_885/frame_6/DoAction.as")
DEBRIS = Path("DefineSprite_885/frame_1/DoAction.as")
HITBOX = Path("DefineSprite_12/frame_1/DoAction.as")
BACKGROUND = Path("DefineSprite_1686/frame_1/DoAction.as")
WAVE_CLOCK = Path("DefineSprite_1658/frame_1/DoAction.as")
SHOT_POOL_FIELDS = ("tick", "event", "symbol", "wrapper_id", "lane_depth", "inner_depth", "wrapper_rotation",
                    "lane_rotation", "inner_rotation", "local_x", "local_y", "stage_x", "stage_y", "pool_before",
                    "pool_after", "added_before", "added_after", "wrapper_age", "reason")
SHOT_POOL_PROBE = """
probe.observeShotPool = function(event, symbol, wrapper, lane, inner, before, attached, reason)
{
   if(this.mode != 2) return;
   var actor = inner != undefined ? inner : lane != undefined ? lane : wrapper;
   var point = {x: 0, y: 0};
   actor.localToGlobal(point);
   trace("RAIDENX_ASTEROID_SHOT_POOL," + [this.clock,event,symbol,wrapper.getDepth(),lane.getDepth(),
      inner.getDepth(),wrapper._rotation,lane._rotation,inner._rotation,actor._x,actor._y,point.x,point.y,before,
      _root.lv1.shotno,attached,wrapper.added,wrapper.tm,reason].join(","));
};
"""
CAST = re.compile(r'(\s*)(?:_root|_loc1_)\.(?:itemc|debris)\.attachMovie\(("[-\w]+"|_loc1_\.ictrl\.ty)[^;]+;')
HTML = base.HTML.replace(
    "window.stageTrace = [];",
    "window.stageTrace = []; window.asteroid = "
    "{status: [], casts: [], detectors: [], lottery: [], awards: [], hp: [], audio: [], shot_pool: []};",
).replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {",
    """    const [kind, ...values] = text.split(',');
    if (kind.startsWith('RAIDENX_ASTEROID_')) {
      const group = kind.slice('RAIDENX_ASTEROID_'.length).toLowerCase();
      window.asteroid[group].push(values.map((value, index) =>
        (group === 'casts' && index === 7) || (group === 'shot_pool' && (index === 1 || index === 18)) ? value :
        value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""",
)


def marker(group, fields):
    return ('if(_root.__asteroidBoss.mode == 2) { '
            f'trace("RAIDENX_ASTEROID_{group.upper()}," + [_root.__asteroidBoss.clock,{fields}].join(",")); }}')


def cast_marker(match, boss):
    indent, linkage = match.groups()
    fields = (f"{boss}._currentframe,{boss}.mt,_root.id,initObject._x,initObject._y,"
              f"initObject._rotation,{linkage}")
    marked = match.group() + indent + marker("casts", fields)
    if linkage == '"boss6dead"':
        marked += indent + '_root.__asteroidBoss.wreck = _root.debris["debris" + _root.id];'
    return marked


def instrument_pool(repository, write):
    def insert_once(action, original, replacement):
        if action.count(original) != 1:
            raise ValueError(f"Missing original shot pool action: {original!r}")
        return action.replace(original, replacement)

    def pool_marker(event, symbol, wrapper, lane="undefined", inner="undefined", reason=""):
        return (f'_root.__asteroidBoss.observeShotPool("{event}",{symbol},{wrapper},{lane},{inner},'
                f'poolBefore,addedBefore,"{reason}");')

    for symbol in (222, 232):
        snapshot = "var poolBefore = _root.lv1.shotno;\nvar addedBefore = _parent.added;\n"
        admission = Path(f"DefineSprite_{symbol}/frame_1/DoAction.as")
        action = (repository / admission).read_text(encoding="utf-8")
        admitted = pool_marker("admit", symbol, "_parent", "this")
        rejected = pool_marker("reject", symbol, "_parent", "this")
        action = insert_once(action, "   stop();", "   " + admitted + "\n   stop();")
        action = insert_once(action, "   gotoAndStop(2);", "   " + rejected + "\n   gotoAndStop(2);")
        write(admission, snapshot + action)

        release = Path(f"DefineSprite_{symbol}/frame_2/DoAction.as")
        action = (repository / release).read_text(encoding="utf-8")
        released = pool_marker("release", symbol, "_parent", "this")
        write(release, snapshot + insert_once(action, "stop();", released + "\nstop();"))

    for symbol in (221, 231):
        path = Path(f"DefineSprite_{symbol}/frame_1/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        trigger = "      _loc2_.gotoAndStop(2);"
        if action.count(trigger) != 3:
            raise ValueError(f"Missing contact conditions for inner projectile {symbol}")
        pieces = action.split(trigger)
        marked = [pieces[0]]
        for reason, suffix in zip(("bomb", "ship", "border"), pieces[1:]):
            note = pool_marker("contact", symbol, "_loc2_._parent", "_loc2_", "this", reason)
            if reason == "border":
                note = note.replace('"border"',
                    '(hitTest(_loc1_.tborder) ? "top" : hitTest(_loc1_.rborder) ? "right" : '
                    'hitTest(_loc1_.bborder) ? "bottom" : "left")')
            marked += ["      var poolBefore = _loc1_.lv1.shotno;\n"
                       "      var addedBefore = _loc2_._parent.added;\n      " + note + "\n", trigger, suffix]
        write(path, "".join(marked))

    for symbol, name in ((223, "shot"), (224, "shot2"), (589, "shot7"), (650, "shot8")):
        path = Path(f"DefineSprite_{symbol}_{name}/frame_1/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        snapshot = "var poolBefore = _root.lv1.shotno;\nvar addedBefore = added;\n"
        action = insert_once(action, "tm = 0;", "tm = 0;\n" + snapshot + pool_marker("create", symbol, "this"))
        expiry_gate = "      if(tm >= 137)\n      {"
        expiry_snapshot = "\n".join("         " + line for line in snapshot.splitlines())
        action = insert_once(action, expiry_gate, expiry_gate + "\n" + expiry_snapshot)
        expiry = "         this.removeMovieClip();"
        action = insert_once(action, expiry, "         " + pool_marker("expire", symbol, "this") + "\n" + expiry)
        write(path, action)


def instrument(source, target, ffdec, scratch, original_header, original_tags, pool_reference):
    scripts = scratch / "export" / "scripts"
    repository = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    root = ROOT_PROBE
    if pool_reference:
        draws = [row[-1] for row in pool_reference["lottery"]]
        root += SHOT_POOL_PROBE + f"probe.lotteryDraws = {json.dumps(draws)};\n"
        instrument_pool(repository, write)
    write("frame_369/DoAction.as", root)
    for path in sorted((repository / BOSS).rglob("*.as")):
        action = path.read_text(encoding="utf-8")
        marked = CAST.sub(lambda match: cast_marker(match, "this"), action)
        marked = marked.replace("   bsound.start(0,0);",
                                "   bsound.start(0,0);\n   " + marker("audio", "_currentframe,mt"))
        if path.parent.name == "frame_2":
            if pool_reference:
                marked += ("\nif(_root.__asteroidBoss.mode == 2 && _root.__asteroidBoss.lotteryDraws.length > 0) "
                           "sht = _root.__asteroidBoss.lotteryDraws.shift();")
            marked += "\n" + marker("lottery", "mt,sht")
        if marked != action:
            write(path.relative_to(repository), marked)
    action = (repository / DEFEAT).read_text(encoding="utf-8")
    action = CAST.sub(lambda match: cast_marker(match, "_parent"), action)
    score = re.search(r"^_root\.score \+= [^;]+;", action, re.MULTILINE)
    if not score:
        raise ValueError("Missing boss defeat score action")
    fields = "_parent._currentframe,_parent.mt,previousScore,_root.score,combo,_parent.xp,_parent.yp"
    write(DEFEAT, action[:score.start()] + "var previousScore = _root.score;\n" + score.group()
          + "\n" + marker("awards", fields) + "\n" + action[score.end():])
    write(DEBRIS, CAST.sub(lambda match: cast_marker(match, "_parent"),
                          (repository / DEBRIS).read_text(encoding="utf-8")))

    action = (repository / HITBOX).read_text(encoding="utf-8")
    trigger = "   if(_loc1_.pause == 0)\n   {"
    turn = "      _loc2_._parent._parent.rota += turning;"
    if action.count(trigger) != 1 or action.count(turn) != 1:
        raise ValueError("Missing active boss detector callback")
    fields = ("boss._currentframe,boss.mt,_parent._currentframe,boss.fly.hp,"
              "bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,rotationBefore,turningBefore,targetTheta,"
              "boss.rota,turning")
    write(HITBOX, action.replace(trigger, trigger + """
      var boss = _parent._parent._parent;
      var rotationBefore = boss.rota;
      var turningBefore = turning;
""").replace(turn, turn + f"""
      if(boss == _root.lv1.grn.boss6 && _root.__asteroidBoss.mode == 2)
      {{
         var bounds = this.getBounds(_root);
         {marker("detectors", fields)}
      }}"""))
    write(BACKGROUND, "_root.__asteroidBoss.background = this;\n"
          + (repository / BACKGROUND).read_text(encoding="utf-8"))
    write(WAVE_CLOCK, "if(_root._currentframe == 384) _root.__asteroidBoss.waveClock = this;\n"
          + (repository / WAVE_CLOCK).read_text(encoding="utf-8"))
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    header, tags = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(original_tags, tags) if (frame, tag, data) != patched]
    expected = {(369, 12, None)}
    sprites = {12, 885, 887, 1658, 1686}
    if pool_reference:
        sprites.update((221, 222, 223, 224, 231, 232, 589, 650))
    if (header != original_header or len(original_tags) != len(tags) or len(changes) != len(sprites) + 1
            or {change for change in changes if change[1] != 39} != expected
            or {symbol for _, tag, symbol in changes if tag == 39} != sprites):
        raise ValueError(f"Unexpected tag changes in temporary source: {changes}")
    return changes


def capture(browser, origin, early_lethal):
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
        page.wait_for_function("window.asteroid.status.some(row => row[0] === 369 && row[1] === 1)", timeout=21000)
        base.tap_key(page, "2" if early_lethal else "1")
        base.wait_for_state(page, "row[0] === 0", timeout=8000)
        first = page.evaluate("window.stageTrace[0]")
        if first[3] != -550 or first[5] != -16357 or first[33] != 0:
            raise ValueError(f"Asteroid Belt backdrop or wave clock did not initialize: {first}")
        base.wait_for_state(page, "row[10] >= 4 && row[3] >= 0", timeout=105000)
        return page.evaluate("({trace: window.stageTrace, ...window.asteroid})")
    except base.PlaywrightTimeout:
        print("Latest asteroid sample:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        print("Asteroid controls:", page.evaluate("window.asteroid.status.slice(-6)"), flush=True)
        print("Asteroid boundaries:", page.evaluate(
            "({hp: window.asteroid.hp, awards: window.asteroid.awards})"), flush=True)
        raise
    finally:
        page.close()


def validate(observations, early_lethal):
    rows = observations["trace"]
    if [row[0] for row in rows] != list(range(len(rows))):
        raise ValueError("Nonconsecutive root samples")
    casts = {row[-1] for row in observations["casts"]}
    if not {"shot2", "ruby", "boss6dead", "pdebris", "combo"} <= casts or len(observations["awards"]) != 1:
        raise ValueError(f"Missing original boss attachments or award: {casts}")
    if not observations["detectors"] or not observations["lottery"]:
        raise ValueError("Missing active detector or approach lottery")
    if early_lethal:
        if not any(row[21] == 0 and row[16] > 80 and row[24] == 0 for row in rows):
            raise ValueError("Missing postponed lethal HP during the original approach")
        return
    if not {"shot7", "shot8", "shot"} <= casts:
        raise ValueError(f"Missing active attack families: {casts}")
    frames = [row[14] for row in rows]
    if not all(any(a >= gate - 1 and b == destination for a, b in zip(frames, frames[1:]) if a is not None)
               for gate, destination in [(169, 36), (402, 259)]):
        raise ValueError("Missing live attack loop")
    if not any(row[1] == 196 and row[2] == 0 and row[24] == 0 for row in rows):
        raise ValueError("Missing original scroll stop while the boss remains active")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--early-lethal", action="store_true")
    parser.add_argument("--shot-pool", action="store_true",
                        help="Trace shot lane callbacks and replay approach draws from the clean capture")
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage6-boss")
    args = parser.parse_args()
    filename = "early-lethal-trace.json" if args.early_lethal else "trace.json"
    pool_reference = None
    if args.shot_pool:
        pool_reference = json.loads((base.ROOT / "reverse_engineering/reference/stage6-boss" / filename)
                                    .read_text(encoding="utf-8"))
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    original_header, original_tags = base.root_tags(args.swf)
    links = linkage_ids(original_tags)
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage6-boss-") as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch,
                             original_header, original_tags, pool_reference)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    observations = capture(browser, f"http://127.0.0.1:{server.server_port}", args.early_lethal)
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed during capture")
    observations.pop("status")
    validate(observations, args.early_lethal)
    if pool_reference:
        index = FIELDS.index("shot_pool")
        clean_pool = [row[index] for row in pool_reference["trace"]]
        observed_pool = [row[index] for row in observations["trace"]]
        changed_pool = [(tick, old, new) for tick, (old, new) in enumerate(zip(clean_pool, observed_pool))
                        if old != new]
        clean_draws = pool_reference["lottery"]
        observed_draws = observations["lottery"]
        if len(observed_pool) < len(clean_pool) or changed_pool or clean_draws != observed_draws:
            changed_draws = [(old, new) for old, new in zip(clean_draws, observed_draws) if old != new]
            raise ValueError(f"Shot pool instrumentation changed the clean reference: "
                             f"pool differences {changed_pool[:8]}, draw differences {changed_draws[:3]}, "
                             f"pool ticks {len(clean_pool)}/{len(observed_pool)}, "
                             f"draw counts {len(clean_draws)}/{len(observed_draws)}")
        if not {"create", "admit", "release", "contact", "expire"} <= {row[1] for row in observations["shot_pool"]}:
            raise ValueError("Shot pool diagnostics did not record the original callback sequence")
        filename = "shot-pool-" + filename
    else:
        observations.pop("shot_pool")
    observations["casts"] = [row[:3] + [links[row[-1]]] + row[3:] for row in observations["casts"]]
    fixture = {"source_sha256": digest, "ruffle": version, "browser": browser_version, "root_tag_changes": changes,
               "seek": {"wave": 195, "wave_clock": 0, "background_y": -550,
                        "ship_x": 277, "ship_y": 337, "ship_hitbox_x": -10000},
               "fields": FIELDS, **{f"{key}_fields": fields for key, fields in GROUP_FIELDS.items()}, **observations}
    if pool_reference:
        fixture["shot_pool_fields"] = SHOT_POOL_FIELDS
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / filename).write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(observations['trace'])} ticks, {len(observations['casts'])} attachments, "
          f"and {len(observations['detectors'])} detector callbacks.")


if __name__ == "__main__":
    main()
