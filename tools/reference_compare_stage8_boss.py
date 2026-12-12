"""Compare the native Raiden HQ encounter and ending with the source SWF."""

import argparse
from collections import defaultdict
import csv
import hashlib
from pathlib import Path
import subprocess
import tempfile

from reference_compare_stage1 import ROOT, SIMULATION
from reference_compare_stage2_boss import fixture_rows, unique
from reference_compare_stage3_boss import decode, near, same_angle
from reference_compare_stage5_boss import Comparison, close_coordinates, keyed_actors, load_reference, symbol_rows
from reference_compare_stage6_boss import nested_events


REFERENCE = ROOT / "reverse_engineering/reference/stage8-boss"
CAMPAIGN_REFERENCE = ROOT / "reverse_engineering/reference/stage7-8-finale/trace.json"
REPLAY = Path(__file__).with_name("reference_comparison") / "StageEightBossReplay.java"
DRIVER = "com.genius.raidenx.sim.StageEightBossReplay"
STAGE_Y_SCALE = 0.99531555
ACTOR_FIELDS = ("boss_frame", "age", "x", "y", "visible_x", "visible_y", "xp", "yp", "hp", "hp_frame",
                "detector_parent_frame", "defeat_age", "rotation", "aim", "spin_clock", "spin_rotation", "drop_timer",
                "drop_limit", "weapon", "bomb", "blast", "ram", "tank1_clock", "tank2_clock")
STATE_FIELDS = ("wave", "scroll", "background_y", "wave_clock", "wave_delay", "shot_pool", "results_frame", "score",
                "ship_x", "ship_y", "controls", "bombs", "credits", "p1_dead", "boss_dead", "emitter", "ending")
ENDING_FIELDS = ("playing", "ending_frame", "bonus_frame", "ending_bonus_added", "menu_ready", "ship_x", "ship_y",
                 "score", "bombs", "credits", "mission", "stage", "wave", "controls", "difficulty", "primary",
                 "primary_level", "secondary", "secondary_level", "bombs_used", "items_collected")
BOUNDS_FIELDS = ("x_min", "y_min", "x_max", "y_max")
TANK_FIELDS = ("frame", "x", "y", "xp", "yp", "hp_frame", "gone", "rotation", "shot_clock")
DIAMOND_FIELDS = ("frame", "x", "y", "xp", "yp", "hp_frame", "hp", "gone", "shot_clock", "shot_delay",
                  "angle", "aim", "art_rotation")
PICKUP_FIELDS = ("symbol", "label_frame", "x", "y", "rotation", "turning", "vx", "vy", "age")
RESULTS_AUDIO_TOLERANCE = 10
DEFEAT_ATTACHMENTS = {"pdebris", "boss8b", "boss8c", "boss8bdead", "boss8dead", "combo", "1up"}
WRECKS = {"boss8bdead": 991, "boss8dead": 994}


def run_java(classpath, options, pilot=""):
    run = subprocess.run(["java", "-cp", classpath, DRIVER, *map(str, options)], input=pilot,
                         stdout=subprocess.PIPE, text=True, check=True)
    records = defaultdict(lambda: defaultdict(list))
    for kind, tick, *values in csv.reader(run.stdout.splitlines()):
        records[kind][int(tick)].append(tuple(decode(value) if value else None for value in values))
    return records


def run_boss(fixture, rows, classpath, fighter_seeds=()):
    health = defaultdict(list)
    for write in fixture_rows(fixture, "hp", "hp_fields"):
        health[write["tick"]].append(f"{write['symbol']}={write['hp']}")
    ending = next((row["tick"] for row in rows if row["root_frame"] == 393), len(rows))
    restart = next((row["tick"] for row in rows[ending:] if row["root_frame"] == 369), None)
    emitter = fixture_rows(fixture, "crystal_emitter", "crystal_emitter_fields")
    crystals = fixture_rows(fixture, "crystals", "crystals_fields")
    seeds = [";".join(str(row["delay"]) for row in emitter if row["mode"] == mode) for mode in (0, 1)]
    seeds.append(";".join(f"{seed['raw_x']},{seed['width']},{seed['vx']},{seed['vy']}" for seed in crystals))
    seeds.append(";".join(map(str, fighter_seeds)))
    diagnostic = bool(fixture.get("diamond_births"))
    seeds.append(str(diagnostic).lower())
    gate_draws = {}
    if diagnostic:
        births = fixture_rows(fixture, "diamond_births", "diamond_births_fields")
        rolls = fixture_rows(fixture, "diamond_rolls", "diamond_rolls_fields")
        draws = fixture_rows(fixture, "stage_diamond_draws", "stage_diamond_draws_fields")
        gate_draws = {row["tick"]: row["raw_draw"] for row in draws}
        pickups = fixture_rows(fixture, "pickup_loads", "pickup_loads_fields")
        gun_labels = {row["id"]: row["raw_draw"] for row in fixture_rows(fixture, "pickup_labels", "pickup_labels_fields")}
        seeds.append(";".join(str(row["raw_delay"]) for row in births))
        seeds.append(";".join(str(row[field]) for row in rolls for field in ("raw_delay", "raw_angle")))
        seeds.append(";".join(str(draw) for row in pickups if row["id"] in gun_labels for draw in (
            row["accel_draw"], row["drag_x_draw"], row["drag_y_draw"], row["turn_draw"], gun_labels[row["id"]])))
    else:
        seeds.extend(("", "", ""))

    def gate_draw(tick):
        # Sprite 1712 refreshes this gate after the diamonds run. The root observes it on the next row.
        recorded = gate_draws.get(tick - 1)
        if recorded is not None:
            return recorded
        gate = rows[tick].get("diamond_shot_draw")
        if gate is None:
            return ""
        return 0.999 if gate else 0.0

    pilot = "\n".join(seeds) + "\n" + "".join(
        f"{';'.join(health[tick])},{str(tick == ending).lower()},{str(tick == restart).lower()},{gate_draw(tick)}\n"
        for tick in range(1, len(rows)))
    seed, start = fixture["seek"], rows[0]
    options = ("boss", seed["wave"], seed["background_y"], seed["wave_clock"], start["wave_delay"], seed["ship_x"],
               seed["ship_y"], start["score"], start["bombs"], start["credits"], start["mission"])
    return run_java(classpath, options, pilot)


def source_detectors(fixture):
    return {(row["tick"] + 1, row["symbol"]): row
            for row in fixture_rows(fixture, "detectors", "detectors_fields")}


def compare_actors(actors, detectors, native, checks):
    poses = symbol_rows(native, "actor")
    bounds = symbol_rows(native, "bounds")
    first_death = {symbol: min(tick for tick, candidate in actors if candidate == symbol and actors[tick, symbol]["gone"] == 1)
                   for symbol in (986, 991, 994)}
    for key in sorted(actors.keys() | poses.keys()):
        source, sample = actors.get(key), poses.get(key)
        checks.check("Boss display-list presence", key, source is not None, sample is not None)
        if source is None or sample is None:
            continue
        tick, symbol = key
        actual = dict(zip(ACTOR_FIELDS, sample))
        defeat_age = tick - first_death[symbol] + 1 if source["gone"] else 0
        checks.check("Boss defeat callback age", key, defeat_age, actual["defeat_age"])
        for label, fields in (
            ("Actor timeline, HP and health controller", ("boss_frame", "age", "hp", "hp_frame")),
            ("Actor local placement", ("x", "y")),
            ("Cached launch coordinates", ("xp", "yp")),
            ("Bonus drop clock and threshold", ("drop_timer", "drop_limit")),
            ("Core spin clocks", ("spin_clock", "spin_rotation")),
            ("Boss support timers", ("tank1_clock", "tank2_clock")),
        ):
            expected, found = tuple(source[key] for key in fields), tuple(actual[key] for key in fields)
            if any(value is not None for value in expected):
                checks.check(label, key, expected, found, close_coordinates(expected, found, 0.055))
        expected = source["x"], source["y"] * STAGE_Y_SCALE
        found = actual["visible_x"], actual["visible_y"]
        checks.check("Boss hull stage position", key, expected, found, close_coordinates(expected, found, 0.055))
        for field in ("rotation", "aim"):
            value = source[field]
            if value is not None:
                checks.check("Hull rotation and turret aim", (key, field), value, actual[field],
                             same_angle(value, actual[field]))

        detector = detectors.get(key)
        active = detector is not None
        gates = tuple(actual[field] for field in ("weapon", "bomb", "blast", "ram"))
        checks.check("Weapon, bomb, ship-blast and ram gates", key, (active, active, active, False), gates)
        if detector is None:
            checks.check("Detector absent outside the callback window", key, None, bounds.get(key))
            continue
        checks.check("Active detector parent frame", key, detector["detector_parent_frame"], actual["detector_parent_frame"])
        expected = tuple(detector[field] for field in BOUNDS_FIELDS)
        found = bounds.get(key)
        checks.check("Stage-axis detector rectangle", key, expected, found, close_coordinates(expected, found, 0.08))


def compare_attacks(fixture, native, checks):
    casts = nested_events(fixture, "casts")
    for tick in sorted(casts.keys() | native["cast"].keys()):
        source = [row for row in casts.get(tick, ()) if row["linkage"] not in DEFEAT_ATTACHMENTS]
        found = native["cast"].get(tick, ())
        if not source and not found:
            continue
        checks.check("Boss attachment count per tick", tick, len(source), len(found))
        for row, actual in zip(source, found):
            expected = row["symbol"], row["attachment_symbol"], row["x"], row["y"], row["direction"] or 0
            checks.check("Ordered boss attack and bonus attachment type, origin and heading", tick, expected, actual,
                         expected[:2] == actual[:2] and close_coordinates(expected[2:4], actual[2:4])
                         and same_angle(expected[4], actual[4]))
    cues = nested_events(fixture, "audio")
    for tick in sorted(cues.keys() | native["shot_cue"].keys()):
        checks.check("Boss weapon sound cues", tick, len(cues.get(tick, ())), len(native["shot_cue"].get(tick, ())))
    return casts


def compare_root_wrappers(fixture, casts, native, checks):
    attachments = defaultdict(list)
    for tick, rows in casts.items():
        for row in rows:
            if row["linkage"].startswith("shot"):
                attachments[tick].append(row)
    for tick, rows in nested_events(fixture, "world_shots").items():
        attachments[tick].extend(rows)
    for tick, rows in nested_events(fixture, "tank_shots").items():
        attachments[tick].extend(dict(row, attachment_symbol=567) for row in rows)
    for tick in sorted(attachments.keys() | native["wrapper"].keys()):
        rows = sorted(attachments.get(tick, ()), key=lambda row: row["id"])
        found = native["wrapper"].get(tick, ())
        checks.check("All boss and support shot wrappers per tick", tick, len(rows), len(found))
        for row, actual in zip(rows, found):
            expected = row["attachment_symbol"], row["x"], row["y"], row["direction"] or 0
            checks.check("Ordered root shot wrapper type, origin and heading", tick, expected, actual,
                         expected[0] == actual[0] and close_coordinates(expected[1:3], actual[1:3], 0.055)
                         and same_angle(expected[3], actual[3]))


def compare_support(fixture, native, checks):
    births = {symbol: [] for symbol in (1006, 973)}
    for tick, entries in native["support"].items():
        for symbol, *entry in entries:
            births[symbol].append((tick, entry))
    tanks = fixture_rows(fixture, "tank_births", "tank_births_fields")
    tank_samples = {(row["tick"], row["slot"]): row for row in fixture_rows(fixture, "tanks", "tanks_fields")}
    crystals = fixture_rows(fixture, "crystals", "crystals_fields")
    for symbol, group in ((1006, tanks), (973, crystals)):
        actual = births[symbol]
        checks.check("Support tank and crystal birth counts", symbol, len(group), len(actual))
        for source, (tick, sample) in zip(group, actual):
            checks.check("Support actor birth tick", (symbol, source["tick"]), source["tick"] + 1, tick)
            _, _, visible_x, visible_y, width, vx, vy, hp = sample
            pose = tank_samples[source["tick"] + 1, source["slot"]] if symbol == 1006 else source
            expected = pose["x"], pose["y"] * STAGE_Y_SCALE
            found = visible_x, visible_y
            checks.check("Support actor initial position", (symbol, tick), expected, found,
                         close_coordinates(expected, found, 0.07))
            if symbol == 973:
                expected = source["width"], source["vx"], source["vy"], source["hp"]
                found = width, vx, vy, hp
                checks.check("Crystal initialization size, velocity and HP", tick, expected, found,
                             close_coordinates(expected, found, 1e-7))
    for mode, kind in ((0, "crystal_start"), (1, "crystal_interval")):
        emitter = nested_events(fixture, "crystal_emitter")
        source = {tick: [row["delay"] for row in group if row["mode"] == mode] for tick, group in emitter.items()}
        for tick in sorted(source.keys() | native[kind].keys()):
            delays = source.get(tick, [])
            found = [entry[0] for entry in native[kind].get(tick, ())]
            if delays or found:
                checks.check("Crystal emitter interval and callback tick", (mode, tick), delays, found)


def compare_tanks(fixture, native, checks):
    source = {(row["tick"], row["slot"]): row for row in fixture_rows(fixture, "tanks", "tanks_fields")}
    poses = symbol_rows(native, "tank")
    for key in sorted(source.keys() | poses.keys()):
        row, sample = source.get(key), poses.get(key)
        checks.check("Support tank slot presence", key, row is not None, sample is not None)
        if row is None or sample is None:
            continue
        actual = dict(zip(TANK_FIELDS, sample))
        for label, fields in (
            ("Support tank outer frame, health frame and death flags", ("frame", "hp_frame", "gone")),
            ("Support tank shot clock", ("shot_clock",)),
        ):
            checks.check(label, key, tuple(row[field] for field in fields), tuple(actual[field] for field in fields))
        for label, fields in (
            ("Support tank local placement", ("x", "y")),
            ("Support tank cached coordinates", ("xp", "yp")),
        ):
            expected, found = tuple(row[field] for field in fields), tuple(actual[field] for field in fields)
            same_presence = all((value is None) == (sample is None) for value, sample in zip(expected, found))
            checks.check(label, key, expected, found, same_presence and close_coordinates(expected, found))
        aim, found = row["rotation"], actual["rotation"]
        matches = aim == found if aim is None or found is None else same_angle(aim, found)
        checks.check("Support tank turret aim", key, aim, found, matches)

    shots = nested_events(fixture, "tank_shots")
    attacks = native["tank_attack"]
    checks.check("Support tank shot total", "encounter", sum(map(len, shots.values())), sum(map(len, attacks.values())))
    for tick in sorted(shots.keys() | attacks.keys()):
        rows = sorted(shots.get(tick, ()), key=lambda row: row["id"])
        found = attacks.get(tick, ())
        checks.check("Support tank shot count per tick", tick, len(rows), len(found))
        for index, (row, actual) in enumerate(zip(rows, found), 1):
            expected = row["slot"], row["frame"], 567, row["x"], row["y"], row["direction"]
            checks.check("Ordered support tank shots", (tick, index), expected, actual,
                         expected[:3] == actual[:3] and close_coordinates(expected[3:5], actual[3:5], 0.055)
                         and same_angle(expected[5], actual[5]))


def compare_scoped_draws(fixture, rows, native, checks):
    stop = next((row["tick"] for row in rows if row["results_frame"] == 4), len(rows))
    expected_gates = {tick: tuple(row["raw_draw"] for row in group) for tick, group in
                      nested_events(fixture, "stage_diamond_draws").items() if 1 <= tick < stop}
    for tick in sorted(expected_gates.keys() | native["diamond_gate_draw"].keys()):
        checks.check("Shared diamond gate RNG callback", tick, expected_gates.get(tick, ()),
                     tuple(entry[0] for entry in native["diamond_gate_draw"].get(tick, ())))
    for group, kind, fields in (
        ("diamond_births", "diamond_start_draw", ("raw_delay",)),
        ("diamond_rolls", "diamond_attack_draw", ("raw_delay", "raw_angle")),
    ):
        source = nested_events(fixture, group)
        draws = native[kind]
        for tick in sorted(source.keys() | draws.keys()):
            expected = tuple(row[field] for row in source.get(tick, ()) for field in fields)
            checks.check(f"Recorded {group.replace('_', ' ')} RNG callbacks", tick, expected,
                         tuple(entry[0] for entry in draws.get(tick, ())))

    loads = fixture_rows(fixture, "pickup_loads", "pickup_loads_fields")
    labels = {row["id"]: row for row in fixture_rows(fixture, "pickup_labels", "pickup_labels_fields")}
    expected_pickups = {row["tick"] + 1: tuple(row[field] for field in ("accel_draw", "drag_x_draw", "drag_y_draw", "turn_draw"))
                        + (labels[row["id"]]["raw_draw"],) for row in loads if row["id"] in labels}
    actual_pickups = native["pickup_draw"]
    for tick in sorted(expected_pickups.keys() | actual_pickups.keys()):
        checks.check("Ordered gun pickup RNG draws", tick, expected_pickups.get(tick, ()),
                     tuple(entry[0] for entry in actual_pickups.get(tick, ())))


def first_actor_poses(poses):
    first = {}
    for (tick, identity), pose in sorted(poses.items()):
        first.setdefault(identity, (tick, pose))
    return first


def compare_diamonds(fixture, native, checks):
    births = fixture_rows(fixture, "diamond_births", "diamond_births_fields")
    original = {(row["tick"], row["id"]): row for row in fixture_rows(fixture, "diamond_states", "diamond_states_fields")}
    port = symbol_rows(native, "diamond")
    observed_births = first_actor_poses(port)
    checks.check("Inner diamond birth count", "encounter", len(births), len(observed_births))
    source_ids = {}
    remaining = set(observed_births)
    for row in births:
        expected = row["x"], row["y"]
        if not remaining:
            break
        identity = min(remaining, key=lambda key: sum(abs(a - b) for a, b in zip(expected, observed_births[key][1][1:3])))
        remaining.remove(identity)
        source_ids[identity] = row["id"]
        tick, state = observed_births[identity]
        actual = state[1:3]
        checks.check("Inner diamond birth placement", (row["tick"], row["id"]), expected, actual,
                     close_coordinates(expected, actual))
    port = {(tick, source_ids.get(identity, -identity)): dict(zip(DIAMOND_FIELDS, values))
            for (tick, identity), values in port.items()}
    for key in sorted(original.keys() | port.keys()):
        source, actual = original.get(key), port.get(key)
        checks.check("Inner diamond timeline presence", key, source is not None, actual is not None)
        if source is None or actual is None:
            continue
        for label, fields in (
            ("Inner diamond frames, health and clock", ("frame", "hp_frame", "hp", "gone", "shot_clock")),
            ("Inner diamond local pose and cache", ("x", "y", "xp", "yp")),
            ("Inner diamond jewel rotation", ("art_rotation",)),
        ):
            expected, found = tuple(source[key] for key in fields), tuple(actual[key] for key in fields)
            same_presence = all((value is None) == (sample is None) for value, sample in zip(expected, found))
            checks.check(label, key, expected, found, same_presence and close_coordinates(expected, found))
        fields = ("shot_delay", "angle", "aim")
        expected, found = tuple(source[key] for key in fields), tuple(actual[key] for key in fields)
        checks.check("Inner diamond delay and headings", key, expected, found, close_coordinates(expected, found))

    source_shots = {tick: [row for row in sorted(group, key=lambda row: row["id"]) if row["symbol"] == 1004]
                    for tick, group in nested_events(fixture, "world_shots").items()}
    actual_shots = native["diamond_wrapper"]
    for tick in sorted(source_shots.keys() | actual_shots.keys()):
        source, actual = source_shots.get(tick, ()), actual_shots.get(tick, ())
        if not source and not actual:
            continue
        checks.check("Inner diamond shot count per tick", tick, len(source), len(actual))
        for index, (row, (identity, *shot)) in enumerate(zip(source, actual), 1):
            expected = row["depth"], row["attachment_symbol"], row["x"], row["y"], row["direction"]
            found = source_ids.get(identity), *shot
            checks.check("Ordered inner diamond shot ownership and heading", (tick, index), expected, found,
                         expected[:2] == found[:2] and close_coordinates(expected[2:4], found[2:4], 0.055)
                         and same_angle(expected[4], found[4]))


def compare_pickups(fixture, rows, native, checks):
    contacts = nested_events(fixture, "pickup_contacts")
    collected_at = {row["id"]: tick for tick, group in contacts.items() for row in group}
    original = {(row["tick"], row["id"]): row for row in fixture_rows(fixture, "pickup_states", "pickup_states_fields")
                if row["tick"] < collected_at.get(row["id"], len(rows))}
    port = symbol_rows(native, "pickup_pose")
    source_ids = dict(zip(first_actor_poses(port), first_actor_poses(original)))
    port = {(tick, source_ids.get(identity, -identity)): dict(zip(PICKUP_FIELDS, values))
            for (tick, identity), values in port.items()}
    for key in sorted(original.keys() | port.keys()):
        source, actual = original.get(key), port.get(key)
        checks.check("Pickup timeline presence", key, source is not None, actual is not None)
        if source is None or actual is None:
            continue
        checks.check("Pickup sprite and motion clock", key, (source["symbol"], source["age"]),
                     (actual["symbol"], actual["age"]))
        fields = ("x", "y", "rotation", "turning", "vx", "vy")
        expected, found = tuple(source[name] for name in fields), tuple(actual[name] for name in fields)
        checks.check("Pickup trajectory", key, expected, found,
                     close_coordinates(expected[:2], found[:2])
                     and (expected[2] is None or same_angle(expected[2], found[2]))
                     and close_coordinates(expected[3:], found[3:], 0.003))
        if source["symbol"] == 296:
            checks.check("Gun pickup color frame", key, source["label_frame"], actual["label_frame"])

    actual_contacts = native["pickup_contact"]
    for tick in sorted(contacts.keys() | actual_contacts.keys()):
        expected, found = contacts.get(tick, ()), actual_contacts.get(tick, ())
        checks.check("Pickup contact count per tick", tick, len(expected), len(found))
        for row, actual in zip(expected, found):
            source = row["symbol"], row["color"], row["x"], row["y"]
            checks.check("Pickup contact type, color and origin", (tick, row["id"]), source, actual,
                         source[:2] == actual[:2] and close_coordinates(source[2:], actual[2:]))

    equipment = unique(native, "equipment")
    for row in rows[1:]:
        p, pl, s, sl = ending_inventory(row)
        expected = ("VULCAN", "LASER", "PLASMA").index(p), pl, ("NONE", "NUCLEAR", "HOMING").index(s), sl, row["items_collected"]
        checks.check("Weapon inventory and collected items", row["tick"], expected, equipment.get(row["tick"]))


def compare_defeat(fixture, actors, casts, native, states, checks):
    deaths = symbol_rows(native, "death")
    poses = symbol_rows(native, "actor")
    wrecks = symbol_rows(native, "wreck")
    awards = {(row["tick"] + 1, row["symbol"]): row
              for row in fixture_rows(fixture, "awards", "awards_fields")}
    checks.check("Defeat callback ticks", "encounter", sorted(awards), sorted(deaths))
    credit_ticks = []
    for key, award in awards.items():
        tick, symbol = key
        native_death = deaths.get(key)
        expected = award["x"], award["y"], award["boss_age"]
        checks.check("Defeat attachment origin and callback age", key, expected, native_death,
                     close_coordinates(expected, native_death))
        points = states[tick]["score"] - states[tick - 1]["score"]
        checks.check("Score delta on the boss award tick", key, award["score_after"] - award["score_before"], points)
        for cast in casts[tick]:
            if cast["symbol"] != symbol:
                continue
            if cast["linkage"] in ("boss8b", "boss8c"):
                dest = cast["attachment_symbol"]
                source_birth = next(key[0] for key in sorted(actors) if key[1] == dest)
                native_birth = next(((key[0], sample) for key, sample in sorted(poses.items()) if key[1] == dest), None)
                checks.check("Boss form handoff tick", dest, source_birth, native_birth and native_birth[0])
                expected, found = (cast["x"], cast["y"]), native_birth and native_birth[1][2:4]
                checks.check("Boss form handoff origin", dest, expected, found, close_coordinates(expected, found))
            if cast["linkage"] in WRECKS:
                expected, actual = (cast["x"], cast["y"]), wrecks.get((tick, WRECKS[cast["linkage"]]))
                checks.check("Wreck attachment timing and origin", key, expected, actual, close_coordinates(expected, actual))
            if cast["linkage"] == "1up":
                credit_ticks.append(tick)
    checks.check("Spawned extra-credit pickup ticks", "encounter", credit_ticks, sorted(native["credit"]))


def compare_flow(rows, native, checks):
    states = {tick: dict(zip(STATE_FIELDS, sample)) for tick, sample in unique(native, "state").items()}
    for row in rows[1:]:
        tick = row["tick"]
        state = states[tick]
        if row["root_frame"] != 390:
            continue
        expected = row["wave"], bool(row["scroll"]), bool(row["controls"]), row["results_frame"] or 0
        actual = state["wave"], state["scroll"], state["controls"], state["results_frame"]
        checks.check("Wave, scroll, controls and Results", tick, expected, actual)
        checks.check("Backdrop position", tick, row["background_y"], state["background_y"],
                     near(row["background_y"], state["background_y"], 0.07))
        if row["wave_clock"] is not None:
            checks.check("Active wave clock", tick, row["wave_clock"], state["wave_clock"],
                         near(row["wave_clock"], state["wave_clock"], 1e-9))
        checks.check("Wave delay", tick, row["wave_delay"], state["wave_delay"])
        flags = bool(row["p1_dead"]), bool(row["boss_dead"]), row["emitter_frame"] == 2
        checks.check("Boss defeat and crystal-emitter flags", tick, flags,
                     (state["p1_dead"], state["boss_dead"], state["emitter"]))
        checks.check("Root enemy shot pool weight", tick, row["shot_pool"], state["shot_pool"])
        expected, actual = (row["ship_x"], row["ship_y"]), (state["ship_x"], state["ship_y"])
        checks.check("Ship position through Results", tick, expected, actual, close_coordinates(expected, actual, 0.07))
        keys = ("score", "bombs", "credits")
        checks.check("Score and inventory through Results", tick, tuple(row[key] for key in keys),
                     tuple(state[key] for key in keys))
    return states


def ending_inventory(row):
    guns = [(name, row[f"{name}_power"]) for name in ("vulcan", "laser", "plasma")]
    missiles = [(name, row[f"{name}_power"]) for name in ("nuclear", "homing")]
    gun, gun_level = next((pair for pair in guns if pair[1]), ("vulcan", 0))
    missile, missile_level = next((pair for pair in missiles if pair[1]), ("none", 0))
    return gun.upper(), gun_level, missile.upper(), missile_level


def old_ending(source_sha256, classpath, checks):
    fixture = load_reference(CAMPAIGN_REFERENCE, source_sha256)
    rows = fixture_rows(fixture, "trace", "trace_fields")
    cinematic = [row for row in rows if row["root_frame"] == 393]
    start = cinematic[0]
    restart = next(row for row in rows[start["tick"]:] if row["root_frame"] == 369)
    release_tick = restart["tick"] - start["tick"]
    options = ("ending", start["score"], start["bombs"], start["credits"], start["mission"], start["bombs_used"],
               start["items_collected"], *ending_inventory(start), release_tick)
    native = run_java(classpath, options)
    observe_ending(cinematic, restart, native, checks, tick_offset=start["tick"])


def observe_ending(cinematic, restart, native, checks, tick_offset=0):
    states = {tick: dict(zip(ENDING_FIELDS, row)) for tick, row in unique(native, "ending").items()}
    if not states:
        checks.check("Entered the original ending", "ending", True, False)
        return
    entry = cinematic[0]["tick"] - tick_offset
    checks.check("Ending entry tick", "ending", entry, next(iter(states)))
    initial = states[entry]
    keys = ("ship_x", "ship_y", "score", "bombs", "credits", "mission")
    checks.check("Ending entry position, inventory and mission", entry, tuple(cinematic[0][key] for key in keys),
                 tuple(initial[key] for key in keys))
    for frame in (410, 861, 923, 1344, 1428):
        source = next((row for row in cinematic if row["ending_frame"] >= frame), None)
        if source is None:
            continue
        found = next((tick for tick, row in states.items() if row["ending_frame"] >= frame), None)
        expected = source["tick"] - tick_offset
        checks.check("Audio-relative ending milestones", frame, expected, found,
                     found is not None and near(expected, found, RESULTS_AUDIO_TOLERANCE))
    award = next((row for row in cinematic if row["ending_bonus_added"]), None)
    if award is not None:
        found = next(iter(native["ending_bonus"]), None)
        expected = award["tick"] - tick_offset
        checks.check("One-time ending bonus tick", "bonus", expected, found,
                     len(native["ending_bonus"]) == 1 and found is not None
                     and near(expected, found, RESULTS_AUDIO_TOLERANCE))
        checks.check("Ending bonus award", "bonus", award["score"] - cinematic[0]["score"],
                     states[found]["score"] - initial["score"] if found is not None else None)
    menu = next((row for row in cinematic if row["ending_frame"] == 1428), None)
    if menu is not None:
        native_menu = next((row for row in states.values() if row["menu_ready"]), None)
        checks.check("Ending menu ship pose", "terminal", menu["ship_y"], native_menu and native_menu["ship_y"],
                     native_menu is not None and near(menu["ship_y"], native_menu["ship_y"], 5))
    if restart is None:
        return
    release = restart["tick"] - tick_offset
    checks.check("Mission Continue accepted once", release, {release: (True,)}, unique(native, "campaign_continue"))
    native_restart = states.get(release)
    if native_restart is None:
        return
    keys = tuple(key for key in ("ship_x", "ship_y", "score", "bombs", "credits", "mission", "difficulty",
                                 "bombs_used", "items_collected") if key in restart)
    checks.check("Next-mission position, inventory and score", release, tuple(restart[key] for key in keys),
                 tuple(native_restart[key] for key in keys))
    expected_gun, expected_gun_level, expected_missile, expected_missile_level = ending_inventory(restart)
    found = (("VULCAN", "LASER", "PLASMA")[native_restart["primary"]], native_restart["primary_level"],
             ("NONE", "NUCLEAR", "HOMING")[native_restart["secondary"]], native_restart["secondary_level"])
    checks.check("Next-mission weapons", release,
                 (expected_gun, expected_gun_level, expected_missile, expected_missile_level), found)
    checks.check("Next-mission Stage 1 entry", release, (False, 1, 2),
                 (native_restart["playing"], native_restart["stage"], native_restart["wave"]))


def compare_boss(path, source_sha256, classpath):
    fixture = load_reference(path, source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    if [row["tick"] for row in rows] != list(range(len(rows))):
        raise ValueError(f"{path} must record every Stage 8 tick from the initial wave seek")
    actors = keyed_actors(fixture_rows(fixture, "actors", "actors_fields"))
    seeds = {"trace.json": (195, 249, 107), "early-lethal-trace.json": (217, 182, 55),
             "early-lethal-mission-trace.json": (187, 161, 141)}
    fighters = fixture_rows(fixture, "fighter_births", "fighter_births_fields") if "fighter_births" in fixture else ()
    fighter_seeds = tuple(row["effective_x"] for row in fighters) or seeds.get(path.name, ())
    native = run_boss(fixture, rows, classpath, fighter_seeds)
    checks = Comparison()
    compare_actors(actors, source_detectors(fixture), native, checks)
    casts = compare_attacks(fixture, native, checks)
    compare_root_wrappers(fixture, casts, native, checks)
    compare_support(fixture, native, checks)
    compare_tanks(fixture, native, checks)
    states = compare_flow(rows, native, checks)
    if fixture.get("diamond_births"):
        compare_scoped_draws(fixture, rows, native, checks)
        compare_diamonds(fixture, native, checks)
        compare_pickups(fixture, rows, native, checks)
    compare_defeat(fixture, actors, casts, native, states, checks)
    cinematic = [row for row in rows if row["root_frame"] == 393]
    entry = cinematic[0]["tick"]
    checks.check("Stage 8 Results Continue accepted", entry, (True,), unique(native, "results_continue").get(entry))
    restart = next((row for row in rows[entry:] if row["root_frame"] == 369), None)
    observe_ending(cinematic, restart, native, checks)
    print(path.name)
    checks.report("Raiden HQ")


def compare_fighters(path, source_sha256, classpath):
    fixture = load_reference(path, source_sha256)
    rows = fixture_rows(fixture, "trace", "fields")
    native = run_boss(fixture, rows, classpath, fixture["seek"]["fighter_x"])
    turns = {(row["tick"], row["id"]): row for row in fixture_rows(fixture, "fighter_turns", "fighter_turns_fields")}
    expected = {}
    for move in fixture_rows(fixture, "fighter_moves", "fighter_moves_fields"):
        turn = turns.get((move["tick"], move["id"]))
        if turn is not None:
            expected[move["tick"] + 1, move["outer_x"]] = (move["offset_x"], move["offset_y"],
                    turn["new_rotation"], turn["turning"], move["speed"])
    observed = {(tick, x): pose for tick, group in native["fighter"].items() for _, x, *pose in group}
    checks = Comparison()
    for key in sorted(expected.keys() | observed.keys()):
        source, port = expected.get(key), observed.get(key)
        checks.check("Fighter presence", key, source is not None, port is not None)
        if source is not None and port is not None:
            checks.check("Fighter move and turn", key, source, port,
                         close_coordinates(source[:2], port[:2], 1e-6) and same_angle(source[2], port[2])
                         and close_coordinates(source[3:], port[3:], 1e-6))
    last_motion = max(row["tick"] for row in fixture_rows(fixture, "fighter_borders", "fighter_borders_fields")) + 1
    world_shots = nested_events(fixture, "world_shots")
    for tick in range(1, last_motion + 1):
        source_shots = sorted(world_shots.get(tick, ()), key=lambda row: row["id"])
        if any(row["symbol"] != 966 for row in source_shots):
            raise ValueError(f"{path} has a non-fighter wrapper during the fighter probe at tick {tick}")
        port_shots = native["wrapper"].get(tick, ())
        checks.check("Fighter shot count per tick", tick, len(source_shots), len(port_shots))
        for row, port in zip(source_shots, port_shots):
            source = row["attachment_symbol"], row["x"], row["y"], row["direction"] or 0
            checks.check("Ordered fighter shots", tick, source, port,
                         source[0] == port[0] and close_coordinates(source[1:3], port[1:3], 0.055)
                         and same_angle(source[3], port[3]))
    print(path.name)
    checks.report("Raiden HQ fighter")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--fixture", type=Path, help="compare only this targeted capture")
    mode.add_argument("--ending-only", action="store_true", help="compare the independent campaign ending")
    mode.add_argument("--fighters-only", action="store_true", help="compare the original fighter movement probes")
    args = parser.parse_args()
    source_sha256 = hashlib.sha256((ROOT / "r.swf").read_bytes()).hexdigest()
    failures = []
    with tempfile.TemporaryDirectory(prefix="raidenx-stage-eight-java-") as output:
        subprocess.run(["javac", "--release", "11", "-d", output, *sorted(SIMULATION.glob("*.java")), REPLAY],
                       check=True)
        if args.fighters_only:
            paths = sorted(REFERENCE.glob("fighter-*-trace.json"))
            if not paths:
                raise SystemExit("Missing the Raiden HQ fighter reference recordings")
            for path in paths:
                try:
                    compare_fighters(path, source_sha256, output)
                except SystemExit:
                    failures.append(path.name)
            if failures:
                raise SystemExit("Raiden HQ fighter replay differences in " + ", ".join(failures))
            return
        if not args.ending_only:
            recorded_main = REFERENCE / "diamond-pickup-trace.json"
            if not recorded_main.exists():
                recorded_main = REFERENCE / "trace.json"
            fixtures = (args.fixture,) if args.fixture else (recorded_main, REFERENCE / "early-lethal-trace.json",
                                                             REFERENCE / "early-lethal-mission-trace.json")
            for path in fixtures:
                try:
                    compare_boss(path, source_sha256, output)
                except SystemExit:
                    failures.append(path.name)
        if args.fixture is None:
            checks = Comparison()
            old_ending(source_sha256, output, checks)
            print("Independent campaign ending")
            checks.report("Campaign ending")
    if failures:
        raise SystemExit("Raiden HQ replay differences in " + ", ".join(failures))


if __name__ == "__main__":
    main()
