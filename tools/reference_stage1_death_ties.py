"""Capture same-tick Mildew Forest detector registrations and ship-blast rolls."""

import argparse
import csv
from functools import partial
from http.server import ThreadingHTTPServer
from pathlib import Path
import re
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base


WAVE_FRAMES = (22, 51, 69, 81, 99)
DETECTOR_BOUNDS = {12: 8, 145: 16}
SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"


def instrument(swf, target, ffdec, scratch):
    scripts = scratch / "export/scripts"

    def save(path, action):
        destination = scripts / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    original = (SOURCE / "frame_369/DoAction.as").read_text(encoding="utf-8")
    seeks = "\n".join(
        f"   if (this.tick == {220 + index * 15}) game.lv1.gotoAndStop({wave});"
        for index, wave in enumerate(WAVE_FRAMES)
    )
    save("frame_369/DoAction.as", original + """
var observer = _root.createEmptyMovieClip("__deathTieObserver", 1048000);
observer.tick = 0;
observer.emit = function(kind, actorDepth, values)
{
   trace("RAIDENX_PROBE," + [kind,this.tick,actorDepth].concat(values).join(","));
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe != 369) return;
   if (this.tick == 220) game.plane.gotoAndStop(14);
""" + seeks + """
   this.emit(0, 0, [game.lv1._currentframe, game.plane._currentframe]);
   this.tick++;
};
""")

    for symbol, bound in DETECTOR_BOUNDS.items():
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SOURCE / filename).read_text(encoding="utf-8")
        draw = f"rd = random({bound});"
        assert action.count(draw) == 1, filename
        action = action.replace(draw, draw + f"""
         if (_loc1_.__deathTieObserver != undefined)
         {{
            var actor = _loc2_._parent._parent;
            _loc1_.__deathTieObserver.emit(2, actor.getDepth(),
               [Number(actor._name.slice(5)), {bound}, rd]);
         }}""")
        save(filename, """
if (_root.__deathTieObserver != undefined)
{
   var placedActor = _parent._parent._parent;
   _root.__deathTieObserver.emit(1, placedActor.getDepth(),
      [Number(placedActor._name.slice(5))]);
}
""" + action)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", swf.resolve(), target, scripts.parent],
                   check=True)
    source_header, source_tags = base.root_tags(swf)
    target_header, target_tags = base.root_tags(target)
    assert source_header == target_header and len(source_tags) == len(target_tags)
    changes = {(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(source_tags, target_tags) if (frame, tag, data) != after}
    assert changes == {(369, 12, None), (1, 39, 12), (3, 39, 145)}, changes


def extract_ties(rows):
    for wave in WAVE_FRAMES:
        action = (SOURCE / f"DefineSprite_1346/frame_{wave}/DoAction.as").read_text(encoding="utf-8")
        depths = list(map(int, re.findall(r'attachMovie\("[^"]+","enemy" \+ _root\.id,(-?\d+),', action)))
        placements = [row for row in rows if row[0] == 1 and row[2] in depths]
        assert len(placements) == len(depths), (wave, placements)
        assert len({row[1] for row in placements}) == 1, (wave, placements)
        assert [row[2] for row in placements] == depths[::-1], (wave, placements)
        registration = placements[0][1]
        draws = [row for row in rows if row[0] == 2 and row[1] == registration and row[2] in depths]
        assert [row[2] for row in draws] == depths, (wave, draws)
        for _, tick, depth, _, bound, roll in draws:
            yield (wave, registration, tick, depth, depths.index(depth), bound, roll)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    with tempfile.TemporaryDirectory(prefix="raidenx-stage1-detector-ties-") as name:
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
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    page.evaluate("window.loadPromise")
                    page.wait_for_timeout(900)
                    page.mouse.click(300, 590)
                    page.wait_for_timeout(10300)
                    base.tap_key(page, "Enter")
                    base.wait_for_state(page, "row[0] === 0 && row[1] >= 296")
                    ties = list(extract_ties(page.evaluate("window.stageTrace")))
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    with args.output.open("w", newline="", encoding="utf-8") as output:
        writer = csv.writer(output, lineterminator="\n")
        writer.writerow(("wave", "registration_tick", "draw_tick", "actor_depth", "attachment_index", "bound", "roll"))
        writer.writerows(ties)
    print(f"Captured {len(ties)} tied detector rolls across {len(WAVE_FRAMES)} Stage 1 waves.")


if __name__ == "__main__":
    main()
