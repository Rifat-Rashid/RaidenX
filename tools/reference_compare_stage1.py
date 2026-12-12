"""Compare the portable Java simulation against a local unpaused SWF replay."""

import argparse
import csv
import io
from itertools import dropwhile, takewhile
import json
import math
from pathlib import Path
import subprocess
import tempfile


ROOT = Path(__file__).resolve().parent.parent
SIMULATION = ROOT / "core/src/main/java/com/genius/raidenx/sim"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageOneReplay.java"
FIELDS = ("tick", "wave_frame", "ship_x", "ship_y", "scroll_y", "bombs", "score", "credits")
STABLE_FIELDS = FIELDS[2:]


def run_java(trace, stage):
    input_masks = "\n".join(str(sample["input_mask"]) for sample in trace[:-1]) + "\n"
    start = trace[0]
    difficulty = {0.5: "EASY", 1: "NORMAL", 2: "HARD"}[start.get("difficulty", 1)]
    fields = ("score", "bombs", "credits", "ship_x", "ship_y")
    arguments = [str(stage), difficulty, *(str(start[field]) for field in fields)]
    with tempfile.TemporaryDirectory(prefix="raidenx-java-replay-") as output:
        sources = [str(path) for path in sorted(SIMULATION.glob("*.java"))]
        subprocess.run(["javac", "--release", "11", "-d", output, *sources, REPLAY], check=True)
        result = subprocess.run(
            ["java", "-cp", output, "StageOneReplay", *arguments],
            input=input_masks, text=True, capture_output=True, check=True,
        )
    rows = csv.DictReader(io.StringIO(result.stdout), fieldnames=FIELDS)
    return [{field: float(value) for field, value in row.items()} for row in rows]


def compare(trace, port):
    if len(trace) != len(port):
        raise ValueError("The reference and Java traces have different lengths")
    first_spawn = next(row["tick"] for row in trace if row["wave_frame"] == 3)
    baseline_y = trace[0]["background_y"]
    initial_tick = trace[0]["tick"]
    first_divergence = None
    for expected, actual in zip(trace, port):
        tick = expected["tick"] - initial_tick
        expected["tick"] = tick
        expected["scroll_y"] = expected["background_y"] - baseline_y
        differences = [field for field in FIELDS if not math.isclose(
            expected[field], actual[field], rel_tol=0, abs_tol=1e-7,
        )]
        stable = set(FIELDS[:2])
        if tick < first_spawn - initial_tick:
            stable.update(STABLE_FIELDS)
        if stable.intersection(differences):
            raise AssertionError(f"Tick {tick} stable divergence: "
                                 + ", ".join(f"{field} {expected[field]}→{actual[field]}"
                                             for field in differences))
        if differences and first_divergence is None:
            first_divergence = tick, differences, expected, actual

    print(f"Compared {len(trace)} ticks. Ship position, scroll, score, bombs and credits "
          f"match through tick {first_spawn - initial_tick - 1}. Wave frame matches for the entire run.")
    if first_divergence:
        tick, fields, expected, actual = first_divergence
        print(f"First divergence after the wave starts at tick {tick}: "
              + ", ".join(f"{field} original {expected[field]}, Java {actual[field]}"
                          for field in fields))


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--trace", type=Path,
                        default=ROOT / "reverse_engineering/reference/stage1-replay/trace.json")
    parser.add_argument("--level", type=int, choices=range(1, 9), default=1)
    options = parser.parse_args()
    recording = json.loads(options.trace.read_text(encoding="utf-8"))
    trace = [dict(zip(recording["trace_fields"], row)) for row in recording["trace"]]
    root_frame = 369 + 3 * (options.level - 1)
    trace = [row for row in trace if row["root_frame"] == root_frame]
    # Interstage records can see the new root before its wave initializes.
    trace = list(dropwhile(lambda row: (row["wave_frame"] or 0) < 2, trace))
    if trace and trace[0].get("seek_code") is not None:
        opening_seek_code = trace[0]["seek_code"]
        trace = list(takewhile(lambda row: row["seek_code"] == opening_seek_code, trace))
    if not trace or not any(row["wave_frame"] == 3 for row in trace):
        raise ValueError(f"Trace does not contain Stage {options.level}'s opening wave")
    if any(sample["pause"] for sample in trace):
        raise ValueError("Use the unpaused replay for this comparison")
    compare(trace, run_java(trace, options.level))


if __name__ == "__main__":
    main()
