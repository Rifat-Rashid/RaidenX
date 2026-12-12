"""Observe the original title battle's impact and asteroid timelines in Ruffle."""

import argparse
from collections import defaultdict
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread

from playwright.sync_api import sync_playwright

from reference_stage1 import HTML, ROOT, QuietHandler, root_tags


PROBE = """
var titleProbe = _root.createEmptyMovieClip("titleProbe", 1048000);
titleProbe.tick = 0;
titleProbe.rocks = {};
titleProbe.onEnterFrame = function()
{
   this.tick++;
   var container = _root.cont;
   for(var key in container)
   {
      var impact = container[key];
      if(impact._totalframes == 6 || impact._totalframes == 8)
      {
         var id = Number(key.slice(impact._totalframes == 6 ? 3 : 5));
         trace("RAIDENX_PROBE," + [0,this.tick,id,impact._totalframes,
            impact._currentframe,impact._x,impact._y,container._x,container._y].join(","));
      }
   }
   for(var key in _root.eArray)
   {
      var live = _root.eArray[key];
      if(live._totalframes == 14) this.rocks[live.getDepth()] = live;
   }
   for(var key in this.rocks)
   {
      var rock = this.rocks[key];
      if(rock._totalframes == 14 && rock.hp != undefined)
      {
         trace("RAIDENX_PROBE," + [1,this.tick,rock.getDepth(),rock._currentframe,
            rock.hp,rock.gone,rock._x,rock._y].join(","));
      }
   }
};
"""

FIELDS = {
    "0": ("kind", "tick", "impact_id", "clip_frames", "frame", "local_x", "local_y", "container_x", "container_y"),
    "1": ("kind", "tick", "asteroid_depth", "frame", "hp", "gone", "x", "y"),
}


def instrument(source, target, ffdec, work):
    action = Path("frame_1/DoAction.as")
    original = ROOT / "reverse_engineering/actionscript/scripts" / action
    export = work / "export/scripts"
    destination = export / action
    destination.parent.mkdir(parents=True)
    destination.write_text(original.read_text(encoding="utf-8") + PROBE, encoding="utf-8")
    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent],
                   check=True)
    header, original_tags = root_tags(source)
    modified_header, modified_tags = root_tags(target)
    changed = [before[:2] for before, after in zip(original_tags, modified_tags, strict=True) if before != after]
    if header != modified_header or changed != [(1, 12)]:
        raise ValueError(f"Unexpected title fixture changes: {changed}")


def count_sequences(rows):
    impacts = defaultdict(list)
    asteroids = defaultdict(list)
    for row in rows:
        if row[0] == 0:
            impacts[row[2], row[3]].append((row[1], row[4]))
            if row[7:9] != [2, 2]:
                raise ValueError(f"Unexpected title impact registration: {row}")
        else:
            asteroids[row[2]].append((row[1], row[3]))

    counts = {"laser": 0, "missile": 0, "asteroid_defeat": 0}
    for (_, total_frames), sequence in impacts.items():
        expected = [(sequence[0][0] + frame - 1, frame) for frame in range(1, total_frames)]
        if sequence == expected:
            counts["laser" if total_frames == 6 else "missile"] += 1
    for sequence in asteroids.values():
        for index, (tick, frame) in enumerate(sequence):
            if frame != 7:
                continue
            expected = [(tick + offset, 7 + offset) for offset in range(8)] + [(tick + 8, 2)]
            if sequence[index:index + len(expected)] == expected:
                counts["asteroid_defeat"] += 1
    if any(count == 0 for count in counts.values()):
        raise ValueError(f"Reference run missed an effect: {counts}")
    return counts


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    options = parser.parse_args()

    with TemporaryDirectory(prefix="raidenx-title-reference-") as directory:
        work = Path(directory)
        served = work / "served"
        served.mkdir()
        instrument(options.swf, served / "reference.swf", options.ffdec_jar, work)
        shutil.copytree(options.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        handler = partial(QuietHandler, directory=served)
        with ThreadingHTTPServer(("127.0.0.1", 0), handler) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(
                        executable_path=str(options.chrome) if options.chrome else None,
                        args=["--mute-audio"],
                    )
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.goto(f"http://127.0.0.1:{server.server_port}/")
                    page.evaluate("window.loadPromise")
                    page.wait_for_function("window.stageTrace.at(-1)?.[1] >= 600")
                    rows = page.evaluate("window.stageTrace.filter(row => row[1] <= 600)")
                    chromium_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                thread.join()

    counts = count_sequences(rows)
    trace = {
        "source_sha256": hashlib.sha256(options.swf.read_bytes()).hexdigest(),
        "ruffle": json.loads((options.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"],
        "chromium": chromium_version,
        "fields": FIELDS,
        "completed_sequences": counts,
        "trace": rows,
    }
    options.output.parent.mkdir(parents=True, exist_ok=True)
    options.output.write_text(json.dumps(trace, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} title samples and {counts} in {options.output}")


if __name__ == "__main__":
    main()
