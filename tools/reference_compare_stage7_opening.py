"""Replay the first Stage 7 asteroid wave with its recorded source lottery."""

from collections import defaultdict
import csv
import hashlib
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage2_boss import fixture_rows, unique
from reference_compare_stage3_boss import decode, near
from reference_compare_stage5_boss import Comparison, close_coordinates, load_reference
from reference_compare_stage7_boss import REFERENCE, STAGE_Y_SCALE


REPLAY = Path(__file__).with_name("reference_comparison") / "StageSevenOpeningReplay.java"
STATE_FIELDS = ("wave", "scroll", "background_y", "wave_clock", "wave_delay", "ship_x", "ship_y", "controls",
                "bombs", "credits", "score", "dying")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")


def run_replay(rows, emitters, meteors):
    first_wave = next(row["tick"] for row in rows if row["wave"] == 3)
    first_delay = emitters[0]["tick"] - first_wave + 1
    source_actors = {row["id"]: row for row in meteors}
    pilot = [f"{first_delay}\n"]
    for emitter in emitters:
        actor = source_actors[emitter["id"]]
        pilot.append(f"{emitter['delay']},{actor['x']},{actor['width']},{actor['vx']},{actor['vy']}\n")

    # The last attached asteroid initializes after the last root state sample.
    end = max(rows[-1]["tick"], meteors[-1]["tick"] + 1)
    start = rows[0]
    options = end, start["score"], start["bombs"], start["credits"]
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-seven-opening-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        replay = subprocess.run(["java", "-cp", output, "com.genius.raidenx.sim.StageSevenOpeningReplay", *map(str, options)],
                                input="".join(pilot), stdout=subprocess.PIPE, text=True, check=True)
    records = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(replay.stdout.splitlines()):
        records[kind][int(tick)].append(tuple(map(decode, values)))
    return records


def compare_asteroids(emitters, meteors, contacts, native, checks):
    callbacks = unique(native, "emitter")
    source_callbacks = {row["tick"] + 1: (row["delay"],) for row in emitters}
    last_callback = max(source_callbacks)
    for tick in sorted(source_callbacks.keys() | callbacks.keys()):
        if tick <= last_callback:
            checks.check("Emitter attachment tick and next interval", tick, source_callbacks.get(tick), callbacks.get(tick))

    births = unique(native, "meteor")
    source_births = {row["tick"] + 1: (index, row) for index, row in enumerate(meteors, 1)}
    orders = {row["id"]: index for index, row in enumerate(meteors, 1)}
    for tick in sorted(source_births.keys() | births.keys()):
        source, actual = source_births.get(tick), births.get(tick)
        checks.check("Asteroid initialization tick", tick, source is not None, actual is not None)
        if source is None or actual is None:
            continue
        order, row = source
        checks.check("Asteroid order and creation stamp", tick, (order, tick), actual[:2])
        expected = row["x"], row["y"] * STAGE_Y_SCALE, row["width"], row["vx"], row["vy"], row["hp"]
        checks.check("Asteroid starting position, size, velocity and HP", tick, expected, actual[2:],
                     close_coordinates(expected[:3], actual[2:5], 0.055)
                     and close_coordinates(expected[3:5], actual[5:7], 1e-9) and expected[5] == actual[7])

    source_contacts = {row["tick"] + 1: row for row in contacts}
    checks.check("Ship destruction ticks", "opening", sorted(source_contacts), sorted(native["death"]))
    native_contacts = native["contact"]
    for tick in sorted(source_contacts.keys() | native_contacts.keys()):
        row, found = source_contacts.get(tick), native_contacts.get(tick, [])
        expected_order = [orders[row["id"]]] if row is not None else []
        checks.check("Asteroid supplying the first contact", tick, expected_order, [entry[0] for entry in found])
        if row is not None and len(found) == 1:
            expected = tuple(row[field] for field in BOUNDS_FIELDS)
            actual = found[0][1:]
            checks.check("Stage-axis asteroid bounds at contact", tick, expected, actual,
                         close_coordinates(expected, actual, 0.07))


def compare_state(rows, native, checks):
    states = {tick: dict(zip(STATE_FIELDS, sample)) for tick, sample in unique(native, "state").items()}
    for source in rows:
        tick = source["tick"]
        actual = states[tick]
        checks.check("Wave, controls and ship damage state", tick, (source["wave"], bool(source["controls"]),
                                                                    bool(source["ship_damage"])),
                     (actual["wave"], actual["controls"], actual["dying"]))
        checks.check("Backdrop scroll", tick, (source["background_y"], bool(source["scroll"])),
                     (actual["background_y"], actual["scroll"]),
                     near(source["background_y"], actual["background_y"], 0.07)
                     and bool(source["scroll"]) == actual["scroll"])
        checks.check("Wave delay and clock", tick, (source["wave_delay"], source["wave_clock"]),
                     (actual["wave_delay"], actual["wave_clock"]), source["wave_delay"] == actual["wave_delay"]
                     and near(source["wave_clock"], actual["wave_clock"], 1e-9))
        expected = source["ship_x"], source["ship_y"]
        found = actual["ship_x"], actual["ship_y"]
        checks.check("Ship position", tick, expected, found, close_coordinates(expected, found, 0.06))
        checks.check("Bomb stock and credits", tick, (source["bombs"], source["credits"]),
                     (actual["bombs"], actual["credits"]))
        if source["ship_frame"] < 15:
            # The capture has emitter draws, while the blast uses a separate random(8) per asteroid.
            checks.check("Score before the first randomized blast callback", tick, source["score"], actual["score"])


def main():
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    fixture = load_reference(REFERENCE / "opening-trace.json", source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    emitters = fixture_rows(fixture, "meteor_emitter", "meteor_emitter_fields")
    meteors = fixture_rows(fixture, "meteors", "meteors_fields")
    contacts = fixture_rows(fixture, "meteor_contacts", "meteor_contacts_fields")
    native = run_replay(rows, emitters, meteors)
    checks = Comparison()
    compare_asteroids(emitters, meteors, contacts, native, checks)
    compare_state(rows, native, checks)
    checks.report("Dread Battleship opening")


if __name__ == "__main__":
    main()
