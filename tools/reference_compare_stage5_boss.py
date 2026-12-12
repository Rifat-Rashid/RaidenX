"""Compare the native Nuclear Factory encounter with its FFDec/Ruffle capture."""

import argparse
from collections import defaultdict
import csv
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage2_boss import fixture_rows, unique
from reference_compare_stage3_boss import decode, near, same_angle


REFERENCE = ROOT / "reverse_engineering/reference/stage5-boss/trace.json"
OPENING_REFERENCES = tuple(ROOT / "reverse_engineering/reference" / name / "trace.json"
                           for name in ("stage5-6-transition", "stage5-6-launch"))
REPLAY = Path(__file__).with_name("reference_comparison") / "StageFiveBossReplay.java"
STAGE_Y_SCALE = 0.99531555
ACTOR_FIELDS = ("boss_frame", "age", "x", "y", "display_x", "display_y", "xp", "yp",
                "hp", "hp_frame", "detector_parent_frame", "damaged", "weapon", "bomb", "blast", "ram",
                "shot_timer", "drop_limit")
STATE_FIELDS = ("wave", "scroll", "background_y", "boss_dead", "results_frame", "score", "ship_x", "ship_y",
                "backdrop_visible", "interior_visible", "takeoff_frame", "level", "controls", "bombs", "credits",
                "wave_takeoff")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")
LAUNCH_FRAME_TOLERANCE = 10
LAUNCH_HEIGHT_TOLERANCE = 10


class Comparison:
    def __init__(self):
        self.total = defaultdict(int)
        self.differences = defaultdict(list)

    def check(self, category, identity, expected, actual, matched=None):
        self.total[category] += 1
        if not (expected == actual if matched is None else matched):
            self.differences[category].append((identity, expected, actual))

    def report(self, encounter="Nuclear Factory"):
        for category, total in self.total.items():
            differences = self.differences[category]
            print(f"{category}: {total - len(differences)}/{total} match")
            if differences:
                identity, source, native = differences[0]
                print(f"  First difference at {identity}: SWF {source}, Java {native}")
        if any(self.differences.values()):
            raise SystemExit(f"{encounter} replay differs from the SWF fixture.")


def keyed_actors(rows):
    actors = {}
    for actor in rows:
        key = actor["tick"], actor["symbol"]
        if key in actors:
            raise ValueError(f"Duplicate source actor at tick {key[0]} for symbol {key[1]}")
        actors[key] = actor
    return actors


def source_casts(rows):
    grouped = defaultdict(list)
    for row in rows:
        # Nested actions follow the root observer and are visible in the next scan.
        grouped[row["tick"] + 1].append(row)
    return grouped


def native_replay(fixture, rows, casts, opening_ticks):
    writes = defaultdict(list)
    seeks = {}
    continues = set()
    for intervention in fixture["interventions"]:
        tick = intervention["tick"]
        if "hp" in intervention:
            writes[tick].append(f"{intervention['symbol']}={intervention['hp']}")
        if "wave" in intervention and tick != 0:
            seeks[tick] = intervention["wave"]
    takeoff = next((row["tick"] for row in rows[1:] if row["takeoff_audio_ms"] is not None), None)
    if takeoff is not None:
        continues.add(takeoff)

    pilot = []
    for row in rows[1:]:
        tick = row["tick"]
        headings = ";".join(str(cast["direction"]) for cast in casts.get(tick, ()) if cast["random_draw"])
        health = ";".join(writes[tick])
        pilot.append(f"{headings},{health},{seeks.get(tick, '')},{str(tick in continues).lower()}\n")
    if rows[-1]["root_frame"] == 384:
        pilot.extend(",,,false\n" for _ in range(opening_ticks + LAUNCH_FRAME_TOLERANCE))
    start = rows[0]
    options = tuple(map(str, (fixture["seek"]["wave"], start["background_y"], start.get("wave_clock", 0),
                              start["ship_x"], start["ship_y"], start["score"], start["bombs"], start["credits"])))
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-five-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        process = subprocess.run(["java", "-cp", output, "com.genius.raidenx.sim.StageFiveBossReplay", *options],
                                 input="".join(pilot), stdout=subprocess.PIPE, text=True, check=True)
    records = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(process.stdout.splitlines()):
        records[kind][int(tick)].append(tuple(map(decode, values)))
    return records


def symbol_rows(records, kind):
    indexed = {}
    for tick, entries in records[kind].items():
        for symbol, *entry in entries:
            key = tick, symbol
            if key in indexed:
                raise ValueError(f"Duplicate native {kind} record at {key}")
            indexed[key] = tuple(entry)
    return indexed


def close_coordinates(source, native, tolerance=0.026):
    return native is not None and len(source) == len(native) and all(
        value is None or found is not None and near(value, found, tolerance) for value, found in zip(source, native))


def compare_actors(actors, detectors, native, checks):
    detected = {}
    for row in detectors:
        key = row["tick"] + 1, row["symbol"]
        actor = actors.get(key)
        if actor is None or actor["gone"]:
            continue
        if key in detected:
            raise ValueError(f"Multiple live damage callbacks at {key}")
        detected[key] = row

    poses = symbol_rows(native, "actor")
    bounds = symbol_rows(native, "bounds")
    live = {key: row for key, row in actors.items() if key[0] > 0 and row["gone"] != 1}
    for key in sorted(live.keys() | poses.keys()):
        row = live.get(key)
        values = poses.get(key)
        checks.check("Live boss presence", key, row is not None, values is not None)
        if row is None or values is None:
            continue
        observed = dict(zip(ACTOR_FIELDS, values))
        checks.check("Live boss frame and callback age", key, (row["boss_frame"], row["age"] or 0),
                     (observed["boss_frame"], observed["age"]))
        for category, columns in (("Actor placement", ("x", "y")),
                                  ("Visible hull position", ("display_x", "display_y")),
                                  ("Cached actor coordinates", ("xp", "yp"))):
            expected = tuple(row[column] for column in columns)
            if all(value is None for value in expected):
                continue
            if columns[1] == "display_y":
                expected = expected[0], expected[1] * STAGE_Y_SCALE
            actual = tuple(observed[column] for column in columns)
            checks.check(category, key, expected, actual, close_coordinates(expected, actual, 0.06))
        if row["hp"] is not None:
            checks.check("Hit points", key, row["hp"], observed["hp"])
        if row["hp_frame"] is not None:
            checks.check("Health controller and damaged pose", key, (row["hp_frame"], row["hp_frame"] in (4, 5)),
                         (observed["hp_frame"], observed["damaged"]))
        if row["shot_timer"] is not None:
            checks.check("Airborne bonus drop clock and threshold", key, (row["shot_timer"], row["drop_limit"]),
                         (observed["shot_timer"], observed["drop_limit"]))
        collider = detected.get(key)
        armed = collider is not None
        checks.check("Weapon, bomb, ship-blast and ram gates", key, (armed, armed, armed, armed and key[1] != 790),
                     tuple(observed[column] for column in ("weapon", "bomb", "blast", "ram")))
        if not armed:
            continue
        checks.check("Active detector parent frame", key, collider["detector_parent_frame"],
                     observed["detector_parent_frame"])
        expected = tuple(collider[column] for column in BOUNDS_FIELDS)
        actual = bounds.get(key)
        checks.check("Stage-axis detector bounds at callback", key, expected, actual,
                     close_coordinates(expected, actual, 0.07))


def compare_casts(casts, native, final_actor_tick, checks):
    draws = unique(native, "draws")
    launches = native["cast"]
    for tick in sorted(casts.keys() | launches.keys() | draws.keys()):
        expected = casts.get(tick, ())
        actual = launches.get(tick, ())
        if tick <= final_actor_tick:
            checks.check("Captured spinning shot draw count", tick, (sum(row["random_draw"] for row in expected),),
                         draws.get(tick))
        if not expected and not actual:
            continue
        checks.check("Attachment count per launch tick", tick, len(expected), len(actual))
        for row, found in zip(expected, actual):
            source = row["symbol"], row["attachment_symbol"], row["x"], row["y"], row["direction"] or 0
            checks.check("Ordered attachment type, origin and heading", tick, source, found,
                         source[:2] == found[:2] and close_coordinates(source[2:4], found[2:4])
                         and same_angle(source[4], found[4]))


def compare_flow(rows, handoffs, awards, native, checks):
    states = {tick: dict(zip(STATE_FIELDS, state)) for tick, state in unique(native, "state").items()}
    deaths = symbol_rows(native, "death")
    expected_deaths = {}
    ruby_ticks = []
    for award in awards:
        tick = award["tick"] + 1
        key = tick, award["symbol"]
        expected_deaths[key] = award
        if award["ruby_depth"] is not None:
            ruby_ticks.append(tick)
        points = award["score_after"] - award["score_before"]
        net_points = states[tick]["score"] - states[tick - 1]["score"]
        checks.check("Defeat award", key, points, net_points)
        expected = award["x"], award["y"]
        actual = deaths.get(key)
        checks.check("Defeat attachment origin", key, expected, actual, close_coordinates(expected, actual))
    checks.check("Defeat action ticks", "campaign", sorted(expected_deaths), sorted(deaths))
    checks.check("Ruby drop ticks", "campaign", ruby_ticks, sorted(native["ruby"]))

    poses = symbol_rows(native, "actor")
    for handoff in handoffs:
        symbol = handoff["attachment_symbol"]
        if symbol not in (797, 810):
            continue
        expected_tick = handoff["tick"] + 1
        first = next(((key[0], row) for key, row in sorted(poses.items()) if key[1] == symbol), None)
        checks.check("Boss form handoff", symbol, expected_tick, first and first[0])
        expected = handoff["x"], handoff["y"]
        actual = first and first[1][2:4]
        checks.check("Boss form handoff origin", symbol, expected, actual, close_coordinates(expected, actual))

    for row in rows[1:]:
        tick = row["tick"]
        state = states[tick]
        if row["root_frame"] == 381 and row["takeoff_audio_ms"] is None:
            checks.check("Factory wave and defeat flag", tick, (row["wave"], bool(row["boss_dead"])),
                         (state["wave"], state["boss_dead"]))
            checks.check("Factory forced-takeoff flag", tick, bool(row["wave_takeoff"]), state["wave_takeoff"])
            drawn_backdrop = row["background_frame"] in (1, 2)
            checks.check("Factory exterior visibility", tick, drawn_backdrop, state["backdrop_visible"])
            if drawn_backdrop:
                checks.check("Visible Factory exterior position", tick, row["background_y"], state["background_y"],
                             near(row["background_y"], state["background_y"], 0.07))
            checks.check("Factory interior visibility", tick, row["interior_frame"] == 2, state["interior_visible"])
            checks.check("Control lock on Results", tick, bool(row["controls"]), state["controls"])
            expected_ship = row["ship_x"], row["ship_y"]
            actual_ship = state["ship_x"], state["ship_y"]
            checks.check("Ship position through Results", tick, expected_ship, actual_ship,
                         close_coordinates(expected_ship, actual_ship, 0.06))
    for frame in (4, 7, 18, 42, 66, 225, 228):
        expected = next((row["tick"] for row in rows if row["results_frame"] == frame), None)
        if expected is not None:
            actual = next((tick for tick, state in states.items() if state["results_frame"] == frame), None)
            checks.check("Results timeline milestone", frame, expected, actual)
            if actual is not None:
                checks.check("Results score at milestone", frame, rows[expected]["score"], states[actual]["score"])

    compare_takeoff(rows, states, native, checks)


def takeoff_velocities(rows):
    rates = defaultdict(set)
    for previous, current in zip(rows, rows[1:]):
        # Audio and the clip movement may transition on either side of an observer scan.
        start, end = previous["takeoff_frame"] or 0, current["takeoff_frame"] or 0
        for lowest, highest in ((3, 95), (98, 191), (194, 383), (386, 1484)):
            if lowest <= start <= end <= highest:
                rates[lowest].add(round(current["ship_y"] - previous["ship_y"], 4))
    return dict(rates)


def compare_takeoff(rows, states, native, checks):
    source = [row for row in rows if row["root_frame"] == 381 and row["takeoff_audio_ms"] is not None]
    if not source:
        return
    start = source[0]["tick"]
    checks.check("Results Continue accepted", start, (True,), unique(native, "continue").get(start))
    launch = [dict(tick=tick, **row) for tick, row in states.items() if row["takeoff_frame"] >= 2]
    if not launch:
        checks.check("Takeoff timeline entered", start, True, False)
        return
    checks.check("Takeoff timeline entered", start, start, launch[0]["tick"])

    for metric, authored in takeoff_velocities(source).items():
        actual = takeoff_velocities(launch).get(metric)
        checks.check("Steady takeoff movement rates", metric, authored, actual)
    for frame in (97, 193, 385, 1486):
        expected = next((row for row in source if (row["takeoff_frame"] or 0) >= frame), None)
        actual = next((row for row in launch if row["takeoff_frame"] >= frame), None)
        if expected is not None:
            source_offset = expected["tick"] - start
            native_offset = actual and actual["tick"] - launch[0]["tick"]
            checks.check("Takeoff audio-relative milestones", frame, source_offset, native_offset,
                         native_offset is not None and near(source_offset, native_offset, LAUNCH_FRAME_TOLERANCE))
            checks.check("Ship height at takeoff milestone", frame, expected["ship_y"], actual and actual["ship_y"],
                         actual is not None and near(expected["ship_y"], actual["ship_y"], LAUNCH_HEIGHT_TOLERANCE))
    for row in launch:
        checks.check("Controls disabled during takeoff", row["tick"], False, row["controls"])

    entry = next((row for row in rows if row["root_frame"] == 384), None)
    if entry is None:
        return
    next_stage = next(((tick, row) for tick, row in states.items() if row["level"] == 6), None)
    if next_stage is None:
        checks.check("Stage 6 handoff reached", start, True, False)
        return
    tick, state = next_stage
    source_end = next(row["tick"] for row in source if row["takeoff_frame"] == 1486)
    native_end = next(row["tick"] for row in launch if row["takeoff_frame"] == 1486)
    checks.check("Hold after the takeoff track", 1486, entry["tick"] - source_end, tick - native_end)
    keys = ("score", "bombs", "credits", "controls", "background_y")
    expected = tuple(entry[key] for key in keys)
    actual = tuple(state[key] for key in keys)
    checks.check("Stage 6 backdrop, inventory and score handoff", tick, expected, actual,
                 expected[:-1] == actual[:-1] and near(expected[-1], actual[-1], 0.07))
    source_entry = entry["wave"], entry["ship_y"]
    native_entry = state["wave"], state["ship_y"]
    checks.check("Stage 6 entry wave and ship staging", tick, source_entry, native_entry,
                 source_entry[0] == native_entry[0] and near(source_entry[1], native_entry[1], LAUNCH_HEIGHT_TOLERANCE))


def load_reference(path, source_sha256):
    fixture = json.loads(path.read_text(encoding="utf-8"))
    if fixture["source_sha256"] != source_sha256:
        raise ValueError(f"{path} refers to a different SWF")
    return fixture


def load_openings(source_sha256):
    openings = {}
    for path in OPENING_REFERENCES:
        fixture = load_reference(path, source_sha256)
        rows = fixture_rows(fixture, "trace", "trace_fields")
        opening = [row for row in rows if row["root_frame"] == 384]
        if not opening or any(row["input_mask"] or row["pause"] for row in opening):
            raise ValueError(f"{path} must record uninterrupted Stage 6 with no input")
        first_tick = opening[0]["tick"]
        if [row["tick"] - first_tick for row in opening] != list(range(len(opening))):
            raise ValueError(f"{path} must record every Stage 6 tick from the root transition")
        openings[path.parent.name] = opening
    return openings


def wave_transitions(samples):
    return [(tick, frame) for tick, frame in enumerate(samples) if tick == 0 or samples[tick - 1] != frame]


def compare_openings(openings, native, checks):
    states = [dict(zip(STATE_FIELDS, row)) for row in unique(native, "state").values()]
    opening = [row for row in states if row["level"] == 6]
    for capture, source in openings.items():
        checks.check("Independent Asteroid Belt opening replay coverage", capture, len(source), len(opening),
                     len(opening) >= len(source))
        if not opening:
            continue
        source_waves = [row["wave_frame"] for row in source]
        native_waves = [row["wave"] for row in opening[:len(source)]]
        checks.check("Independent Asteroid Belt wave transitions", capture,
                     wave_transitions(source_waves), wave_transitions(native_waves))
        first_wave = source_waves.index(3)
        for tick, (expected, actual) in enumerate(zip(source, opening)):
            identity = capture, tick
            terrain = expected["background_y"], bool(expected["scroll_enabled"])
            viewport = actual["background_y"], actual["scroll"]
            checks.check("Independent Asteroid Belt terrain and scroll", identity, terrain, viewport,
                         near(terrain[0], viewport[0], 0.07) and terrain[1] == viewport[1])
            # The source varies randomly once emerald spawning begins at wave 3.
            if tick > first_wave:
                continue
            checks.check("Independent Asteroid Belt opening controls", identity,
                         bool(expected["steering"]), actual["controls"])
            source_pose = expected["ship_x"], expected["ship_y"]
            native_pose = actual["ship_x"], actual["ship_y"]
            tolerance = LAUNCH_HEIGHT_TOLERANCE if tick == 0 else 0.06
            checks.check("Independent Asteroid Belt opening ship position", identity, source_pose, native_pose,
                         close_coordinates(source_pose, native_pose, tolerance))
            keys = ("score", "bombs", "credits")
            source_change = tuple(expected[key] - source[0][key] for key in keys)
            native_change = tuple(actual[key] - opening[0][key] for key in keys)
            checks.check("Independent Asteroid Belt opening score and inventory changes", identity,
                         source_change, native_change)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, default=REFERENCE)
    args = parser.parse_args()
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    fixture = load_reference(args.fixture, source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    if [row["tick"] for row in rows] != list(range(len(rows))):
        raise ValueError("The source observer must contain every tick from the initial wave seek")
    actors = keyed_actors(fixture_rows(fixture, "actors", "actor_fields"))
    casts = source_casts(fixture_rows(fixture, "casts", "cast_fields"))
    detectors = fixture_rows(fixture, "detectors", "detector_fields")
    awards = fixture_rows(fixture, "awards", "award_fields")
    handoffs = fixture_rows(fixture, "handoffs", "handoff_fields")
    openings = load_openings(source_sha256) if rows[-1]["root_frame"] == 384 else {}
    native = native_replay(fixture, rows, casts, max(map(len, openings.values()), default=0))
    checks = Comparison()
    compare_actors(actors, detectors, native, checks)
    compare_casts(casts, native, max(row["tick"] for row in actors.values() if row["gone"] == 0), checks)
    compare_flow(rows, handoffs, awards, native, checks)
    if openings:
        compare_openings(openings, native, checks)
    checks.report()


if __name__ == "__main__":
    main()
