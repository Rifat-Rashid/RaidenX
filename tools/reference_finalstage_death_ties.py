"""Capture same-tick detector order for authored Stage 5–8 waves in Ruffle."""

import argparse
import csv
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


SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
PLANS = {
    5: (1659, (6, 24, 45, 58)),
    6: (1688, (26, 40, 88)),
    7: (1698, (4, 8, 21)),
    8: (1712, (30, 50, 53, 143)),
}
DETECTORS = {12: 8, 106: 8, 133: 8, 145: 16, 165: 16}
WAVE_GAP = 80
ATTACH = re.compile(r'(\w+)\.attachMovie\("([^"]+)","en"\s*\+\s*_root\.id,[^;]+;')

ROOT_PROBE = """
var late = _root.createEmptyMovieClip("__lateDeathTie", 1048000);
late.stage = 0;
late.wave = 0;
late.clock = -1;
late.actors = {};
late.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind,this.stage,this.wave,this.clock].concat(values).join(","));
};
late.attach = function(actor,symbol)
{
   if(this.wave <= 0 || this.clock < 0) return;
   var depth = actor.getDepth();
   this.actors[depth] = this.wave;
   this.emit(1,[depth,symbol,actor._x,actor._y]);
};
late.detect = function(kind,actor,symbol,bound,roll)
{
   if(this.stage < 5 || this.stage > 8) return;
   var depth = actor.getDepth();
   var wave = this.actors[depth];
   if(wave == undefined) return;
   var row = [kind,this.stage,wave,this.clock,depth,symbol,actor._currentframe,bound,roll];
   trace("RAIDENX_PROBE," + row.join(","));
};
late.gotoStage = function(game,stage)
{
   this.stage = stage;
   this.wave = 0;
   this.clock = -1;
   this.nextWave = 0;
   this.actors = {};
   game.gotoAndStop("lev" + stage);
};
late.onEnterFrame = function()
{
   var game = _root;
   if(this.stage == 0 && game._currentframe == 369 && game.ctrl == 1)
   {
      this.gotoStage(game,5);
      return;
   }
   if(this.stage < 5 || this.stage > LAST_STAGE || game._currentframe != 366 + this.stage * 3) return;
   var stageWave = game.lv1;
   if(this.clock < 0)
   {
      if(game.ctrl != 1 || stageWave._currentframe < 2) return;
   }
   this.clock++;
   stageWave.d = 1000;
   var waves = WAVES[this.stage - 5];
   var seeks = SEEKS[this.stage - 5];
   var index = this.nextWave;
   if(index == waves.length && this.clock >= seeks[seeks.length - 1] + GAP)
   {
      this.emit(4,[game._currentframe,game.plane._currentframe]);
      if(this.stage < LAST_STAGE) this.gotoStage(game,this.stage + 1);
      else this.stage++;
      return;
   }
   if(index < waves.length && this.clock == seeks[index])
   {
      this.wave = waves[index];
      this.nextWave++;
      if(index == 0 || REARM) game.plane.gotoAndStop(14);
      stageWave.gotoAndStop(this.wave);
      this.emit(0,[game._currentframe,game.plane._currentframe]);
   }
};
"""


def instrument(source, target, ffdec, scratch, plans, seeks, rearm):
    scripts = scratch / "export/scripts"
    original_header, original_tags = base.root_tags(source)
    links = linkage_ids(original_tags)

    def save(filename, action):
        destination = scripts / filename
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    filename = "frame_369/DoAction.as"
    root = (SOURCE / filename).read_text(encoding="utf-8")
    probe = (
        ROOT_PROBE.replace("GAP", str(WAVE_GAP))
        .replace("WAVES", json.dumps([waves for _, waves in plans.values()]))
        .replace("SEEKS", json.dumps(seeks))
        .replace("LAST_STAGE", str(max(plans)))
        .replace("REARM", "true" if rearm else "false")
    )
    save(filename, root + probe)
    for symbol, frames in plans.values():
        for frame in frames:
            filename = f"DefineSprite_{symbol}/frame_{frame}/DoAction.as"
            action = (SOURCE / filename).read_text(encoding="utf-8")

            def mark(match):
                layer, name = match.groups()
                return match[0] + (
                    f'\nif(_root.__lateDeathTie.wave == {frame}) '
                    f'_root.__lateDeathTie.attach({layer}["en" + _root.id],{links[name]});'
                )

            amended, count = ATTACH.subn(mark, action)
            if count == 0:
                raise ValueError(f"No authored actors found in {filename}")
            save(filename, amended)
    for symbol, bound in DETECTORS.items():
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SOURCE / filename).read_text(encoding="utf-8")
        draw = f"rd = random({bound});"
        if action.count(draw) != 1:
            raise ValueError(f"Expected one source roll in {filename}")
        registration = (
            f'if(_root.__lateDeathTie != undefined) '
            f'_root.__lateDeathTie.detect(2,_parent._parent._parent,{symbol},{bound},-1);\n'
        )
        roll = (
            f'\nif(_root.__lateDeathTie != undefined) '
            f'_root.__lateDeathTie.detect(3,_parent._parent._parent,{symbol},{bound},rd);'
        )
        save(filename, registration + action.replace(draw, draw + roll))
    subprocess.run(
        ["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
        check=True,
    )
    header, altered = base.root_tags(target)
    if header != original_header or len(altered) != len(original_tags):
        raise ValueError("Unexpected SWF root structure change")
    changes = {
        (frame, kind, struct.unpack_from("<H", body)[0] if kind == 39 else None)
        for (frame, kind, body), other in zip(original_tags, altered)
        if (frame, kind, body) != other
    }
    expected = {(369, 12, None)} | {
        (frame, kind, struct.unpack_from("<H", body)[0])
        for frame, kind, body in original_tags
        if kind == 39 and struct.unpack_from("<H", body)[0] in (
            set(DETECTORS) | {symbol for symbol, _ in plans.values()}
        )
    }
    if changes != expected:
        raise ValueError(f"Unexpected modified root tags: {sorted(changes)}")
    return sorted(changes)


def summarize(rows, plans):
    result = []
    for stage, (_, waves) in plans.items():
        for wave in waves:
            group = [row for row in rows if row[1:3] == [stage, wave]]
            seek = next(row for row in group if row[0] == 0)
            actors = [row for row in group if row[0] == 1]
            registered = {}
            first_draws = {}
            for row in group:
                if row[0] == 2 and row[4] not in registered:
                    registered[row[4]] = row
                if row[0] == 3 and row[4] not in first_draws:
                    first_draws[row[4]] = row
            tied = {}
            for depth, row in registered.items():
                tied.setdefault(row[3], []).append(depth)
            index = {row[4]: i for i, row in enumerate(actors)}
            ties = []
            for tick, depths in tied.items():
                if len(depths) <= 1:
                    continue
                draws = [r for depth, r in first_draws.items() if depth in depths]
                if len(draws) != len(depths) or len({r[3] for r in draws}) != 1:
                    continue
                ties.append({
                    "registration_tick": tick,
                    "registration_from_seek": tick - seek[3],
                    "draw_tick": draws[0][3],
                    "registration_order": [index[d] for d in depths],
                    "draw_order": [index[d[4]] for d in draws],
                    "rolls": [
                        {"actor": index[d[4]], "detector": d[5],
                         "actor_frame": d[6], "bound": d[7], "result": d[8]} for d in draws
                    ],
                })
            result.append({
                "stage": stage,
                "wave": wave,
                "actors": [
                    {"depth": a[4], "symbol": a[5], "x": a[6], "y": a[7],
                     "registration_from_seek": None if a[4] not in registered else registered[a[4]][3] - seek[3],
                     "first_draw_from_seek": None if a[4] not in first_draws else first_draws[a[4]][3] - seek[3]}
                    for a in actors
                ],
                "ties": ties,
            })
    return result


def summarize_overlap(rows):
    registers = {}
    seen = set()
    for row in rows:
        stage, wave, tick = row[1:4]
        if row[0] != 2 or (stage, row[4]) in seen:
            continue
        seen.add((stage, row[4]))
        registers.setdefault((stage, tick), []).append(row)
    overlaps = []
    for (stage, tick), tied in registers.items():
        if len({row[2] for row in tied}) < 2:
            continue
        selected = {row[4] for row in tied}
        draws = [row for row in rows if row[0] == 3 and row[1] == stage
                 and row[3] == tick and row[4] in selected]
        overlaps.append({"stage": stage, "tick": tick, "registers": tied, "draws": draws})
    return overlaps


def write_tie_csv(path, plans):
    with path.open("w", newline="", encoding="utf-8") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(("stage", "wave", "registration_tick", "draw_tick", "actor_depth",
                         "attachment_index", "registration_index", "bound", "roll"))
        for plan in plans:
            for tie in plan["ties"]:
                for roll in tie["rolls"]:
                    actor = roll["actor"]
                    writer.writerow((plan["stage"], plan["wave"], tie["registration_tick"],
                                     tie.get("draw_tick", tie["registration_tick"]),
                                     plan["actors"][actor]["depth"], actor,
                                     tie["registration_order"].index(actor), roll["bound"], roll["result"]))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--single-death", action="store_true")
    mode.add_argument("--overlap", action="store_true",
                      help="Tie a delayed Wave 6 flyer to immediate Wave 45 boxes in Stage 5")
    mode.add_argument("--air-ground", action="store_true",
                      help="Isolate Stage 5 Wave 24's delayed air and ground detectors")
    args = parser.parse_args()
    plans = PLANS
    if args.overlap:
        plans = {5: (1659, (6, 45))}
    if args.air_ground:
        plans = {5: (1659, (24,))}
    seeks = [[0, 4]] if args.overlap else [
        [index * WAVE_GAP for index, _ in enumerate(waves)] for _, waves in plans.values()
    ]
    with tempfile.TemporaryDirectory(prefix="raidenx-finalstage-ties-") as name:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch,
                             plans, seeks, not (args.overlap or args.single_death))
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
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
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    page.evaluate("window.loadPromise")
                    page.wait_for_timeout(900)
                    page.mouse.click(300, 590)
                    page.wait_for_timeout(10300)
                    base.tap_key(page, "Enter")
                    try:
                        base.wait_for_state(page, f"row[0] === 4 && row[1] === {max(plans)}",
                                            timeout=45000)
                    except Exception:
                        rows = page.evaluate("window.stageTrace")
                        print("Last source events:", rows[-15:])
                        raise
                    rows = page.evaluate("window.stageTrace")
                    version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                thread.join()
    waves = summarize(rows, plans)
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    result = {
        "source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
        "ruffle": ruffle_version,
        "browser": version,
        "root_tag_changes": changes,
        "waves": waves,
    }
    if args.overlap:
        result["cross_wave_ties"] = summarize_overlap(rows)
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(result, indent=2) + "\n", encoding="utf-8")
    write_tie_csv(args.output.with_suffix(".csv"), waves)
    print(f"Captured {sum(len(w['ties']) for w in waves)} tied registrations across {len(waves)} authored waves.")


if __name__ == "__main__":
    main()
