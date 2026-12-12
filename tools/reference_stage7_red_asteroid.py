"""Capture a lethal red-bomb contact during ship defeat on Stage 7's moving asteroids."""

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
from reference_stage7_boss import METEOR, METEOR_EMITTER
from reference_stage1_red_bomb import FORCE_HIT, replace_once


SOURCE = base.ROOT / "reverse_engineering/actionscript/scripts"
FIELDS = {
    0: "kind tick ship_frame bomb_frame score credits",
    1: "kind tick slot depth x y width height hp vx vy",
    2: "kind tick slot frame ship_frame bomb_frame roll hp score x y",
    3: "kind tick slot frame ship_frame bomb_frame damage hp_before score_before hp_after score_after hit_x_min hit_y_min hit_x_max hit_y_max bomb_x_min bomb_y_min bomb_x_max bomb_y_max",
    4: "kind tick slot frame hp score_before score_after x y",
    5: "kind tick slot frame gone hp score x y",
    6: "kind tick slot frame x y hp score",
}

ROOT = """
var observer = _root.createEmptyMovieClip("__directRock", 1048000);
observer.tick = 0;
observer.launch = -1;
observer.lowSlot = LOW_SLOT;
observer.emit = function(kind, values)
{
   trace("RAIDENX_PROBE," + [kind, this.tick].concat(values).join(","));
};
observer.onEnterFrame = function()
{
   var game = _root;
   if(game._currentframe == 369 && game.ctrl == 1)
   {
      game.gotoAndStop("lev7");
      return;
   }
   if(game._currentframe != 387 || game.ctrl != 1 && !this.ready) return;
   if(!this.ready)
   {
      if(game.lv1._currentframe < 2) return;
      this.ready = true;
      game.lv1.d = 1000;
      game.plane._x = 150;
      game.plane._y = 250;
      this.rocks = [];
      for(var slot = 1; slot <= 2; slot++)
      {
         game.id++;
         this.rocks[slot] = game.lv1.air.attachMovie("asteroid", "en" + game.id, game.id, {__rockSlot:slot});
      }
      return;
   }
   if(!this.placed && this.rocks[1].hp != undefined && this.rocks[2].hp != undefined)
   {
      this.placed = true;
      for(var i = 1; i <= 2; i++)
      {
         var rock = this.rocks[i];
         rock._x = 130 + i * 20;
         rock._y = 80 + i * 10;
         rock.xspd = i == 1 ? -0.35 : 0.35;
         rock.yspd = 1.25;
         rock.hp = 500;
         this.emit(1,[i,rock.getDepth(),rock._x,rock._y,rock._width,rock._height,rock.hp,rock.xspd,rock.yspd]);
      }
   }
   if(this.launch < 0 && game.b1._currentframe == 2) this.launch = this.tick;
IMPACT_SETUP
   this.emit(0,[game.plane._currentframe,game.b1._currentframe,game.score,game.credit]);
   this.tick++;
};
"""


def instrument(swf, target, jar, scratch, low_slot):
    scripts = scratch / "export/scripts"

    def save(filename, action):
        path = scripts / filename
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(action, encoding="utf-8")

    root = Path("frame_369/DoAction.as")
    observer = ROOT.replace("LOW_SLOT", str(low_slot)).replace("IMPACT_SETUP", FORCE_HIT)
    save(root, (SOURCE / root).read_text(encoding="utf-8") + observer)
    emitter = (SOURCE / METEOR_EMITTER).read_text(encoding="utf-8")
    save(METEOR_EMITTER, replace_once(emitter, "   var _loc1_ = _root;",
                                     "   var _loc1_ = _root;\n   if(_loc1_.__directRock != undefined) return;"))
    meteor = (SOURCE / METEOR).read_text(encoding="utf-8")
    meteor = replace_once(meteor, "   var _loc2_ = this;", """   var _loc2_ = this;
   var probe = _loc1_.__directRock;
   var marked = __rockSlot != undefined;
   if(marked) probe.emit(6,[__rockSlot,_currentframe,_x,_y,hp,_loc1_.score]);""")
    meteor = replace_once(meteor, "         rd = random(8);", """         if(marked && __rockSlot == probe.lowSlot && !probe.wounded && _loc1_.b1._currentframe >= 17)
         {
            probe.wounded = true;
            hp = 0.5;
         }
         rd = random(8);
         if(marked) probe.emit(2,[__rockSlot,_currentframe,_loc1_.plane._currentframe,
            _loc1_.b1._currentframe,rd,hp,_loc1_.score,_x,_y]);""")
    meteor = replace_once(meteor, """         play();
         hp -= _loc1_.b1.dm;
         _loc1_.score += 10;""", """         var health = hp;
         var score = _loc1_.score;
         play();
         hp -= _loc1_.b1.dm;
         _loc1_.score += 10;
         if(marked)
         {
            var hit = this.getBounds(_loc1_);
            var bomb = _loc1_.b1.getBounds(_loc1_);
            probe.emit(3,[__rockSlot,_currentframe,_loc1_.plane._currentframe,_loc1_.b1._currentframe,
               _loc1_.b1.dm,health,score,hp,_loc1_.score,hit.xMin,hit.yMin,hit.xMax,hit.yMax,
               bomb.xMin,bomb.yMin,bomb.xMax,bomb.yMax]);
         }""")
    meteor = replace_once(meteor, "      gotoAndPlay(7);\n   }\n};", """      gotoAndPlay(7);
   }
   if(marked) probe.emit(5,[__rockSlot,_currentframe,gone,hp,_loc1_.score,_x,_y]);
};""")
    save(METEOR, meteor)
    defeat = METEOR.parent.parent / "frame_6/DoAction.as"
    action = (SOURCE / defeat).read_text(encoding="utf-8")
    award = "_root.score += Math.round(maxhp * 8 / 10) * 10;"
    save(defeat, replace_once(action, award, "var previousScore = _root.score;\n" + award + """
if(__rockSlot != undefined) _root.__directRock.emit(4,[__rockSlot,_currentframe,hp,previousScore,_root.score,_x,_y]);"""))
    subprocess.run(["java", "-jar", jar.resolve(), "-importScript", swf.resolve(), target, scripts.parent], check=True)
    original_header, original = base.root_tags(swf)
    modified_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), new in zip(original, modified, strict=True) if (frame, tag, data) != new]
    expected = {(369, 12, None), *((frame, tag, struct.unpack_from("<H", data)[0])
                for frame, tag, data in original if tag == 39 and struct.unpack_from("<H", data)[0] in {907, 1697})}
    if original_header != modified_header or set(changes) != expected:
        raise ValueError(f"Unexpected source tag changes: {changes}")
    return changes


def capture(browser, origin):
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
        base.wait_for_state(page, "row[0] === 1 && row[2] === 2")
        base.tap_key(page, "x")
        base.wait_for_state(page, "row[0] === 0 && row[3] >= 38")
        return page.evaluate("window.stageTrace")
    except Exception:
        print("Last events:", page.evaluate("window.stageTrace.slice(-20)"), flush=True)
        raise
    finally:
        page.close()


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--low-slot", type=int, choices=(1, 2), required=True)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    ruffle = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    with tempfile.TemporaryDirectory(prefix="raidenx-red-asteroid-") as name, sync_playwright() as playwright:
        scratch = Path(name)
        served = scratch / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, scratch, args.low_slot)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
            args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            try:
                rows = capture(browser, f"http://127.0.0.1:{server.server_port}")
            finally:
                server.shutdown()
                worker.join()
        version = browser.version
        browser.close()
    lethal = next(row for row in rows if row[0] == 3 and row[2] == args.low_slot and row[9] <= 0)
    awards = [row for row in rows if row[0] == 4 and row[2] == args.low_slot]
    if len(awards) != 1 or hashlib.sha256(args.swf.read_bytes()).hexdigest() != digest:
        raise ValueError(f"Expected one defeat action and an unchanged SWF: {awards}")
    args.output.parent.mkdir(parents=True, exist_ok=True)
    result = {"source_sha256": digest, "ruffle": ruffle, "browser": version, "root_tag_changes": changes,
              "low_slot": args.low_slot, "fields": {kind: names.split() for kind, names in FIELDS.items()},
              "lethal_tick": lethal[1], "trace": rows}
    args.output.write_text(json.dumps(result, separators=(",", ":")) + "\n", encoding="utf-8")
    print("Lethal contact and award:", lethal, awards[0], flush=True)


if __name__ == "__main__":
    main()
