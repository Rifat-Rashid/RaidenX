"""Compare the native Asteroid Belt boss with the FFDec and Ruffle captures."""

import argparse
from collections import defaultdict
import csv
import hashlib
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage2_boss import fixture_rows, unique
from reference_compare_stage3_boss import decode, near, same_angle
from reference_compare_stage5_boss import Comparison, close_coordinates, load_reference


REFERENCE = ROOT / "reverse_engineering/reference/stage6-boss"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageSixBossReplay.java"
STAGE_Y_SCALE = 0.99531555
ACTOR_FIELDS = ("boss_frame", "age", "x", "y", "visible_x", "visible_y", "xp", "yp", "hp", "hp_frame",
                "detector_parent_frame", "hull_frame", "fscroll", "opening_repeat", "approach_draw", "aim_left",
                "aim_right", "drop_timer", "drop_limit", "weapon", "bomb", "blast", "ram", "turret_rotation",
                "fan_rotation", "turning")
STATE_FIELDS = ("wave", "scroll", "background_y", "wave_clock", "wave_delay", "shot_pool", "results_frame", "score",
                "ship_x", "ship_y", "controls")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")
DEFEAT_ATTACHMENTS = {"pdebris", "ruby", "boss6dead", "combo"}


def nested_events(fixture, group):
    events = defaultdict(list)
    for row in fixture_rows(fixture, group, f"{group}_fields"):
        # A nested callback runs after the root observer and changes the next sample.
        events[row["tick"] + 1].append(row)
    return events


def native_replay(fixture, rows, lotteries, classpath, driver="StageSixBossReplay", extra_options=()):
    hp_writes = {write["tick"]: write["hp"] for write in fixture_rows(fixture, "hp", "hp_fields")}
    draws = {tick: records[0]["draw"] for tick, records in lotteries.items()}
    if any(len(records) != 1 for records in lotteries.values()):
        raise ValueError("The source approach should draw at most once per tick")
    pilot = "".join(f"{draws.get(row['tick'], '')},{hp_writes.get(row['tick'], '')}\n" for row in rows[1:])
    seed, start = fixture["seek"], rows[0]
    options = (seed["wave"], seed["background_y"], seed["wave_clock"], seed["ship_x"], seed["ship_y"],
               start["score"], start.get("bombs", 3), start.get("credits", 15), *extra_options)
    process = subprocess.run(["java", "-cp", classpath, f"com.genius.raidenx.sim.{driver}", *map(str, options)],
                             input=pilot, stdout=subprocess.PIPE, text=True, check=True)
    records = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(process.stdout.splitlines()):
        records[kind][int(tick)].append(tuple(map(decode, values)))
    return records


def compare_actors(rows, detectors, native, checks):
    actors = unique(native, "actor")
    bounds = unique(native, "bounds")
    live = {row["tick"]: row for row in rows[1:] if row["gone"] == 0}
    for tick in sorted(live.keys() | actors.keys()):
        source = live.get(tick)
        sample = actors.get(tick)
        checks.check("Live boss presence", tick, source is not None, sample is not None)
        if source is None or sample is None:
            continue
        actual = dict(zip(ACTOR_FIELDS, sample))
        for label, fields in (
            ("Boss frame and callback age", ("boss_frame", "age")),
            ("HP, damage controller and hull phase", ("hp", "hp_frame", "hull_frame")),
            ("Approach gate, opening repeat and latest lottery", ("fscroll", "opening_repeat", "approach_draw")),
            ("Bonus drop clock and threshold", ("drop_timer", "drop_limit")),
        ):
            checks.check(label, tick, tuple(source[field] for field in fields), tuple(actual[field] for field in fields))
        for label, expected, found in (
            ("Outer actor position", (source["x"], source["y"]), (actual["x"], actual["y"])),
            ("Visible hull position", (source["x"], source["display_y"] * STAGE_Y_SCALE),
             (actual["visible_x"], actual["visible_y"])),
            ("Cached launch coordinates", (source["xp"], source["yp"]), (actual["xp"], actual["yp"])),
        ):
            checks.check(label, tick, expected, found, close_coordinates(expected, found, 0.055))
        if source["aim_left"] is not None:
            expected = source["aim_left"], source["aim_right"]
            found = actual["aim_left"], actual["aim_right"]
            checks.check("Left and right muzzle aim", tick, expected, found,
                         all(same_angle(wanted, given) for wanted, given in zip(expected, found)))
        for label, field in (("Detector-driven turret heading", "turret_rotation"),
                             ("Captured fan heading", "fan_rotation")):
            if source[field] is not None:
                checks.check(label, tick, source[field], actual[field], same_angle(source[field], actual[field]))

        callbacks = detectors.get(tick, [])
        armed = bool(callbacks)
        gates = tuple(actual[field] for field in ("weapon", "bomb", "blast", "ram"))
        checks.check("Weapon, bomb, ship-blast and ram gates", tick, (armed, armed, armed, False), gates)
        if len(callbacks) > 1:
            raise ValueError(f"Multiple live boss detectors at source tick {tick}")
        checks.check("Detector parent frame", tick, source["detector_parent_frame"], actual["detector_parent_frame"])
        if callbacks:
            detector, = callbacks
            expected = tuple(detector[field] for field in BOUNDS_FIELDS)
            found = bounds.get(tick)
            checks.check("Stage-axis bounds at the damage callback", tick, expected, found,
                         close_coordinates(expected, found, 0.07))
            expected = detector["rotation_after"], detector["turning_after"]
            found = actual["turret_rotation"], actual["turning"]
            checks.check("Turret turn applied by the damage callback", tick, expected, found,
                         same_angle(expected[0], found[0]) and expected[1] == found[1])


def compare_attacks(events, lotteries, audio, native, checks):
    launches = native["cast"]
    for tick in sorted(events.keys() | launches.keys()):
        live_attachments = [row for row in events.get(tick, ()) if row["linkage"] not in DEFEAT_ATTACHMENTS]
        found = launches.get(tick, ())
        if not live_attachments and not found:
            continue
        checks.check("Boss attachment count per launch tick", tick, len(live_attachments), len(found))
        for row, actual in zip(live_attachments, found):
            expected = row["symbol"], row["x"], row["y"], row["direction"] or 0
            checks.check("Ordered projectile and bonus attachment type, origin and heading", tick, expected, actual,
                         expected[0] == actual[0] and close_coordinates(expected[1:3], actual[1:3])
                         and same_angle(expected[3], actual[3]))
    draws = native["draw"]
    for tick in sorted(lotteries.keys() | draws.keys()):
        checks.check("Approach lottery value and timing", tick, [entry["draw"] for entry in lotteries.get(tick, ())],
                     [entry[0] for entry in draws.get(tick, ())])
    for tick in sorted(audio.keys() | native["shot_cue"].keys()):
        checks.check("Explicit weapon sound cues", tick, len(audio.get(tick, ())), len(native["shot_cue"].get(tick, ())))


def compare_defeat(awards, events, states, native, checks, ruby_visible=None):
    deaths = unique(native, "death")
    checks.check("Boss defeat ticks", "encounter", sorted(awards), sorted(deaths))
    expected_rubies = []
    for tick, rows in awards.items():
        award, = rows
        actual = deaths.get(tick)
        expected = award["x"], award["y"], award["boss_age"]
        checks.check("Defeat attachment origin and actor age", tick, expected, actual,
                     close_coordinates(expected, actual))
        earned = states[tick]["score"] - states[tick - 1]["score"]
        checks.check("Defeat award", tick, award["score_after"] - award["score_before"], earned)
        for row in events[tick]:
            if row["linkage"] == "ruby" and (ruby_visible is None or ruby_visible(row)):
                expected_rubies.append(tick)
            if row["linkage"] in {"ruby", "boss6dead", "combo"}:
                expected = row["x"], row["y"]
                found = actual and actual[:2]
                checks.check("Shared root defeat attachment origin", (tick, row["linkage"]), expected, found,
                             close_coordinates(expected, found))
    checks.check("Spawned Ruby pickup ticks", "encounter", expected_rubies, sorted(native["ruby"]))


def compare_aftermath(rows, native, checks):
    aftermath = unique(native, "aftermath")
    fallen = [row for row in rows if row["gone"] == 1]
    checks.check("Defeat clip lifetime", "encounter", [row["tick"] for row in fallen], sorted(aftermath))
    for age, row in enumerate(fallen, 1):
        tick = row["tick"]
        expected = row["boss_frame"], row["age"], age, row["hp_frame"], row["x"], row["y"]
        actual = aftermath.get(tick)
        checks.check("Defeat clip frame, controller and placement", tick, expected, actual,
                     close_coordinates(expected, actual))
    wreck = unique(native, "wreck")
    source_wreck = {row["tick"]: (row["wreck_x"], row["wreck_y"]) for row in rows if row["wreck_frame"] is not None}
    for tick in sorted(source_wreck.keys() | wreck.keys()):
        source, actual = source_wreck.get(tick), wreck.get(tick)
        checks.check("Root wreck lifetime", tick, source is not None, actual is not None)
        if source is not None and actual is not None:
            checks.check("Root wreck movement before and during the warp", tick, source, actual,
                         close_coordinates(source, actual, 0.07))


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
        checks.check("Score through Results", tick, source["score"], actual["score"])
        expected = source["ship_x"], source["ship_y"]
        found = actual["ship_x"], actual["ship_y"]
        checks.check("Ship position through Results", tick, expected, found, close_coordinates(expected, found, 0.06))
    return states


def compare(path, source_sha256, classpath):
    fixture = load_reference(path, source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    if [row["tick"] for row in rows] != list(range(len(rows))):
        raise ValueError(f"{path} must record every Stage 6 tick from the initial wave seek")
    attachments = nested_events(fixture, "casts")
    lotteries = nested_events(fixture, "lottery")
    native = native_replay(fixture, rows, lotteries, classpath)
    checks = Comparison()
    compare_actors(rows, nested_events(fixture, "detectors"), native, checks)
    compare_attacks(attachments, lotteries, nested_events(fixture, "audio"), native, checks)
    states = compare_flow(rows, native, checks)
    compare_defeat(nested_events(fixture, "awards"), attachments, states, native, checks)
    compare_aftermath(rows, native, checks)
    print(path.name)
    checks.report("Asteroid Belt")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, help="compare only this capture")
    args = parser.parse_args()
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-six-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        fixtures = (args.fixture,) if args.fixture else (REFERENCE / "trace.json", REFERENCE / "early-lethal-trace.json")
        for path in fixtures:
            compare(path, source_sha256, output)


if __name__ == "__main__":
    main()
