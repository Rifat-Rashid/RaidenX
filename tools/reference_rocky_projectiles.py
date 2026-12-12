"""Observe original Rocky Harbour projectile lanes in a controlled Ruffle run."""

import argparse
from functools import partial
from hashlib import sha256
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as ref


LINKAGES = {223: "shot", 224: "shot2", 567: "shot6", 650: "shot8", 659: "shot9"}
CHILDREN = {223: (220, (1,)), 224: (220, (1, 3, 5)), 567: (226, (1,)),
            650: (226, (1, 3, 5)), 659: (220, (1, 3))}
MOTION_CASTS = ((223, 62.3, 120.45, 30.2), (224, 117.55, 142.3, 30.2),
                (567, 198.05, 150.75, -17.4), (650, 237.25, 120.6, 37.25),
                (659, 269.2, 180.25, -22.7))


def make_cases():
    standard = ((223, 150, 120, 180),)
    spread = ((224, 150, 120, 180),)
    tandem = ((659, 150, 120, 180),)
    cases = (
        ("motion", 0, 4.5, 8, MOTION_CASTS, "none"),
        ("standard_cap_12", 12, 4.5, 6, standard, "none"),
        ("spread_cap_11", 11, 4.5, 6, spread, "none"),
        ("spread_cap_12", 12, 4.5, 6, spread, "none"),
        ("tandem_cap_11", 11, 4.5, 6, tandem, "none"),
        ("tandem_cap_12", 12, 4.5, 6, tandem, "none"),
        ("simultaneous_spread_tandem_11", 11, 4.5, 6, ((224, 80, 140, 180), (659, 220, 140, 180)), "none"),
        ("simultaneous_spreads_11", 11, 4.5, 6, ((224, 80, 140, 180), (224, 220, 140, 180)), "none"),
        ("border", 0, 4.5, 8, ((650, -25, 150, 180), (223, -60, 230, 180),
                                (659, -65, 180, 180), (567, 355, 150, 0)), "none"),
        ("lifetime", 0, 0, 139, MOTION_CASTS, "none"),
        ("ship", 0, 4.5, 8, ((223, 150, 230, 180),), "ship"),
    )
    result = []
    next_id = 2000
    for name, shotno, speed, last_tick, casts, contact in cases:
        runtime = []
        for symbol, x, y, direction in casts:
            shape, depths = CHILDREN[symbol]
            runtime.append(dict(symbol=symbol, id=next_id, x=x, y=y, direction=direction, tick=0,
                                linkage=LINKAGES[symbol], shape=shape, depths=depths))
            next_id += 1
        result.append(dict(name=name, initial_shotno=shotno, speed=speed, last_tick=last_tick,
                           casts=runtime, contact=contact))
    return result


TICK_FIELDS = ("case", "tick", "shotno", "score", "pause", "speed", "ship_frame", "ship_dd",
               "ship_x", "ship_y", "ship_hitbox")
WRAPPER_FIELDS = ("case", "tick", "id", "symbol", "present", "age", "added", "x", "y", "direction")
LANE_FIELDS = ("case", "tick", "id", "depth", "shape", "frame", "present", "motion_y", "world_x",
               "world_y", "world_direction", "x_min", "y_min", "x_max", "y_max")

PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__rockyShotProbe",1048000);
probe.cases = CASES;
probe.caseIndex = -1;
probe.tick = 0;
probe.pulse = 0;
probe.mode = 0;
probe.childAt = function(parent, depth)
{
   var child = parent.getInstanceAtDepth(depth - 16384);
   if(child == undefined) child = parent.getInstanceAtDepth(depth);
   if(child == undefined)
   {
      for(var property in parent)
      {
         var candidate = parent[property];
         if(typeof candidate == "movieclip" && candidate.getDepth() == depth - 16384) return candidate;
      }
   }
   return child;
};
probe.cleanCase = function(game)
{
   var old = this.cases[this.caseIndex][3];
   for(var i = 0; i < old.length; i++) game.itemc["shot" + old[i][0]].removeMovieClip();
};
probe.startCase = function(game)
{
   var data = this.cases[this.caseIndex];
   var casts = data[3];
   game.lv1.shotno = data[0];
   game.bspd = data[1];
   game.plane._x = data[4] ? 150 : 286;
   game.plane._y = data[4] ? 230 : 335;
   trace("ROCKY_CASE_START," + [this.caseIndex,game.lv1.shotno].join(","));
   for(var i = 0; i < casts.length; i++)
   {
      var cast = casts[i];
      game.itemc.attachMovie(cast[2],"shot" + cast[0],cast[0],{_x:cast[3],_y:cast[4],_rotation:cast[5]});
   }
};
probe.observeCase = function(game)
{
   trace("RAIDENX_PROBE," + [this.caseIndex,this.tick,game.lv1.shotno,game.score,game.pause,game.bspd,
       game.plane._currentframe,game.plane.dd,game.plane._x,game.plane._y,
       game.plane.ha._currentframe == undefined ? 0 : 1].join(","));
   var casts = this.cases[this.caseIndex][3];
   for(var i = 0; i < casts.length; i++)
   {
      var cast = casts[i];
      var projectile = game.itemc["shot" + cast[0]];
      trace("ROCKY_WRAPPER," + [this.caseIndex,this.tick,cast[0],cast[1],
          projectile._currentframe == undefined ? 0 : 1,projectile.tm,projectile.added,
          projectile._x,projectile._y,projectile._rotation].join(","));
      var depths = cast[7];
      for(var j = 0; j < depths.length; j++)
      {
         var lane = this.childAt(projectile,depths[j]);
         var projectileMotion = this.childAt(lane,1);
         var row = [this.caseIndex,this.tick,cast[0],depths[j],cast[6],lane._currentframe,
                     projectileMotion._currentframe == undefined ? 0 : 1,projectileMotion._y];
         if(projectileMotion._currentframe != undefined)
         {
            var origin = {x:0,y:0};
            var forward = {x:0,y:-1000};
            projectileMotion.localToGlobal(origin);
            projectileMotion.localToGlobal(forward);
            game.globalToLocal(origin);
            game.globalToLocal(forward);
            var direction = Math.atan2(forward.x - origin.x,origin.y - forward.y) * 180 / Math.PI;
            var bounds = projectileMotion.getBounds(game);
            row = row.concat([origin.x,origin.y,direction,bounds.xMin,bounds.yMin,bounds.xMax,bounds.yMax]);
         }
         trace("ROCKY_LANE," + row.join(","));
      }
   }
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.pulse++ % 10 == 0)
      trace("ROCKY_STATUS," + [game._currentframe,game.lv1._currentframe,game.ctrl,this.mode].join(","));
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1 && Key.isDown(49))
   {
      this.mode = 1;
      game.gotoAndStop("lev3");
   }
   if(this.mode != 1 || game._currentframe != 375 || game.lv1._currentframe < 2) return;
   if(this.caseIndex < 0)
   {
      game.lv1.d = 10000;
      game.scroll = 0;
      game.ctrl = 0;
      game.shoot = 0;
      game.bomb = 0;
      this.caseIndex = 0;
      this.startCase(game);
   }
   else if(this.tick == this.cases[this.caseIndex][2])
   {
      this.cleanCase(game);
      this.caseIndex++;
      this.tick = 0;
      if(this.caseIndex == this.cases.length)
      {
         trace("ROCKY_DONE");
         this.mode = 2;
         return;
      }
      this.startCase(game);
   }
   else
   {
      this.tick++;
   }
   this.observeCase(game);
};
"""

HTML = ref.HTML.replace("window.stageTrace = [];", "window.stageTrace = []; window.rocky = {"
                        "wrappers:[], lanes:[], starts:[], status:[], done:false};").replace(
    "    if (text.startsWith('RAIDENX_PROBE,')) {", """    const outputs = {
      ROCKY_WRAPPER: window.rocky.wrappers,
      ROCKY_LANE: window.rocky.lanes,
      ROCKY_CASE_START: window.rocky.starts,
      ROCKY_STATUS: window.rocky.status,
    };
    const [kind,...values] = text.split(',');
    if (kind === 'ROCKY_DONE') window.rocky.done = true;
    if (outputs[kind]) outputs[kind].push(values.map(value =>
      value === '' || !Number.isFinite(Number(value)) ? null : Number(value)));
    if (text.startsWith('RAIDENX_PROBE,')) {""")


def action(cases):
    rows = []
    for case in cases:
        casts = [[cast[key] for key in ("id", "symbol", "linkage", "x", "y", "direction", "shape", "depths")]
                 for cast in case["casts"]]
        rows.append([case["initial_shotno"], case["speed"], case["last_tick"], casts, int(case["contact"] == "ship")])
    return PROBE.replace("CASES", json.dumps(rows))


def capture(browser, origin):
    page = browser.new_page(viewport={"width": 600, "height": 700})
    try:
        page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(origin + "/") else route.abort())
        page.goto(origin)
        page.evaluate("window.loadPromise")
        page.wait_for_timeout(900)
        page.mouse.click(300, 590)
        page.wait_for_timeout(10300)
        ref.tap_key(page, "Enter")
        page.wait_for_function("window.rocky.status.some(row => row[0] === 369 && row[2] === 1)", timeout=21000)
        ref.tap_key(page, "1")
        page.wait_for_function("window.rocky.done", timeout=24000)
        return page.evaluate("({ticks:window.stageTrace,wrappers:window.rocky.wrappers,lanes:window.rocky.lanes,"
                             "starts:window.rocky.starts})")
    except ref.PlaywrightTimeout:
        print("Latest status:", page.evaluate("window.rocky.status.slice(-5)"), flush=True)
        print("Latest rows:", page.evaluate("window.stageTrace.slice(-3)"), flush=True)
        raise
    finally:
        page.close()


def validate(cases, data):
    if data["starts"] != [[index, case["initial_shotno"]] for index, case in enumerate(cases)]:
        raise RuntimeError("Case starts did not set the declared counters")
    tick_state = {}
    visible_lanes = {}
    wrapper_state = {}
    for case_id, tick, shotno, _, _, _, ship_frame, ship_dd, *_ in data["ticks"]:
        tick_state[case_id, tick] = (shotno, ship_frame, ship_dd)
    for row in data["lanes"]:
        row.extend([None] * (len(LANE_FIELDS) - len(row)))
        case_id, tick, cast_id, depth, _, _, present, y, *_ = row
        if present:
            visible_lanes.setdefault((case_id, tick), {})[cast_id, depth] = y
    for case_id, tick, cast_id, _, present, age, added, *_ in data["wrappers"]:
        if present:
            wrapper_state.setdefault((case_id, tick), {})[cast_id] = (age, added)

    for case_id, case in enumerate(cases):
        ticks = sorted(tick for source_case, tick in tick_state if source_case == case_id)
        if ticks != list(range(case["last_tick"] + 1)):
            raise RuntimeError(f"Incomplete tick capture for {case['name']}")
        birth_lanes = {(cast["id"], depth): 0 for cast in case["casts"] for depth in cast["depths"]}
        if visible_lanes.get((case_id, 0)) != birth_lanes:
            raise RuntimeError(f"Missing birth lanes for {case['name']}")

    expected_cap = ((11, False, (-1,)), (10, True, (-1,)), (9, False, (-3,)),
                    (11, True, (0,)), (10, False, (-2,)), (8, True, (-1, -2)), (7, True, (-1, -3)))
    for case_id, (shotno, first_lane_survives, added) in enumerate(expected_cap, 1):
        first_cast_id = cases[case_id]["casts"][0]["id"]
        expected_motion = {(first_cast_id, 1): -4.5} if first_lane_survives else {}
        if (tick_state[case_id, 1][0] != shotno
                or visible_lanes.get((case_id, 1), {}) != expected_motion
                or list(wrapper_state.get((case_id, 1), {}).values()) != [(1, value) for value in added]):
            raise RuntimeError(f"Unexpected cap result for {cases[case_id]['name']}")

    if any(len(visible_lanes.get((0, tick), {})) != 10
           or set(visible_lanes[0, tick].values()) != {-4.5 * tick} for tick in range(1, 9)):
        raise RuntimeError("Free-flight lanes did not move every tick")
    if (len(visible_lanes.get((8, 1), {})) != 2 or tick_state[8, 1][0] != 3 or tick_state[8, 2][0] != 0
            or visible_lanes.get((10, 1)) or tick_state[10, 1] != (1, 4, 1) or tick_state[10, 2][0] != 0):
        raise RuntimeError("Border or ship contact callbacks did not run as expected")
    if (len(visible_lanes.get((9, 136), {})) != 10 or len(wrapper_state.get((9, 136), {})) != 5
            or tick_state[9, 136][0] != 6 or tick_state[9, 137][0] != 0
            or visible_lanes.get((9, 137)) or wrapper_state.get((9, 137))):
        raise RuntimeError("The wrappers did not expire at age 137")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ref.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=ref.ROOT / "reverse_engineering/reference/stage3-projectiles/trace.json")
    args = parser.parse_args()
    cases = make_cases()
    digest = sha256(args.swf.read_bytes()).hexdigest()
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with TemporaryDirectory(prefix="raidenx-rocky-shots-") as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        ref.PROBE = scratch / "probe.as"
        ref.PROBE.write_text(action(cases), encoding="utf-8")
        ref.instrument_swf(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(ref.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    data = capture(browser, f"http://127.0.0.1:{server.server_port}")
                    browser_version = browser.version
            finally:
                server.shutdown()
                worker.join()
    if sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise RuntimeError("Original SWF changed during capture")
    validate(cases, data)
    result = {"source_sha256": digest, "browser": browser_version, "ruffle": version,
              "root_tag_changes": [[369, 12, None]], "cases": cases, "tick_fields": TICK_FIELDS,
              "wrapper_fields": WRAPPER_FIELDS, "lane_fields": LANE_FIELDS, **data}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(data['ticks'])} ticks, {len(data['wrappers'])} wrapper samples, "
          f"and {len(data['lanes'])} lane samples across {len(cases)} cases.")


if __name__ == "__main__":
    main()
