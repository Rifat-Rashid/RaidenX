"""Trace the original SWF's idle title stars and after-Start fly-by stars."""

import argparse
from functools import partial
import hashlib
from http.server import ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
import subprocess
from tempfile import TemporaryDirectory
from threading import Thread

from playwright.sync_api import sync_playwright

from reference_stage1 import HTML, ROOT, QuietHandler, root_tags
from reference_title_motion import replace_once


ROOT_OBSERVER = """
var starProbe = _root.createEmptyMovieClip("starProbe", 1048000);
starProbe.tick = 0;
starProbe.emit = function(kind, data)
{
   trace("RAIDENX_PROBE," + [kind, this.tick, _root._currentframe].concat(data).join(","));
};
starProbe.onEnterFrame = function()
{
   this.tick++;
   this.emit(0, []);
};
"""

FIELDS = {
    0: "kind,observer_tick,root_frame",
    1: "kind,raw_tick,root_frame,depth,star_frame,draw_x,draw_y,draw_speed,draw_size,draw_alpha,"
       "x,y,speed,size,width,height,x_scale,y_scale,alpha,color_alpha,min_x,min_y,max_x,max_y",
    2: "kind,raw_tick,root_frame,depth,star_frame,x,old_y,y,speed",
    3: "kind,raw_tick,root_frame,depth,star_frame,draw_speed,draw_size,draw_alpha,draw_x,"
       "x,y,speed,size,width,height,x_scale,y_scale,alpha,color_alpha,min_x,min_y,max_x,max_y",
    4: "kind,raw_tick,root_frame,title_plane_frame",
    5: "kind,raw_tick,root_frame,asteroid_depth",
    6: "kind,raw_tick,root_frame,last_asteroid_mover_depth",
}


def instrument(source, target, ffdec, work):
    scripts = ROOT / "reverse_engineering/actionscript/scripts"
    export = work / "export/scripts"

    def read(path):
        return (scripts / path).read_text(encoding="utf-8")

    def save(path, action):
        destination = export / path
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    path = "frame_1/DoAction.as"
    save(path, read(path) + ROOT_OBSERVER)
    path = "DefineSprite_27/frame_1/DoAction.as"
    action = read(path)
    draws = {
        "_X = Math.random() * 250 + 25;": "_X = drawX * 250 + 25;",
        "_Y = Math.random() * 450 - 100;": "_Y = drawY * 450 - 100;",
        "speed = Math.random() * 9 + 1;": "speed = drawSpeed * 9 + 1;",
        "size = Math.random() * 5 + 1;": "size = drawSize * 5 + 1;",
        "_alpha = Math.random() * 70 + 10;": "_alpha = drawAlpha * 70 + 10;",
    }
    for old, new in draws.items():
        variable = new.split(" = ")[1].split(" ")[0]
        action = action.replace(old, f"var {variable} = Math.random();\n{new}")
    snapshot = """
   var bounds = getBounds(_root);
   var tint = new Color(this);
   _root.starProbe.emit(KIND, [getDepth() + 16384, _currentframe, DRAWS,
      _x, _y, speed, size, _width, _height, _xscale, _yscale, _alpha, tint.getTransform().aa,
      bounds.xMin, bounds.yMin, bounds.xMax, bounds.yMax]);
"""
    action = replace_once(action, "this.onEnterFrame = function()",
                          snapshot.replace("KIND", "1").replace("DRAWS", "drawX, drawY, drawSpeed, drawSize, drawAlpha")
                          + "this.onEnterFrame = function()")
    action = replace_once(action, "   _Y = _Y + speed;", """
   var oldY = _Y;
   _Y = _Y + speed;
   _root.starProbe.emit(2, [getDepth() + 16384, _currentframe, _x, oldY, _Y, speed]);""")
    action = replace_once(action, "      _Y = - size;", "      _Y = - size;"
                          + snapshot.replace("KIND", "3").replace("DRAWS", "drawSpeed, drawSize, drawAlpha, drawX"))
    save(path, action)

    path = "DefineSprite_59/frame_1/DoAction.as"
    plane = "speed = Math.random() * 2 + 1;"
    save(path, replace_once(read(path), plane, "_root.starProbe.emit(4, [_currentframe]);\n" + plane))
    path = "DefineSprite_40/frame_1/DoAction.as"
    width = "_width = (random(3) + 1) * 13;"
    motion = "   _Y = _Y + yspd;"
    asteroid = replace_once(read(path), width, "_root.starProbe.emit(5, [getDepth() + 16384]);\n" + width)
    save(path, replace_once(asteroid, motion, motion + """
   if(getDepth() + 16384 == 912) _root.starProbe.emit(6, [912]);"""))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent], check=True)
    original_header, original_tags = root_tags(source)
    changed_header, changed_tags = root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original_tags, changed_tags, strict=True)
               if (frame, tag, payload) != after]
    if original_header != changed_header or set(changes) != {(1, 12, None), (1, 39, 27), (1, 39, 40), (1, 39, 59)}:
        raise ValueError(f"Unexpected changes in FFDec output: {changes}")
    return changes


def capture(page, frames):
    page.evaluate("window.loadPromise")
    page.wait_for_function("frames => window.stageTrace.findLast(row => row[0] === 0)?.[1] > frames", arg=frames)
    page.mouse.click(300, 590)
    page.wait_for_function("() => window.stageTrace.some(row => row[0] === 1 && row[2] === 115)", timeout=16000)
    flyby_start = page.evaluate("window.stageTrace.find(row => row[0] === 1 && row[2] === 115)[1]")
    page.wait_for_function("last => window.stageTrace.findLast(row => row[0] === 0)?.[1] > last",
                           arg=flyby_start + frames)
    rows = page.evaluate("""([frames, flyby]) => window.stageTrace.filter(row =>
        row[1] <= frames || (row[1] >= flyby && row[1] <= flyby + frames))""", [frames, flyby_start])
    return rows, flyby_start


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path, required=True)
    parser.add_argument("--frames", type=int, default=80)
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)

    with TemporaryDirectory(prefix="title-stars-", dir=args.scratch_root) as tmp:
        work = Path(tmp)
        served = work / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, work)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                                                         args=["--mute-audio"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    rows, flyby_start = capture(page, args.frames)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()

    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(), "ruffle": ruffle_version,
               "browser": browser_version, "root_tag_changes": changes, "flyby_raw_tick_zero": flyby_start,
               "frames_per_window": args.frames, "fields": FIELDS, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} title and fly-by star observations in {args.output}")


if __name__ == "__main__":
    main()
