"""Compare the Basalt City boss, its attack launches, and Results handoff with a Ruffle replay."""

import argparse
from collections import Counter, defaultdict
import csv
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage3_boss import decode, near, same_angle


REFERENCE = ROOT / "reverse_engineering/reference/stage2-boss/trace.json"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageTwoBossReplay.java"
AIR_CONTAINER_Y_SCALE = 0.99531555
ACTOR_FIELDS = ("frame", "age", "x", "y", "display_x", "display_y", "xp", "yp", "hp", "hp_frame",
                "detector_parent_frame", "damaged", "weapon", "bomb", "blast", "ram")
STATE_FIELDS = ("wave", "scroll", "background_y", "boss_dead", "results_frame", "score", "fast_scroll",
                "ship_x", "ship_y")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")


def fixture_rows(fixture, records, fields):
    keys = fixture[fields]
    if len(set(keys)) != len(keys) or any(len(row) != len(keys) for row in fixture[records]):
        raise ValueError(f"Malformed {records} rows in the source fixture")
    return [dict(zip(keys, row)) for row in fixture[records]]


def unique(records, kind):
    if any(len(rows) != 1 for rows in records[kind].values()):
        raise ValueError(f"Duplicate {kind} records for a Java tick")
    return {tick: values[0] for tick, values in records[kind].items()}


class Comparison:
    def __init__(self):
        self.total = Counter()
        self.differences = defaultdict(list)

    def check(self, category, tick, expected, actual, matched=None):
        self.total[category] += 1
        if not (expected == actual if matched is None else matched):
            self.differences[category].append((tick, expected, actual))

    def report(self):
        for category, total in self.total.items():
            differences = self.differences.get(category, [])
            print(f"{category}: {total - len(differences)}/{total} match")
            if differences:
                tick, source, native = differences[0]
                print(f"  First difference at tick {tick}: SWF {source}, Java {native}")
        if self.differences:
            raise SystemExit("Basalt City replay differs from the SWF fixture.")


def source_casts(fixture, rows):
    grouped = defaultdict(list)
    for row in fixture_rows(fixture, "casts", "cast_fields"):
        # Sequential actions are recorded just ahead of the observed pose. Actions
        # reached by the authored gotoAndPlay branches may already be on that pose.
        tick = row["tick"]
        if rows[tick]["boss_frame"] != row["boss_frame"]:
            tick += 1
        if rows[tick]["boss_frame"] != row["boss_frame"] or rows[tick]["age"] - row["boss_age"] not in (0, 1):
            raise ValueError(f"Cannot align the cast with its observed source pose: {row}")
        grouped[tick].append((row["symbol"], row["x"], row["y"], row["direction"] or 0))
    return grouped


def native_replay(rows, casts, half_tick, defeat_tick, initial_clock):
    pilot = []
    for current in rows[1:]:
        tick = current["tick"]
        hp = current["hp"] if tick in (half_tick, defeat_tick) else ""
        headings = ";".join(str(angle) for symbol, _, _, angle in casts.get(tick, ()) if symbol == 589)
        pilot.append(f"{hp},{headings}\n")
    initial = rows[0]
    options = tuple(map(str, (initial["wave"], initial["background_y"], initial_clock,
                              initial["ship_x"], initial["ship_y"])))
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-two-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        result = subprocess.run(["java", "-cp", output, "com.genius.raidenx.sim.StageTwoBossReplay", *options],
                                input="".join(pilot), stdout=subprocess.PIPE, text=True, check=True)

    groups = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(result.stdout.splitlines()):
        groups[kind][int(tick)].append(tuple(map(decode, values)))
    return groups


def compare_actors(rows, detectors, native, checks):
    actors = unique(native, "actor")
    bounds = unique(native, "bounds")
    for row in rows[1:]:
        tick = row["tick"]
        expected_present = row["boss_frame"] is not None and row["gone"] == 0
        actor = actors.get(tick)
        checks.check("Live boss presence", tick, expected_present, actor is not None)
        if not expected_present or actor is None:
            continue

        observed = dict(zip(ACTOR_FIELDS, actor))
        checks.check("Live boss frame and callback age", tick, (row["boss_frame"], row["age"]),
                     (observed["frame"], observed["age"]))
        for category, keys in (("Actor placement", ("x", "y")),
                               ("Visible hull position", ("display_x", "display_y")),
                               ("Cached actor coordinates", ("xp", "yp"))):
            expected = tuple(row[key] for key in keys)
            if keys[1] == "display_y":
                expected = expected[0], expected[1] * AIR_CONTAINER_Y_SCALE
            actual = tuple(observed[key] for key in keys)
            checks.check(category, tick, expected, actual,
                         all(value is None or near(value, found, 0.06) for value, found in zip(expected, actual)))
        if row["hp"] is not None:
            checks.check("Hit points", tick, row["hp"], observed["hp"])
        if row["hp_frame"] is not None:
            checks.check("Health controller and damaged pose", tick,
                         (row["hp_frame"], row["hp_frame"] in (4, 5)),
                         (observed["hp_frame"], observed["damaged"]))
        armed = tick in detectors
        checks.check("Weapon, bomb, ship-blast and ram gates", tick, (armed,) * 4,
                     tuple(observed[key] for key in ("weapon", "bomb", "blast", "ram")))
        if not armed:
            continue
        detector = detectors[tick]
        checks.check("Active detector parent frame", tick, detector["detector_parent_frame"],
                     observed["detector_parent_frame"])
        expected = tuple(detector[key] for key in BOUNDS_FIELDS)
        actual = bounds.get(tick)
        checks.check("Detector bounds at callback", tick, expected, actual,
                     actual is not None and all(near(a, b, 0.07) for a, b in zip(expected, actual)))


def compare_casts(casts, native, checks):
    draws = unique(native, "draws")
    launches = native["cast"]
    for tick in sorted(casts.keys() | launches.keys() | draws.keys()):
        expected = casts.get(tick, ())
        actual = launches.get(tick, ())
        checks.check("Shot-seven random draws per tick", tick, (sum(cast[0] == 589 for cast in expected),),
                     draws.get(tick))
        if not expected and not actual:
            continue
        checks.check("Attachment count per launch tick", tick, len(expected), len(actual))
        for source, found in zip(expected, actual):
            checks.check("Ordered attachment symbol, origin and heading", tick, source, found,
                         source[0] == found[0] and near(source[1], found[1])
                         and near(source[2], found[2]) and same_angle(source[3], found[3]))


def compare_helpers(helpers, native, checks):
    expected_handoffs = defaultdict(list)
    for row in helpers:
        expected_handoffs[row["tick"] + 1].append((row["x"], row["y"]))
    for tick in sorted(expected_handoffs.keys() | native["helper"].keys()):
        expected = expected_handoffs.get(tick, ())
        actual = native["helper"].get(tick, ())
        checks.check("Fighter handoff count per tick", tick, len(expected), len(actual))
        for source, found in zip(expected, actual):
            checks.check("Fighter handoff position", tick, source, found,
                         all(near(a, b) for a, b in zip(source, found)))


def compare_flow(rows, award, native, checks):
    states = {tick: dict(zip(STATE_FIELDS, state)) for tick, state in unique(native, "state").items()}
    for row in rows[1:]:
        tick = row["tick"]
        observed = states[tick]
        expected = tuple(bool(row[key]) if key != "wave" else row[key] for key in ("wave", "scroll", "boss_dead"))
        actual = tuple(observed[key] for key in ("wave", "scroll", "boss_dead"))
        checks.check("Wave timeline, scroll, and boss defeated flag", tick, expected, actual)
        checks.check("Accelerated scroll phase", tick, bool(row["fast_scroll"]), observed["fast_scroll"])
        checks.check("Backdrop position", tick, row["background_y"], observed["background_y"],
                     near(row["background_y"], observed["background_y"], 0.07))
        expected_ship = row["ship_x"], row["ship_y"]
        actual_ship = observed["ship_x"], observed["ship_y"]
        checks.check("Ship position through Results reveal", tick, expected_ship, actual_ship,
                     all(near(a, b) for a, b in zip(expected_ship, actual_ship)))
    defeat_tick = next(row["tick"] for row in rows if row["boss_dead"] == 1)
    expected_points = award["score_after"] - award["score_before"]
    actual_points = states[defeat_tick]["score"] - states[defeat_tick - 1]["score"]
    checks.check("Boss defeat cue tick", defeat_tick, [defeat_tick], sorted(native["death"]))
    checks.check("Boss award", defeat_tick, expected_points, actual_points)
    checks.check("Ruby drop tick", defeat_tick, [defeat_tick], sorted(native["ruby"]))
    expected_origin = award["x"], award["y"]
    actual_origin = unique(native, "death").get(defeat_tick)
    checks.check("Defeat attachment origin", defeat_tick, expected_origin, actual_origin,
                 actual_origin is not None and all(near(a, b, 0.06) for a, b in zip(expected_origin, actual_origin)))
    expected = next(row["tick"] for row in rows if row["results_frame"] == 4)
    actual = next((tick for tick, state in states.items() if state["results_frame"] == 4), None)
    checks.check("Results frame 4 entry", expected, expected, actual)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, default=REFERENCE)
    args = parser.parse_args()
    fixture = json.loads(args.fixture.read_text(encoding="utf-8"))
    if fixture["source_sha256"] != hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest():
        raise ValueError(f"{args.fixture} refers to another SWF")
    rows = fixture_rows(fixture, "trace", "fields")
    if [row["tick"] for row in rows] != list(range(len(rows))):
        raise ValueError("Source trace must contain one sample per tick from the wave seek")
    if any(row["ship_frame"] != 3 for row in rows):
        raise ValueError("The protected pilot fixture must remain on the ship-ready pose")
    half_tick = next(row["half_hp_tick"] for row in rows if row["half_hp_tick"] is not None)
    defeat_tick = next(row["forced_death_tick"] for row in rows if row["forced_death_tick"] is not None)
    captures = fixture_rows(fixture, "detectors", "detector_fields")
    detectors = {record["tick"] + 1: record for record in captures}
    if len(detectors) != len(captures):
        raise ValueError("Source detector trace contains duplicate ticks")
    awards = fixture_rows(fixture, "awards", "award_fields")
    if len(awards) != 1:
        raise ValueError("Source trace must record one boss defeat award")
    casts = source_casts(fixture, rows)
    native = native_replay(rows, casts, half_tick, defeat_tick, rows[0]["wave_clock"])

    checks = Comparison()
    compare_actors(rows, detectors, native, checks)
    compare_casts(casts, native, checks)
    compare_helpers(fixture_rows(fixture, "helpers", "helper_fields"), native, checks)
    compare_flow(rows, awards[0], native, checks)
    checks.report()


if __name__ == "__main__":
    main()
