"""Capture original combat continuing during Stage Clear with Ruffle."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base


ROOT_PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__resultsCombat", 1048000);
probe.tick = 0;
probe.mode = 0;
probe.seedTick = -1;
probe.fireTick = -1;
probe.startCombat = function()
{
   var game = _root;
   this.seedTick = this.tick;
   game.id++;
   this.tank = game.lv1.attachMovie("gtank", "__resultsTank", game.id, {_x:150});
   game.id++;
   this.fly = game.lv1.attachMovie("fly", "__resultsFly", game.id, {_x:36});
};
probe.firstChild = function(movie)
{
   if(movie == undefined) return undefined;
   var child = movie.getInstanceAtDepth(-16383);
   if(child == undefined) child = movie.getInstanceAtDepth(1);
   if(child != undefined) return child;
   for(var name in movie)
   {
      if(typeof movie[name] == "movieclip") return movie[name];
   }
   return undefined;
};
probe.spawnShot = function(y)
{
   _root.id++;
   this.shot = _root.itemc.attachMovie("shot", "__resultsShot", _root.id,
      {_x:150,_y:y,_rotation:180});
   this.fireTick = this.tick;
};
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1
      && (Key.isDown(49) || Key.isDown(50) || Key.isDown(51) || Key.isDown(52)
         || Key.isDown(53) || Key.isDown(54) || Key.isDown(55) || Key.isDown(56)))
   {
      this.mode = Key.isDown(49) ? 1 : Key.isDown(50) ? 2 : Key.isDown(51) ? 3
         : Key.isDown(52) ? 4 : Key.isDown(53) ? 5 : Key.isDown(54) ? 6
         : Key.isDown(55) ? 7 : 8;
      this.early = this.mode == 1 || this.mode == 3 || this.mode >= 5;
      game.plane._x = 150;
      game.plane._y = 250;
      game.back._y = 0;
      game.bbno = 2;
      game.medal1 = 1;
      game.medal2 = 2;
      if(this.early)
      {
         this.startCombat();
      }
      else
      {
         game.lv1.gotoAndStop(115);
      }
   }
   var results = game.el.ebonus;
   if(!this.early && this.mode > 0 && this.seedTick < 0 && results._currentframe == 228)
   {
      this.startCombat();
   }
   if((this.mode == 5 || this.mode == 6) && this.tick == this.seedTick + 1)
   {
      this.spawnShot(241.5);
   }
   if(this.seedTick >= 0 && this.tick == this.seedTick + 2)
   {
      this.tank._y = 105;
      this.tank.fly.hp = this.mode <= 2 ? 10 : 8;
      this.fly._x = 36;
      this.fly._y = 65;
      if(this.mode < 5)
      {
         game.v1.gotoAndStop(1);
         game.v1.vc.play();
         this.spawnShot(165);
      }
      else
      {
         this.bomb = this.mode % 2 == 1 ? game.b2 : game.b3;
         this.bomb.gotoAndPlay(2);
      }
      if(this.early)
      {
         game.lv1.gotoAndStop(115);
      }
   }
   if(this.mode >= 7 && this.tick == this.seedTick + 14)
   {
      var shipOrigin = {x:0,y:0};
      game.plane.localToGlobal(shipOrigin);
      if(game.plane.ha.hitTest(shipOrigin.x, shipOrigin.y, false))
      {
         game.plane.dd = 1;
      }
   }
   if(game._currentframe == 369 || this.mode > 0)
   {
      var shotBody = this.firstChild(this.shot);
      var shotInner = this.firstChild(shotBody);
      var shotY = undefined;
      if(shotInner._currentframe != undefined)
      {
         var origin = {x:0,y:0};
         shotInner.localToGlobal(origin);
         game.globalToLocal(origin);
         shotY = origin.y;
      }
      var bombBounds = this.bomb == undefined ? undefined : this.bomb.getBounds(game);
      trace("RAIDENX_PROBE," + [this.tick, game._currentframe, this.mode,
         results._currentframe, results.sc, results.ct, game.ctrl, game.shoot, game.bomb, game.pau, game.pause,
         game.plane._currentframe, game.plane._x, game.plane._y, game.plane.dd,
         game.score, game.bbno, game.credit, game.gvc, this.fireTick,
         this.tank._y, this.tank.fly._currentframe, this.tank.fly.hp, this.tank.gone,
         this.fly._currentframe, this.fly._y, this.fly.yp,
         game.v1.vc._currentframe, game.v1.vc.vc._currentframe,
         game.v1._y + game.v1.vc.vc._y, shotBody._currentframe, shotY,
         game.lv1.shotno, game.gameover._currentframe, results.v4, game.bspd,
         this.tank._currentframe, this.tank.fly.fly._currentframe, this.bomb._currentframe,
         this.bomb.dm, bombBounds.xMin, bombBounds.xMax, bombBounds.yMin, bombBounds.yMax].join(","));
   }
   this.tick++;
};
"""

FIELDS = (
    "tick", "root_frame", "scenario", "results_frame", "wait_counter", "menu_enabled",
    "steering", "shoot", "bomb_control", "pause_control", "pause",
    "ship_frame", "ship_x", "ship_y", "ship_hit", "score", "bombs", "credits",
    "vulcan_power", "seed_fire_tick", "tank_y", "tank_frame", "tank_hp", "tank_gone",
    "fly_frame", "fly_y", "fly_body_y", "vulcan_frame", "vulcan_projectile_frame",
    "vulcan_y", "enemy_shot_body_frame", "enemy_shot_y", "enemy_shot_count", "game_over_frame",
    "bonus_label", "enemy_shot_speed",
    "tank_outer_frame", "tank_detector_wrapper_frame", "bomb_frame", "bomb_damage",
    "bomb_x_min", "bomb_x_max", "bomb_y_min", "bomb_y_max",
)

FIXTURES = ((1, "early"), (2, "menu"), (3, "early-kill"), (4, "menu-kill"),
            (5, "early-blue-bomb"), (6, "early-purple-bomb"),
            (7, "active-blue-bomb"), (8, "active-purple-bomb"))


def capture(browser, origin, key, mode):
    page = browser.new_page(viewport={"width": 600, "height": 700})
    try:
        page.route("**/*", lambda route: route.continue_()
                   if route.request.url.startswith(origin + "/") else route.abort())
        page.goto(origin)
        page.evaluate("window.loadPromise")
        page.wait_for_timeout(850)
        page.mouse.click(300, 590)
        page.wait_for_timeout(10300)
        base.tap_key(page, "Enter")
        base.wait_for_state(page, "row[1] === 369 && row[6] === 1 && row[0] > 215")
        base.tap_key(page, key)
        try:
            base.wait_for_state(page, f"row[2] === {mode} && row[3] === 228", timeout=35000)
        except base.PlaywrightTimeout:
            samples = page.evaluate("window.stageTrace")
            first = next((row for row in samples if row[2]), None)
            print(f"Results scenario {mode} did not settle. First scenario sample {first}; "
                  f"latest sample {samples[-1] if samples else None}", flush=True)
            raise
        page.wait_for_timeout(4000 if mode in (2, 4) else 150)
        samples = page.evaluate("window.stageTrace.filter(row => row[2] !== 0)")
        if mode in (5, 6):
            first_hit = next((row for row in samples if row[FIELDS.index("ship_hit")] == 1), None)
            if first_hit is None or first_hit[FIELDS.index("bomb_frame")] != 2:
                raise ValueError("Expected the ship hit on the bomb's first active timeline frame")
        if mode >= 7:
            bomb_frame = FIELDS.index("bomb_frame")
            first_hit = next((row for row in samples if row[FIELDS.index("ship_hit")] == 1), None)
            if first_hit is None or not 10 <= first_hit[bomb_frame] < 92:
                raise ValueError("Expected the ship hit during ongoing bomb playback")
        return samples
    finally:
        page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path,
                        default=base.ROOT / "reverse_engineering/reference/stage-clear-combat")
    parser.add_argument("--fixture", choices=[name for _, name in FIXTURES], action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-results-combat-") as directory:
        temporary = Path(directory)
        served = temporary / "served"
        served.mkdir()
        base.PROBE = temporary / "probe.as"
        base.PROBE.write_text(ROOT_PROBE, encoding="utf-8")
        base.instrument_swf(args.swf, served / "reference.swf", args.ffdec_jar, temporary)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        html = base.HTML.replace(
            "value === '' || !Number.isFinite(parsed) ? null : parsed",
            "value === '' || value === 'undefined' ? null : Number.isFinite(parsed) ? parsed : value",
        )
        (served / "index.html").write_text(html, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(
                        executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"],
                    )
                    metadata = {
                        "source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
                        "browser": browser.version,
                        "ruffle": json.loads((args.ruffle_dir / "package.json").read_text())["version"],
                        "fields": FIELDS,
                    }
                    for mode, name in FIXTURES:
                        if args.fixture and name not in args.fixture:
                            continue
                        samples = capture(browser, origin, str(mode), mode)
                        (args.output / f"{name}.json").write_text(
                            json.dumps({**metadata, "trace": samples}, separators=(",", ":")) + "\n",
                            encoding="utf-8",
                        )
                        print(f"{name}: {len(samples)} samples", flush=True)
                    browser.close()
            finally:
                server.shutdown()
                thread.join()


if __name__ == "__main__":
    main()
