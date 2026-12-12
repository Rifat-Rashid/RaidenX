"""Capture the Golden Desert's damaged shell, debris and defeat effects in Ruffle."""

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
from reference_ship_death_art import PARTICLE_INIT, write_script


ROOT_PROBE = """levelno = 1;
stop();
var probe = _root.createEmptyMovieClip("__desertEffects",1048000);
probe.mode = 0;
probe.tick = -1;
probe.start = undefined;
probe.half = undefined;
probe.defeat = undefined;
probe.ready = undefined;
probe.particles = {};
probe.hulls = {};
probe.onEnterFrame = function()
{
   var game = _root;
   if(this.mode == 0 && game._currentframe == 369 && game.ctrl == 1)
   {
      if(this.tick < 0) trace("RAIDENX_DESERT_READY," + [game._currentframe,game.ctrl].join(","));
      this.tick = 0;
      if(Key.isDown(49) || Key.isDown(50))
      {
         this.mode = Key.isDown(49) ? 1 : 2;
         game.gotoAndStop("lev4");
      }
   }
   if(this.mode == 0 || game._currentframe != 378 || game.lv1._currentframe < 2) return;
   this.tick++;
   var wave = game.lv1;
   if(this.start == undefined && game.ctrl == 1)
   {
      this.start = this.tick;
      game.plane._x = 277;
      game.plane._y = 337;
      if(this.mode == 2)
      {
         game.id = Math.max(game.id,1000);
         this.leftName = "en" + (game.id + 1);
         this.rightName = "en" + (game.id + 2);
      }
      wave.gotoAndStop(this.mode == 1 ? 106 : 115);
   }
   if(this.start == undefined) return;
   var tick = this.tick - this.start;
   var a = game.boz.boz;
   var b = wave.grn.boss;
   var left = wave.grn[this.leftName];
   var right = wave.grn[this.rightName];
   if(this.ready == undefined && (this.mode == 1 ? a.fly.fly._currentframe == 2
          : b.fly.fly._currentframe == 2 && left.fly.fly._currentframe == 2 && right.fly.fly._currentframe == 2))
   {
      this.ready = tick;
   }
   if(this.mode == 2 && this.ready != undefined && this.half == undefined && tick >= this.ready + 6)
   {
      this.half = tick;
      b.fly.hp = 0.5 * b.fly.hp;
   }
   if(this.defeat == undefined && this.ready != undefined && tick >= this.ready + 105)
   {
      this.defeat = tick;
      if(this.mode == 1) a.fly.hp = 0;
      else b.fly.hp = 0;
   }
   var shell = b.fly.fly.fly;
   trace("RAIDENX_DESERT_FRAME," + [tick,wave._currentframe,game.scroll,game.pause,this.ready,this.half,this.defeat,
      b.fly._currentframe,shell._currentframe,shell.fixtureLight._currentframe,
      shell.fixtureFlash._currentframe,game.back._y].join(","));
   for(var name in this.particles)
   {
      var particle = this.particles[name];
      if(particle._currentframe != undefined)
      {
         trace("RAIDENX_DESERT_PARTICLE_DISPLAY," + [tick,particle.fixtureActor,particle.getDepth(),particle._currentframe,
            particle._x,particle._y,particle._rotation,particle._xscale,particle._yscale,particle._alpha].join(","));
      }
      else delete this.particles[name];
   }
   for(var name in this.hulls)
   {
      var hull = this.hulls[name];
      if(hull._currentframe != undefined)
      {
         trace("RAIDENX_DESERT_HULL_DISPLAY," + [tick,hull.fixtureActor,hull.getDepth(),hull._x,hull._y,
            hull.fixtureBody._currentframe,hull.fixtureBody.fixtureFlash._currentframe].join(","));
      }
      else delete this.hulls[name];
   }
};
"""

FIELDS = {
    "frame": ("tick", "wave", "scroll", "pause", "ready", "half", "defeat", "health_pose", "shell_frame",
              "light_frame", "flash_frame", "background_y"),
    "particle_init": ("tick", "actor", "depth", "color", "x", "y", "rotation_draw", "width_draw", "height_draw",
                      "alpha_draw", "speed_draw", "rotation", "rotated_width", "rotated_height", "width_after_set_width",
                      "height_after_set_width", "scale_x_after_set_width", "scale_y_after_set_width", "width", "height",
                      "scale_x", "scale_y", "alpha", "speed"),
    "particle_move": ("tick", "actor", "depth", "pause", "before_x", "before_y", "x", "y", "exits"),
    "particle_display": ("tick", "actor", "depth", "frame", "x", "y", "rotation", "scale_x", "scale_y", "alpha"),
    "hull_init": ("tick", "actor", "depth", "x", "y"),
    "hull_move": ("tick", "actor", "depth", "scroll", "pause", "before_y", "y", "exits"),
    "hull_display": ("tick", "actor", "depth", "x", "y", "body_frame", "flash_frame"),
}
HTML = base.HTML.replace("window.stageTrace = [];", "window.stageTrace = []; window.desertReady = false; window.effects = {};")
HTML = HTML.replace("    if (text.startsWith('RAIDENX_PROBE,')) {", """    if (text.startsWith('RAIDENX_DESERT_')) {
      const [tag, ...data] = text.split(',');
      const key = tag.slice('RAIDENX_DESERT_'.length).toLowerCase();
      if (key === 'ready') window.desertReady = true;
      else (window.effects[key] ??= []).push(data.map((v, i) => i === 1 && key !== 'frame' ? v :
        v === '' || !Number.isFinite(Number(v)) ? null : Number(v)));
    }
    if (text.startsWith('RAIDENX_PROBE,')) {""")


def instrument(source, target, ffdec, scratch):
    scripts = scratch / "export/scripts"
    originals = base.ROOT / "reverse_engineering/actionscript/scripts"
    write_script(scripts, "frame_369/DoAction.as", ROOT_PROBE)
    # These anonymous placements cannot be read by depth from AVM1 version 6.
    for symbol, field in ((92, "fixtureFlash"), (94, "fixtureBody"), (127, "fixtureLight")):
        fragment = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        original = (originals / fragment).read_text(encoding="utf-8")
        observe = f"if(_root.__desertEffects.start != undefined) _parent.{field} = this;\n"
        write_script(scripts, fragment, observe + original)
    particle = "DefineSprite_315_pdebris/frame_1/DoAction.as"
    body = (originals / particle).read_text(encoding="utf-8")
    _, tail = body.split("this.onEnterFrame", 1)
    initialization, trace = PARTICLE_INIT.split('trace("RAIDENX_DEATH_INIT,"', 1)
    initialization += '''if(fixtureActor != undefined)
{
   var desert = _root.__desertEffects;
   desert.particles["d" + getDepth()] = this;
   trace("RAIDENX_DESERT_PARTICLE_INIT,"''' + trace.replace(
        "_root.__deathArtProbe.tick, _root.plane._currentframe", "desert.tick - desert.start, fixtureActor") + "}\n"
    body = initialization + "this.onEnterFrame" + tail
    body = body.replace("   if(_root.pause == 0)", "   var oldX = _X;\n   var oldY = _Y;\n   if(_root.pause == 0)")
    bounds = "_X < 0 || _X > 300 || _Y < 0 || _Y > 350"
    body = body.replace(f"   if({bounds})", f'''   var exits = {bounds};
   if(fixtureActor != undefined)
   {{
      var desert = _root.__desertEffects;
      trace("RAIDENX_DESERT_PARTICLE_MOVE," + [desert.tick - desert.start,fixtureActor,getDepth(),_root.pause,
         oldX,oldY,_X,_Y,exits ? 1 : 0].join(","));
   }}
   if(exits)''')
    write_script(scripts, particle, body)

    for symbol, actor, corpse in ((754, '"A"', "boss1dead"), (767, '"B"', "ttankdead"),
                                  (772, '(_parent._x == 35 ? "left" : "right")', "ttankdead")):
        fragment = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        original = (originals / fragment).read_text(encoding="utf-8")
        body = original.replace("   initObject.lty = 6;", f"   initObject.lty = 6;\n   initObject.fixtureActor = {actor};")
        write_script(scripts, fragment, body)
        fragment = f"DefineSprite_{symbol}/frame_6/DoAction.as"
        original = (originals / fragment).read_text(encoding="utf-8")
        attachment = next(line for line in original.splitlines() if f'attachMovie("{corpse}"' in line)
        body = original.replace(attachment, f"initObject.fixtureActor = {actor};\n{attachment}")
        write_script(scripts, fragment, body)

    for symbol, linkage, limit in ((96, "ttankdead", 394), (576, "boss1dead", 430)):
        fragment = f"DefineSprite_{symbol}_{linkage}/frame_1/DoAction.as"
        original = (originals / fragment).read_text(encoding="utf-8")
        body = '''if(fixtureActor != undefined)
{
   var desert = _root.__desertEffects;
   desert.hulls[fixtureActor] = this;
   trace("RAIDENX_DESERT_HULL_INIT," + [desert.tick - desert.start,fixtureActor,getDepth(),_X,_Y].join(","));
}
''' + original
        body = body.replace("   if(_root.pause", "   var oldY = _Y;\n   if(_root.pause")
        body = body.replace(f"   if(_Y >= {limit})", f'''   var exits = _Y >= {limit};
   if(fixtureActor != undefined)
   {{
      var desert = _root.__desertEffects;
      trace("RAIDENX_DESERT_HULL_MOVE," + [desert.tick - desert.start,fixtureActor,getDepth(),_root.scroll,_root.pause,
         oldY,_Y,exits ? 1 : 0].join(","));
   }}
   if(exits)''')
        write_script(scripts, fragment, body)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent], check=True)
    header, before = base.root_tags(source)
    patched_header, after = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), patched in zip(before, after) if (frame, tag, data) != patched]
    expected_sprites = {92, 94, 96, 127, 315, 576, 754, 767, 772}
    changed_sprites = {sprite for _, tag, sprite in changes if tag == 39}
    if (header != patched_header or len(before) != len(after) or (369, 12, None) not in changes
            or changed_sprites != expected_sprites or len(changes) != len(expected_sprites) + 1):
        raise ValueError(f"Unexpected fixture tags changed: {changes}")
    return changes


def capture(browser, origin, key):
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
        page.wait_for_function("window.desertReady", timeout=21000)
        base.tap_key(page, key)
        page.wait_for_function("window.effects.frame?.at(-1)?.[6] != null && window.effects.frame.at(-1)[0] >= window.effects.frame.at(-1)[6] + 490",
                               timeout=42000)
        return page.evaluate("window.effects")
    except base.PlaywrightTimeout:
        print("Latest fixture frames:", page.evaluate("window.effects.frame?.slice(-3)"), flush=True)
        raise
    finally:
        page.close()


def validate(fixture, observed):
    expected = {"A": 20} if fixture == "first" else {"B": 16, "left": 12, "right": 12}
    launched = {actor: sum(row[1] == actor and row[3] == 6 for row in observed["particle_init"])
                for actor in expected}
    removed = {row[1] for row in observed["hull_move"] if row[-1]}
    if launched != expected or sum(launched.values()) != len(observed["particle_init"]) or removed != set(expected):
        raise ValueError(f"Unexpected {fixture} launches or wreck removals: {launched}, {removed}")
    if fixture == "final":
        if not any(row[9] is not None and row[10] is not None for row in observed["frame"]):
            raise ValueError("Damaged shell light or flash was not observed")
        if not any(row[5] is not None and row[6] is not None for row in observed["hull_display"]):
            raise ValueError("Animated chassis or flash was not observed")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--output", type=Path, default=base.ROOT / "reverse_engineering/reference/stage4-effects")
    parser.add_argument("--fixture", choices=("first", "final"), action="append")
    args = parser.parse_args()
    args.output.mkdir(parents=True, exist_ok=True)
    original_hash = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage4-effects-") as directory:
        scratch = Path(directory)
        served = scratch / "served"
        served.mkdir()
        tags = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    for fixture in args.fixture or ("first", "final"):
                        observed = capture(browser, f"http://127.0.0.1:{server.server_port}", "1" if fixture == "first" else "2")
                        validate(fixture, observed)
                        result = {"source_sha256": original_hash, "browser": browser.version, "ruffle": version,
                                  "root_tag_changes": tags, "fields": FIELDS, "trace": observed}
                        (args.output / f"{fixture}.json").write_text(json.dumps(result, separators=(",", ":")) + "\n",
                                                                      encoding="utf-8")
                        print(f"{fixture}: {len(observed['frame'])} frames and {len(observed['particle_init'])} debris launches", flush=True)
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    if hashlib.sha256(args.swf.read_bytes()).hexdigest() != original_hash:
        raise ValueError("Original SWF changed during capture")


if __name__ == "__main__":
    main()
