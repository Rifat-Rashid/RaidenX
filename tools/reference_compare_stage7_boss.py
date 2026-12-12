"""Compare the native Dread Battleship encounter to its FFDec and Ruffle captures."""

import argparse
import hashlib
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage2_boss import fixture_rows, unique
from reference_compare_stage3_boss import near, same_angle
from reference_compare_stage5_boss import Comparison, close_coordinates, load_reference
from reference_compare_stage6_boss import compare_attacks, compare_defeat, native_replay, nested_events


REFERENCE = ROOT / "reverse_engineering/reference/stage7-boss"
CAMPAIGN_REFERENCE = ROOT / "reverse_engineering/reference/stage7-8-finale/trace.json"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageSevenBossReplay.java"
STAGE_Y_SCALE = 0.99531555
ACTOR_FIELDS = ("boss_frame", "age", "x", "y", "visible_x", "visible_y", "xp", "yp", "hp", "hp_frame",
                "detector_parent_frame", "hull_frame", "approach_draw", "aim_left", "aim_right", "turret_rotation",
                "sweep_angle", "right_sweep_angle", "drop_timer", "drop_limit", "weapon", "bomb", "blast", "ram")
STATE_FIELDS = ("wave", "scroll", "background_y", "wave_clock", "wave_delay", "shot_pool", "results_frame", "score",
                "ship_x", "ship_y", "controls", "bombs", "credits")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")


def compare_actors(rows, detectors, native, checks):
    actors = unique(native, "actor")
    bounds = unique(native, "bounds")
    live = {row["tick"]: row for row in rows[1:] if row["gone"] == 0}
    for tick in sorted(live.keys() | actors.keys()):
        source, sample = live.get(tick), actors.get(tick)
        checks.check("Live boss presence", tick, source is not None, sample is not None)
        if source is None or sample is None:
            continue
        actual = dict(zip(ACTOR_FIELDS, sample))
        for label, fields in (
            ("Boss frame and callback age", ("boss_frame", "age")),
            ("HP, health controller and hull phase", ("hp", "hp_frame", "hull_frame")),
            ("Bonus drop clock and threshold", ("drop_timer", "drop_limit")),
        ):
            checks.check(label, tick, tuple(source[field] for field in fields), tuple(actual[field] for field in fields))
        for label, expected, found in (
            ("Outer actor position", (source["x"], source["y"]), (actual["x"], actual["y"])),
            ("Visible hull position", (source["display_x"], source["display_y"] * STAGE_Y_SCALE),
             (actual["visible_x"], actual["visible_y"])),
            ("Cached launch coordinates", (source["xp"], source["yp"]), (actual["xp"], actual["yp"])),
        ):
            checks.check(label, tick, expected, found, close_coordinates(expected, found, 0.055))
        for field in ("aim_left", "aim_right", "turret_rotation", "sweep_angle", "right_sweep_angle"):
            if source.get(field) is not None:
                checks.check("Published aiming angles", (tick, field), source[field], actual[field],
                             same_angle(source[field], actual[field]))
        if source["approach_draw"] is not None:
            checks.check("Latest approach lottery", tick, source["approach_draw"], actual["approach_draw"])

        callbacks = detectors.get(tick, [])
        armed = bool(callbacks)
        gates = tuple(actual[field] for field in ("weapon", "bomb", "blast", "ram"))
        checks.check("Weapon, bomb, ship-blast and ram gates", tick, (armed, armed, armed, armed), gates)
        if len(callbacks) > 1:
            raise ValueError(f"Multiple live boss detectors at source tick {tick}")
        checks.check("Detector parent frame", tick, source["detector_parent_frame"], actual["detector_parent_frame"])
        if callbacks:
            detector, = callbacks
            expected = tuple(detector[field] for field in BOUNDS_FIELDS)
            found = bounds.get(tick)
            checks.check("Stage-axis bounds at the damage callback", tick, expected, found,
                         close_coordinates(expected, found, 0.07))
            if detector["rotation_after"] is not None:
                checks.check("Turret angle from the damage callback", tick, detector["rotation_after"],
                             actual["turret_rotation"], same_angle(detector["rotation_after"], actual["turret_rotation"]))


def compare_flow(rows, native, checks):
    states = {tick: dict(zip(STATE_FIELDS, sample)) for tick, sample in unique(native, "state").items()}
    for source in rows[1:]:
        tick = source["tick"]
        actual = states[tick]
        expected_flow = source["wave"], bool(source["scroll"]), bool(source["controls"]), source["results_frame"] or 0
        actual_flow = actual["wave"], actual["scroll"], actual["controls"], actual["results_frame"]
        checks.check("Wave, scroll, controls and Results", tick, expected_flow, actual_flow)
        checks.check("Backdrop movement and hold", tick, source["background_y"], actual["background_y"],
                     near(source["background_y"], actual["background_y"], 0.07))
        if source["wave_clock"] is not None:
            checks.check("Active wave clock", tick, source["wave_clock"], actual["wave_clock"],
                         near(source["wave_clock"], actual["wave_clock"], 1e-9))
        checks.check("Wave delay", tick, source["wave_delay"], actual["wave_delay"])
        checks.check("Enemy shot pool weight", tick, source["shot_pool"], actual["shot_pool"])
        inventory = ("score", "bombs", "credits")
        checks.check("Score and inventory through Results", tick, tuple(source[field] for field in inventory),
                     tuple(actual[field] for field in inventory))
        expected = source["ship_x"], source["ship_y"]
        found = actual["ship_x"], actual["ship_y"]
        checks.check("Ship position through Results", tick, expected, found, close_coordinates(expected, found, 0.06))
    return states


def compare_aftermath(rows, detectors, native, checks):
    aftermath = unique(native, "aftermath")
    gates = unique(native, "aftermath_gates")
    bounds = unique(native, "bounds")
    fallen = [row for row in rows if row["gone"] == 1]
    checks.check("Defeat clip lifetime", "encounter", [row["tick"] for row in fallen], sorted(aftermath))
    for age, row in enumerate(fallen, 1):
        tick = row["tick"]
        expected = row["boss_frame"], row["age"], age, row["hp_frame"], row["x"], row["y"]
        actual = aftermath.get(tick)
        checks.check("Defeat clip frame, controller and placement", tick, expected, actual,
                     close_coordinates(expected, actual))
        callbacks = detectors.get(tick, ())
        active = bool(callbacks)
        native_detector = gates.get(tick)
        checks.check("Defeat weapon, bomb, ship-blast and ram gates", tick, (active,) * 4,
                     native_detector and native_detector[:4])
        found_bounds = bounds.get(tick)
        if not active:
            checks.check("Defeat detector absent after shell removal", tick, None, found_bounds)
            continue
        detector, = callbacks
        expected_bounds = tuple(detector[field] for field in BOUNDS_FIELDS)
        checks.check("Stage-axis bounds at the defeat callback", tick, expected_bounds, found_bounds,
                     close_coordinates(expected_bounds, found_bounds, 0.07))
        if native_detector is not None:
            parent, angle = native_detector[4:]
            checks.check("Defeat detector parent frame", tick, detector["detector_parent_frame"], parent)
            expected_angle = detector["rotation_after"]
            checks.check("Turret angle from the defeat callback", tick, expected_angle, angle,
                         same_angle(expected_angle, angle))


def ruby_visible_after_attachment(attachment):
    # Sprite 307 moves up by 1.3 px on its first active tick, then removes itself above y = -9.
    return attachment["y"] - 1.3 >= -9


def campaign_landmarks(source_sha256):
    fixture = load_reference(CAMPAIGN_REFERENCE, source_sha256)
    rows = fixture_rows(fixture, "trace", "trace_fields")
    encounter = [row for row in rows if row["root_frame"] == 387 and row["seek_code"] in (12, 13)]
    spawn = next(row for row in encounter if row["boss7_gone"] == 0)
    deaths = [row for row in encounter if row["boss7_gone"] == 1]
    waves = {frame: next(row["tick"] for row in encounter if row["wave_frame"] == frame) - deaths[0]["tick"]
             for frame in (93, 94, 95)}
    return spawn, deaths, waves


def compare_campaign(campaign, states, native, checks):
    spawn, deaths, waves = campaign
    first_boss = next(iter(unique(native, "actor").values()), None)
    first_y, first_hp = (first_boss[3], first_boss[8]) if first_boss else (None, None)
    checks.check("Independent campaign boss arrival HP and position", "arrival", (spawn["boss7_y"], spawn["boss7_hp"]),
                 (first_y, first_hp))
    aftermath = unique(native, "aftermath")
    checks.check("Independent campaign defeat lifetime", "defeat", len(deaths), len(aftermath))
    first_death = next(iter(aftermath), None)
    if first_death is None:
        return
    for frame, expected in waves.items():
        tick = next((tick for tick, state in states.items() if state["wave"] == frame), None)
        actual = tick - first_death if tick is not None else None
        checks.check("Independent campaign wave releases after defeat", frame, expected, actual)


def compare(path, source_sha256, campaign, classpath):
    fixture = load_reference(path, source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    if [row["tick"] for row in rows] != list(range(len(rows))):
        raise ValueError(f"{path} must record every Stage 7 tick from the initial wave seek")
    attachments = nested_events(fixture, "casts")
    lotteries = nested_events(fixture, "lottery")
    detectors = nested_events(fixture, "detectors")
    native = native_replay(fixture, rows, lotteries, classpath, "StageSevenBossReplay", (rows[0]["wave_delay"],))
    checks = Comparison()
    compare_actors(rows, detectors, native, checks)
    compare_attacks(attachments, lotteries, nested_events(fixture, "audio"), native, checks)
    states = compare_flow(rows, native, checks)
    compare_defeat(nested_events(fixture, "awards"), attachments, states, native, checks, ruby_visible_after_attachment)
    compare_aftermath(rows, detectors, native, checks)
    compare_campaign(campaign, states, native, checks)
    print(path.name)
    checks.report("Dread Battleship")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, help="compare only this capture")
    args = parser.parse_args()
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    campaign = campaign_landmarks(source_sha256)
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-seven-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        fixtures = (args.fixture,) if args.fixture else tuple(
            REFERENCE / name for name in ("trace.json", "early-lethal-trace.json", "initial-draw-one-trace.json"))
        for path in fixtures:
            compare(path, source_sha256, campaign, output)


if __name__ == "__main__":
    main()
