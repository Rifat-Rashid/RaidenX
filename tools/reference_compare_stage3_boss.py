"""Compare the native Rocky Harbour boss against the FFDec/Ruffle fixture."""

import argparse
from collections import defaultdict
import csv
import hashlib
import io
import json
from math import isclose
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION


REFERENCE = ROOT / "reverse_engineering/reference/stage3-boss/trace.json"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageThreeBossReplay.java"
STAGE_Y_SCALE = 0.99531555


def near(expected, actual, tolerance=0.026):
    return isclose(expected, actual, abs_tol=tolerance, rel_tol=0)


def same_angle(expected, actual):
    return abs((actual - expected + 180) % 360 - 180) <= 0.06


class Checks:
    def __init__(self):
        self.compared = defaultdict(int)
        self.differences = defaultdict(list)

    def see(self, category, tick, expected, actual, matches=None):
        self.compared[category] += 1
        if not (expected == actual if matches is None else matches):
            self.differences[category].append((tick, expected, actual))

    def report(self):
        for category, count in self.compared.items():
            mismatches = self.differences.get(category, [])
            print(f"{category}: {count - len(mismatches)}/{count} match")
            if mismatches:
                tick, expected, actual = mismatches[0]
                print(f"  First difference at tick {tick}: SWF {expected}, Java {actual}")
        if self.differences:
            raise SystemExit("Rocky Harbour replay differs from the SWF fixture.")


def decode(value):
    if value in ("true", "false"):
        return value == "true"
    if value.isdigit():
        return int(value)
    return float(value)


def replay(rows, seed_tick):
    # Feed the position the boss observes during the current callback. The later Results
    # gate sees the ship pose from the previous root sample, before that tick's respawn action.
    pilot = "".join(f"{row['ship_x']},{row['ship_y']},{previous['ship_frame']}\n"
                    for previous, row in zip(rows, rows[1:]))
    initial = rows[0]
    args = tuple(map(str, (initial["wave"], seed_tick, initial["background_y"])))
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-three-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        result = subprocess.run(["java", "-cp", output, "com.genius.raidenx.sim.StageThreeBossReplay", *args],
                                input=pilot, capture_output=True, text=True, check=True)

    native = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(io.StringIO(result.stdout)):
        native[kind][int(tick)].append(tuple(map(decode, values)))
    return native


def read_rows(fixture, rows, fields):
    return [dict(zip(fixture[fields], record)) for record in fixture[rows]]


def check_actor(rows, detector, native, seed_tick, checks):
    actor = {tick: single[0] for tick, single in native["boss"].items()}
    for row in rows[1:seed_tick + 1]:
        tick = row["tick"]
        actual = actor.get(tick)
        display_frame = row["boss_frame"]
        checks.see("Live actor frame and age", tick, (display_frame, row["age"]), (actual[0], actual[2]) if actual else None)
        if actual is None:
            continue
        _, active_frame, _, x, local_y, stage_y, cached_y, bearing, turret, weapon, bomb, blast, ram = actual
        expected_position = row["x"], row["y"], row["y"] * STAGE_Y_SCALE, row["yp"]
        position = x, local_y, stage_y, cached_y
        checks.see("Live actor origin and cached position", tick, expected_position, position,
                   all(near(a, b) for a, b in zip(expected_position, position)))
        checks.see("Turret heading", tick, row["aim"], bearing, same_angle(row["aim"], bearing))
        checks.see("Visible turret rotation", tick, row["turret_rotation"], turret,
                   same_angle(row["turret_rotation"], turret))
        armed = tick in detector
        checks.see("Weapon, bomb and ship-blast gates", tick, (armed, armed, armed), (weapon, bomb, blast))
        checks.see("Detector body ramming", tick, False, ram)
        if armed:
            expected = detector[tick]
            checks.see("Active detector callback frame", tick, expected["boss_frame"], active_frame)
            edges = tuple(expected[key] for key in ("x_min", "y_min", "x_max", "y_max"))
            bounds = native["bounds"].get(tick, [None])[0]
            checks.see("Pre-movement stage bounds", tick, edges, bounds,
                       bounds is not None and all(near(a, b, 0.06) for a, b in zip(edges, bounds)))


def check_casts(shots, native, checks):
    wrappers = defaultdict(list)
    for shot in shots:
        if shot["boss_age"] != shot["tick"] + 1:
            raise ValueError(f"Unexpected source callback ordering: {shot}")
        wrappers[shot["boss_age"]].append(tuple(shot[key] for key in ("symbol", "x", "y", "direction")))
    for tick in sorted(wrappers.keys() | native["cast"].keys()):
        expected = wrappers.get(tick, [])
        actual = native["cast"].get(tick, [])
        checks.see("Wrapper count by tick", tick, len(expected), len(actual))
        for source, game in zip(expected, actual):
            symbol, x, y, heading = source
            checks.see("Shot wrapper symbol, origin and heading", tick, source, game, symbol == game[0]
                       and near(x, game[1], 0.05) and near(y, game[2], 0.05) and same_angle(heading, game[3]))


def check_defeat(rows, native, seed_tick, checks):
    before = rows[seed_tick]
    after = rows[seed_tick + 1]
    defeat = next(row["tick"] for row in rows if row["boss_dead"] == 1)
    checks.see("Boss defeat event tick", defeat, [defeat], sorted(native["death"]))
    checks.see("Ruby drop tick", defeat, [defeat], sorted(native["ruby"]))
    actual_before = native["state"][seed_tick][0]
    actual_after = native["state"][seed_tick + 1][0]
    checks.see("Defeat bonus", defeat, after["score"] - before["score"], actual_after[5] - actual_before[5])
    checks.see("Boss dead flag", defeat, (False, True), (actual_before[3], actual_after[3]))


def check_transition(rows, native, checks):
    results_enter = next(row["tick"] for row in rows if row["results_frame"] == 1)
    for row in rows[1:results_enter]:
        tick = row["tick"]
        wave, scrolling, backdrop, dead, _, _ = native["state"][tick][0]
        checks.see("Wave and scroll state before Results", tick, (row["wave"], bool(row["scroll"])), (wave, scrolling))
        checks.see("Backdrop before Results", tick, row["background_y"], backdrop, near(row["background_y"], backdrop, 0.06))
    for frame in (1, 4):
        expected = next(row["tick"] for row in rows if row["results_frame"] == frame)
        actual = next((tick for tick, state in native["state"].items() if state[0][4] == frame), None)
        checks.see(f"Results frame {frame} entry tick", expected, expected, actual)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, default=REFERENCE)
    parser.add_argument("--through-defeat", action="store_true", help="Compare the boss without the subsequent level transition")
    args = parser.parse_args()
    source = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    fixture = json.loads(args.fixture.read_text(encoding="utf-8"))
    if fixture["source_sha256"] != source:
        raise ValueError(f"{args.fixture} refers to another SWF")
    rows = read_rows(fixture, "trace", "fields")
    seed_tick = next(row["forced_death_tick"] for row in rows if row["forced_death_tick"] is not None)
    detector = {row["tick"] + 1: row for row in read_rows(fixture, "detector", "detector_fields")}
    checks = Checks()
    native = replay(rows[:seed_tick + 2] if args.through_defeat else rows, seed_tick)
    check_actor(rows, detector, native, seed_tick, checks)
    check_casts(read_rows(fixture, "shots", "shot_fields"), native, checks)
    check_defeat(rows, native, seed_tick, checks)
    if not args.through_defeat:
        check_transition(rows, native, checks)
    checks.report()


if __name__ == "__main__":
    main()
