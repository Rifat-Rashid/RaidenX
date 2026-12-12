"""Compare Rocky Harbour projectile children and pool state to the isolated SWF trace.

Tick zero samples the newly attached wrappers before their initial actions run.
Each subsequent sample observes the original callbacks after one normal game tick.
The fixture records admissions at the cap, contact, and stationary expiry cases.
"""

import argparse
from collections import defaultdict
import csv
import hashlib
import json
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage3_boss import Checks, near, read_rows, same_angle


REFERENCE = ROOT / "reverse_engineering/reference/stage3-projectiles/trace.json"
REPLAY = Path(__file__).with_name("reference_comparison") / "RockyProjectilesReplay.java"


def native_case(classpath, case, start):
    declarations = "".join(
        ",".join(str(cast[key]) for key in ("tick", "id", "symbol", "x", "y", "direction")) + "\n"
        for cast in case["casts"]
    )
    result = subprocess.run(
        ["java", "-cp", classpath, "com.genius.raidenx.sim.RockyProjectilesReplay", str(case["last_tick"]),
         str(case["initial_shotno"]), str(case["speed"]), case["contact"],
         str(start["ship_x"]), str(start["ship_y"])],
        input=declarations, stdout=subprocess.PIPE, text=True, check=True,
    )
    pool, wrappers, lanes, hits = {}, {}, {}, []
    for kind, tick, *data in csv.reader(result.stdout.splitlines()):
        tick = int(tick)
        if kind == "pool":
            pool[tick] = int(data[0])
        elif kind == "ship":
            if data[0] == "true":
                hits.append(tick)
        elif kind == "wrapper":
            wrapper, symbol, age, added = map(int, data)
            wrappers[tick, wrapper] = (symbol, age, added)
        elif kind == "lane":
            wrapper, depth, symbol = map(int, data[:3])
            lanes[tick, wrapper, depth] = (symbol, *map(float, data[3:]))
        else:
            raise ValueError(f"Unknown replay record {kind}")
    return pool, wrappers, lanes, hits


def unique_index(rows, columns):
    index = {}
    for row in rows:
        key = tuple(row[column] for column in columns)
        if key in index:
            raise ValueError(f"Duplicate source sample {columns}={key}")
        index[key] = row
    return index


def compare(metadata, source, native, checks):
    case = metadata["name"]
    pool, wrappers, lanes, hits = native
    source_pool = unique_index(source["ticks"], ("tick",))
    source_wrappers = unique_index(source["wrappers"], ("tick", "id"))
    source_lanes = unique_index(source["lanes"], ("tick", "id", "depth"))
    for tick in sorted(pool.keys() | {key[0] for key in source_pool}):
        row = source_pool.get((tick,))
        expected = row["shotno"] if row else None
        checks.see("Shot pool", f"{case}/{tick}", expected, pool.get(tick))
    for key in sorted(source_wrappers.keys() | wrappers.keys()):
        tick, wrapper = key
        context = f"{case}/{tick} wrapper {wrapper}"
        row = source_wrappers.get(key)
        present = bool(row and row["present"])
        native_wrapper = wrappers.get(key)
        checks.see("Wrapper lifetime", context, present, native_wrapper is not None)
        if present and native_wrapper is not None:
            expected_fields = row["symbol"], row["age"], row["added"]
            checks.see("Live wrapper symbol, age and reserved slots", context, expected_fields, native_wrapper,
                       all(expected is None or expected == actual
                           for expected, actual in zip(expected_fields, native_wrapper)))
    for key in sorted(source_lanes.keys() | lanes.keys()):
        tick, wrapper, depth = key
        context = f"{case}/{tick} wrapper {wrapper} lane depth {depth}"
        row = source_lanes.get(key)
        present = bool(row and row["present"])
        actual = lanes.get(key)
        checks.see("Live child slots", context, present, actual is not None)
        if present and actual is not None:
            expected = row["shape"], row["world_x"], row["world_y"], row["world_direction"]
            checks.see("Child symbol, center and heading", context, expected, actual[:4], expected[0] == actual[0]
                       and near(expected[1], actual[1], 0.06) and near(expected[2], actual[2], 0.06)
                       and same_angle(expected[3], actual[3]))
            bounds = tuple(row[key] for key in ("x_min", "y_min", "x_max", "y_max"))
            checks.see("Child collision bounds", context, bounds, actual[4:],
                       all(near(expected, edge, 0.07) for expected, edge in zip(bounds, actual[4:])))
    if metadata["contact"] == "ship":
        source_hits = [row["tick"] for previous, row in zip(source["ticks"], source["ticks"][1:])
                       if previous["ship_hitbox"] and not row["ship_hitbox"]]
        if not source_hits:
            raise ValueError(f"Source contact case {case} never lost its ship hitbox")
        checks.see("Ship contact ticks", case, source_hits, hits)


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--fixture", type=Path, default=REFERENCE)
    parser.add_argument("--case", help="Replay only the named case")
    args = parser.parse_args()
    fixture = json.loads(args.fixture.read_text(encoding="utf-8"))
    digest = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    if fixture["source_sha256"] != digest:
        raise ValueError(f"{args.fixture} refers to another SWF")
    cases = [(index, case) for index, case in enumerate(fixture["cases"])
             if args.case is None or case["name"] == args.case]
    if not cases:
        parser.error(f"No matching cases for {args.case!r}")
    source = defaultdict(lambda: defaultdict(list))
    for name, fields in (("ticks", "tick_fields"), ("wrappers", "wrapper_fields"), ("lanes", "lane_fields")):
        for row in read_rows(fixture, name, fields):
            source[row["case"]][name].append(row)

    checks = Checks()
    with tempfile.TemporaryDirectory(prefix="raidenx-rocky-projectiles-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        for index, metadata in cases:
            name = metadata["name"]
            case = source[index]
            case["ticks"].sort(key=lambda row: row["tick"])
            if [row["tick"] for row in case["ticks"]] != list(range(metadata["last_tick"] + 1)):
                raise ValueError(f"Incomplete source ticks for {name}")
            compare(metadata, case, native_case(output, metadata, case["ticks"][0]), checks)
    checks.report()


if __name__ == "__main__":
    main()
