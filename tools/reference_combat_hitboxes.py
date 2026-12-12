"""Verify registered Stage 1 collider bounds in Ruffle using a temporary SWF copy."""

import argparse
from functools import partial
from hashlib import sha256
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
from tempfile import TemporaryDirectory
from threading import Thread
import xml.etree.ElementTree as ET

from playwright.sync_api import sync_playwright

from prepare_combat_hitboxes import ACTORS, ROOT, extract, placements
import reference_stage1 as ref


PROBE = """
levelno = 1;
stop();
var observer = _root.createEmptyMovieClip("__combatGeometryProbe", 1048000);
observer.samples = SAMPLES;
observer.phase = 0;
observer.sample = 0;
observer.onEnterFrame = function()
{
    var game = _root;
    if (this.sample >= this.samples.length || game._currentframe != 369)
    {
        return;
    }
    var entry = this.samples[this.sample];
    if (this.phase == 0)
    {
        if (this.sample == 0 && game.ctrl != 1)
        {
            return;
        }
        game.pause = 1;
        game.lv1.attachMovie(entry[2], "__boundsActor", 30000);
        this.actor = game.lv1.__boundsActor;
        this.actor.gotoAndStop(entry[1]);
        this.phase = 1;
    }
    else if (this.phase == 1)
    {
        this.outer = this.actor.fly;
        this.inner = this.outer.fly;
        this.inner.gotoAndStop(entry[3]);
        this.phase = 2;
    }
    else
    {
        var detector = undefined;
        for (var property in this.inner)
        {
            var child = this.inner[property];
            if (typeof child == "movieclip" && child.getDepth() == entry[4] - 16384)
            {
                detector = child;
            }
        }
        var bounds = detector.getBounds(game);
        var local = detector.getBounds(detector);
        var origin = {x:0, y:0};
        this.outer.localToGlobal(origin);
        game.globalToLocal(origin);
        trace("RAIDENX_PROBE," + entry[0] + "," + entry[1] + "," + (bounds.xMin-origin.x)
                + "," + (bounds.yMin-origin.y) + "," + (bounds.xMax-origin.x) + "," + (bounds.yMax-origin.y)
                + "," + (detector == undefined ? 0 : 1)
                + "," + local.xMin + "," + local.yMin + "," + local.xMax + "," + local.yMax);
        this.actor.removeMovieClip();
        this.sample++;
        this.phase = 0;
    }
};
"""
EXTRA_FRAMES = {111: (181,), 142: (21, 99, 450), 319: (21, 124, 545)}


def samples():
    fixtures = []
    expected = {}
    source = ET.parse(ROOT / "reverse_engineering/structure.xml").getroot()
    # Root frame 368 places Stage 1's wave sprite at depth 39 with a Y scale.
    layer = placements(source.find("tags"), 39)[367]
    if layer is None or layer.symbol != 1346:
        raise ValueError("Missing Stage 1 wave layer in the JPEXS export")
    y_scale = layer.matrix[3]
    for definition, actor in zip(ACTORS, extract(source)):
        # This probe attaches clips to Stage 1's layer. Rocky Harbour has its own live fixture.
        if "stage_layer" in actor or definition.stage > 1:
            continue
        symbol = actor["symbol"]
        _, _, collider, _ = actor["placements"]
        for frame in (1, *EXTRA_FRAMES.get(symbol, ())):
            fixtures.append([symbol, frame, actor["linkage"], collider["frame"], collider["depth"]])
            left, top, right, bottom = actor["bounds_by_frame"][frame - 1]
            expected[(symbol, frame)] = (left, top * y_scale, right, bottom * y_scale)
    return fixtures, expected


def run(args, probe, expected_count):
    with TemporaryDirectory(prefix="raidenx-combat-bounds-") as directory:
        temporary = Path(directory)
        served = temporary / "served"
        served.mkdir()
        ref.PROBE = temporary / "probe.as"
        ref.PROBE.write_text(probe, encoding="utf-8")
        ref.instrument_swf(args.swf, served / "reference.swf", args.ffdec_jar, temporary)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(ref.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(ref.QuietHandler, directory=served)) as server:
            Thread(target=server.serve_forever, daemon=True).start()
            url = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                                                         args=["--mute-audio"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_() if route.request.url.startswith(url + "/")
                               else route.abort())
                    page.goto(url)
                    ref.enter_main_menu(page, temporary)
                    ref.tap_key(page, "Enter")
                    page.wait_for_function("count => window.stageTrace.length >= count", arg=expected_count,
                                           timeout=max(18000, expected_count * 150))
                    rows = page.evaluate("window.stageTrace")
                    browser.close()
                    return rows
            finally:
                server.shutdown()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec-jar", required=True, type=Path)
    parser.add_argument("--ruffle-dir", required=True, type=Path)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--output", type=Path, default=ROOT / "reverse_engineering/staging/combat-hitboxes-ruffle.json")
    args = parser.parse_args()
    fixtures, expected = samples()
    rows = run(args, PROBE.replace("SAMPLES", json.dumps(fixtures)), len(fixtures))
    comparisons = []
    for symbol, frame, *values in rows:
        observed, found, local = values[:4], values[4], values[5:]
        authored = expected[(symbol, frame)]
        if not found:
            raise ValueError(f"Ruffle could not find the collider for symbol {symbol}, frame {frame}.")
        error = max(abs(actual - estimate) for actual, estimate in zip(observed, authored))
        comparisons.append({"symbol": int(symbol), "source_frame": int(frame),
                            "authored": authored, "observed": observed, "max_error_px": round(error, 7),
                            "shape_in_ruffle_local_coordinates": local})
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    report = {"source_sha256": sha256(args.swf.read_bytes()).hexdigest(), "ruffle_version": version,
              "maximum_error_px": max(row["max_error_px"] for row in comparisons), "cases": comparisons}
    args.output.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    for case in comparisons:
        tolerance = 0.3 if case["symbol"] in (142, 319) else 0.1
        if case["max_error_px"] > tolerance:
            raise ValueError(f"Ruffle exceeded the measured tolerance for symbol {case['symbol']}. See {args.output}.")
    print(f"{len(comparisons)} Ruffle comparisons, maximum error {report['maximum_error_px']} stage pixels.")


if __name__ == "__main__":
    main()
