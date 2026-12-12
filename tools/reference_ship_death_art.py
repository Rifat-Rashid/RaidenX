"""Capture the original ship burst and detached debris with temporary Ruffle probes."""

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
var probe = _root.createEmptyMovieClip("__deathArtProbe", 1048000);
probe.tick = 0;
probe.mode = 0;
probe.start = -1;
probe.onEnterFrame = function()
{
   var game = _root;
   var ship = game.plane;
   if(this.mode == 0 && game.ctrl == 1)
   {
      var choice = Key.isDown(49) ? 1 : Key.isDown(50) ? 2 : Key.isDown(51) ? 3 : 0;
      if(choice > 0)
      {
         this.mode = choice;
         this.armed = this.tick;
         game.gvc = choice == 1 ? 4 : 0;
         game.gls = choice == 2 ? 4 : 0;
         game.gps = choice == 3 ? 4 : 0;
         ship._x = choice == 2 ? 8.25 : 142.3;
         ship._y = choice == 2 ? 14.4 : 208.45;
      }
   }
   if(this.mode > 0 && this.start == -1 && this.tick >= this.armed + 9)
   {
      this.start = this.tick;
      ship.dd = 1;
   }
   var glare = this.glare;
   trace("RAIDENX_DEATH_FRAME," + [this.tick, game._currentframe, game.ctrl, this.mode, this.start,
      ship._currentframe, ship._x, ship._y, ship.lty, ship.plane._currentframe,
      game.gvc, game.gls, game.gps, game.credit, game.pause, glare._currentframe, glare._alpha,
      glare._rotation].join(","));
   this.tick++;
};
"""

PARTICLE_INIT = """var testedRotation = Math.random();
_rotation = testedRotation * 360;
var initialW = _width;
var initialH = _height;
var testedWidth = Math.random();
_width = testedWidth * 6;
var widthAfterWidth = _width;
var heightAfterWidth = _height;
var xscaleAfterWidth = _xscale;
var yscaleAfterWidth = _yscale;
var testedHeight = Math.random();
_height = testedHeight * 6;
var testedAlpha = random(26);
_alpha = testedAlpha + 75;
var testedSpeed = Math.random();
speed = testedSpeed * 6 + 2;
trace("RAIDENX_DEATH_INIT," + [_root.__deathArtProbe.tick, _root.plane._currentframe, getDepth(), lty,
   _x, _y, testedRotation, testedWidth, testedHeight, testedAlpha, testedSpeed, _rotation,
   initialW, initialH, widthAfterWidth, heightAfterWidth, xscaleAfterWidth, yscaleAfterWidth,
   _width, _height, _xscale, _yscale, _alpha, speed].join(","));
"""

FRAME_FIELDS = ("tick", "root_frame", "control", "mode", "start", "ship_frame", "x", "y",
                "debris_color", "hull_frame", "vulcan", "laser", "plasma", "credits", "pause",
                "glare_frame", "glare_alpha", "glare_rotation")
INIT_FIELDS = ("tick", "ship_frame", "depth", "color", "x", "y", "rotation_draw", "width_draw",
               "height_draw", "alpha_draw", "speed_draw", "rotation", "rotated_width", "rotated_height",
               "width_after_set_width", "height_after_set_width", "scale_x_after_set_width",
               "scale_y_after_set_width", "width", "height", "scale_x", "scale_y", "alpha", "speed")
MOVE_FIELDS = ("tick", "ship_frame", "depth", "pause", "before_x", "before_y", "x", "y", "exits")
GLARE_FIELDS = ("tick", "ship_frame", "plasma", "fire_gate", "frame_before", "frame_after",
                "rotation", "alpha")
SWF_FRAMES = {"frame": FRAME_FIELDS, "init": INIT_FIELDS, "move": MOVE_FIELDS, "glare": GLARE_FIELDS}
FIXTURES = {"vulcan": "1", "laser-edge": "2", "plasma-held": "3"}

HTML = base.HTML.replace("window.stageTrace = [];", "window.deathTrace = {frame: [], init: [], move: [], glare: []};")
HTML = HTML.replace(
    """    if (text.startsWith('RAIDENX_PROBE,')) {
      window.stageTrace.push(text.split(',').slice(1).map(value => {""",
    """    const key = text.slice(0, text.indexOf(',')).split('_').pop().toLowerCase();
    if (text.startsWith('RAIDENX_DEATH_') && window.deathTrace[key]) {
      window.deathTrace[key].push(text.split(',').slice(1).map(value => {""",
)


def write_script(scripts, filename, content):
    path = scripts / filename
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_text(content, encoding="utf-8")


def instrument(source, target, ffdec, scratch):
    scripts = scratch / "export/scripts"
    original = base.ROOT / "reverse_engineering/actionscript/scripts"
    write_script(scripts, "frame_369/DoAction.as", ROOT_PROBE)
    particle = "DefineSprite_315_pdebris/frame_1/DoAction.as"
    body = (original / particle).read_text(encoding="utf-8")
    initialization, rest = body.split("this.onEnterFrame", 1)
    assert initialization.count("Math.random()") == 4 and initialization.count("random(26)") == 1
    body = PARTICLE_INIT + "this.onEnterFrame" + rest
    body = body.replace("   if(_root.pause == 0)", "   var beforeX = _X;\n   var beforeY = _Y;\n   if(_root.pause == 0)")
    bounds = "_X < 0 || _X > 300 || _Y < 0 || _Y > 350"
    body = body.replace(f"   if({bounds})", f"""   var exits = {bounds};
   trace("RAIDENX_DEATH_MOVE," + [_root.__deathArtProbe.tick, _root.plane._currentframe,
      this.getDepth(), _root.pause, beforeX, beforeY, _X, _Y, exits ? 1 : 0].join(","));
   if(exits)""")
    write_script(scripts, particle, body)

    glare = "DefineSprite_1459/frame_1/DoAction.as"
    body = (original / glare).read_text(encoding="utf-8")
    body = body.replace("   var _loc1_ = _root;", """   var _loc1_ = _root;
   if(_loc1_.__deathArtProbe != undefined)
   {
      _loc1_.__deathArtProbe.glare = this;
   }
   var beforeFrame = _currentframe;""")
    end = body.rindex("};")
    body = body[:end] + """   if(_loc1_.__deathArtProbe != undefined && _loc1_.plane._currentframe >= 4 && _loc1_.plane._currentframe <= 6)
   {
      trace("RAIDENX_DEATH_GLARE," + [_loc1_.__deathArtProbe.tick, _loc1_.plane._currentframe,
         _loc1_.gps, _loc1_.shoot, beforeFrame, _currentframe, _rotation, _alpha].join(","));
   }
""" + body[end:]
    write_script(scripts, glare, body)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent],
                   check=True)
    source_header, before = base.root_tags(source)
    fixture_header, after = base.root_tags(target)
    modified = [(frame, kind, struct.unpack_from("<H", data)[0] if kind == 39 else None)
                for (frame, kind, data), replacement in zip(before, after)
                if (frame, kind, data) != replacement]
    assert source_header == fixture_header and len(before) == len(after)
    assert set(modified) == {(3, 39, 315), (368, 39, 1459), (369, 12, None)}, modified


def capture(page, key, origin):
    page.route("**/*", lambda route: route.continue_()
               if route.request.url.startswith(origin + "/") else route.abort())
    page.goto(origin)
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(850)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10_300)
    base.tap_key(page, "Enter")
    wait = "(source) => window.deathTrace.frame.some(row => eval(source))"
    page.wait_for_function(wait, arg="row[1] === 369 && row[2] === 1")
    page.keyboard.down("z")
    base.tap_key(page, key)
    page.wait_for_function(wait, arg="row[4] >= 0 && row[0] >= row[4] + 145", timeout=20_000)
    page.keyboard.up("z")
    return page.evaluate("""() => {
      const trace = window.deathTrace;
      const start = trace.frame.find(row => row[4] >= 0)[4];
      return Object.fromEntries(Object.entries(trace).map(([name, rows]) => [
        name, rows.filter(row => row[0] >= start - 2 && row[0] <= start + 145)
      ]));
    }""")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage1-combat")
    parser.add_argument("--fixture", choices=FIXTURES, action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-ship-death-art-") as directory:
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
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                                                          args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    details = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
                               "browser": browser.version,
                               "ruffle": json.loads((args.ruffle_dir / "package.json").read_text())["version"],
                               "fields": SWF_FRAMES}
                    for name in args.fixture or FIXTURES:
                        page = browser.new_page(viewport={"width": 600, "height": 700})
                        observed = capture(page, FIXTURES[name], origin)
                        assert len(observed["init"]) == 32, observed["init"]
                        (args.output / f"ship-death-art-{name}.json").write_text(
                            json.dumps({**details, **observed}, separators=(",", ":")) + "\n", encoding="utf-8")
                        print(f"{name}: {len(observed['init'])} debris, {len(observed['move'])} movement samples", flush=True)
                        page.close()
                    browser.close()
            finally:
                server.shutdown()
                serve.join()


if __name__ == "__main__":
    main()
