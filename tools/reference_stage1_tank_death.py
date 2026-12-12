"""Capture the first Mildew Forest tank's weapon kill, award, and wreck lifetime."""

import argparse
import hashlib
import json
from functools import partial
from http.server import ThreadingHTTPServer
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
from threading import Thread

from playwright.sync_api import sync_playwright

import reference_stage1 as base
from reference_stage1_tank_aim import OBSERVER, OPENING_X, SCRIPTS, replace_once


TANK = -1000
FIELDS = {
    30: "kind, raw_tick, tank_depth, tank_frame, health_frame, ship_frame, hp_before, hp_after, score_before, score_after, vulcan, pause",
    31: "kind, raw_tick, tank_depth, phase, tank_frame, health_frame, body_frame, hp, gone, cached_x, cached_y, score, pause, scroll, barrel_frame",
    32: "kind, raw_tick, wreck_depth, raw_x, raw_y, wreck_x, wreck_y, wreck_frame, score_before, score_after, pause, scroll",
    33: "kind, raw_tick, wreck_depth, wreck_frame, x, y_before, y_after, pause, scroll, removes",
    34: "kind, raw_tick, wreck_depth, scroll_before, scroll_after",
    35: "kind, raw_tick, wreck_depth, child_symbol, frame_before, frame_after, pause, scroll",
    36: "kind, observer_tick, wreck_depth, wreck_y, child94_frame, child92_frame, tank_frame, health_frame, body_frame, barrel_frame, pause, scroll",
}


def instrument(source, target, ffdec, directory):
    scripts = directory / "export/scripts"

    def save(filename, action):
        destination = scripts / filename
        destination.parent.mkdir(parents=True, exist_ok=True)
        destination.write_text(action, encoding="utf-8")

    root = OBSERVER.read_text(encoding="utf-8")
    save("frame_369/DoAction.as", replace_once(root, "   this.tick++;", """
   var observedInput = mask + 64 * Key.isDown(32) + 128 * Key.isDown(119);
   if(this.observedInput != observedInput || this.observedPause != g.pause || this.observedScroll != g.scroll)
   {
      this.observedInput = observedInput;
      this.observedPause = g.pause;
      this.observedScroll = g.scroll;
      this.emit(37, 0, [observedInput, g.pause, g.scroll]);
   }
   if(this.wreckDepth != undefined && this.tick < this.wreckBirth + 100)
   {
      var observedTank = this.tankActor;
      this.emit(36, this.wreckDepth, [this.tankWreck._y, this.wreck94._currentframe, this.wreck92._currentframe,
         observedTank._currentframe, observedTank.fly._currentframe, observedTank.fly.fly._currentframe,
         observedTank.fly.fly.fly.fly._currentframe, g.pause, g.scroll]);
   }
   if(this.wreckDepth != undefined && Key.isDown(119) && !this.scrollOverridden)
   {
      this.scrollOverridden = true;
      this.previousScroll = g.scroll;
      g.scroll = 0;
      this.emit(34, this.wreckDepth, [this.previousScroll, g.scroll]);
   }
   if(this.scrollOverridden && !Key.isDown(119))
   {
      this.scrollOverridden = false;
      var stoppedScroll = g.scroll;
      g.scroll = this.previousScroll;
      this.emit(34, this.wreckDepth, [stoppedScroll, g.scroll]);
   }
   this.tick++;"""))

    for symbol, depths in (("169_fly", (1, 2, 3)), ("191_satellite1", (0,)), ("190_satellite", (-1,))):
        filename = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SCRIPTS / filename).read_text(encoding="utf-8")
        roll = "_X = random(201) + 50;"
        anchors = "\n".join(f"   if(getDepth() == {depth}) _X = {OPENING_X[depth]};" for depth in depths)
        save(filename, replace_once(action, roll, f"{roll}\nif(_root._currentframe == 369)\n{{\n{anchors}\n}}"))

    detector = "DefineSprite_12/frame_1/DoAction.as"
    action = (SCRIPTS / detector).read_text(encoding="utf-8")
    parent = "   var _loc2_ = _parent;"
    action = replace_once(action, parent, parent + """
   var killTank = _loc2_._parent._parent;
   var killHP = _loc2_._parent.hp;
   var killScore = _loc1_.score;""")
    activity = action.rfind("\n};")
    if activity < 0:
        raise ValueError("Could not find the tank detector callback end")
    save(detector, action[:activity] + f"""
   if(_root._currentframe == 369 && killTank.getDepth() == {TANK} && killHP != _loc2_._parent.hp)
   {{
      _root.__combatObserver.emit(30, killTank.getDepth(), [killTank._currentframe, _loc2_._parent._currentframe,
         _loc1_.plane._currentframe, killHP, _loc2_._parent.hp, killScore, _loc1_.score, _loc1_.gvc, _loc1_.pause]);
   }}""" + action[activity:])

    def phase(action, code, actor, health):
        return f"""
if(_root._currentframe == 369 && {actor}.getDepth() == {TANK})
{{
   var killActor = {actor};
   var killHealth = {health};
   _root.__combatObserver.tankActor = killActor;
   _root.__combatObserver.emit(31, killActor.getDepth(), [{code}, killActor._currentframe,
      killHealth._currentframe, killHealth.fly._currentframe, killHealth.hp, killActor.gone,
      killActor.xp, killActor.yp, _root.score, _root.pause, _root.scroll, killHealth.fly.fly.fly._currentframe]);
}}
""" + action

    for frame in (2, 4, 6, 7, 11):
        filename = f"DefineSprite_197/frame_{frame}/DoAction.as"
        action = phase((SCRIPTS / filename).read_text(encoding="utf-8"), frame, "_parent", "this")
        if frame == 6:
            attach = '_root.debris.attachMovie("tankdead","debris" + _root.id,_root.id,initObject);'
            action = replace_once(action, attach, f"""
var killObserve = _root._currentframe == 369 && _parent.getDepth() == {TANK};
var killWreckScore = _root.score;
if(killObserve)
{{
   _root.__combatObserver.wreckDepth = _root.id;
   _root.__combatObserver.wreckBirth = _root.__combatObserver.tick;
}}
{attach}""") + """
if(killObserve)
{
   var killWreck = _root.debris["debris" + _root.id];
   _root.__combatObserver.tankWreck = killWreck;
   _root.__combatObserver.emit(32, killWreck.getDepth(), [initObject._x, initObject._y,
      killWreck._x, killWreck._y, killWreck._currentframe, killWreckScore, _root.score, _root.pause, _root.scroll]);
}"""
            action += phase("", 106, "_parent", "this")
        elif frame == 7:
            action += phase("", 107, "_parent", "this")
        save(filename, action)

    removal = "DefineSprite_198_tank/frame_182/DoAction.as"
    save(removal, phase((SCRIPTS / removal).read_text(encoding="utf-8"), 182, "this", "fly"))

    wreck = "DefineSprite_95_tankdead/frame_1/DoAction.as"
    action = (SCRIPTS / wreck).read_text(encoding="utf-8")
    gate = "   if(_root.pause == 0 && _root.scroll == 1)"
    action = replace_once(action, gate, "   var wreckBefore = _Y;\n" + gate)
    removal = "   if(_Y >= 372)"
    save(wreck, replace_once(action, removal, """
   if(_root._currentframe == 369 && getDepth() == _root.__combatObserver.wreckDepth)
   {
      _root.__combatObserver.emit(33, getDepth(), [_currentframe, _X, wreckBefore, _Y,
         _root.pause, _root.scroll, Number(_Y >= 372)]);
   }
""" + removal))

    for symbol, wrap, owner in ((94, 31, "_parent"), (92, 13, "_parent._parent")):
        marker = f"""
   var wreckObserver = _root.__combatObserver;
   var wreckDepth = {owner}.getDepth();
   if(_root._currentframe == 369 && wreckDepth == wreckObserver.wreckDepth
      && wreckObserver.tick < wreckObserver.wreckBirth + 100)
   {{
      wreckObserver.emit(35, wreckDepth, [{symbol}, wreckFrameBefore, _currentframe, _root.pause, _root.scroll]);
   }}"""
        first = f"DefineSprite_{symbol}/frame_1/DoAction.as"
        action = (SCRIPTS / first).read_text(encoding="utf-8")
        action = f"""
if(_root._currentframe == 369 && {owner}.getDepth() == _root.__combatObserver.wreckDepth)
{{
   _root.__combatObserver.wreck{symbol} = this;
}}
""" + action
        action = replace_once(action, "   if(_root.pause == 0)", "   var wreckFrameBefore = _currentframe;\n   if(_root.pause == 0)")
        save(first, replace_once(action, "\n};", marker + "\n};"))
        jump = f"DefineSprite_{symbol}/frame_{wrap}/DoAction.as"
        save(jump, "var wreckFrameBefore = _currentframe;\n" + (SCRIPTS / jump).read_text(encoding="utf-8") + marker)

    subprocess.run(["java", "-jar", ffdec.resolve(), "-importScript", source.resolve(), target, scripts.parent], check=True)
    header, original = base.root_tags(source)
    final_header, modified = base.root_tags(target)
    changes = [(frame, tag, struct.unpack_from("<H", data)[0] if tag == 39 else None)
               for (frame, tag, data), after in zip(original, modified, strict=True)
               if (frame, tag, data) != after]
    if header != final_header or (369, 12, None) not in changes or len(changes) != 10 \
            or {symbol for _, tag, symbol in changes if tag == 39} != {12, 92, 94, 95, 169, 190, 191, 197, 198}:
        raise ValueError(f"Unexpected root tags changed by the tank death probe: {changes}")
    return changes


def state_tick(page):
    return page.evaluate("window.stageTrace.findLast(row => row[0] === 0)[1]")


def capture(page):
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(900)
    page.mouse.click(300, 590)
    page.wait_for_timeout(10300)
    base.tap_key(page, "Enter")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= 218")
    page.keyboard.down("z")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= 798", timeout=45000)
    base.wait_on_key(page, "ArrowRight", "row[0] === 0 && row[5] >= 234")
    base.wait_for_state(page, "row[0] === 32", timeout=8000)
    page.keyboard.up("z")

    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=state_tick(page) + 12)
    base.wait_on_key(page, "Space", "row[0] === 0 && row[13] === 1")
    paused = state_tick(page)
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=paused + 16)
    base.wait_for_state(page, "row[0] === 0 && row[1] > arg && row[13] === 1", arg=paused)
    page.keyboard.down("Space")
    base.wait_for_state(page, "row[0] === 0 && row[1] > arg && row[13] === 0", arg=paused)
    page.keyboard.up("Space")

    page.keyboard.down("F8")
    base.wait_for_state(page, "row[0] === 34 && row[4] === 0")
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=state_tick(page) + 12)
    page.keyboard.up("F8")
    base.wait_for_state(page, "row[0] === 33 && row[9] === 1", timeout=20000)
    base.wait_for_state(page, "row[0] === 0 && row[1] >= arg", arg=state_tick(page) + 3)
    return page.evaluate("window.stageTrace")


def summarize(rows):
    trace = [row for row in rows if row[0] in FIELDS]
    lethal = next(row for row in trace if row[0] == 30 and row[6] > 0 >= row[7])
    award = next(row for row in trace if row[0] == 32)
    removal = next(row for row in trace if row[0] == 31 and row[3] == 182)
    motion = [row for row in trace if row[0] == 33]
    steps = [row for row in motion if row[7:9] == [0, 1]]
    pauses = [row for row in motion if row[7] == 1]
    stops = [row for row in motion if row[7:9] == [0, 0]]
    if lethal[5] != 3 or lethal[10] != 1 or not lethal[1] <= award[1] < removal[1] \
            or award[9] - award[8] != 240 or not pauses or not stops or not motion[-1][9]:
        raise ValueError("The capture did not exercise the ordinary weapon kill, award, pause, scroll stop and wreck removal")
    if any(row[5] != row[6] for row in pauses + stops) or any(not 0.79 < row[6] - row[5] < 0.85 for row in steps):
        raise ValueError("Unexpected wreck displacement")
    loops = {(row[3], row[4], row[5]) for row in trace if row[0] == 35}
    if not {(94, 31, 5), (92, 13, 12)} <= loops:
        raise ValueError("The wreck child timelines did not capture their original loop transitions")
    published = next(row for row in trace if row[:2] == [36, award[1]])
    if None in published[3:10]:
        raise ValueError(f"Missing first published wreck or tank pose: {published}")
    states = {row[1]: row for row in rows if row[0] == 0}
    inputs = [[row[1], *row[3:]] for row in rows if row[0] == 37]
    if not inputs or inputs[0][0] != 0:
        raise ValueError("The input change log must start at observer tick zero")
    around_death = [[t, *states[t][3:10], states[t][10], states[t][13], states[t][14]]
                    for t in range(lethal[1] - 2, removal[1] + 3)]
    return trace, around_death, inputs, max(states)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=base.ROOT / "r.swf")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--ruffle-dir", type=Path, required=True)
    parser.add_argument("--chrome", type=Path)
    parser.add_argument("--scratch-root", type=Path, default=Path("D:/RaidenX-reference"))
    parser.add_argument("--output", type=Path,
                        default=base.ROOT / "reverse_engineering/reference/stage1-combat/tank-death.json")
    args = parser.parse_args()
    args.scratch_root.mkdir(parents=True, exist_ok=True)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage1-tank-death-", dir=args.scratch_root) as name:
        directory = Path(name)
        served = directory / "served"
        served.mkdir()
        changes = instrument(args.swf, served / "reference.swf", args.ffdec_jar, directory)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(base.HTML, encoding="utf-8")
        with ThreadingHTTPServer(("127.0.0.1", 0), partial(base.QuietHandler, directory=served)) as server:
            worker = Thread(target=server.serve_forever, daemon=True)
            worker.start()
            origin = f"http://127.0.0.1:{server.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"])
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    page.goto(origin)
                    trace, states, inputs, last_tick = summarize(capture(page))
                    browser_version = browser.version
                    browser.close()
            finally:
                server.shutdown()
                worker.join()
    fixture = {"source_sha256": hashlib.sha256(args.swf.read_bytes()).hexdigest(),
               "browser": browser_version,
               "ruffle": json.loads((args.ruffle_dir / "package.json").read_text(encoding="utf-8"))["version"],
               "root_tag_changes": changes, "opening_actor_x": OPENING_X, "wreck_symbol": 95, "health_f6_sound": 147,
               "state_fields": "observer_tick, wave, input_mask, ship_x, ship_y, score, bombs, credits, ship_frame, pause, background_y",
               "states": states, "input_fields": "first_observer_tick, input_mask, pause, scroll",
               "input_changes": inputs, "last_observer_tick": last_tick,
               "row_fields": FIELDS, "trace": trace}
    args.output.parent.mkdir(parents=True, exist_ok=True)
    args.output.write_text(json.dumps(fixture, separators=(",", ":")) + "\n", encoding="utf-8")
    print(f"Captured {len(trace)} original tank and wreck callbacks in {args.output}")


if __name__ == "__main__":
    main()
