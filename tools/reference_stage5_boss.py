"""Capture the Nuclear Factory boss, its handoffs, and takeoff in Ruffle."""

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
var probe = _root.createEmptyMovieClip("__factoryBoss",1048000);
probe.clock = -1;
probe.mode = 0;
probe.pulse = 0;
probe.readyTicks = 0;
probe.observeActor = function(symbol, boss)
{
   if(boss == undefined) return;
   var f = boss._currentframe;
   var displayX = boss.fly == undefined ? undefined : boss._x + boss.fly._x;
   var displayY = boss.fly == undefined ? undefined : boss._y + boss.fly._y;
   trace("RAIDENX_FACTORY_ACTORS," + [this.clock,symbol,f,boss._x,boss._y,displayX,displayY,boss.xp,boss.yp,
     boss.fly._currentframe,boss.fly.hp,boss.fly.fly._currentframe,boss.gone,boss.fixtureAge,boss.tm,boss.total,
     boss.takeoff,boss._rotation,boss.rota1,boss.rota2].join(","));
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 20 == 0)
      trace("RAIDENX_FACTORY_STATUS," + [game._currentframe,game.lv1._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && (Key.isDown(49) || Key.isDown(50)))
   {
      this.mode = 1;
      this.timerCase = Key.isDown(50);
      game.gotoAndStop("lev5");
      return;
   }
   if(this.mode < 1 || this.mode > 2) return;
   if(game._currentframe == 381 && game.lv1._currentframe >= 2 && this.mode == 1 && game.ctrl == 1)
   {
      if(++this.readyTicks < 8) return;
      this.mode = 2;
      game.plane._x = 277;
      game.plane._y = 337;
      game.plane.ha._x = -10000;
      this.background._y = -1276.55;
      game.id = Math.max(game.id,1000);
      game.lv1.gotoAndStop(200);
   }
   if(this.mode != 2) return;
   var wave = game.lv1;
   if(game._currentframe != 381 && game._currentframe != 384) return;
   this.clock++;
   var tick = this.clock;
   var a = wave.grn.boss5a;
   var b = wave.sky.boss5b;
   var c = wave.air.boss5c;
   var background = game._currentframe == 381 ? this.background : game.back;
   game.plane.ha._x = -10000;
   if(!this.timerCase && a.gone == 0 && a.fixtureAge >= 90 && this.aHalf == undefined)
   {
      this.aHalf = tick;
      a.fly.hp = game.dif * 1250;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,790,a.fly.hp].join(","));
   }
   if(!this.timerCase && a.gone == 0 && a._y >= 110 && this.aEnd == undefined)
   {
      this.aEnd = tick;
      a.fly.hp = 0;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,790,0].join(","));
   }
   if(b.gone == 0 && this.bLast > 400 && b._currentframe == 62) this.bRepeated = 1;
   if(b.gone == 0 && this.bRepeated == 1 && b._currentframe >= 262 && this.bEnd == undefined)
   {
      this.bEnd = tick;
      b.fly.hp = 0;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,797,0].join(","));
   }
   this.bLast = b._currentframe;
   if(c.gone == 0 && this.cLast > 400 && c._currentframe == 62) this.cRepeated = 1;
   if(c.gone == 0 && this.cRepeated == 1 && c._currentframe >= 101 && c._currentframe < 420 && this.cSwitch == undefined)
   {
      this.cSwitch = tick;
      c.fly.hp = game.dif * 4000;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,810,c.fly.hp].join(","));
   }
   if(c.gone == 0 && c._currentframe >= 551 && this.cHalf == undefined)
   {
      this.cHalf = tick;
      c.fly.hp = game.dif * 3000;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,810,c.fly.hp].join(","));
   }
   if(c.gone == 0 && this.cLast > 780 && c._currentframe == 543) this.cLateRepeated = 1;
   if(c.gone == 0 && this.cLateRepeated == 1 && c._currentframe >= 571 && this.cEnd == undefined)
   {
      this.cEnd = tick;
      c.fly.hp = 0;
      trace("RAIDENX_FACTORY_INTERVENTIONS," + [tick,810,0].join(","));
   }
   this.cLast = c._currentframe;
   this.observeActor(790,a);
   this.observeActor(797,b);
   this.observeActor(810,c);
   trace("RAIDENX_PROBE," + [tick,wave._currentframe,game.scroll,background._y,game.score,wave.bossdead,
      game.plane._x,game.plane._y,game.plane._currentframe,game.el.ebonus._currentframe,
      game.level5back.bground._currentframe,game.lv5anim._currentframe,game.levelno,game.ctrl,
      background._currentframe,wave.takeoff,wave.d,game.bbno,game.credit,game.sctrl3.bgMusic.position,
      game._currentframe,game.back._y,game.back._currentframe,game.back.getDepth(),
      background.getDepth()].join(","));
   if(game._currentframe == 384 || (this.timerCase && b.fixtureAge >= 1)) this.mode = 3;
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "score", "boss_dead", "ship_x", "ship_y", "ship_frame",
          "results_frame", "interior_frame", "takeoff_frame", "level", "controls", "background_frame",
          "wave_takeoff", "wave_delay", "bombs", "credits", "takeoff_audio_ms", "root_frame",
          "named_background_y", "named_background_frame", "named_background_depth", "background_depth")
ACTOR_FIELDS = ("tick", "symbol", "boss_frame", "x", "y", "display_x", "display_y", "xp", "yp", "hp_frame", "hp",
                "detector_parent_frame", "gone", "age", "shot_timer", "drop_limit", "takeoff", "rotation",
                "aim_left", "aim_right")
CAST_FIELDS = ("tick", "symbol", "boss_frame", "boss_age", "attachment_symbol", "id", "x", "y", "direction",
               "random_draw", "linkage")
DETECTOR_FIELDS = ("tick", "symbol", "boss_frame", "detector_parent_frame", "x_min", "y_min", "x_max", "y_max",
                   "hp", "boss_age", "ship_ram")
AWARD_FIELDS = ("tick", "symbol", "boss_frame", "boss_age", "score_before", "score_after", "combo", "x", "y",
                "ruby_depth")
HANDOFF_FIELDS = ("tick", "symbol", "attachment_symbol", "id", "x", "y", "linkage")
BACKDROP_FIELDS = ("tick", "frame", "y", "boss_dead")
BOSES = {790: "DefineSprite_790_boss5a", 797: "DefineSprite_797_boss5b", 810: "DefineSprite_810_boss5c"}
DEFEATS = {790: (787, 6), 797: (795, 5), 810: (809, 6)}
CAST_ACTION = re.compile(
    r'(\s*)(?:_root|_loc1_)\.(?:itemc|debris)\.attachMovie\(("shot\d*"|"boss5cfuel"|_loc1_\.ictrl\.ty)[^;]+;')
HANDOFF_ACTION = re.compile(r'(\s*)_root\.(?:lv1\.\w+|debris)\.attachMovie\(("boss5[bc]"|"boss5dead")[^;]+;')

HTML = base.HTML.replace(
    "window.stageTrace = [];",
    """window.stageTrace = [];
window.factory = {status: [], actors: [], casts: [], detectors: [], awards: [], handoffs: [], backdrop: [],
    interventions: []};""",
).replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {",
    """    const [kind, ...values] = text.split(',');
    if (kind.startsWith('RAIDENX_FACTORY_')) {
      const group = kind.slice('RAIDENX_FACTORY_'.length).toLowerCase();
      const linkageColumn = {casts: 9, handoffs: 5}[group];
      window.factory[group].push(values.map((value, i) =>
        i === linkageColumn ? value : value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""",
)


def marker(group, fields):
    return ('if(_root.__factoryBoss.mode == 2) { '
            f'trace("RAIDENX_FACTORY_{group.upper()}," + [_root.__factoryBoss.clock,{fields}].join(",")); }}')


def attach_marker(group, match, fields):
    pad, linkage = match.groups()
    return match.group() + pad + marker(group, fields.format(linkage=linkage))


def instrument(source, target, ffdec, scratch, original_header, original_tags):
    scripts = scratch / "export" / "scripts"
    repository = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(file, action):
        destination = scripts / file
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    write(Path("frame_369/DoAction.as"), ROOT_PROBE)
    for symbol, directory in BOSES.items():
        cast_sites = 0
        for file in sorted((repository / directory).rglob("*.as")):
            relative = file.relative_to(repository)
            action = file.read_text(encoding="utf-8")
            actor = "_parent" if file.name.startswith("CLIPACTIONRECORD") else "this"
            random_draw = int("Math.random() * 360" in action)
            fields = (f"{symbol},{actor}._currentframe,{actor}.fixtureAge,_root.id,"
                      f"initObject._x,initObject._y,initObject._rotation,{random_draw}," + "{linkage}")
            marked, count = CAST_ACTION.subn(lambda hit: attach_marker("casts", hit, fields), action)
            cast_sites += count
            if relative.parts[1:] == ("frame_1", "DoAction.as"):
                trigger = "   if(_loc1_.pause == 0 && gone == 0)\n   {"
                if marked.count(trigger) != 1:
                    raise ValueError(f"Missing active boss {symbol} callback")
                marked = "fixtureAge = 0;\n" + marked.replace(trigger, trigger + "\n      fixtureAge++;")
            if marked != action:
                write(relative, marked)
        if cast_sites < (3 if symbol == 790 else 100):
            raise ValueError(f"Missing attachment sites for {symbol}: {cast_sites}")

    for symbol, (clip, death_frame) in DEFEATS.items():
        path = Path(f"DefineSprite_{clip}/frame_{death_frame}/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        fields = f"{symbol},_root.id,initObject._x,initObject._y,{{linkage}}"
        action = HANDOFF_ACTION.sub(lambda hit: attach_marker("handoffs", hit, fields), action)
        score = re.search(r"^_root\.score \+= [^;]+;", action, re.MULTILINE)
        if not score:
            raise ValueError(f"Missing score action for {symbol}")
        if symbol == 810:
            insert_at = action.index('_root.itemc.attachMovie("ruby"')
            action = action[:insert_at] + "var rubyDepth = _root.id;\n" + action[insert_at:]
            score = re.search(r"^_root\.score \+= [^;]+;", action, re.MULTILINE)
        fields = (f"{symbol},_parent._currentframe,_parent.fixtureAge,previousScore,_root.score,"
                  "combo,_parent.xp,_parent.yp,rubyDepth")
        write(path, action[:score.start()] + "var previousScore = _root.score;\n" + score.group()
              + "\n" + marker("awards", fields) + "\n" + action[score.end():])
        for frame in {790: (83,), 797: (20,), 810: ()}[symbol]:
            path = Path(f"DefineSprite_{clip}/frame_{frame}/DoAction.as")
            action = (repository / path).read_text(encoding="utf-8")
            marked, count = HANDOFF_ACTION.subn(lambda hit: attach_marker(
                "handoffs", hit, f"{symbol},_root.id,initObject._x,initObject._y,{{linkage}}"), action)
            if count != 1:
                raise ValueError(f"Missing post-defeat attachment at {path}")
            write(path, marked)

    for clip in (12, 106):
        path = Path(f"DefineSprite_{clip}/frame_1/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        trigger = "   if(_loc1_.pause == 0)\n   {"
        if action.count(trigger) != 1:
            raise ValueError(f"Missing active detector callback in sprite {clip}")
        identification = ("if(boss == _root.lv1.grn.boss5a) symbol = 790;" if clip == 12 else
                          "if(boss == _root.lv1.sky.boss5b) symbol = 797;\n"
                          "      else if(boss == _root.lv1.air.boss5c) symbol = 810;")
        ram = "0" if clip == 12 else "(hitTest(_loc1_.plane.ha) ? 1 : 0)"
        fields = ("symbol,boss._currentframe,_parent._currentframe,bounds.xMin,bounds.yMin,bounds.xMax,"
                  f"bounds.yMax,boss.fly.hp,boss.fixtureAge,{ram}")
        write(path, action.replace(trigger, trigger + f"""
      var boss = _parent._parent._parent;
      var symbol = 0;
      {identification}
      if(symbol != 0 && _root.__factoryBoss.mode == 2)
      {{
         var bounds = this.getBounds(_root);
         {marker("detectors", fields)}
      }}"""))

    for frame in (1, 2, 3, 4):
        path = Path(f"DefineSprite_1657/frame_{frame}/DoAction.as")
        action = (repository / path).read_text(encoding="utf-8")
        probe = "_root.__factoryBoss.background = this;" if frame == 1 else marker(
            "backdrop", f"{frame},_y,_root.lv1.bossdead")
        write(path, probe + "\n" + action)
    path = Path("DefineSprite_1659/frame_205/DoAction.as")
    action = (repository / path).read_text(encoding="utf-8")
    write(path, marker("interventions", "0,205") + "\n" + action)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    header, tags = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(original_tags, tags) if (frame, tag, data) != patched]
    expected = {12, 106, 787, 790, 795, 797, 809, 810, 1657, 1659}
    if (header != original_header or len(original_tags) != len(tags) or len(changes) != len(expected) + 1
            or (369, 12, None) not in changes or {symbol for _, tag, symbol in changes if tag == 39} != expected):
        raise ValueError(f"Unexpected tag changes in the temporary source copy: {changes}")
    return changes


def capture(browser, origin, takeoff, timer_case):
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
        page.wait_for_function("window.factory.status.some(row => row[0] === 369 && row[2] === 1)", timeout=21000)
        base.tap_key(page, "2" if timer_case else "1")
        base.wait_for_state(page, "row[0] === 0", timeout=8000)
        first = page.evaluate("window.stageTrace[0]")
        if first[3] != -1276.55 or first[14] != 1 or first[24] != -16370:
            raise ValueError(f"Factory backdrop was not initialized at its authored depth: {first}")
        if timer_case:
            page.wait_for_function("window.factory.actors.some(row => row[1] === 797 && row[13] >= 1)",
                                   timeout=45000)
        else:
            base.wait_for_state(page, "row[9] >= 4", timeout=150000)
            if takeoff:
                base.wait_for_state(page, "row[9] === 228", timeout=25000)
                base.tap_key(page, "ArrowRight")
                page.wait_for_timeout(160)
                base.tap_key(page, "Enter")
                base.wait_for_state(page, "row[20] === 384", timeout=85000)
        return page.evaluate("({trace: window.stageTrace, ...window.factory})")
    except base.PlaywrightTimeout:
        print("Latest factory sample:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        print("Factory status:", page.evaluate("window.factory.status.slice(-6)"), flush=True)
        print("Factory boundaries:", page.evaluate("""() => ({
          actors: window.factory.actors.slice(-6), casts: window.factory.casts.slice(-3),
          backdrop: window.factory.backdrop.slice(-8), interventions: window.factory.interventions,
          awards: window.factory.awards, handoffs: window.factory.handoffs
        })"""), flush=True)
        raise
    finally:
        page.close()


def mapper(rows, offset, links):
    return [row[:offset] + [links[row[-1]]] + row[offset:] for row in rows]


def validate(observations, takeoff, timer_case):
    trace = observations["trace"]
    if not trace or [row[0] for row in trace] != list(range(len(trace))):
        raise ValueError("Missing or nonconsecutive observer samples")
    if timer_case:
        if observations["interventions"] or len(observations["awards"]) != 1 or not any(
            row[1] == 790 and row[10] == 2500 and row[12] == 1 for row in observations["actors"]
        ) or not any(row[15] == 1 for row in trace):
            raise ValueError("The original wave timer did not hand off a full-health first boss")
        return
    for group in ("casts", "detectors", "actors", "awards"):
        if {row[1] for row in observations[group]} != set(BOSES):
            raise ValueError(f"Missing boss phase in {group}")
    if len(observations["awards"]) != 3 or any(row[5] <= row[4] for row in observations["awards"]):
        raise ValueError("Missing original defeat awards")
    families = {row[-1] for row in observations["casts"]}
    if not {"shot", "shot6", "shot7", "boss5cfuel"} <= families:
        raise ValueError(f"Missing attack or effect attachments: {families}")
    if not {"boss5b", "boss5c"} <= {row[-1] for row in observations["handoffs"]}:
        raise ValueError("Missing original handoff attachments")
    for symbol, expected in ((797, {(421, 62)}), (810, {(421, 62), (782, 543)})):
        frames = [row[2] for row in observations["actors"] if row[1] == symbol]
        if not expected <= set(zip(frames, frames[1:])):
            raise ValueError(f"Missing live attack loop on {symbol}")
    if not any(row[9] == 4 for row in trace) or takeoff and trace[-1][20] != 384:
        raise ValueError("Missing original end-level transition")
    if not [3, 4] == [row[1] for row in observations["backdrop"] if row[1] >= 3]:
        raise ValueError("Original Factory backdrop did not wait and release the wave")
    if takeoff and sum(row[1] == 0 for row in observations["interventions"]) != 1:
        raise ValueError("Missing original Continue action")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    route = parser.add_mutually_exclusive_group()
    route.add_argument("--through-takeoff", action="store_true")
    route.add_argument("--timer-case", action="store_true", help="Keep the first form healthy until the wave timer fires")
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage5-boss")
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    original_header, original_tags = base.root_tags(args.swf)
    links = linkage_ids(original_tags)
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage5-boss-") as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        tags = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, original_header, original_tags)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    observations = capture(browser, f"http://127.0.0.1:{server.server_port}",
                                           args.through_takeoff, args.timer_case)
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed during capture")
    observations.pop("status")
    validate(observations, args.through_takeoff, args.timer_case)
    observations["casts"] = mapper(observations["casts"], 4, links)
    observations["handoffs"] = mapper(observations["handoffs"], 2, links)
    observations["interventions"] = [{"tick": tick, "symbol": symbol, "hp": value} if symbol
                                     else {"tick": tick, "continue": True}
                                     for tick, symbol, value in observations["interventions"]]
    result = {
        "source_sha256": digest, "browser": browser_version, "ruffle": ruffle_version, "root_tag_changes": tags,
        "seek": {"wave": 200, "background_y": -1276.55, "ship_x": 277, "ship_y": 337, "ship_hitbox_x": -10000},
        "fields": FIELDS, "actor_fields": ACTOR_FIELDS, "cast_fields": CAST_FIELDS,
        "detector_fields": DETECTOR_FIELDS, "award_fields": AWARD_FIELDS, "handoff_fields": HANDOFF_FIELDS,
        "backdrop_fields": BACKDROP_FIELDS, **observations,
    }
    args.output.mkdir(parents=True, exist_ok=True)
    filename = "timer-trace.json" if args.timer_case else "trace.json"
    (args.output / filename).write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(observations['trace'])} ticks, {len(observations['detectors'])} detector callbacks, "
          f"{len(observations['casts'])} attachments and {len(observations['handoffs'])} handoffs.")


if __name__ == "__main__":
    main()
