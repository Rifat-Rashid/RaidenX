"""Replay the recorded Stage Clear states against the portable Java simulation."""

import argparse
import csv
import hashlib
import io
import json
from math import isclose
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION


REPLAY = Path(__file__).with_name("reference_comparison") / "StageClearReplay.java"
REFERENCES = ROOT / "reverse_engineering/reference/stage-clear"
BACKDROPS = {369: (1, -4054), 381: (5, -6015.3), 384: (6, -5615.4)}
FIELDS = ("results_frame", "ship_x", "ship_y", "background_y", "scroll", "score",
          "bomb_count", "common_medals", "rare_medals", "bonus_label", "menu_enabled", "events")


def compare(path, classpath, source_sha256):
    record = json.loads(path.read_text(encoding="utf-8"))
    if source_sha256 != record["source_sha256"]:
        raise ValueError(f"{path.name} was recorded with a different SWF")
    rows = [dict(zip(record["fields"], row)) for row in record["trace"]]
    first = next(index for index, row in enumerate(rows) if row["results_frame"] == 4)
    seed = rows[first - 1]
    observed = rows[first:]
    counters = next(row for row in observed if row["results_frame"] == 165)
    stage, origin = BACKDROPS[seed["root_frame"]]
    arguments = (stage, seed["score"], counters["bomb_count"], counters["common_medals"],
                 counters["rare_medals"], seed["ship_x"], seed["ship_y"], origin,
                 seed["background_y"], len(observed))
    java = subprocess.run(["java", "-cp", classpath, "StageClearReplay", *map(str, arguments)],
                          capture_output=True, text=True, check=True)
    port = list(csv.DictReader(io.StringIO(java.stdout), fieldnames=FIELDS))
    if len(port) != len(observed):
        raise AssertionError(f"{path.stem}: Java printed {len(port)} of {len(observed)} expected samples")
    first_markers = {name: next((int(tick) for tick, marker, *_ in record["events"] if marker == name), None)
                     for name in ("reveal-sound", "transfer-sound", "stop-transfer-sound")}
    for expected, actual in zip(observed, port):
        tick, frame = expected["tick"], expected["results_frame"]
        expected["menu_enabled"] = int(bool(expected["menu_enabled"]))
        if expected["bonus_label"] is not None:
            expected["bonus_label"] = int(expected["bonus_label"].removesuffix(" pts"))
        expected_events = []
        if frame == 4:
            expected_events.append("RESULTS_REVEAL")
        if frame in (145, 155, 165):
            expected_events.append("RESULTS_ROW")
        for marker, event in (("reveal-sound", "RESULTS_COUNT"), ("transfer-sound", "RESULTS_TRANSFER"),
                              ("stop-transfer-sound", "RESULTS_READY")):
            if first_markers[marker] == tick:
                expected_events.append(event)
        expected["events"] = "|".join(expected_events)
        failures = [f"{key}: SWF {expected[key]}, Java {actual[key]}" for key in FIELDS
                    if expected[key] is not None and (expected[key] != actual[key] if key == "events"
                    else not isclose(expected[key], float(actual[key]), rel_tol=0, abs_tol=1e-7))]
        if failures:
            raise AssertionError(f"{path.stem} tick {tick}: " + "; ".join(failures))
    print(f"{path.stem}: matched {len(observed)} ticks, including presentation, score and cue timing.")
    return len(observed)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixtures", nargs="*", type=Path)
    args = parser.parse_args()
    paths = args.fixtures or sorted(REFERENCES.glob("*.json"))
    if not paths:
        parser.error("No original Stage Clear fixtures found")
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-clear-java-") as output:
        sources = sorted(SIMULATION.glob("*.java"))
        subprocess.run(["javac", "--release", "11", "-d", output, *sources, REPLAY], check=True)
        total = sum(compare(path, output, source_sha256) for path in paths)
    print(f"Matched {total} samples across {len(paths)} original fixtures.")


if __name__ == "__main__":
    main()
