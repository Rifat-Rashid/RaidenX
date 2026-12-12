"""Capture repeatable evidence from the local RaidenX SWF using Ruffle Web."""

import argparse
from functools import partial
import hashlib
from http.server import SimpleHTTPRequestHandler, ThreadingHTTPServer
import json
from pathlib import Path
import shutil
import struct
import subprocess
import tempfile
from threading import Thread
import zlib

from playwright.sync_api import TimeoutError as PlaywrightTimeout, sync_playwright


ROOT = Path(__file__).resolve().parent.parent
PROBE = Path(__file__).with_name("reference_stage1_probe.as")
TRACE_FIELDS = (
    "tick", "root_frame", "wave_frame", "launcher_frame", "steering", "pause",
    "ship_x", "ship_y", "background_y", "bombs", "score", "credits", "enemy_id",
    "input_mask", "volley1_frame", "volley2_frame", "volley3_frame",
    "first_fly_x", "first_fly_y", "first_fly_hit_x", "first_fly_hit_y",
    "first_fly_child_frame", "first_fly_gone",
    "level", "stage_clear_screen_frame", "difficulty",
    "background_frame", "factory_interior_frame", "factory_takeoff_frame",
    "boss5a_frame", "boss5b_frame", "boss5c_frame", "boss5a_y", "boss5b_y", "boss5c_y",
    "boss5a_hp", "boss5b_hp", "boss5c_hp", "factory_boss_dead", "takeoff_audio_ms",
    "takeoff_audio_duration_ms", "scroll_enabled", "galaxy_background_frame", "seek_code", "factory_origin_reset",
    "mission", "ending_frame", "ending_bonus_added", "ending_menu_frame", "stage_audio_ms", "stage_audio_duration_ms",
    "boss7_hp", "boss7_y", "boss7_gone", "boss8a_hp", "boss8b_hp", "boss8c_hp", "boss8a_dead",
    "vulcan_power", "laser_power", "plasma_power", "nuclear_power", "homing_power", "bombs_used", "items_collected",
)
HTML = """<!doctype html><meta charset="utf-8">
<style>html,body{margin:0;background:black}ruffle-player{display:block;width:600px;height:700px}</style>
<script>
window.RufflePlayer = {config: {autoplay: 'on', unmuteOverlay: 'hidden',
  allowNetworking: 'none', allowScriptAccess: false, openUrlMode: 'deny'}};
</script>
<script src="/ruffle/ruffle.js"></script>
<body><script>
const player = window.RufflePlayer.newest().createPlayer();
document.body.appendChild(player);
window.stageTrace = [];
window.loadPromise = player.load('/reference.swf').then(() => {
  player.traceObserver = (text) => {
    if (text.startsWith('RAIDENX_PROBE,')) {
      window.stageTrace.push(text.split(',').slice(1).map(value => {
        const parsed = Number(value);
        return value === '' || !Number.isFinite(parsed) ? null : parsed;
      }));
    }
  };
});
</script>
"""


class QuietHandler(SimpleHTTPRequestHandler):
    def log_message(self, format, *args):
        pass


def arguments():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--swf", type=Path, default=ROOT / "r.swf")
    parser.add_argument("--ruffle-dir", type=Path, required=True,
                        help="Directory with ruffle.js, its JS chunks and WASM files")
    parser.add_argument("--ffdec-jar", type=Path, required=True)
    parser.add_argument("--chrome", type=Path,
                        help="Playwright uses its own Chromium when this option is omitted")
    parser.add_argument("--output", type=Path,
                        default=ROOT / "reverse_engineering" / "reference" / "stage1-replay")
    parser.add_argument("--observe-respawn", action="store_true",
                        help="Stay idle after the first tank until the ship loses a credit and returns")
    parser.add_argument("--observe-pause", action="store_true",
                        help="Pause and resume after moving, before the bomb checkpoint")
    stage2 = parser.add_mutually_exclusive_group()
    stage2.add_argument("--stage2-transition", action="store_true",
                        help="Seek to the authored Stage 1 results to observe the real Stage 2 transition")
    stage2.add_argument("--stage3-transition", action="store_true",
                        help="Seek to the authored Stage 1 and 2 results to observe Stage 3")
    stage2.add_argument("--later-stage", type=int, choices=(5, 6, 7, 8),
                        help="Observe a later stage and its original results path")
    parser.add_argument("--factory-exit-only", action="store_true",
                        help="With --later-stage 6, seek past factory combat to inspect Continue and takeoff")
    parser.add_argument("--finale-openings-only", action="store_true",
                        help="With --later-stage 7 or 8, inspect the openings and seek past Dread Battleship combat")
    stage2.add_argument("--stage2-save-roundtrip", action="store_true",
                        help="Save from the authored Stage 1 results, reload, and use the original Load Game")
    stage2.add_argument("--natural-stage2", action="store_true",
                        help="Play Stage 1 using the original controls and wait for the results")
    parser.add_argument("--easy", action="store_true",
                        help="Use the original settings screen to select Easy before starting")
    options = parser.parse_args()
    if options.easy and not options.natural_stage2:
        parser.error("--easy applies to --natural-stage2")
    if options.factory_exit_only and options.later_stage != 6:
        parser.error("--factory-exit-only requires --later-stage 6")
    if options.finale_openings_only and options.later_stage not in (7, 8):
        parser.error("--finale-openings-only requires --later-stage 7 or 8")
    return options


def instrument_swf(source, target, ffdec_jar, directory, seek_stage2=False, seek_stage3=False,
                   seek_later_stages=False, seek_factory_clear=False, seek_final_stages=False,
                   seek_final_openings=False):
    export = directory / "probe-export"
    action = export / "scripts" / "frame_369" / "DoAction.as"
    action.parent.mkdir(parents=True)
    probe = PROBE.read_text(encoding="utf-8")
    if seek_stage2:
        probe = probe.replace("probe.seekStage2 = false;", "probe.seekStage2 = true;", 1)
    if seek_stage3:
        probe = probe.replace("probe.seekStage3 = false;", "probe.seekStage3 = true;", 1)
    if seek_later_stages:
        probe = probe.replace("probe.seekLaterStages = false;", "probe.seekLaterStages = true;", 1)
    if seek_factory_clear:
        probe = probe.replace("probe.seekFactoryClear = false;", "probe.seekFactoryClear = true;", 1)
    if seek_final_stages:
        probe = probe.replace("probe.seekFinalStages = false;", "probe.seekFinalStages = true;", 1)
    if seek_final_openings:
        probe = probe.replace("probe.seekFinalOpenings = false;", "probe.seekFinalOpenings = true;", 1)
    action.write_text(probe, encoding="utf-8")
    subprocess.run(
        ["java", "-jar", ffdec_jar.resolve(), "-importScript", source.resolve(), target, export],
        check=True,
    )
    original_header, original_tags = root_tags(source)
    probed_header, probed_tags = root_tags(target)
    if original_header != probed_header or len(original_tags) != len(probed_tags):
        raise RuntimeError("The instrumented copy changed the SWF header or tag count")
    changes = [(before, after) for before, after in zip(original_tags, probed_tags)
               if before != after]
    if len(changes) != 1:
        raise RuntimeError("Expected one changed SWF tag for the Stage 1 probe")
    before, after = changes[0]
    if before[:2] != (369, 12) or after[:2] != (369, 12) or b"RAIDENX_PROBE" not in after[2]:
        raise RuntimeError("The changed tag is not the Stage 1 root frame action")


def root_tags(path):
    swf = path.read_bytes()
    if swf.startswith(b"CWS"):
        body = zlib.decompress(swf[8:])
    elif swf.startswith(b"FWS"):
        body = swf[8:]
    else:
        raise ValueError(f"Expected a zlib-compressed or uncompressed SWF: {path}")
    rect_bits = 5 + (body[0] >> 3) * 4
    offset = (rect_bits + 7) // 8 + 4
    header = swf[3:4] + body[:offset]
    frame = 1
    tags = []
    while offset < len(body):
        tag, length = divmod(struct.unpack_from("<H", body, offset)[0], 64)
        offset += 2
        if length == 63:
            length = struct.unpack_from("<I", body, offset)[0]
            offset += 4
        tags.append((frame, tag, body[offset:offset + length]))
        offset += length
        if tag == 1:  # ShowFrame
            frame += 1
    return header, tags


def wait_for_state(page, expression, arg=None, timeout=12000):
    predicate = "() => window.stageTrace.some(row => " + expression + ")"
    if arg is not None:
        predicate = "(arg) => window.stageTrace.some(row => " + expression + ")"
    page.wait_for_function(predicate, arg=arg, timeout=timeout)


def latest_tick(page):
    return page.evaluate("window.stageTrace.at(-1)[0]")


def tap_key(page, key):
    page.keyboard.down(key)
    page.wait_for_timeout(120)
    page.keyboard.up(key)


def wait_on_key(page, key, expression, timeout=12000):
    page.keyboard.down(key)
    try:
        wait_for_state(page, expression, timeout=timeout)
    finally:
        page.keyboard.up(key)


def field(name):
    return f"row[{TRACE_FIELDS.index(name)}]"


def last_value(page, name):
    return page.evaluate("index => window.stageTrace.at(-1)[index]", TRACE_FIELDS.index(name))


def wait_for_wave_or_game_over(page, output, wave, timeout):
    reached = f"row[1] === 369 && row[2] >= {wave}"
    wait_for_state(page, f"({reached}) || row[1] === 396", timeout=timeout)
    if page.evaluate(f"window.stageTrace.some(row => {reached})"):
        return True
    page.screenshot(path=output / "game-over.png")
    return False


def capture_continuation(page, output, root_frame, next_root_frame,
                         result_prefix, next_prefix, capture_wave=True):
    results_frame = TRACE_FIELDS.index("stage_clear_screen_frame")
    wait_for_state(page, f"row[1] === {root_frame} && row[{results_frame}] === 228",
                   timeout=22000)
    page.wait_for_timeout(450)
    page.screenshot(path=output / f"{result_prefix}.png")
    tap_key(page, "ArrowRight")
    page.wait_for_timeout(160)
    page.screenshot(path=output / f"{result_prefix}-continue.png")
    tap_key(page, "Enter")
    wait_for_state(page, f"row[1] === {next_root_frame}", timeout=12000)
    page.screenshot(path=output / f"{next_prefix}-start.png")
    if capture_wave:
        wait_for_state(page, f"row[1] === {next_root_frame} && row[2] >= 5")
        page.screenshot(path=output / f"{next_prefix}-wave.png")


def capture_save_roundtrip(page, output):
    results_frame = TRACE_FIELDS.index("stage_clear_screen_frame")
    wait_for_state(page, f"row[1] === 369 && row[{results_frame}] === 228", timeout=22000)
    page.wait_for_timeout(450)
    page.screenshot(path=output / "stage-clear.png")
    tap_key(page, "Enter")
    page.wait_for_timeout(240)
    page.screenshot(path=output / "save-slots.png")
    tap_key(page, "Enter")
    page.wait_for_timeout(240)
    page.screenshot(path=output / "save-name.png")
    for key in ("q", "a", "1"):
        tap_key(page, key)
        page.wait_for_timeout(80)
    page.screenshot(path=output / "save-entered-name.png")
    tap_key(page, "Enter")
    page.wait_for_timeout(320)
    page.screenshot(path=output / "after-save.png")
    tap_key(page, "Enter")
    wait_for_state(page, "row[1] === 372", timeout=12000)
    page.screenshot(path=output / "stage2-after-save.png")
    previous_trace = page.evaluate("window.stageTrace")
    page.reload()
    enter_main_menu(page, output, "title-after-reload", "menu-after-reload")
    tap_key(page, "ArrowDown")
    page.wait_for_timeout(180)
    tap_key(page, "Enter")
    page.wait_for_timeout(190)
    page.screenshot(path=output / "load-slots-after-reload.png")
    tap_key(page, "Enter")
    page.wait_for_timeout(900)
    page.screenshot(path=output / "load-doors.png")
    page.wait_for_timeout(1850)
    page.screenshot(path=output / "stage2-after-load.png")
    page.evaluate("records => window.stageTrace = records", previous_trace)


def enter_main_menu(page, output, title="title", menu="main-menu"):
    page.evaluate("window.loadPromise")
    page.wait_for_timeout(850)
    page.screenshot(path=output / f"{title}.png")
    page.mouse.click(300, 590)
    # The sponsor and developer intro precedes the keyboard-driven main menu.
    page.wait_for_timeout(10300)
    page.screenshot(path=output / f"{menu}.png")


def capture_later_stages(page, output, later_stage, factory_exit_only):
    wait_on_key(page, "F8", "row[1] === 375 && row[2] === 153")
    capture_continuation(page, output, 375, 378, "stage3-clear", "golden-desert", capture_wave=False)
    wait_on_key(page, "F8", "row[1] === 378 && row[2] === 122")
    capture_continuation(page, output, 378, 381, "stage4-clear", "nuclear-factory", capture_wave=False)
    wait_for_state(page, "row[1] === 381 && row[2] >= 6")
    page.screenshot(path=output / "nuclear-factory-wave.png")
    if factory_exit_only:
        wait_on_key(page, "n", f"{field('seek_code')} === 9")
        capture_factory_exit(page, output)
        return
    wait_on_key(page, "F9", f"row[1] === 381 && row[2] === 201 && {field('boss5a_hp')} > 0")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 40)
    page.screenshot(path=output / "factory-boss-entrance.png")
    wait_on_key(page, "F10", f"{field('seek_code')} === 4")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 6)
    page.screenshot(path=output / "factory-interior.png")
    wait_for_state(page, f"row[1] === 381 && {field('boss5a_y')} >= 120", timeout=15000)
    page.screenshot(path=output / "factory-boss-takeoff.png")
    if later_stage == 5:
        return

    wait_on_key(page, "j", f"{field('seek_code')} === 5")
    wait_for_state(page, f"row[1] === 381 && {field('boss5b_hp')} > 0", timeout=15000)
    page.screenshot(path=output / "factory-boss-second.png")
    wait_on_key(page, "k", f"{field('seek_code')} === 6")
    wait_for_state(page, f"row[1] === 381 && {field('boss5c_hp')} > 0", timeout=28000)
    page.screenshot(path=output / "factory-boss-final.png")
    wait_on_key(page, "l", f"{field('seek_code')} === 7")
    wait_for_state(page, f"row[1] === 381 && {field('factory_boss_dead')} === 1")
    page.screenshot(path=output / "factory-boss-defeated.png")
    wait_for_state(page, "row[1] === 381 && (row[2] >= 202 || row[8] > 350)", timeout=22000)
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 25)
    if last_value(page, "wave_frame") == 201:
        page.screenshot(path=output / "factory-exit-gate.png")
        wait_on_key(page, "m", f"{field('seek_code')} === 8 || row[1] === 381 && row[2] >= 202")
        wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 25)
        if last_value(page, "wave_frame") == 201:
            wait_on_key(page, "n", f"{field('seek_code')} === 9")
    capture_factory_exit(page, output)


def capture_factory_exit(page, output):
    wait_for_state(page, f"row[1] === 381 && {field('stage_clear_screen_frame')} === 228", timeout=35000)
    page.screenshot(path=output / "stage5-clear.png")
    tap_key(page, "ArrowRight")
    page.wait_for_timeout(160)
    page.screenshot(path=output / "stage5-clear-continue.png")
    tap_key(page, "Enter")
    for animation_frame, image_name in ((385, "factory-launch"), (720, "factory-ascent"), (1400, "factory-space")):
        wait_for_state(page, f"row[1] === 381 && {field('factory_takeoff_frame')} >= {animation_frame}", timeout=36000)
        page.screenshot(path=output / f"{image_name}.png")
    wait_for_state(page, "row[1] === 384", timeout=18000)
    page.screenshot(path=output / "asteroid-belt-start.png")
    wait_for_state(page, "row[1] === 384 && row[2] >= 6", timeout=20000)
    page.screenshot(path=output / "asteroid-belt-wave.png")


def wait_for_results_or_seek(page, output, root, fallback_key, fallback_code):
    results = f"row[1] === {root} && {field('stage_clear_screen_frame')} === 228"
    try:
        wait_for_state(page, results, timeout=22000)
    except PlaywrightTimeout:
        page.screenshot(path=output / f"late-exit-gate-{root}.png")
        wait_on_key(page, fallback_key, f"{field('seek_code')} === {fallback_code} || ({results})")


def capture_campaign_finale(page, output, later_stage, openings_only):
    wait_on_key(page, "h", "row[1] === 384")
    wait_for_state(page, "row[1] === 384 && row[4] === 1")
    wait_on_key(page, "b", "row[1] === 384 && row[2] === 199")
    capture_continuation(page, output, 384, 387, "stage6-clear", "dread-battleship", capture_wave=False)
    wait_for_state(page, "row[1] === 387 && row[2] >= 6", timeout=18000)
    page.screenshot(path=output / "dread-battleship-wave.png")
    if openings_only:
        if later_stage == 7:
            return
        wait_on_key(page, "g", "row[1] === 387 && row[2] === 95")
    else:
        wait_on_key(page, "v", f"row[1] === 387 && {field('boss7_hp')} > 0")
        wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 90)
        page.screenshot(path=output / "battleship-boss.png")
        wait_on_key(page, "c", f"{field('seek_code')} === 13")
        wait_for_state(page, f"row[1] === 387 && (row[2] >= 93 || {field('boss7_gone')} === 1)")
        page.screenshot(path=output / "battleship-boss-defeated.png")
        wait_for_results_or_seek(page, output, 387, "g", 14)
        if later_stage == 7:
            page.screenshot(path=output / "stage7-clear.png")
            return

    capture_continuation(page, output, 387, 390, "stage7-clear", "raiden-hq", capture_wave=False)
    wait_for_state(page, "row[1] === 390 && row[2] >= 6")
    page.screenshot(path=output / "raiden-hq-wave.png")
    if openings_only:
        return

    wait_on_key(page, "v", f"row[1] === 390 && {field('boss8a_hp')} > 0")
    wait_for_state(page, f"row[1] === 390 && row[2] === 188 && {field('scroll_enabled')} === 0")
    page.screenshot(path=output / "hq-boss-first.png")
    wait_on_key(page, "j", f"{field('seek_code')} === 16")
    wait_for_state(page, f"row[1] === 390 && {field('boss8b_hp')} > 0")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 30)
    page.screenshot(path=output / "hq-boss-second.png")
    wait_on_key(page, "k", f"{field('seek_code')} === 17")
    wait_for_state(page, f"row[1] === 390 && {field('boss8c_hp')} > 0")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 30)
    page.screenshot(path=output / "hq-boss-final.png")
    wait_on_key(page, "l", f"{field('seek_code')} === 18")
    wait_for_state(page, f"row[1] === 390 && {field('factory_boss_dead')} === 1")
    page.screenshot(path=output / "hq-boss-defeated.png")
    wait_for_results_or_seek(page, output, 390, "n", 19)
    capture_continuation(page, output, 390, 393, "stage8-clear", "ending", capture_wave=False)

    wait_for_state(page, f"row[1] === 393 && {field('ending_bonus_added')} === 1", timeout=30000)
    page.screenshot(path=output / "ending-bonus.png")
    wait_for_state(page, f"row[1] === 393 && {field('ending_frame')} === 1428", timeout=50000)
    page.screenshot(path=output / "ending-menu.png")
    for _ in range(4):
        tap_key(page, "ArrowDown")
        page.wait_for_timeout(140)
    page.screenshot(path=output / "ending-continue.png")
    page.keyboard.down("Enter")
    page.wait_for_timeout(400)
    try:
        if last_value(page, "root_frame") != 393 or last_value(page, "mission") != 1:
            raise ValueError("The ending changed missions before the Enter key was released")
        page.screenshot(path=output / "ending-continue-held.png")
    finally:
        page.keyboard.up("Enter")
    wait_for_state(page, f"row[1] === 369 && {field('mission')} === 2")
    page.screenshot(path=output / "mission-two-start.png")


def capture_stage(page, output, observe_respawn, observe_pause, seek_stage2, seek_stage3,
                  natural_stage2, easy, save_roundtrip, later_stage=None, factory_exit_only=False,
                  finale_openings_only=False):
    enter_main_menu(page, output)
    if easy:
        settings_keys = ("ArrowDown", "ArrowDown", "Enter", "ArrowDown", "Enter", "ArrowUp")
        for key in settings_keys:
            tap_key(page, key)
            page.wait_for_timeout(130)
        page.screenshot(path=output / "easy-selected.png")
        for key in ("Enter", "ArrowRight", "ArrowDown", "Enter", "ArrowUp", "ArrowUp"):
            tap_key(page, key)
            page.wait_for_timeout(130)
    page.keyboard.down("Enter")
    page.wait_for_timeout(100)
    page.keyboard.up("Enter")
    wait_for_state(page, "row[1] === 369")
    page.screenshot(path=output / "stage-intro.png")
    if later_stage in (7, 8):
        capture_campaign_finale(page, output, later_stage, finale_openings_only)
        return
    if easy:
        difficulty = TRACE_FIELDS.index("difficulty")
        if not page.evaluate(f"window.stageTrace.at(-1)[{difficulty}] === 0.5"):
            raise ValueError("The original settings navigation did not select Easy")

    wait_for_state(page, "row[4] === 1")
    page.screenshot(path=output / "launch-unlock.png")
    if seek_stage2:
        page.keyboard.down("F8")
        wait_for_state(page, "row[2] === 115")
        page.keyboard.up("F8")
        if save_roundtrip:
            capture_save_roundtrip(page, output)
            return
        capture_continuation(page, output, 369, 372, "stage-clear", "basalt-city",
                             capture_wave=not seek_stage3)
        if seek_stage3:
            page.keyboard.down("F8")
            wait_for_state(page, "row[1] === 372 && row[2] === 134")
            page.keyboard.up("F8")
            capture_continuation(page, output, 372, 375, "stage2-clear", "rocky-harbour",
                                 capture_wave=later_stage is None)
        if later_stage is not None:
            capture_later_stages(page, output, later_stage, factory_exit_only)
        return
    if natural_stage2:
        page.keyboard.down("z")
        if not wait_for_wave_or_game_over(page, output, 102, 115000):
            return
        page.screenshot(path=output / "stage1-first-boss.png")
        page.keyboard.down("x")
        if not wait_for_wave_or_game_over(page, output, 103, 100000):
            return
        page.keyboard.up("x")
        if not wait_for_wave_or_game_over(page, output, 109, 100000):
            return
        page.screenshot(path=output / "stage1-second-boss.png")
        page.keyboard.down("x")
        if not wait_for_wave_or_game_over(page, output, 110, 100000):
            return
        page.keyboard.up("x")
        if not wait_for_wave_or_game_over(page, output, 115, 100000):
            return
        page.keyboard.up("z")
        capture_continuation(page, output, 369, 372, "stage-clear", "basalt-city")
        return
    page.keyboard.down("z")
    page.keyboard.down("ArrowRight")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 16)
    page.keyboard.up("ArrowRight")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 40)
    page.screenshot(path=output / "move-fire.png")
    if observe_pause:
        page.keyboard.up("z")
        page.keyboard.down("Space")
        wait_for_state(page, "row[5] === 1")
        page.keyboard.up("Space")
        wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 45)
        page.screenshot(path=output / "pause.png")
        page.keyboard.down("Space")
        wait_for_state(page, "row[0] > arg && row[5] === 0", arg=latest_tick(page))
        page.keyboard.up("Space")
        page.keyboard.down("z")

    page.keyboard.down("x")
    wait_for_state(page, "row[9] === 2")
    page.keyboard.up("x")
    wait_for_state(page, "row[0] >= arg", arg=latest_tick(page) + 30)
    page.screenshot(path=output / "bomb.png")
    wait_for_state(page, "row[2] >= 8", timeout=35000)
    page.screenshot(path=output / "first-tank.png")
    page.keyboard.up("z")
    if observe_respawn:
        wait_for_state(page, "row[11] < 15", timeout=110000)
        page.screenshot(path=output / "credit-lost.png")
        wait_for_state(page, "row[4] === 1 && row[11] < 15 && row[9] === 3")
        page.screenshot(path=output / "respawn.png")


def main():
    args = arguments()
    args.output.mkdir(parents=True, exist_ok=True)
    source_sha256 = hashlib.sha256(args.swf.read_bytes()).hexdigest()
    package_json = args.ruffle_dir / "package.json"
    version = json.loads(package_json.read_text(encoding="utf-8"))["version"] if package_json.is_file() else None
    with tempfile.TemporaryDirectory(prefix="raidenx-stage1-") as temp:
        scratch = Path(temp)
        served = scratch / "served"
        served.mkdir()
        seek_later = args.later_stage in (5, 6)
        seek_finale = args.later_stage in (7, 8)
        seek_stage2 = args.stage2_transition or args.stage3_transition or args.stage2_save_roundtrip or seek_later
        seek_stage3 = args.stage3_transition or seek_later
        instrument_swf(args.swf, served / "reference.swf", args.ffdec_jar, scratch,
                       seek_stage2, seek_stage3, seek_later, args.factory_exit_only,
                       seek_finale, args.finale_openings_only)
        shutil.copytree(args.ruffle_dir, served / "ruffle", ignore=shutil.ignore_patterns("*.map"))
        (served / "index.html").write_text(HTML, encoding="utf-8")
        handler = partial(QuietHandler, directory=served)
        with ThreadingHTTPServer(("127.0.0.1", 0), handler) as http:
            server_thread = Thread(target=http.serve_forever, daemon=True)
            server_thread.start()
            origin = f"http://127.0.0.1:{http.server_port}"
            try:
                with sync_playwright() as playwright:
                    browser = playwright.chromium.launch(
                        executable_path=str(args.chrome) if args.chrome else None,
                        args=["--mute-audio", "--autoplay-policy=no-user-gesture-required"],
                    )
                    page = browser.new_page(viewport={"width": 600, "height": 700})
                    page.route("**/*", lambda route: route.continue_()
                               if route.request.url.startswith(origin + "/") else route.abort())
                    try:
                        page.goto(origin)
                        capture_stage(page, args.output, args.observe_respawn, args.observe_pause,
                                      seek_stage2, seek_stage3, args.natural_stage2,
                                      args.easy, args.stage2_save_roundtrip, args.later_stage,
                                      args.factory_exit_only, args.finale_openings_only)
                    except PlaywrightTimeout:
                        page.screenshot(path=args.output / "last-observed-screen.png")
                        raise
                    finally:
                        observed = page.evaluate("window.stageTrace || []")
                        (args.output / "trace.json").write_text(
                            json.dumps({
                                "source_sha256": source_sha256,
                                "ruffle_version": version,
                                "chromium_version": browser.version,
                                "trace_fields": TRACE_FIELDS,
                                "trace": observed,
                            }, separators=(",", ":")) + "\n", encoding="utf-8",
                        )
                        browser.close()
            finally:
                http.shutdown()
                server_thread.join()
    print(f"Captured {len(observed)} ticks in {args.output}")


if __name__ == "__main__":
    main()
