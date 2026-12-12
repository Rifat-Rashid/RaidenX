"""Capture source title movement and random decisions from the original SWF in Ruffle."""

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
import zlib

from playwright.sync_api import sync_playwright

from prepare_assets import tagged, tags
from reference_stage1 import HTML, ROOT, QuietHandler, root_tags


TICKS = 180
ROOT_PROBE = """
var movementProbe = _root.createEmptyMovieClip("movementProbe",1048000);
movementProbe.tick = 0;
movementProbe.rocks = {};
movementProbe.onEnterFrame = function() {
   this.tick++;
   var plane = _root.plane;
   if(plane == undefined) plane = _root.preplane;
   trace("RAIDENX_PROBE,"+[0,this.tick,_root._currentframe,plane._currentframe,plane._x,plane._y,
      plane.speed,plane.count,plane.time].join(","));
   for(var depth=912; depth<=932; depth+=4) {
      var rock = this.rocks[depth];
      trace("RAIDENX_PROBE,"+[4,this.tick,depth,rock._currentframe,rock._x,rock._y,
         rock.xp,rock.yp,rock.hp,rock.gone,rock.adt].join(","));
      trace("RAIDENX_PROBE,"+[15,this.tick,depth,rock.spinProbe._currentframe,
         rock._xscale,rock._yscale].join(","));
   }
   var order = [];
   for(var index=0; index<_root.eArray.length; index++) order.push(_root.eArray[index].getDepth()+16384);
   trace("RAIDENX_PROBE,"+[5,this.tick,order.length].concat(order).join(","));
   for(var slot=1; slot<=4; slot++) {
      var missile = _root["h"+slot];
      trace("RAIDENX_PROBE,"+[9,this.tick,slot,missile._currentframe,missile._x,missile._y,
         missile._rotation,missile.xSpeed,missile.ySpeed,missile.targ.getDepth()+16384].join(","));
   }
   for(var slot=1; slot<=6; slot++) {
      var laser = _root["gun"+slot];
      trace("RAIDENX_PROBE,"+[11,this.tick,slot,laser._currentframe,laser.gun._currentframe,
         laser._x+laser.gun._x,laser._y+laser.gun._y].join(","));
   }
};
"""

FIELDS = {
    0: ("observer_tick", "root_frame", "frame", "x", "y", "speed", "count", "threshold"),
    1: ("raw_tick", "speed_draw", "sign_draw", "threshold_draw", "x", "speed", "threshold"),
    2: ("raw_tick", "frame", "x", "count", "advances_leg"),
    3: ("raw_tick", "depth", "array_index", "width_draw", "x_draw", "vx_draw", "vy_draw", "x", "y", "vx", "vy", "hp"),
    4: ("observer_tick", "depth", "frame", "x", "y", "cached_x", "cached_y", "hp", "gone", "array_index"),
    5: ("observer_tick", "array_length", "array_members_in_numeric_index_order..."),
    6: ("raw_tick", "slot", "frame", "reacquiring", "array_length", "draw", "target_depth", "target_x", "target_y"),
    7: ("raw_tick", "slot", "frame", "from_x", "from_y", "x", "y", "rotation", "vx", "vy", "target_depth"),
    8: ("raw_tick", "slot", "frame", "bearing", "old_rotation", "new_rotation", "target_depth", "target_x", "target_y"),
    9: ("observer_tick", "slot", "frame", "x", "y", "rotation", "vx", "vy", "target_depth"),
    10: ("raw_tick", "slot", "frame", "relative_bearing", "target_rejected"),
    11: ("observer_tick", "slot", "frame", "child_frame", "x", "y"),
    12: ("raw_tick", "depth", "weapon_slot", "weapon_frame", "x", "y", "weapon_x", "weapon_y", "hp_before"),
    13: ("raw_tick", "depth", "frame", "x", "y", "cached_x", "cached_y", "hp_before", "gone"),
    14: ("raw_tick", "depth", "roster_index", "length_before", "length_after"),
    15: ("observer_tick", "depth", "spin_frame", "root_x_scale_percent", "root_y_scale_percent"),
}
STAR_FIELDS = {
    16: ("raw_tick", "depth", "x_draw", "y_draw", "speed_draw", "size_draw", "alpha_draw"),
    17: ("raw_tick", "depth", "speed_draw", "size_draw", "alpha_draw", "x_draw"),
    18: ("raw_tick", "depth", "x", "y", "speed", "width", "alpha"),
}
IMPACT_FIELDS = ("observer_tick", "count", "repeating missile_flag frame world_x world_y")
IMPACT_PROBE = """
   var impacts = [];
   var container = _root.cont;
   for(var key in container) {
      var impact = container[key];
      var frames = impact._totalframes;
      if(frames == 6 || frames == 8)
         impacts.push({depth:impact.getDepth(),missile:Number(frames == 8),frame:impact._currentframe,
            x:container._x + impact._x,y:container._y + impact._y});
   }
   impacts.sortOn("depth",Array.NUMERIC);
   var effects = [19,this.tick,impacts.length];
   for(var n=0; n<impacts.length; n++) {
      var pose = impacts[n];
      effects.push(pose.missile,pose.frame,pose.x,pose.y);
   }
   trace("RAIDENX_PROBE,"+effects.join(","));
"""
CONTACT_BOUNDS = (
    "asteroid_left", "asteroid_top", "asteroid_right", "asteroid_bottom",
    "weapon_left", "weapon_top", "weapon_right", "weapon_bottom",
)


def mark(kind, fields):
    return f'trace("RAIDENX_PROBE,"+[{kind},_root.movementProbe.tick,{fields}].join(","));'


def replace_once(action, before, after):
    if action.count(before) != 1:
        raise ValueError(f"Expected one source occurrence of {before!r}")
    return action.replace(before, after)


def name_rotating_asteroid_child(target):
    header, roots = root_tags(target)
    data = bytearray(header[1:])
    matches = 0
    for _, kind, payload in roots:
        if kind == 39 and payload[:2] == b"\x28\x00":
            sprite = bytearray(payload[:4])
            for child_kind, child in tags(payload, 4):
                if child_kind == 26 and child == bytes.fromhex("060100270000"):
                    matches += 1
                    child = b"\x26" + child[1:] + b"spinProbe\0"
                sprite.extend(tagged(child_kind, child))
            payload = bytes(sprite)
        data.extend(tagged(kind, payload))
    if matches != 1:
        raise ValueError("Expected exactly one authored sprite-39 placement")
    target.write_bytes(b"CWS" + header[:1] + struct.pack("<I", len(data) + 8) + zlib.compress(data))


def draw_streams(recording):
    streams = {"planeDraws": [], "rockDraws": [], "targetDraws": []}
    for row in recording["trace"]:
        if row[0] == 1:
            streams["planeDraws"].extend(row[2:5])
        elif row[0] == 3:
            streams["rockDraws"].extend(row[4:8])
        elif row[0] == 6 and row[5]:
            streams["targetDraws"].append(row[6])
    return "\n".join(f"movementProbe.{name} = {json.dumps(values)};" for name, values in streams.items())


def instrument(source, target, ffdec, work, draws=None, shared_random=False, impact_poses=False):
    scripts = ROOT / "reverse_engineering/actionscript/scripts"
    export = work / "export/scripts"

    def read(path):
        return (scripts / path).read_text(encoding="utf-8")

    def write(path, action):
        file = export / path
        file.parent.mkdir(parents=True, exist_ok=True)
        file.write_text(action, encoding="utf-8")

    path = "frame_1/DoAction.as"
    probe = replace_once(ROOT_PROBE, "   var order = [];", IMPACT_PROBE + "   var order = [];") if impact_poses else ROOT_PROBE
    write(path, read(path) + probe + ("\n" + draw_streams(draws) if draws else ""))
    if shared_random:
        path = "DefineSprite_27/frame_1/DoAction.as"
        action = read(path)
        draws_by_write = {
            "_X = Math.random() * 250 + 25;": "_X = xDraw * 250 + 25;",
            "_Y = Math.random() * 450 - 100;": "_Y = yDraw * 450 - 100;",
            "speed = Math.random() * 9 + 1;": "speed = speedDraw * 9 + 1;",
            "size = Math.random() * 5 + 1;": "size = sizeDraw * 5 + 1;",
            "_alpha = Math.random() * 70 + 10;": "_alpha = alphaDraw * 70 + 10;",
        }
        for expression, use in draws_by_write.items():
            variable = use.split()[2]
            if expression not in action:
                raise ValueError(f"Missing star draw {expression}")
            action = action.replace(expression, f"var {variable} = Math.random();\n{use}")
        action = replace_once(action, "this.onEnterFrame = function()",
                              mark(16, "getDepth()+16384,xDraw,yDraw,speedDraw,sizeDraw,alphaDraw")
                              + "\nthis.onEnterFrame = function()")
        action = replace_once(action, "_Y = - size;", "_Y = - size;\n      "
                              + mark(17, "getDepth()+16384,speedDraw,sizeDraw,alphaDraw,xDraw"))
        action = replace_once(action, "\n};", "\n   "
                              + mark(18, "getDepth()+16384,_x,_y,speed,_width,_alpha") + "\n};")
        write(path, action)
    path = "DefineSprite_59/frame_1/DoAction.as"
    action = replace_once(read(path), "speed = Math.random() * 2 + 1;",
                          "var speedDraw = Math.random();\nspeed = speedDraw * 2 + 1;")
    action = replace_once(action, "time = Math.random() * 30;",
                          "var timeDraw = Math.random();\ntime = timeDraw * 30;")
    if draws:
        action = action.replace("Math.random()", "_root.movementProbe.planeDraws.shift()")
        action = replace_once(action, "random(2)", "_root.movementProbe.planeDraws.shift()")
    write(path, replace_once(action, "gotoAndPlay(2);",
                             mark(1, "speedDraw,ran,timeDraw,_x,speed,time") + "\ngotoAndPlay(2);"))
    for frame in (2, 4):
        path = f"DefineSprite_59/frame_{frame}/DoAction.as"
        write(path, replace_once(read(path), "if(count >= time)",
                                 mark(2, f"{frame},_x,count,Number(count >= time)") + "\nif(count >= time)"))

    path = "DefineSprite_40/frame_1/DoAction.as"
    action = read(path)
    for name, original, expression in (("widthDraw", "_width = (random(3) + 1) * 13;", "random(3)"),
                                        ("xDraw", "_X = Math.random() * 200 + 50;", "Math.random()"),
                                        ("vxDraw", "xspd = Math.random() * 4 - 2;", "Math.random()"),
                                        ("vyDraw", "yspd = Math.random() * 4 + 1;", "Math.random()")):
        draw = "_root.movementProbe.rockDraws.shift()" if draws else expression
        action = replace_once(action, original, f"var {name} = {draw};\n" + original.replace(expression, name))
    action = replace_once(action, "_Y = _Y + yspd;", "_Y = _Y + yspd;\n   " + mark(13,
                          "getDepth()+16384,_currentframe,_x,_y,xp,yp,hp,gone"))
    for prefix, count, offset in (("gun", 6, 0), ("h", 4, 6)):
        for index in range(1, count + 1):
            weapon = f"_loc1_.{prefix}{index}"
            branch = f"if(hitTest({weapon}))\n      {{"
            contact = f"getDepth()+16384,{offset + index},{weapon}._currentframe,_x,_y,{weapon}._x,{weapon}._y,hp"
            added = ""
            if shared_random:
                added = f"\n         var rockBounds = getBounds(_root);\n         var weaponBounds = {weapon}.getBounds(_root);"
                for bounds in ("rockBounds", "weaponBounds"):
                    contact += f",{bounds}.xMin,{bounds}.yMin,{bounds}.xMax,{bounds}.yMax"
            action = replace_once(action, branch, branch + added + "\n         " + mark(12, contact))
    write(path, replace_once(action, "gone = 0;", "gone = 0;\n_root.movementProbe.rocks[getDepth()+16384] = this;\n" + mark(3,
          "getDepth()+16384,adt,widthDraw,xDraw,vxDraw,vyDraw,_x,_y,xspd,yspd,hp")))
    path = "DefineSprite_40/frame_6/DoAction.as"
    write(path, "var rosterLength = _root.eArray.length;\n" + read(path) + mark(14,
          "getDepth()+16384,adt,rosterLength,_root.eArray.length"))

    pick = "targ = _root.eArray[random(_root.eArray.length)];"
    slot = "Number(_name.slice(1))"

    def selection(reacquiring):
        draw = "targetCount > 0 ? _root.movementProbe.targetDraws.shift() : 0" if draws else "random(targetCount)"
        return (f"var targetCount = _root.eArray.length;\nvar targetDraw = {draw};\n"
                "targ = _root.eArray[targetDraw];\n" + mark(6, f"{slot},_currentframe,{reacquiring},targetCount,"
                "targetDraw,targ.getDepth()+16384,targ.xp,targ.yp"))

    path = "DefineSprite_48/frame_2/DoAction.as"
    write(path, replace_once(read(path), pick, selection(0)))
    path = "DefineSprite_48/frame_1/DoAction.as"
    action = replace_once(read(path), pick, selection(1))
    action = replace_once(action, "if(orota > 105 && orota < 255)",
                          mark(10, f"{slot},_currentframe,orota,Number(orota > 105 && orota < 255)")
                          + "\n      if(orota > 105 && orota < 255)")
    action = replace_once(action, "_rotation = rota;", "var oldRotation = _rotation;\n   _rotation = rota;\n   "
                          + mark(8, f"{slot},_currentframe,bearing,oldRotation,_rotation,"
                                 "targ.getDepth()+16384,targ.xp,targ.yp"))
    action = replace_once(action, "_X = _X + xSpeed;", "var fromX = _x;\n   var fromY = _y;\n   _X = _X + xSpeed;")
    write(path, replace_once(action, "_Y = _Y - ySpeed;", "_Y = _Y - ySpeed;\n   "
          + mark(7, f"{slot},_currentframe,fromX,fromY,_x,_y,_rotation,xSpeed,ySpeed,targ.getDepth()+16384")))

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, export.parent], check=True)
    name_rotating_asteroid_child(target)
    original_header, original_tags = root_tags(source)
    changed_header, changed_tags = root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", payload)[0] if tag == 39 else None)
               for (frame, tag, payload), after in zip(original_tags, changed_tags, strict=True)
               if (frame, tag, payload) != after]
    expected_changes = {(1, 12, None), (1, 39, 40), (1, 39, 48), (1, 39, 59)}
    if shared_random:
        expected_changes.add((1, 39, 27))
    if original_header != changed_header or set(changes) != expected_changes:
        raise ValueError(f"Unexpected changes to instrumented SWF: {changes}")
    return changes


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--draws", type=Path, help="Replay the actor random draws from an existing recording")
    parser.add_argument("--shared-random", action="store_true", help="Record star draws alongside the actor draws")
    parser.add_argument("--impact-poses", action="store_true", help="Record every active impact's pose and position")
    parser.add_argument("--ticks", type=int, default=TICKS)
    parser.add_argument("--output", type=Path, required=True)
    args = parser.parse_args()
    source_digest = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    draws = json.loads(args.draws.read_text(encoding="utf-8")) if args.draws else None
    if draws and draws["source_sha256"] != source_digest:
        raise ValueError("The recorded draws belong to a different original SWF")

    with TemporaryDirectory(prefix="raidenx-title-motion-") as tmp:
        work = Path(tmp)
        served = work / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, work, draws,
                             args.shared_random, args.impact_poses)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(QuietHandler, directory=served)) as server:
            thread = Thread(target=server.serve_forever, daemon=True)
            thread.start()
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                                                         args=["--mute-audio"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.goto(f"http://127.0.0.1:{server.server_port}/")
                    page.evaluate("window.loadPromise")
                    page.wait_for_function("ticks => window.stageTrace.findLast(row => row[0] === 0)?.[1] > ticks",
                                           arg=args.ticks, timeout=max(30000, args.ticks * 50))
                    rows = page.evaluate("ticks => window.stageTrace.filter(row => row[1] <= ticks)", args.ticks)
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                thread.join()
    observed = [row[1] for row in rows if row[0] == 0]
    fields = FIELDS | STAR_FIELDS if args.shared_random else FIELDS.copy()
    if args.shared_random:
        fields[12] += CONTACT_BOUNDS
    if args.impact_poses:
        fields[19] = IMPACT_FIELDS
    if observed != list(range(1, args.ticks + 1)) or {row[0] for row in rows} != set(fields):
        raise ValueError(f"Incomplete Ruffle title motion capture: first rows {rows[:5]}")
    if args.impact_poses:
        impacts = [row for row in rows if row[0] == 19]
        if [row[1] for row in impacts] != observed or any(len(row) != 3 + 4 * row[2] for row in impacts):
            raise ValueError("Incomplete Ruffle impact pose capture")
    ruffle_version = json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"]
    fixture = {"source_sha256": source_digest, "ruffle": ruffle_version,
               "browser": browser_version, "root_tag_changes": changes, "fields": fields, "trace": rows}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(rows)} title observations through tick {args.ticks}.")


if __name__ == "__main__":
    main()
