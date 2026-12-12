"""Capture tied detector initialization and ship-blast rolls in stages 2–4."""

import argparse
import csv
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


# Attachment slots are zero-based in each original wave action.
WAVES = {
    2: {17: (1, 2), 38: (0, 1), 47: (0, 1)},
    3: {6: (0, 1), 12: (0, 1), 15: (0, 1, 2, 3)},
    4: {17: (0, 1, 2), 27: (1, 2), 36: (0, 1, 2, 3)},
}
DETECTOR_BOUNDS = {12: 8, 145: 16}
SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
FIELDS = {
    0: ("kind", "tick", "stage", "wave", "ship_frame"),
    1: ("kind", "tick", "stage", "actor_depth", "detector", "actor_id", "actor_x"),
    2: ("kind", "tick", "stage", "actor_depth", "detector", "actor_id", "bound", "roll"),
    3: ("kind", "tick", "stage", "sought_wave", "previous_actor_id", "actor_id_after_seek"),
    4: ("kind", "tick", "stage_one_controls"),
}
CSV_FIELDS = ("stage", "wave", "registration_tick", "draw_tick", "actor_depth", "attachment_index",
              "registration_index", "bound", "roll")


def instrument(swf, target, ffdec, scratch):
    scripts = scratch / "export/scripts"

    def save(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    original = (SOURCE / "frame_369/DoAction.as").read_text(encoding="utf-8")
    wave_groups = json.dumps([None, None, *[list(waves) for waves in WAVES.values()]])
    save("frame_369/DoAction.as", original + """
var observer = _root.createEmptyMovieClip("__midstageTieObserver", 1048000);
observer.tick = 0;
observer.waves = """ + wave_groups + """;
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick].concat(values).join(","));
};
observer.onEnterFrame = function()
{
   var game = _root;
   if (this.stage == undefined && game._currentframe == 369 && game.ctrl == 1)
   {
      this.emit(4, [game.ctrl]);
      for (var stage = 2; stage <= 4; stage++)
      {
         if (Key.isDown(48 + stage))
         {
            this.stage = stage;
            game.gotoAndStop("lev" + stage);
            return;
         }
      }
   }
   if (game._currentframe != 366 + 3 * this.stage) return;
   if (this.started == undefined)
   {
      if (game.ctrl != 1) return;
      this.started = true;
   }
   if (this.tick == 0) game.plane.gotoAndStop(14);
   if (this.tick % 16 == 0 && this.tick / 16 < this.waves[this.stage].length)
   {
      var sought = this.waves[this.stage][this.tick / 16];
      var prior = game.id;
      game.lv1.gotoAndStop(sought);
      this.emit(3, [this.stage, sought, prior, game.id]);
   }
   this.emit(0, [this.stage, game.lv1._currentframe, game.plane._currentframe]);
   this.tick++;
};
""")

    for symbol, bound in DETECTOR_BOUNDS.items():
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SOURCE / filename).read_text(encoding="utf-8")
        draw = f"rd = random({bound});"
        assert action.count(draw) == 1, filename
        action = action.replace(draw, draw + f"""
         var observer = _root.__midstageTieObserver;
         if (observer.stage != undefined)
         {{
            var actor = _loc2_._parent._parent;
            observer.emit(2, [observer.stage, actor.getDepth(), {symbol},
               Number(actor._name.slice(2)), {bound}, rd]);
         }}""")
        save(filename, f"""
var observer = _root.__midstageTieObserver;
if (observer.stage != undefined)
{{
   var actor = _parent._parent._parent;
   observer.emit(1, [observer.stage, actor.getDepth(), {symbol},
      Number(actor._name.slice(2)), actor._x]);
}}
""" + action)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), target, scripts.parent],
                   check=True)
    source_header, source_tags = base.root_tags(swf)
    target_header, target_tags = base.root_tags(target)
    assert source_header == target_header and len(source_tags) == len(target_tags)
    changes = {(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(source_tags, target_tags) if (frame, tag, data) != after}
    assert changes == {(369, 12, None), (1, 39, 12), (3, 39, 145)}, changes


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
        base.wait_for_state(page, "row[0] === 0 && row[1] >= 54")
        return page.evaluate("window.stageTrace.filter(row => row[0] !== 4)")
    finally:
        page.close()


def extract_ties(stage, rows):
    for wave, slots in WAVES[stage].items():
        seek, = [row for row in rows if row[0] == 3 and row[3] == wave]
        actor_ids = [seek[4] + slot + 1 for slot in slots]
        placements = [row for row in rows if row[0] == 1 and row[5] in actor_ids]
        assert len(placements) == len(actor_ids), (stage, wave, seek, placements)
        assert len({row[1] for row in placements}) == 1, (stage, wave, placements)
        assert [row[5] for row in placements] == actor_ids[::-1], (stage, wave, placements)
        all_draws = [row for row in rows if row[0] == 2 and row[5] in actor_ids]
        draws = [row for row in all_draws if row[1] == placements[0][1]]
        assert [row[5] for row in draws] == actor_ids, (stage, wave, draws)
        for _, tick, _, depth, _, actor_id, bound, roll in draws:
            registration_rank = next(index for index, row in enumerate(placements) if row[5] == actor_id)
            yield (stage, wave, placements[0][1], tick, depth, slots[actor_ids.index(actor_id)],
                   registration_rank, bound, roll)


def verify_reverse_registration(rows):
    registrations = {}
    draws_at_tick = {}
    for sequence, row in enumerate(rows):
        kind, tick = row[:2]
        if kind == 1:
            registrations[row[5]] = sequence
        elif kind == 2:
            order = registrations[row[5]]
            assert tick not in draws_at_tick or draws_at_tick[tick] > order, (row, order)
            draws_at_tick[tick] = order


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    source_sha256 = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    captured = {}
    with tempfile.TemporaryDirectory(prefix="raidenx-midstage-death-ties-") as name:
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
                    for stage in WAVES:
                        rows = capture(browser, origin, stage)
                        verify_reverse_registration(rows)
                        captured[stage] = rows
                        payload = {"source_sha256": source_sha256, "browser": browser.version,
                                   "ruffle": ruffle, "fields": FIELDS, "trace": rows}
                        (args.output / f"stage-{stage}.json").write_text(
                            json.dumps(payload, separators=(",", ":")) + "\n", encoding="utf-8")
                        print(f"Captured Stage {stage}: {len(rows)} observations.", flush=True)
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    ties = [row for stage, rows in captured.items() for row in extract_ties(stage, rows)]
    with (args.output / "ties.csv").open("w", newline="", encoding="utf-8") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(CSV_FIELDS)
        writer.writerows(ties)
    print(f"Captured {len(ties)} tied detector rolls.")


if __name__ == "__main__":
    main()
