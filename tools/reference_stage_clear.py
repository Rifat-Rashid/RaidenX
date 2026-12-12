"""Observe the original Stage Clear timeline in a temporary Ruffle fixture."""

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


ROOT_PROBE = """levelno = 1;
stop();
var observer = _root.createEmptyMovieClip("__resultsProbe", 1048000);
observer.tick = 0;
observer.fixture = 0;
observer.seedResults = function(x, y, backY, bombs, medals, gold)
{
   var game = _root;
   game.plane._x = x;
   game.plane._y = y;
   game.back._y = backY;
   game.bbno = bombs;
   game.medal1 = medals;
   game.medal2 = gold;
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(this.fixture == 0 && game._currentframe == 369 && game.ctrl == 1)
   {
      if(Key.isDown(49) || Key.isDown(50))
      {
         this.fixture = Key.isDown(49) ? 1 : 2;
         this.seedResults(117.25,223.5,this.fixture == 1 ? 0 : -400,2,1,2);
         game.lv1.gotoAndStop(115);
      }
      else if(Key.isDown(51))
      {
         this.fixture = 3;
         game.gotoAndStop("lev5");
      }
      else if(Key.isDown(52))
      {
         this.fixture = 4;
         game.gotoAndStop("lev6");
      }
   }
   if(!this.laterSeek && Key.isDown(66))
   {
      if(this.fixture == 3 && game._currentframe == 381)
      {
         this.laterSeek = true;
         this.seedResults(150,256,351,3,0,0);
         game.lv1.gotoAndStop(204);
      }
      else if(this.fixture == 4 && game._currentframe == 384)
      {
         this.laterSeek = true;
         this.seedResults(150,250,0,0,0,0);
         game.lv1.gotoAndStop(199);
      }
   }
   var results = game.el.ebonus;
   var row = [this.tick, game._currentframe, this.fixture, results._currentframe,
      game.plane._x, game.plane._y, game.back._y, game.scroll, game.score,
      results.bonus, results.v1, results.v2, results.v3, results.v4, results.sc, results.ct];
   trace("RAIDENX_RESULTS," + row.join(","));
   this.tick++;
};
"""

FIELDS = ("tick", "root_frame", "fixture", "results_frame", "ship_x", "ship_y",
          "background_y", "scroll", "score", "bonus_remaining", "bomb_count",
          "common_medals", "rare_medals", "bonus_label", "wait_counter", "menu_enabled")
MARKER_FIELDS = ("tick", "marker", "results_frame", "background_y", "score",
                 "bonus_remaining", "wait_counter")
FIXTURES = (
    ("stage1-at-end", "1", 369),
    ("stage1-late-terrain", "2", 369),
    ("stage5-positive-background", "3", 381),
    ("stage6-scroll-through-zero", "4", 384),
)
HTML = base.HTML.replace("window.stageTrace = [];", "window.stageTrace = []; window.resultEvents = [];").replace(
    "if (text.startsWith('RAIDENX_PROBE,')) {", """if (text.startsWith('RAIDENX_EVENT,')) {
      window.resultEvents.push(text.split(',').slice(1));
    }
    if (text.startsWith('RAIDENX_RESULTS,')) {""").replace(
    "value === '' || !Number.isFinite(parsed) ? null : parsed",
    "value === '' || value === 'undefined' ? null : Number.isFinite(parsed) ? parsed : value")


def marker(name):
    values = ','.join(('_root.__resultsProbe.tick', f'"{name}"', 'this._currentframe',
                       '_root.back._y', '_root.score', 'bonus', 'sc'))
    return f'trace("RAIDENX_EVENT," + [{values}].join(","));'


def instrument(source, target, ffdec, scratch):
    scripts = scratch / "export" / "scripts"
    root = scripts / "frame_369" / "DoAction.as"
    root.parent.mkdir(parents=True)
    root.write_text(ROOT_PROBE, encoding="utf-8")
    relative = Path("DefineSprite_541_endlevel")
    exported = base.ROOT / "reverse_engineering" / "actionscript" / "scripts" / relative
    edits = (
        (3, "DoAction_2.as", "position();", "first-step"),
        (195, "DoAction.as", "count2.start(0,15);", "reveal-sound"),
        (224, "DoAction.as", "count3.start(0,999);", "transfer-sound"),
        (225, "DoAction.as", "_root.score += 1000;", "pay-1000"),
        (227, "DoAction.as", "count3.stop();", "stop-transfer-sound"),
        (228, "DoAction.as", "ct = 1;", "menu-enabled"),
    )
    for frame, filename, anchor, event in edits:
        fragment = Path(f"frame_{frame}") / filename
        original = (exported / fragment).read_text(encoding="utf-8")
        if anchor not in original:
            raise ValueError(f"Stage Clear anchor missing in source frame {frame}")
        destination = scripts / relative / fragment
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(original.replace(anchor, f"{anchor}\n      {marker(event)}"), encoding="utf-8")

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(),
                    target, scripts.parent], check=True)
    source_header, original = base.root_tags(source)
    fixture_header, modified = base.root_tags(target)
    changed = [(frame, kind, struct.unpack_from("<H", data)[0] if kind == 39 else None)
               for (frame, kind, data), after in zip(original, modified)
               if (frame, kind, data) != after]
    if (source_header != fixture_header or len(original) != len(modified) or len(changed) != 2
            or (369, 12, None) not in changed or sum(kind == 39 and sprite == 541
                                                    for _, kind, sprite in changed) != 1):
        raise ValueError(f"Unexpected root tags modified by the fixture: {changed}")


def capture(page, key, root_frame, origin):
    page.route("**/*", lambda route: route.continue_()
               if route.request.url.startswith(origin + "/") else route.abort())
    page.goto(origin)
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(850)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10300)
    base.tap_key(page, "Enter")
    base.wait_for_state(page, "row[1] === 369 && row[0] > 215")
    base.tap_key(page, key)
    if root_frame != 369:
        base.wait_for_state(page, f"row[1] === {root_frame}")
        page.wait_for_timeout(850)
        base.tap_key(page, "b")
    base.wait_for_state(page, f"row[1] === {root_frame} && row[3] === 228", timeout=35000)
    page.wait_for_timeout(300)
    trace, events = page.evaluate("[window.stageTrace, window.resultEvents]")
    rows = [row for row in trace if row[2] and row[1] == root_frame]
    return {"trace": rows, "events": events}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path,
                        default=base.ROOT / "reverse_engineering/reference/stage-clear")
    parser.add_argument("--fixture", choices=[name for name, _, _ in FIXTURES], action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-clear-") as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            serve = Thread(target=server.serve_forever, daemon=True)
            serve.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(
                        executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    details = {
                        "source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
                        "browser": browser.version,
                        "ruffle": json.loads((args.ruffle_dir / "package.json").read_text())["version"],
                        "fields": FIELDS, "event_fields": MARKER_FIELDS,
                    }
                    for name, key, root_frame in FIXTURES:
                        if args.fixture and name not in args.fixture:
                            continue
                        page = browser.new_page(viewport={"width": 600, "height": 700})
                        observed = capture(page, key, root_frame, origin)
                        (args.output / f"{name}.json").write_text(
                            json.dumps({**details, **observed}, separators=(",", ":")) + "\n",
                            encoding="utf-8")
                        print(f"{name}: {len(observed['trace'])} samples, {len(observed['events'])} events",
                              flush=True)
                        page.close()
                    browser.close()
            finally:
                server.shutdown()
                serve.join()


if __name__ == "__main__":
    main()
