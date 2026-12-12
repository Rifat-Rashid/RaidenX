"""Replay observed opening-battle inputs with the recorded enemy starting x positions."""

import argparse
import csv
import io
import json
from collections import defaultdict
from math import isclose
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION


REPLAY = Path(__file__).with_name("reference_comparison") / "StageOneCombatReplay.java"
DEFAULT_REFERENCE = ROOT / "reverse_engineering/reference/stage1-combat/trace.json"
OPENING_ACTORS = (1, 2, 3, 0, -1)


def vulcan_slots(port):
    shots = defaultdict(list)
    for row in port:
        if row[0] == "shot" and row[3] == "VULCAN":
            age, group = map(int, row[7:9])
            shots[int(row[1])].append((group, 2 if age == 1 else 3, None if age == 1 else float(row[6])))
    return shots


def compare_cadence(cadence, port, source_hash):
    observed = json.loads(cadence.read_text(encoding="utf-8"))
    if observed["source_sha256"] != source_hash:
        raise ValueError("The cadence and combat traces refer to different SWFs")
    shots = vulcan_slots(port)

    for tick, _, _, slots, ys, *_ in observed["frames"]:
        original = [(group, frame, y) for group, (frame, y) in enumerate(zip(slots, ys), 1) if frame != 1]
        java = sorted(shots[tick])
        if original != java:
            raise ValueError(f"Vulcan slot mismatch on tick {tick}: Ruffle {original}, Java {java}")
    print(f"Vulcan slot identity, activation and flight Y match on all {len(observed['frames'])} captured ticks.")


def compare_satellite_contacts(record, port, states, native):
    actors = [row for row in record["trace"] if row[0] == 1]
    enemies = {(int(row[1]), row[3], float(row[4])): row for row in port if row[0] == "enemy"}
    awards = {(int(row[1]), float(row[3])): row for row in port if row[0] == "event" and row[2] == "ENEMY_DESTROYED"}
    contact_ticks = 0
    for depth, variant in ((0, "SATELLITE1"), (-1, "SATELLITE")):
        original = [row for row in actors if row[20] == depth]
        live = [row for row in original if row[10] == 0]
        destroyed = next(row[1] for row in original if row[10] == 1)
        for row in live:
            tick = row[1]
            java = enemies.get((tick, variant, float(row[5])))
            expected = (row[6], row[9])
            actual = None if java is None else (float(java[5]), float(java[8]))
            if actual is None or not all(isclose(want, got, abs_tol=1e-6) for want, got in zip(expected, actual)):
                raise ValueError(f"{variant} Y or HP diverged on tick {tick}: Ruffle {expected}, Java {actual}")
        last = live[-1]
        award = awards.get((destroyed, float(last[5])))
        if award is None or not isclose(float(award[4]), last[6], abs_tol=1e-6):
            raise ValueError(f"{variant} destruction award at tick {destroyed} did not match: {award}")
        contact_ticks += len(live)
        print(f"{variant}: pose and HP match for {len(live)} live ticks, with the destruction award at tick {destroyed}.")

    original_death_tick = next(row[1] for row in states if row[11] == 1)
    for expected, actual in zip(states[:original_death_tick + 1], native):
        if expected[7] != int(actual[5]):
            raise ValueError(f"Opening score diverged on tick {expected[1]}: Ruffle {expected[7]}, Java {actual[5]}")

    original_shots = defaultdict(list)
    for row in record["trace"]:
        if row[0] == 2 and row[3] in (2, 3):
            original_shots[row[1]].append((row[2], row[3], None if row[3] == 2 else row[5]))
    java_shots = vulcan_slots(port)
    first_press = next(row[1] for row in states if row[4] & 16)
    for tick in range(first_press, original_death_tick + 1):
        if sorted(original_shots[tick]) != sorted(java_shots[tick]):
            raise ValueError(f"Opening Vulcan slots diverged on tick {tick}")
    print(f"Score and {original_death_tick - first_press + 1} Vulcan slot samples match through tick "
          f"{original_death_tick}, including both satellite fights with {contact_ticks} live poses.")


def compare_ship_explosion(record, port, states, native):
    ship_loss = next(row[1] for row in states if row[11] == 1)
    next_credit = next(row for row in states[ship_loss:] if row[9] < states[0][9])
    respawn_tick = next_credit[1]
    impact = next(row for row in port if row[0] == "event" and row[2] == "SHIP_DESTROYED")
    expected_impact = (ship_loss, *states[ship_loss][5:7])
    actual_impact = (int(impact[1]), float(impact[3]), float(impact[4]))
    if actual_impact != expected_impact:
        raise ValueError(f"First ship hit differs: Ruffle {expected_impact}, Java {actual_impact}")
    for expected, actual in zip(states[ship_loss:respawn_tick + 1], native[ship_loss:respawn_tick + 1]):
        observed = (*expected[5:7], expected[8], expected[9])
        replayed = (float(actual[3]), float(actual[4]), int(actual[6]), int(actual[7]))
        if observed != replayed:
            raise ValueError(f"Ship or inventory differs on tick {expected[1]}: Ruffle {observed}, Java {replayed}")
    print(f"First ship hit matches on tick {ship_loss}. Ship position, bombs and credits match through respawn.")
    active = set()
    original_losses = []
    for row in record["trace"]:
        if row[0] != 1 or not ship_loss <= row[1] < respawn_tick:
            continue
        actor, x, gone = row[2], row[3], row[10]
        if gone == 0:
            active.add(actor)
        elif gone == 1 and actor in active:
            original_losses.append(x)
            active.remove(actor)

    java_losses = [float(row[3]) for row in port if row[0] == "event" and row[2] == "ENEMY_DESTROYED"
                   and ship_loss <= int(row[1]) < respawn_tick]
    java_credit = next(row for row in native if int(row[7]) < states[0][9])
    if sorted(original_losses) != sorted(java_losses):
        raise ValueError(f"Ship explosion cleared different enemies: Ruffle {original_losses}, Java {java_losses}")
    if (int(java_credit[1]), int(java_credit[5]), int(java_credit[7])) != (respawn_tick, next_credit[7], next_credit[9]):
        raise ValueError(f"First credit checkpoint differs: Ruffle {next_credit}, Java {java_credit}")
    print(f"Ship explosion clears the same {len(original_losses)} enemies and both replays reach score "
          f"{next_credit[7]} on the first credit debit at tick {respawn_tick}.")


def compare_ship_explosion_rolls(report, record, classes, masks, anchored_x):
    source = json.loads(report.read_text(encoding="utf-8"))
    if source["source_sha256"] != record["source_sha256"]:
        raise ValueError("The death-roll and combat traces refer to different SWFs")
    fixture = source["captures"]["aligned"]
    draws = fixture["all_draw_rows"]
    filename = Path(classes) / "death-rolls.csv"
    filename.write_text("".join(f"{row[1]},{row[10]},{row[11]}\n" for row in draws), encoding="utf-8")
    java = list(csv.reader(io.StringIO(replay(classes, masks, [f"--death-rolls={filename}", *map(str, anchored_x)]))))
    states = {int(row[1]): (int(row[7]), int(row[5])) for row in java if row[0] == "state"}
    health = {(int(row[1]), float(row[4])): float(row[8]) for row in java if row[0] == "enemy"}
    spawn_x = {row[20]: row[3] for row in record["trace"] if row[0] == 1 and row[10] == 0}
    registration_ticks = {row[3]: row[1] for row in fixture["registration_rows"]}
    java_draws = [row for row in java if row[0] == "death-roll"]
    for observed, replayed in zip(draws, java_draws, strict=True):
        depth = observed[3]
        original = (observed[1], observed[10], spawn_x[depth], registration_ticks[depth], observed[9])
        actual = (int(replayed[1]), int(replayed[2]), float(replayed[3]), int(replayed[4]), int(replayed[5]))
        original_hp, actual_hp = observed[8], float(replayed[6])
        if actual != original or (original_hp is not None and actual_hp != original_hp):
            raise ValueError(f"Death roll (tick, bound, x, registration tick, score, HP) for SWF depth {depth} "
                             f"and Java enemy {replayed[7]}: SWF {(*original, original_hp)}, Java {(*actual, actual_hp)}")
    observer_count = 0
    for row in fixture["ordered_windows"]:
        tick = row[1]
        if row[0] == 0:
            original = (row[3], row[4])
            if states[tick] != original:
                raise ValueError(f"Score or credits with source rolls at tick {tick}: Ruffle {original}, Java {states[tick]}")
            observer_count += 1
        elif row[0] == 1 and row[3] is not None and row[4] == 0:
            x = spawn_x[row[2]]
            if health.get((tick, x)) != row[3]:
                raise ValueError(f"HP at x{x} with source rolls at tick {tick}: Ruffle {row[3]}, Java {health.get((tick, x))}")
    print(f"All {len(draws)} recorded death rolls match detector order, registration, pre-roll HP and score.")
    print(f"HP, score and credits also match at {observer_count} observer ticks with those rolls.")


def compare_tank_shot(report, record, port, anchored_x):
    source = json.loads(report.read_text(encoding="utf-8"))
    if source["source_sha256"] != record["source_sha256"] or source["opening_actor_x"] != anchored_x:
        raise ValueError("The tank shot and opening combat captures refer to different fixtures")
    launch = source["launch"]
    impact_tick = source["impact"]["tick"]
    tank_x = launch["tank_aim_origin"][0]
    poses = {int(row[1]): (float(row[5]), int(row[6])) for row in port
             if row[0] == "enemy" and row[3] == "TANK" and float(row[4]) == tank_x}
    tank = [row for row in record["trace"] if row[0] == 1 and row[20] == -1000 and row[1] < impact_tick]
    for row in tank:
        actual = poses.get(row[1])
        if actual is None or actual[1] != row[7] or not isclose(actual[0], row[6], abs_tol=1e-9):
            raise ValueError(f"First tank pose at tick {row[1]}: Ruffle {(row[6], row[7])}, Java {actual}")

    ordinary_shots = [row for row in port if row[0] == "shot" and row[3:5] == ["ENEMY", "220"]]
    first = next((row for row in ordinary_shots if int(row[1]) == launch["tick"] and int(row[7]) == 1
                  and tuple(map(float, row[5:7])) == tuple(launch["muzzle"])), None)
    if first is None or not isclose((float(first[10]) - launch["heading"] + 180) % 360, 180, abs_tol=1e-8):
        raise ValueError(f"First tank shot launch differs: Ruffle {launch}, Java {first}")
    flight = {int(row[1]): tuple(map(float, row[5:7])) for row in ordinary_shots if row[2] == first[2]}
    for sample in source["flight"]:
        left, top, right, bottom = sample["bounds"]
        center = ((left + right) / 2, (top + bottom) / 2)
        actual = flight.get(sample["tick"])
        # Ruffle reports each side of the rotated rectangle at twip precision.
        if actual is None or any(abs(want - got) > 0.05 for want, got in zip(center, actual)):
            raise ValueError(f"First tank shot at tick {sample['tick']}: Ruffle {center}, Java {actual}")
    hit = next(row for row in port if row[0] == "event" and row[2] == "SHIP_DESTROYED")
    if int(hit[1]) != impact_tick or impact_tick in flight:
        raise ValueError(f"First tank shot impact differs at tick {impact_tick}")
    print(f"First tank matches {len(tank)} poses and {len(source['flight'])} shot positions, from launch to ship impact.")


def compare_tank_aim(report, record, classes, masks, anchored_x):
    source = json.loads(report.read_text(encoding="utf-8"))
    opening = [source["opening_actor_x"][str(depth)] for depth in OPENING_ACTORS]
    if source["source_sha256"] != record["source_sha256"] or opening != anchored_x:
        raise ValueError("The tank aim and opening combat captures refer to different fixtures")
    port = csv.reader(io.StringIO(replay(classes, masks, ["--tank-aim", *map(str, anchored_x)])))
    poses = {}
    shots = defaultdict(list)
    for row in port:
        if row[0] == "tank-aim":
            poses[int(row[1]), float(row[2])] = tuple(map(float, row[3:]))
        elif row[0] == "shot" and row[3:5] == ["ENEMY", "220"] and row[7] == "1":
            shots[int(row[1])].append((float(row[5]), float(row[6]), float(row[10])))

    anchors = {row[20]: row[3] for row in record["trace"] if row[0] == 1 and row[10] == 0}
    aims = defaultdict(int)
    barrels = 0
    muzzle_poses = 0
    launches = 0
    blocked = 0
    for kind, tick, depth, *values in source["trace"]:
        x = anchors[depth]
        current = poses.get((tick, x))
        if current is None:
            raise ValueError(f"Tank at x{x} is absent from the aim replay at tick {tick}")
        y, frame, heading, turn, muzzle_frame = current
        if kind == 20:
            cached_y, _, heading_before, turn_before, _ = poses[tick - 1, x]
            expected = (values[0], values[4], values[5], *values[9:13])
            actual = (frame, x, cached_y, heading_before, turn_before, heading, turn)
            aims[x] += 1
        elif kind == 21:
            previous = poses.get((tick - 1, x))
            barrel_before = 0 if previous is None else (previous[2] + 360) % 360 - 180
            expected = tuple(values[:4])
            actual = (frame, heading, barrel_before, (heading + 360) % 360 - 180)
            barrels += 1
        elif kind == 22:
            expected = (values[0], *values[3:6])
            actual = (frame, x, y, heading)
            if values[1] >= 14 or values[2] != 0:
                if shots[tick]:
                    raise ValueError(f"A shot launched on the closed tank gate at tick {tick}: {shots[tick]}")
                blocked += 1
        elif kind == 23:
            expected = tuple(values[4:7])
            actual = next(((sx, sy, (angle + 180) % 360 - 180) for sx, sy, angle in shots[tick]
                           if (sx, sy) == expected[:2]), ())
            launches += 1
        elif kind == 24:
            expected = tuple(values)
            actual = (frame, muzzle_frame)
            muzzle_poses += 1
        else:
            raise ValueError(f"Unknown tank aim row kind {kind}")
        if len(actual) != len(expected) or any(not isclose(a, e, rel_tol=0, abs_tol=1e-9)
                                               for a, e in zip(actual, expected)):
            raise ValueError(f"Tank aim row {kind} for x{x} at tick {tick}: Ruffle {expected}, Java {actual}")
    counts = ", ".join(f"x{x} {count}" for x, count in aims.items())
    if muzzle_poses:
        print(f"Tank muzzle flash matches all {muzzle_poses} original barrel frames.")
    print(f"Tank aim matches {sum(aims.values())} steering callbacks ({counts}), {barrels} barrel angles, "
          f"shot launches ({launches}) and closed gates ({blocked}).")


def compare_tank_defeat(report, record, classes, anchored_x):
    source = json.loads(report.read_text(encoding="utf-8"))
    opening = [source["opening_actor_x"][str(depth)] for depth in OPENING_ACTORS]
    if source["source_sha256"] != record["source_sha256"] or opening != anchored_x:
        raise ValueError("Tank defeat and opening combat captures refer to different fixtures")

    inputs = {tick: (mask, paused) for tick, mask, paused, _ in source["input_changes"]}
    overrides = {row[1] + 1: bool(row[4]) for row in source["trace"] if row[0] == 34}
    mask, paused = inputs[0]
    commands = []
    for tick in range(1, source["last_observer_tick"] + 1):
        command = mask & 63
        mask, paused = inputs.get(tick, (mask, paused))
        if tick in overrides:
            command |= 64 | (128 if overrides[tick] else 0)
        commands.append(-1 if paused else command)
    port = list(csv.reader(io.StringIO(replay(classes, "".join(f"{n}\n" for n in commands),
                                              ["--tank-defeat", *map(str, anchored_x)]))))
    attachment = next(row for row in source["trace"] if row[0] == 32)
    x = attachment[3]
    states = {int(row[1]): int(row[3]) for row in port if row[0] == "tank-defeat-clock"}
    hp = {int(row[1]): float(row[8]) for row in port if row[0] == "enemy" and row[3] == "TANK"
          and float(row[4]) == x and int(row[1]) <= attachment[1]}
    defeat = {int(row[1]): row for row in port if row[0] == "tank-defeat" and float(row[2]) == x}
    hit_count = 0
    for row in source["trace"]:
        if row[0] != 30:
            continue
        tick = row[1]
        actual = (hp.get(tick), states.get(tick))
        expected = (row[7], row[9])
        if actual != expected:
            raise ValueError(f"Tank damage and score at {tick}: Ruffle {expected}, Java {actual}")
        hit_count += 1
    tick = attachment[1]
    if not defeat or min(defeat) != tick or not isclose(float(defeat[tick][3]), attachment[4], abs_tol=1e-9):
        raise ValueError("Tank wreck was attached at the wrong tick or cached Y")
    if states[tick - 1] != attachment[8] or states[tick] != attachment[9]:
        raise ValueError("Tank award did not match the authored score change")

    motion = [row for row in source["trace"] if row[0] == 33]
    for row in motion:
        tick = row[1]
        current = defeat.get(tick)
        if row[9]:
            if current is not None:
                raise ValueError(f"Tank wreck remained visible past the source exit on tick {tick}")
        elif current is None or not isclose(float(current[4]), row[6], abs_tol=1e-9):
            raise ValueError(f"Tank wreck position differs on tick {tick}: Ruffle {row[6]}, Java {current}")

    poses = [row for row in source["trace"] if row[0] == 36 and row[4] is not None]
    for row in poses:
        tick = row[1]
        current = defeat.get(tick)
        if current is None:
            raise ValueError(f"Tank wreck is missing on tick {tick}")
        age = int(current[9])
        wreck_frame = age + 1 if age < 30 else 5 + (age - 4) % 26
        fade = 6 + int(current[6]) if current[7] == "true" else None
        if (wreck_frame, fade) != (row[4], row[7]):
            raise ValueError(f"Tank poses on tick {tick}: Ruffle {(row[4], row[7])}, Java {(wreck_frame, fade)}")
    print(f"Tank defeat matches {hit_count} hits, the deferred award, {len(motion)} wreck callbacks, and {len(poses)} poses.")


def replay(classes, masks, arguments):
    completed = subprocess.run(["java", "-cp", classes, "StageOneCombatReplay", *arguments],
                               text=True, input=masks, capture_output=True)
    if completed.returncode:
        raise RuntimeError(completed.stderr.strip())
    return completed.stdout


def compare_vulcan_tiers(reference, classes, source_hash):
    observed = json.loads(reference.read_text(encoding="utf-8"))
    if observed["source_sha256"] != source_hash:
        raise ValueError("The Vulcan tier and combat traces refer to different SWFs")
    fixtures = observed["fixtures"]
    if {fixture["level"] for fixture in fixtures if not fixture["release_after_selection"]} != set(range(1, 9)):
        raise ValueError("The held-fire fixtures must cover all eight Vulcan levels")
    total_ticks = 0
    for fixture in fixtures:
        level = fixture["level"]
        start = fixture["replay_start_tick"]
        states = [row for row in fixture["trace"] if row[0] == 0 and row[1] >= start]
        if not states or [row[1] for row in states] != list(range(start, start + len(states))):
            raise ValueError(f"Vulcan {level} needs contiguous input samples from tick {start}")
        if any(row[3] != level or row[6:8] != [1, 0] for row in states):
            raise ValueError(f"Vulcan {level} changed loadout or lost controls during its fixture")
        polls = {row[1] for row in fixture["trace"] if row[0] == 1}
        # An input edge can occur between the fire-key poll and the observer on the same tick.
        # Use the actual controller poll to resolve that edge and the observed key between edges.
        masks = "0\n" * start + "".join(
            f"{16 * (previous[2] if previous[2] == current[2] else current[1] in polls)}\n"
            for previous, current in zip(states, states[1:])
        )
        shots = defaultdict(list)
        for row in csv.reader(io.StringIO(replay(classes, masks, [f"--vulcan-power={level}"]))):
            if row[0] == "shot" and row[3] == "VULCAN":
                age, group, lane = map(int, row[7:10])
                shots[int(row[1])].append((group, lane, age))
        for _, tick, *state in states:
            original = []
            lanes = state[9:]
            for index in range(15):
                _, frame, y = lanes[3 * index:3 * index + 3]
                if frame in (2, 3):
                    original.append((index // 5 + 1, index % 5, 1 if y is None else int(1 - y / 20)))
            java = sorted(shots[tick])
            if original != java:
                raise ValueError(f"Vulcan {level} ({fixture['release_after_selection']}) tick {tick}: "
                                 f"Ruffle {original}, Java {java}")
        total_ticks += len(states)
    print(f"Vulcan per-lane activations and ages match across {len(fixtures)} fixtures "
          f"and {total_ticks} captured ticks.")


def compare(reference, sources, output, cadence=None, vulcan_tiers=None, satellite_contacts=False,
            ship_explosion=False, ship_explosion_rolls=None, tank_shot=None, tank_aim=None, tank_defeat=None):
    record = json.loads(reference.read_text(encoding="utf-8"))
    states = [row for row in record["trace"] if row[0] == 0]
    if [row[1] for row in states] != list(range(len(states))):
        raise ValueError("The original state samples must contain every tick from zero")
    actors = [row for row in record["trace"] if row[0] == 1]
    anchored_x = [int(next(row[3] for row in actors if row[20] == depth)) for depth in OPENING_ACTORS]
    masks = "".join(f"{row[4]}\n" for row in states[:-1])
    with tempfile.TemporaryDirectory(prefix="raidenx-stage1-combat-replay-") as classes:
        subprocess.run(["javac", "--release", "11", "-d", classes,
                        *sorted(sources.glob("*.java")), REPLAY], check=True)
        native_trace = replay(classes, masks, list(map(str, anchored_x)))
        if vulcan_tiers is not None:
            compare_vulcan_tiers(vulcan_tiers, classes, record["source_sha256"])
        if ship_explosion_rolls is not None:
            compare_ship_explosion_rolls(ship_explosion_rolls, record, classes, masks, anchored_x)
        if tank_aim is not None:
            compare_tank_aim(tank_aim, record, classes, masks, anchored_x)
        if tank_defeat is not None:
            compare_tank_defeat(tank_defeat, record, classes, anchored_x)
    if output is not None:
        output.parent.mkdir(parents=True, exist_ok=True)
        output.write_text(native_trace, encoding="utf-8")
    port = list(csv.reader(io.StringIO(native_trace)))
    native = [row for row in port if row[0] == "state"]
    if len(states) != len(native):
        raise ValueError("The source and Java captures differ in length")
    print(f"Replayed {len(states)} ticks with original opening x positions {anchored_x}.")
    if cadence is not None:
        compare_cadence(cadence, port, record["source_sha256"])
    if satellite_contacts:
        compare_satellite_contacts(record, port, states, native)
    if ship_explosion:
        compare_ship_explosion(record, port, states, native)
    if tank_shot is not None:
        compare_tank_shot(tank_shot, record, port, anchored_x)

    differences = [(expected[1], expected[7], int(actual[5]))
                   for expected, actual in zip(states, native) if expected[7] != int(actual[5])]
    if differences:
        tick, original, java_score = differences[0]
        print(f"First score difference in the independent-random replay at tick {tick}: "
              f"Ruffle {original}, Java {java_score}.")
    hp = None
    for row in actors:
        if row[20] != 0 or row[9] is None:
            continue
        if hp is None:
            hp = row[9]
        elif row[9] < hp:
            print(f"Ruffle: first satellite hit at tick {row[1]}, HP {hp} to {row[9]}.")
            break
    for name in ("VULCAN_HIT", "ENEMY_DESTROYED", "SHIP_DESTROYED", "RESPAWN"):
        event = next((row for row in port if row[0] == "event" and row[2] == name), None)
        if event is not None:
            print(f"Java: first {name} at tick {event[1]}, position ({event[3]}, {event[4]}).")
    print(f"Ruffle: first death {next((row[1] for row in states if row[11] == 1), None)}, "
          f"first credit loss {next((row[1] for row in states if row[9] < 15), None)}.")
    print(f"Java: first credit loss {next((row[1] for row in native if int(row[7]) < 15), None)}.")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--reference", type=Path, default=DEFAULT_REFERENCE)
    parser.add_argument("--sources", type=Path, default=SIMULATION)
    parser.add_argument("--output", type=Path)
    parser.add_argument("--cadence", type=Path, help="Compare the original level-one held-fire slot trace")
    parser.add_argument("--vulcan-tiers", type=Path, help="Compare original pre-combat lane activations across power levels")
    parser.add_argument("--satellite-contacts", action="store_true", help="Require the recorded opening satellite poses, contacts and scores")
    parser.add_argument("--ship-explosion", action="store_true", help="Require the matching first hit, recovery, and death-window kills")
    parser.add_argument("--ship-explosion-rolls", type=Path, help="Replay captured SWF death rolls to verify ordered callbacks")
    parser.add_argument("--tank-shot", type=Path, help="Compare the first source tank pose and its projectile flight")
    parser.add_argument("--tank-aim", type=Path, help="Compare original tank aiming and frame-41 shot gates")
    parser.add_argument("--tank-defeat", type=Path, help="Compare tank damage, award, residual frames, and wreck motion")
    args = parser.parse_args()
    compare(args.reference, args.sources, args.output, args.cadence, args.vulcan_tiers,
            args.satellite_contacts, args.ship_explosion, args.ship_explosion_rolls, args.tank_shot,
            args.tank_aim, args.tank_defeat)


if __name__ == "__main__":
    main()
