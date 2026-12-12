"""Compare original Stage Clear combat traces against the current Java simulation."""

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


REPLAY = Path(__file__).with_name("reference_comparison") / "StageClearCombatReplay.java"
REFERENCES = ROOT / "reverse_engineering/reference/stage-clear-combat"
FIELDS = ("tick", "results_frame", "ship_x", "ship_y", "death_ticks", "score", "bombs", "credits",
          "tank_hp", "tank_active", "fly_y", "vulcan_y", "enemy_shot_y", "events")


def parse(value):
    if value == "null":
        return None
    if value in ("true", "false"):
        return value == "true"
    return float(value)


def load_fixture(path, source_sha256):
    fixture = json.loads(path.read_text(encoding="utf-8"))
    if fixture["source_sha256"] != source_sha256:
        raise ValueError(f"{path.name} was recorded with a different SWF")
    rows = [dict(zip(fixture["fields"], row)) for row in fixture["trace"]]
    for row in rows:
        row["tank_active"] = row["tank_gone"] == 0
    return {row["tick"]: row for row in rows}


def first_tick(trace, condition):
    return next((tick for tick, row in trace.items() if condition(row)), None)


def run_java(source, classpath, initialized_shot):
    first, last = min(source), max(source)
    if source[first]["scenario"] > 4:
        raise ValueError("The Java replay expects a Vulcan and ground tank fixture")
    fire = first_tick(source, lambda row: row["seed_fire_tick"] >= 0)
    clear = fire if source[first]["scenario"] % 2 else first
    seed = source[fire]
    args = (first, clear, fire, last, seed["tank_hp"], str(initialized_shot).lower(),
            seed.get("tank_outer_frame", 3), seed["fly_frame"], seed.get("enemy_shot_y") or 165)
    java = subprocess.run(["java", "-cp", classpath, "StageClearCombatReplay", *map(str, args)],
                          capture_output=True, text=True, check=True)
    rows = csv.DictReader(io.StringIO(java.stdout), fieldnames=FIELDS)
    trace = {}
    for row in rows:
        trace[int(row["tick"])] = {key: parse(value) if key != "events" else value.split("|")
                                  for key, value in row.items()}
    if trace.keys() != source.keys():
        raise ValueError("Java and Ruffle captured different absolute tick ranges")
    return trace, fire


def value_report(label, source, port, field, ticks, port_field=None):
    samples = [(tick, source[tick][field], port[tick][port_field or field]) for tick in ticks]
    mismatches = [(tick, wanted, actual) for tick, wanted, actual in samples
                  if wanted != actual and (wanted is None or actual is None
                                           or not isclose(wanted, actual, abs_tol=1e-6))]
    if not samples:
        print(f"  {label}: no captured samples")
        return
    if not mismatches:
        print(f"  {label}: matched all {len(samples)} sampled ticks")
        return
    tick, wanted, actual = mismatches[0]
    print(f"  {label}: {len(mismatches)}/{len(samples)} mismatches; first t{tick}, SWF {wanted}, Java {actual}")


def event_report(label, source_tick, port_tick):
    if source_tick == port_tick:
        print(f"  {label}: {'did not occur' if source_tick is None else f'matched at t{source_tick}'}")
    else:
        print(f"  {label}: SWF t{source_tick}, Java t{port_tick}")


def compare(source, port, fire):
    source_loss = first_tick(source, lambda row: row["ship_hit"] == 1)
    port_loss = first_tick(port, lambda row: "SHIP_DESTROYED" in row["events"])
    source_credit = first_tick(source, lambda row: row["credits"] < source[fire]["credits"])
    port_credit = first_tick(port, lambda row: row["credits"] < source[fire]["credits"])
    deterministic = range(fire, min(t for t in (source_loss, port_loss, max(source)) if t is not None))
    reveal = first_tick(source, lambda row: row["results_frame"] == 4)
    wait = first_tick(source, lambda row: row["results_frame"] == 228)
    event_report("Results reveal frame 4", reveal, first_tick(port, lambda row: row["results_frame"] == 4))
    event_report("Results menu frame 228", wait, first_tick(port, lambda row: row["results_frame"] == 228))
    value_report("Results frame", source, port, "results_frame", range(reveal, max(source) + 1))
    value_report("Active Vulcan Y", source, port, "vulcan_y",
                 (tick for tick in deterministic if source[tick]["vulcan_frame"] == 3))
    value_report("Enemy projectile Y", source, port, "enemy_shot_y",
                 (tick for tick in deterministic if source[tick]["enemy_shot_y"] is not None))
    value_report("Tank HP before ship hit", source, port, "tank_hp",
                 (tick for tick in deterministic if source[tick]["tank_gone"] == 0))
    value_report("Tank presence before ship hit", source, port, "tank_active", deterministic)
    value_report("Flyer body Y", source, port, "fly_body_y",
                 (tick for tick in deterministic if source[tick]["fly_frame"] > source[fire]["fly_frame"]),
                 port_field="fly_y")
    value_report("Score from seed up to first ship hit", source, port, "score", deterministic)
    source_impact = next((t for t in deterministic if source[t]["tank_gone"] == 0
                          and source[t]["tank_hp"] != source[fire]["tank_hp"]), None)
    port_impact = next((t for t in deterministic if "VULCAN_HIT" in port[t]["events"]), None)
    source_award = next((t for t in deterministic if source[t]["tank_gone"] == 1), None)
    port_award = next((t for t in deterministic if "ENEMY_DESTROYED" in port[t]["events"]), None)
    event_report("Vulcan impact", source_impact, port_impact)
    event_report("Tank destruction award", source_award, port_award)
    for label, trace, impact, award in (("SWF", source, source_impact, source_award),
                                        ("Java", port, port_impact, port_award)):
        score_ticks = sorted({tick for tick in (impact, award) if tick is not None})
        changes = [f"+{trace[tick]['score'] - trace[tick - 1]['score']:g} on t{tick}" for tick in score_ticks]
        print(f"  {label} tank score changes: {', '.join(changes) or 'none'}")
    event_report("Ship hit", source_loss, port_loss)
    event_report("Bombs clear", first_tick(source, lambda row: row["bombs"] == 0),
                 first_tick(port, lambda row: row["bombs"] == 0))
    event_report("First credit debit", source_credit, port_credit)
    source_elapsed = None if source_loss is None or source_credit is None else source_credit - source_loss
    port_elapsed = None if port_loss is None or port_credit is None else port_credit - port_loss
    print(f"  Hit to credit: SWF {source_elapsed} ticks, Java {port_elapsed} ticks")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("fixtures", nargs="*", type=Path,
                        help="Ruffle fixture paths (defaults to the early and held HP8 fixtures)")
    args = parser.parse_args()
    fixtures = args.fixtures or [REFERENCES / f"{name}-kill.json" for name in ("early", "menu")]
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    with tempfile.TemporaryDirectory(prefix="raidenx-results-combat-java-") as output:
        sources = sorted(SIMULATION.glob("*.java"))
        subprocess.run(["javac", "--release", "11", "-d", output, *sources, REPLAY], check=True)
        for fixture in fixtures:
            source = load_fixture(fixture, source_sha256)
            for initialized_shot in (False, True):
                port, fire = run_java(source, output, initialized_shot)
                age = "already initialized, age 1" if initialized_shot else "direct allocation, age 0"
                print(f"{fixture.stem} ({age}):")
                compare(source, port, fire)


if __name__ == "__main__":
    main()
