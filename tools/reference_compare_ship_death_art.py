"""Compare original Ruffle ship-debris samples with the native presentation state."""

import argparse
from collections import defaultdict
import hashlib
import json
import math
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION


MAIN = SIMULATION.parent
JAVA = Path(__file__).with_name("reference_comparison") / "ShipDeathArtworkReplay.java"
REFERENCE = ROOT / "reverse_engineering/reference/stage1-combat"
DRAWS = ("rotation_draw", "width_draw", "height_draw", "alpha_draw", "speed_draw")


def rows(document, kind):
    return [dict(zip(document["fields"][kind], row)) for row in document[kind]]


def compare(path, classpath, source_hash):
    document = json.loads(path.read_text(encoding="utf-8"))
    if document["source_sha256"] != source_hash:
        raise ValueError(f"{path.name} does not match the supplied SWF")
    ship_frames = rows(document, "frame")
    first = next(row for row in ship_frames if row["ship_frame"] == 4)
    start = first["tick"]
    last_age = ship_frames[-1]["tick"] - start
    spawned = rows(document, "init")
    initial = {row["depth"]: row for row in spawned}
    if len(spawned) != 32 or len(initial) != 32:
        raise AssertionError(f"{path.name} did not record 32 distinct particles")

    move_by_age = defaultdict(list)
    all_moves = rows(document, "move")
    for move in all_moves:
        if not move["exits"]:
            move_by_age[move["tick"] - start].append(move)
    # Sprite 315 allocates a higher display depth for each newly placed particle.
    for sample in move_by_age.values():
        sample.sort(key=lambda row: row["depth"])

    data = "".join(" ".join(str(row[field]) for field in DRAWS) + "\n" for row in spawned)
    arguments = (first["x"], first["y"], spawned[0]["color"], last_age,
                 first["plasma"], round(first.get("glare_rotation") or 0))
    result = subprocess.run(["java", "-cp", classpath, "com.genius.raidenx.ShipDeathArtworkReplay",
                             *map(str, arguments)], input=data, text=True, capture_output=True, check=True)
    native_frames = {}
    native_debris = defaultdict(list)
    for line in result.stdout.splitlines():
        kind, age, *values = line.split(",")
        if kind == "F":
            native_frames[int(age)] = values
        else:
            native_debris[int(age)].append(tuple(map(float, values)))
    compared = 0
    for frame in ship_frames:
        age = frame["tick"] - start
        if age < 0:
            continue
        expected_burst = frame["ship_frame"] if 4 <= frame["ship_frame"] <= 13 else 0
        observed = move_by_age[age]
        actual_frame, actual_count, actual_complete = native_frames[age]
        if int(actual_frame) != expected_burst or int(actual_count) != len(observed):
            raise AssertionError(f"{path.stem} age {age}: SWF burst {expected_burst}, debris {len(observed)}; "
                                 f"Java burst {actual_frame}, debris {actual_count}")
        if (actual_complete == "true") != (age >= 10 and not observed):
            raise AssertionError(f"{path.stem} age {age}: Java completed at the wrong point")
        for target, native in zip(observed, native_debris[age], strict=True):
            seed = initial[target["depth"]]
            expected = (
                seed["color"], target["x"], target["y"], seed["rotation"] % 360,
                seed["scale_x"] / 100, seed["scale_y"] / 100, seed["alpha"] / 100,
            )
            for label, swf, port in zip(("color", "x", "y", "rotation", "scale x", "scale y", "opacity"),
                                        expected, native):
                if not math.isclose(swf, port, rel_tol=0, abs_tol=1e-9):
                    raise AssertionError(f"{path.stem} age {age}, depth {target['depth']} {label}: "
                                         f"SWF {swf}, Java {port}")
            compared += 1
    print(f"{path.stem}: 32 original draw groups and {compared} visible debris samples match.")
    return compared


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixtures", nargs="*", type=Path)
    args = parser.parse_args()
    paths = args.fixtures or sorted(REFERENCE.glob("ship-death-art-*.json"))
    if not paths:
        parser.error("No ship destruction fixtures found")
    source_hash = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-ship-death-java-") as output:
        sources = sorted(SIMULATION.glob("*.java"))
        subprocess.run(["javac", "--release", "11", "-d", output, *sources,
                        MAIN / "ShipDestruction.java", JAVA], check=True)
        total = sum(compare(path, output, source_hash) for path in paths)
    print(f"Matched {total} visible samples across {len(paths)} original weapon fixtures.")


if __name__ == "__main__":
    main()
