"""Capture the original Basalt City boss and its Results handoff in Ruffle."""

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


ROOT_PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__basaltBoss",1048000);
probe.mode = 0;
probe.clock = -1;
probe.pulse = 0;
probe.band = 0;
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 10 == 0)
      trace("RAIDENX_BASALT_STATUS," + [game._currentframe,game.lv1._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && Key.isDown(49))
   {
      this.mode = 1;
      game.gotoAndStop("lev2");
   }
   if(this.mode == 0 || game._currentframe != 372 || game.lv1._currentframe < 2) return;
   this.clock++;
   var wave = game.lv1;
   if(this.start == undefined && game.ctrl == 1)
   {
      this.start = this.clock;
      game.plane._x = 277;
      game.plane._y = 337;
      game.back._y = -2600;
      game.id = Math.max(game.id,1000);
      game.plane.ha._x = -10000;
      wave.gotoAndStop(121);
   }
   if(this.start == undefined) return;
   game.plane.ha._x = -10000;
   var tick = this.clock - this.start;
   var boss = wave.air.boss2;
   var f = boss._currentframe;
   if(this.band == 0 && this.lastFrame > 121 && f == 121)
   {
      this.band = 1;
   }
   if(this.band == 1 && f >= 151 && f < 170)
   {
      boss.fly.hp = game.dif * 3000;
      this.half = tick;
      this.band = 2;
   }
   if(this.band == 2 && this.lastFrame > 500 && f == 421)
   {
      this.band = 3;
   }
   if(this.band == 3 && f >= 430 && f < 440)
   {
      boss.fly.hp = 0;
      this.defeat = tick;
      this.band = 4;
   }
   this.lastFrame = f;
   var displayX = f == undefined ? undefined : boss._x + boss.fly._x;
   var displayY = f == undefined ? undefined : boss._y + boss.fly._y;
   trace("RAIDENX_PROBE," + [tick,wave._currentframe,game.scroll,game.back._y,game.score,wave.bossdead,
      f,boss._x,boss._y,displayX,displayY,boss.xp,boss.yp,boss.fly._currentframe,boss.fly.hp,
      boss.fly.fly._currentframe,boss.gone,boss.mt,boss.tm,boss.total,boss.sc,
      game.plane._x,game.plane._y,game.plane._currentframe,wave.grn.lastbox._currentframe,
      game.el.ebonus._currentframe,this.half,this.defeat,wave.lv2spd,wave.d,wave.fixtureWaveClock].join(","));
};
"""

FIELDS = ("tick", "wave", "scroll", "background_y", "score", "boss_dead", "boss_frame", "x", "y",
          "display_x", "display_y", "xp", "yp", "hp_frame", "hp", "detector_parent_frame", "gone", "age",
          "swarm_timer", "swarm_limit", "fan_repeats", "ship_x", "ship_y", "ship_frame", "last_box_frame",
          "results_frame", "half_hp_tick", "forced_death_tick", "fast_scroll", "wave_delay", "wave_clock")
CAST_FIELDS = ("tick", "boss_frame", "boss_age", "symbol", "id", "x", "y", "direction", "linkage")
DETECTOR_FIELDS = ("tick", "boss_frame", "detector_parent_frame", "x_min", "y_min", "x_max", "y_max", "hp",
                   "boss_x", "boss_y", "boss_age", "ship_ram")
AWARD_FIELDS = ("tick", "boss_frame", "boss_age", "score_before", "score_after", "combo", "x", "y", "ruby_depth")
HELPER_FIELDS = ("tick", "appearance_depth", "spawn_depth", "x", "y")
CAST_ACTION = re.compile(r'(\s*)(?:_root|_loc1_)\.itemc\.attachMovie\(("shot\d*"|"pappear"|_loc1_\.ictrl\.ty)[^;]+;')
BOSS = Path("DefineSprite_598_boss2")
DETECTOR = Path("DefineSprite_551/frame_1/DoAction.as")
DEFEAT = Path("DefineSprite_596/frame_6/DoAction.as")
APPEARANCE = Path("DefineSprite_603_pappear/frame_31/DoAction.as")
WAVE_CLOCK = Path("DefineSprite_1626/frame_1/DoAction.as")
HTML = base.HTML.replace(
    "window.stageTrace = [];",
    "window.stageTrace = []; window.basalt = {status: [], casts: [], detectors: [], awards: [], helpers: []};",
).replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {",
    """    const targets = {
      RAIDENX_BASALT_STATUS: 'status',
      RAIDENX_BASALT_CAST: 'casts',
      RAIDENX_BASALT_DETECTOR: 'detectors',
      RAIDENX_BASALT_AWARD: 'awards',
      RAIDENX_BASALT_HELPER: 'helpers',
    };
    const [kind, ...values] = text.split(',');
    if (targets[kind]) window.basalt[targets[kind]].push(values.map((value, i) =>
      targets[kind] === 'casts' && i === 7 ? value :
      value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    if (text.startsWith('RAIDENX_PROBE,')) {""",
)


def linkage_ids(root_tags):
    links = {}
    for _, kind, data in root_tags:
        if kind not in (56, 76):  # ExportAssets and SymbolClass.
            continue
        offset = 2
        for _ in range(struct.unpack_from("<H", data)[0]):
            symbol = struct.unpack_from("<H", data, offset)[0]
            end = data.index(b"\0", offset + 2)
            links[data[offset + 2:end].decode("utf-8")] = symbol
            offset = end + 1
    return links


def cast_marker(match, actor):
    pad, linkage = match.groups()
    direction = "initObject.rota" if linkage == '"pappear"' else "initObject._rotation"
    return (match.group() + pad + "if(_root.__basaltBoss.start != undefined) {" + pad
            + 'trace("RAIDENX_BASALT_CAST," + [_root.__basaltBoss.clock - _root.__basaltBoss.start,'
            + f'{actor}._currentframe,{actor}.mt,_root.id,initObject._x,initObject._y,{direction},{linkage}'
            + '].join(","));' + pad + '}')


def instrument(source, target, ffdec, scratch, original_header, original_tags):
    scripts = scratch / "export" / "scripts"
    repository = base.ROOT / "reverse_engineering" / "actionscript" / "scripts"

    def write(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    write(Path("frame_369/DoAction.as"), ROOT_PROBE)
    callbacks = sorted((repository / BOSS).rglob("*.as"))
    patched = 0
    for file in callbacks:
        action = file.read_text(encoding="utf-8")
        actor = "_parent" if file.name.startswith("CLIPACTIONRECORD") else "this"
        marked, count = CAST_ACTION.subn(lambda match: cast_marker(match, actor), action)
        if count:
            write(file.relative_to(repository), marked)
            patched += count
    if patched < 70:
        raise ValueError(f"Unexpected number of Basalt City cast sites: {patched}")

    trigger = "   if(_loc1_.pause == 0)\n   {"
    detector = (repository / DETECTOR).read_text(encoding="utf-8")
    if detector.count(trigger) != 1:
        raise ValueError("Expected a single active detector branch")
    write(DETECTOR, detector.replace(trigger, trigger + """
      var boss = _root.lv1.air.boss2;
      if(_root.__basaltBoss.start != undefined && boss != undefined && boss == _parent._parent._parent)
      {
         var bounds = this.getBounds(_root);
         trace("RAIDENX_BASALT_DETECTOR," + [_root.__basaltBoss.clock - _root.__basaltBoss.start,
            boss._currentframe,_parent._currentframe,bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax,
            boss.fly.hp,boss._x,boss._y,boss.mt,hitTest(_loc1_.plane.ha) ? 1 : 0].join(","));
      }"""))

    defeat = (repository / DEFEAT).read_text(encoding="utf-8")
    ruby = '_root.itemc.attachMovie("ruby"'
    if defeat.count(ruby) != 1:
        raise ValueError("Missing boss Ruby attachment")
    defeat = defeat.replace(ruby, "var rubyDepth = _root.id;\n" + ruby)
    score = re.search(r"^_root\.score \+= [^;]+;", defeat, re.MULTILINE)
    if score is None:
        raise ValueError("Missing boss defeat award")
    write(DEFEAT, defeat[:score.start()] + """var previousScore = _root.score;
""" + score.group() + """
if(_root.__basaltBoss.start != undefined)
{
   trace("RAIDENX_BASALT_AWARD," + [_root.__basaltBoss.clock - _root.__basaltBoss.start,
      _parent._currentframe,_parent.mt,previousScore,_root.score,combo,_parent.xp,_parent.yp,rubyDepth].join(","));
}
""" + defeat[score.end():])

    appearance = (repository / APPEARANCE).read_text(encoding="utf-8")
    trigger = "this.removeMovieClip();"
    if appearance.count(trigger) != 1:
        raise ValueError("Missing appearance cleanup")
    write(APPEARANCE, appearance.replace(trigger, """
if(_root.__basaltBoss.start != undefined)
{
   trace("RAIDENX_BASALT_HELPER," + [_root.__basaltBoss.clock - _root.__basaltBoss.start,
      this.getDepth(),_root.id,_X,_Y].join(","));
}
""" + trigger))

    clock = (repository / WAVE_CLOCK).read_text(encoding="utf-8")
    trigger = "      _parent.nextFrame();\n   }"
    if clock.count(trigger) != 1:
        raise ValueError("Missing Stage 2 clock advance")
    write(WAVE_CLOCK, clock.replace(trigger, trigger + """
   _parent.fixtureWaveClock = count;"""))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    header, tags = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched_tag in zip(original_tags, tags)
               if (frame, tag, data) != patched_tag]
    if (header != original_header or len(original_tags) != len(tags) or len(changes) != 6
            or (369, 12, None) not in changes or {sprite for _, tag, sprite in changes if tag == 39}
            != {551, 596, 598, 603, 1626}):
        raise ValueError(f"Unexpected tag changes in the reference copy: {changes}")
    return changes


def capture(browser, origin):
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
        page.wait_for_function("window.basalt.status.some(row => row[0] === 369 && row[2] === 1)", timeout=21000)
        base.tap_key(page, "1")
        base.wait_for_state(page, "row[25] >= 4", timeout=82000)
        return page.evaluate("({trace: window.stageTrace, ...window.basalt})")
    except base.PlaywrightTimeout:
        print("Latest Basalt City status:", page.evaluate("window.basalt.status.slice(-6)"), flush=True)
        print("Latest Basalt City rows:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        summaries = page.evaluate("""() => ({
          frames: window.stageTrace.filter((r,i,a) => i > 0 && r[6] < a[i-1][6]).slice(-15),
          casts: window.basalt.casts.slice(-3), detectors: window.basalt.detectors.slice(-3),
          awards: window.basalt.awards, helpers: window.basalt.helpers.slice(-3)
        })""")
        print("Branch and callback summary:", summaries, flush=True)
        raise
    finally:
        page.close()


def validate(rows, observations):
    if not rows or len(observations["awards"]) != 1 or not observations["detectors"] or not observations["helpers"]:
        raise ValueError("Missing boss, damage, launch, handoff or award evidence")
    if [row[0] for row in rows] != list(range(len(rows))):
        raise ValueError("The source observer skipped or repeated a simulation tick")
    if not {"shot", "shot7", "pappear"} <= {row[-1] for row in observations["casts"]}:
        raise ValueError("The original flight and attack families were not observed")
    frames = [row[6] for row in rows]
    wraps = set(zip(frames, frames[1:]))
    if not {(360, 121), (541, 421)} <= wraps:
        raise ValueError("The source did not complete both attack loops")
    if rows[-1][25] < 4 or rows[-1][26] is None or rows[-1][27] is None:
        raise ValueError("The half-health, defeat and Results phases did not run")
    launches = {row[3]: row[0] for row in observations["casts"] if row[-1] == "pappear"}
    handoffs = {row[1]: row[0] for row in observations["helpers"]}
    if launches.keys() != handoffs.keys() or any(handoffs[depth] <= launches[depth] for depth in launches):
        raise ValueError("A summoned actor did not complete its original appearance timeline")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage2-boss")
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    original_header, original_tags = base.root_tags(args.swf)
    links = linkage_ids(original_tags)
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage2-boss-") as directory:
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
                    observations = capture(browser, f"http://127.0.0.1:{server.server_port}")
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError("Original SWF changed during capture")
    observations.pop("status")
    validate(observations["trace"], observations)
    observations["casts"] = [row[:3] + [links[row[-1]]] + row[3:] for row in observations["casts"]]
    result = {
        "source_sha256": digest, "browser": browser_version, "ruffle": ruffle_version, "root_tag_changes": tags,
        "seek": {"wave": 121, "background_y": -2600, "ship_x": 277, "ship_y": 337, "ship_hitbox_x": -10000},
        "fields": FIELDS, "cast_fields": CAST_FIELDS, "detector_fields": DETECTOR_FIELDS,
        "award_fields": AWARD_FIELDS, "helper_fields": HELPER_FIELDS, **observations,
    }
    args.output.mkdir(parents=True, exist_ok=True)
    (args.output / "trace.json").write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(observations['trace'])} ticks, {len(observations['detectors'])} detector callbacks, "
          f"{len(observations['casts'])} attachment calls and {len(observations['helpers'])} helper handoffs.")


if __name__ == "__main__":
    main()
