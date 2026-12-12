"""Compare the Stage 4 encounter with the FFDec/Ruffle boss captures."""

import csv
import hashlib
import io
import json
from collections import defaultdict
from math import isclose
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION


REPLAY = Path(__file__).with_name("reference_comparison") / "StageFourBossReplay.java"
REFERENCES = ROOT / "reverse_engineering/reference/stage4-boss"
ACTORS = ("a", "b", "left", "right")


def java_samples(classpath, rows, seed_tick):
    first, last = rows[0], rows[-1]
    arguments = first["wave"], seed_tick, last["tick"], first["background_y"] + 5980
    coordinates = "".join(f"{row['ship_x']},{row['ship_y']}\n" for row in rows[1:])
    replay = subprocess.run(["java", "-cp", classpath, "StageFourBossReplay", *map(str, arguments)],
                            input=coordinates, capture_output=True, text=True, check=True)
    return list(csv.reader(io.StringIO(replay.stdout)))


def compare_actors(rows, replay, end):
    poses = {(int(row[1]), row[2]): row for row in replay if row[0] == "actor"}
    count = 0
    for state in rows[1:]:
        for actor in ACTORS:
            tick = state["tick"]
            frame = state[f"{actor}_frame"]
            if tick > end or frame is None or state[f"{actor}_gone"]:
                continue
            actual = poses.get((tick, actor))
            outer_y = state[f"{actor}_y"]
            display_y = state[f"{actor}_display_y"]
            detector_armed = state[f"{actor}_detector"] in (2, 3, 4)
            if actual is None or (int(actual[3]), actual[6] == "true") != (frame, detector_armed):
                raise ValueError(f"tick {tick}, {actor}: source frame/detector {(frame, detector_armed)}, Java {actual}")
            if not isclose(float(actual[4]), outer_y, abs_tol=0.05) or not isclose(float(actual[5]), display_y, abs_tol=0.05):
                raise ValueError(f"tick {tick}, {actor}: source position {(outer_y, display_y)}, Java {actual[4:6]}")
            count += 1
    return count


def compare_volleys(shots, replay):
    volleys = defaultdict(list)
    for shot in shots:
        actor, frame = shot["actor"], shot["frame"]
        # Sequential boss frames run their actions ahead of the display-list sample.
        tick = shot["visible_tick"] if actor == "B" and frame != 4 else shot["tick"]
        x, y = shot["x"], shot["y"]
        angle = shot["direction"] or 0
        if shot["symbol"] == "shot2":
            volleys[tick].extend((220, x, y, angle + offset) for offset in (-20, 20, 0))
        else:
            volleys[tick].append((589 if shot["symbol"] == "shot7" else 220, x, y, angle))

    muzzles = {(symbol, x) for volley in volleys.values() for symbol, x, _, _ in volley}
    last_launch = max(volleys)
    born = defaultdict(list)
    for row in replay:
        if row[0] != "shot":
            continue
        tick, symbol, x = int(row[1]), int(row[2]), float(row[3])
        if tick <= last_launch and (symbol, x) in muzzles:
            born[tick].append((symbol, *map(float, row[3:6])))
    for tick in sorted(volleys.keys() | born.keys()):
        volley = volleys.get(tick, ())
        remaining = born.get(tick, []).copy()
        for symbol, x, y, heading in volley:
            for index, (native_symbol, nx, ny, direction) in enumerate(remaining):
                if (symbol == native_symbol and abs(nx - x) <= 0.05 and abs(ny - y) <= 0.05
                        and abs((direction - heading + 180) % 360 - 180) <= 0.05):
                    remaining.pop(index)
                    break
            else:
                raise ValueError(f"tick {tick}: missing source shot {(symbol, x, y, heading)}, Java {born[tick]}")
        if remaining:
            raise ValueError(f"tick {tick}: additional native boss shots {remaining}")
    return sum(map(len, volleys.values()))


def compare(path, classpath, source_hash):
    capture = json.loads(path.read_text(encoding="utf-8"))
    if capture["source_sha256"] != source_hash:
        raise ValueError(f"{path.name} refers to a different SWF")
    rows = [dict(zip(capture["fields"], row)) for row in capture["trace"]]
    seed_tick = next(row["seed_tick"] for row in rows if row["seed_tick"] is not None)
    replay = java_samples(classpath, rows, seed_tick)
    poses = compare_actors(rows, replay, seed_tick)
    shots = compare_volleys([dict(zip(capture["shot_fields"], row)) for row in capture["shots"]], replay)
    symbols = {"a": 756, "b": 768, "left": 773, "right": 773}
    deaths = {(int(row[1]), int(row[2]), float(row[3])) for row in replay if row[0] == "death"}
    for actor in ACTORS:
        gone = next((row for row in rows if row[f"{actor}_gone"] == 1), None)
        if gone is None:
            continue
        x = {"a": 150, "b": 150, "left": 35, "right": 267}[actor]
        if (gone["tick"], symbols[actor], x) not in deaths:
            raise ValueError(f"{actor} destruction at tick {gone['tick']} differs: Java {sorted(deaths)}")
    check_awards_and_transition(capture, rows, replay)
    print(f"{path.stem}: matched {poses} live actor samples and {shots} projectile launches.")


def check_awards_and_transition(capture, rows, replay):
    states = {int(row[1]): row for row in replay if row[0] == "state"}
    awards = defaultdict(int)
    for raw in capture["awards"]:
        award = dict(zip(capture["award_fields"], raw))
        awards[award["tick"] + 1] += award["score_after"] - award["score_before"]
    for tick, points in awards.items():
        delta = int(states[tick][7]) - int(states[tick - 1][7])
        if delta != points:
            raise ValueError(f"tick {tick}: source award {points}, Java {delta}")

    first_clear = next((row["tick"] for row in rows if row["results_frame"] == 4), None)
    if first_clear is None:
        return
    first_hold = next(row["tick"] for row in rows if row["wave"] == 119 and row["scroll"] == 0)
    for row in rows[first_hold:first_clear]:
        native = states[row["tick"]]
        expected_flow = row["scroll"], row["boss_dead"], row["background_y"]
        actual_flow = int(native[3] == "true"), int(native[5] == "true"), float(native[4]) - 5980
        if expected_flow[:2] != actual_flow[:2] or not isclose(expected_flow[2], actual_flow[2], abs_tol=0.05):
            raise ValueError(f"tick {row['tick']}: source scroll/defeat/backdrop {expected_flow}, Java {actual_flow}")
    for wave in (120, 121, 122):
        tick = next(row["tick"] for row in rows if row["wave"] == wave)
        if int(states[tick][2]) != wave:
            raise ValueError(f"wave {wave} missing in Java at source tick {tick}")
    if int(states[first_clear][6]) != 4:
        raise ValueError(f"Results frame 4 missing in Java at source tick {first_clear}")
    print(f"Matched the scroll hold, engine awards, and Results reveal at tick {first_clear}.")


def main():
    source_hash = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-four-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        for fixture in ("first.json", "final.json"):
            compare(REFERENCES / fixture, output, source_hash)


if __name__ == "__main__":
    main()
