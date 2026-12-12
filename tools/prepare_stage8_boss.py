"""Export the original Raiden HQ boss shells, registered effects, and cues."""

import argparse
from hashlib import sha256
import json
from pathlib import Path
import struct
import subprocess
from tempfile import TemporaryDirectory
import wave

from PIL import Image

from prepare_assets import PROJECT, RASTER_SCALE, SOURCE_DIGEST, checked_call, visual_definitions
from prepare_satellite_assets import save_checked_atlas
from prepare_stage2_boss import source_audio
from prepare_stage5_boss import BitReader, FactoryPoses, PIVOT, flash_tracks, render
from prepare_stage6_boss import placements, timeline


FIRST_DEFEAT = 6
PHASES = {
    986: {"controller": 985, "collider": 984, "stage_depth": 3, "end": 46,
          "body_end": 24, "smoke_end": 6, "smoke_depths": (11, 16, 21, 26),
          "debris_frame": 4, "debris_count": 16, "debris_call_index": 8,
          "tint": bytes.fromhex("a558a0600000"), "next_symbol": 991, "next_y_offset": 10},
    991: {"controller": 990, "collider": 989, "stage_depth": 2, "end": 18,
          "body_end": 15, "smoke_end": 6, "smoke_depths": (11, 16, 21),
          "debris_frame": 9, "debris_count": 12, "debris_call_index": 7,
          "tint": bytes.fromhex("a558a0600000"), "next_symbol": 994, "next_y_offset": 0,
          "wreck_symbol": 1009, "wreck_exit_y": 389},
    994: {"controller": 993, "collider": 992, "stage_depth": 1, "end": 43,
          "body_end": 15, "smoke_end": 16, "smoke_depths": (9, 14, 19),
          "debris_frame": 7, "debris_count": 16, "debris_call_index": 8,
          "tint": bytes.fromhex("a5fed87f8000"), "wreck_symbol": 1011, "wreck_exit_y": 462},
}
PULSE = 968
PULSE_COUNT = 31
BURST_STARTS = {24: 11, 26: 13, 28: 14, 13: 16, 30: 16, 32: 17, 15: 18, 3: 19,
                17: 19, 5: 21, 19: 21, 7: 22, 21: 22, 9: 24, 11: 25}
SOUNDS = {
    "blast": (130, [(985, 7), (993, 8)], "audio/stage5-boss-defeat.wav"),
    "transition": (108, [(990, 7)], "audio/stage5-boss-final-transition.wav"),
    "large_blast": (137, [(993, 7)], "audio/stage5-boss-large-defeat.wav"),
    "enemy_shot": (1058, [], "audio/stage5-boss-enemy-shot.wav"),
}


def verify_layout(poses):
    sprites = poses.sprites
    of_depth = {symbol: placements(sprites[symbol], 1, {1}) for symbol in PHASES}
    if of_depth != {symbol: {1: (phase["controller"], 0, 0, 1, 1)} for symbol, phase in PHASES.items()}:
        raise ValueError("The three Raiden HQ boss controllers changed registration")
    for outer, phase in PHASES.items():
        collider = sprites[phase["collider"]]
        hits = [part[3:] for frame, kind, part in timeline(collider)
                if frame == 2 and kind == 26 and part[:3] == b"\x09\x03\x00"]
        if hits != [phase["tint"]]:
            raise ValueError(f"Source hit transform changed for sprite {outer}")
        controller = sprites[phase["controller"]]
        removals = {(frame, struct.unpack("<H", part)[0]) for frame, kind, part in timeline(controller)
                    if kind == 28}
        end_of_body = {(phase["body_end"], 3)}
        end_of_smoke = {(phase["smoke_end"], depth) for depth in phase["smoke_depths"]}
        if not (end_of_body | end_of_smoke).issubset(removals):
            raise ValueError(f"Sprite {outer} changed the retained body or smoke lifetime")
        action, = (part for frame, kind, part in timeline(controller) if frame == FIRST_DEFEAT and kind == 12)
        # Push 0.0 and the constant-pool index for "generate", then CallFunction and Pop.
        generate = bytes.fromhex("960b0006000000000000000008") + bytes([phase["debris_call_index"]]) + b"\x3d\x17"
        if action.count(generate) != phase["debris_count"]:
            raise ValueError(f"Unexpected particle generation count in sprite {outer}")
    if struct.unpack_from("<H", sprites[PULSE], 2)[0] != PULSE_COUNT:
        raise ValueError("The shared Raiden HQ core pulse changed duration")


def smoke_layout(poses):
    result = {}
    for outer, phase in PHASES.items():
        parts = placements(poses.sprites[phase["controller"]], 4, phase["smoke_depths"])
        emitters = []
        for depth in phase["smoke_depths"]:
            symbol, x, y, sx, sy = parts[depth]
            if symbol != 19 or sx != sy:
                raise ValueError(f"Sprite {outer} has an unexpected emitter at depth {depth}")
            emitters.append({"x": x, "y": y, "scale": sx})
        result[outer] = emitters
    return result


def live_sequences(poses):
    pulse = [poses.pose(PULSE, frame) for frame in range(1, PULSE_COUNT + 1)]
    shell = {
        986: [(983, None)],
        991: [(988, poses.pose(988, 1, replace=(PULSE, core))) for core in pulse],
        994: [(PULSE, core) for core in pulse],
    }
    result = {}
    for outer, phase in PHASES.items():
        for state, frame in (("intact", 1), ("hit", 2)):
            result[f"{outer}_{state}"] = [
                poses.pose(phase["controller"], 1, {3},
                           replace=(phase["collider"], poses.pose(phase["collider"], frame, {3},
                                                                 replace=(source, alias) if alias else None)))
                for source, alias in shell[outer]
            ]
    result.update({
        "991_wreck": [poses.pose(1009, 1)],
        "994_wreck": [poses.pose(1011, 1)],
        **{f"debris_{frame}": [poses.pose(315, frame, {1})] for frame in (4, 9, 7)},
    })
    return result


def effect_sequences(poses):
    burst_start = {}
    for frame, kind, part in timeline(poses.sprites[993]):
        if kind == 26 and part[0] & 2:
            depth, symbol = struct.unpack_from("<HH", part, 1)
            if symbol == 554:
                burst_start[depth] = frame
    if burst_start != BURST_STARTS:
        raise ValueError("The final defeat's nested burst placements changed")

    bursts = [poses.pose(554, frame) for frame in range(1, 13)]
    final = []
    for frame in range(FIRST_DEFEAT, PHASES[994]["end"] + 1):
        children = {(depth, 554): bursts[min(frame - start, 11)]
                    for depth, start in burst_start.items() if start <= frame}
        depths = {depth for depth, _ in children}
        if 8 <= frame < 19:
            depths.add(34)
        final.append(poses.remap(993, frame, depths, children))
    return {
        "986_core_flash": [poses.enlarged(109)],
        "986_fade_flash": [poses.enlarged(129)],
        "991_defeat": [poses.pose(990, frame, {11, 12, 13}) for frame in range(FIRST_DEFEAT, PHASES[991]["end"] + 1)],
        "994_defeat": final,
    }


def pack(output, name, groups):
    max_width = 2048
    unique = {}
    references = {}
    for group, frames in groups.items():
        references[group] = []
        for frame in frames:
            if frame is None:
                references[group].append(None)
                continue
            box, tile = frame
            key = (box, sha256(tile.tobytes()).digest())
            unique.setdefault(key, tile)
            references[group].append(key)

    shelves = []
    packed = []
    registered = {None: None}
    height = 0
    center = PIVOT * RASTER_SCALE
    for key, tile in sorted(unique.items(), key=lambda entry: -entry[1].height):
        padded_width = tile.width + 2
        if padded_width > max_width:
            raise ValueError(f"A frame exceeds the Raiden HQ {name} atlas width")
        shelf = next((row for row in shelves if row[0] + padded_width <= max_width), None)
        if shelf is None:
            shelf = [0, height]
            shelves.append(shelf)
            height += tile.height + 2
        x, y = shelf[0] + 1, shelf[1] + 1
        shelf[0] += padded_width
        packed.append(((x, y), tile))
        left, top = key[0][:2]
        registered[key] = [x, y, tile.width, tile.height, center - left, center - top]
    if height > 4096:
        raise ValueError(f"The Raiden HQ {name} atlas exceeds 4096 pixels")
    atlas = Image.new("RGBA", (max(row[0] for row in shelves), height))
    for position, tile in packed:
        atlas.paste(tile, position)
    path = f"gfx/stage8-boss-{name}.png"
    save_checked_atlas(output / path, atlas, packed)
    return {"path": path, "frames": {group: [registered[key] for key in keys] for group, keys in references.items()}}


def verify_audio(ffdec, ffmpeg, swf, definitions, poses, scratch):
    placements = {symbol: [] for symbol, _, _ in SOUNDS.values()}
    shot_sites = []
    for sprite in (985, 990, 993, *PHASES):
        for frame, kind, part in timeline(poses.sprites[sprite]):
            if kind == 15:
                symbol, envelope = struct.unpack("<HB", part)
                if envelope or symbol not in placements:
                    raise ValueError(f"Unexpected sound in sprite {sprite} frame {frame}")
                placements[symbol].append((sprite, frame))
            elif kind == 12 and b"bsound\0" in part and b"start\0" in part:
                shot_sites.append((sprite, frame))
    if shot_sites != [(986, 1), (994, 1)]:
        raise ValueError("Unexpected Raiden HQ shot callback placements")
    exported = scratch / "sounds"
    symbols = ",".join(str(symbol) for symbol, _, _ in SOUNDS.values())
    checked_call(ffdec + ["-selectid", symbols, "-export", "sound", str(exported), str(swf)])
    raw = {struct.unpack_from("<H", body)[0]: body for kind, body in definitions if kind == 14}
    result = {}
    for name, (symbol, expected, path) in SOUNDS.items():
        if placements[symbol] != expected:
            raise ValueError(f"Unexpected timeline placements for sound {symbol}")
        source, samples, seek = source_audio(raw[symbol], exported, symbol)
        pcm = subprocess.check_output([str(ffmpeg), "-hide_banner", "-loglevel", "error", "-i", str(source),
                                       "-f", "s16le", "-c:a", "pcm_s16le", "-"])
        end = (seek + samples) * 2
        if len(pcm) < end:
            raise ValueError(f"Sound {symbol} is shorter than its authored sample window")
        with wave.open(str(PROJECT / "core/assets" / path), "rb") as shared:
            metadata = (shared.getnchannels(), shared.getsampwidth(), shared.getframerate(), shared.getnframes())
            if metadata != (1, 2, 11025, samples) or shared.readframes(samples) != pcm[seek * 2:end]:
                raise ValueError(f"Shared sound {symbol} differs from the Raiden HQ source")
        result[name] = {"path": path, "symbol": symbol, "source_placements": expected, "sample_rate": 11025,
                        "samples": samples, "seek_samples": seek}
    result["enemy_shot"]["source_callbacks"] = {
        986: {"source_frame": 1, "counter_initials": [-30, -40, -50], "counter_threshold": 120},
        994: {"source_frame": 1, "first_counter": 361, "last_counter": 449, "counter_reset": 451},
    }
    return result


def body_opacity(poses, phase):
    stop = phase["body_end"]
    opacity = {}
    for frame, kind, part in timeline(poses.sprites[phase["controller"]]):
        if FIRST_DEFEAT <= frame < stop and kind == 26 and part[:3] == b"\x09\x03\x00":
            opacity[frame] = BitReader(part[3:]).opacity()
    if opacity and (list(opacity) != list(range(FIRST_DEFEAT + 1, stop)) or opacity[stop - 1] != 0):
        raise ValueError("An HQ body fade does not cover its authored display interval")
    return [opacity.get(frame, 1) for frame in range(FIRST_DEFEAT, stop)]


def defeat_metadata(poses):
    result = {}
    for outer, phase in PHASES.items():
        record = {
            "controller": phase["controller"],
            "source_frames": [FIRST_DEFEAT, phase["end"]],
            "total_ticks": phase["end"] - FIRST_DEFEAT,
            "retained_body_ticks": phase["body_end"] - FIRST_DEFEAT,
            "retained_smoke_ticks": phase["smoke_end"] - FIRST_DEFEAT,
            "body_opacity": body_opacity(poses, phase),
            "debris": {"source_symbol": 315, "source_frame": phase["debris_frame"],
                       "count": phase["debris_count"], "root_depth": 226, "spawn_age": 0},
        }
        if "next_symbol" in phase:
            record["successor"] = {"symbol": phase["next_symbol"], "y_offset": phase["next_y_offset"], "spawn_age": 0}
        if "wreck_symbol" in phase:
            record["wreck"] = {"source_symbol": phase["wreck_symbol"], "exit_y": phase["wreck_exit_y"],
                               "root_depth": 37, "spawn_age": 0, "scroll_step": 2}
        result[outer] = record
    return result


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--ffdec", required=True, type=Path)
    parser.add_argument("--ffmpeg", required=True, type=Path)
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--output", type=Path, default=PROJECT / "core/assets")
    parser.add_argument("--scratch-dir", type=Path)
    args = parser.parse_args()
    source = args.swf.read_bytes()
    if sha256(source).hexdigest() != SOURCE_DIGEST:
        parser.error("The Raiden HQ boss mapping applies to the supplied RaidenX revision")
    (args.output / "gfx").mkdir(parents=True, exist_ok=True)

    definitions = visual_definitions(source)
    poses = FactoryPoses(definitions)
    verify_layout(poses)
    ffdec = ["java", "-jar", str(args.ffdec.resolve())]
    with TemporaryDirectory(prefix="raidenx-stage8-boss-", dir=args.scratch_dir) as work:
        scratch = Path(work)
        live = live_sequences(poses)
        effects = effect_sequences(poses)
        images = render(ffdec, poses, live | effects, scratch)
        if any(frame is None for name in live for frame in images[name]):
            raise ValueError("A Raiden HQ live, wreck, or particle pose is unexpectedly empty")
        if [frame is not None for frame in images["991_defeat"]] != [False] + [True] * 11 + [False]:
            raise ValueError("The middle shell's visible defeat interval changed")
        if [frame is not None for frame in images["994_defeat"]] != [False] * 2 + [True] * 27 + [False] * 9:
            raise ValueError("The final core's visible defeat interval changed")
        manifest = {
            "source_sha256": SOURCE_DIGEST,
            "source_frame_rate": 60,
            "pixels_per_unit": RASTER_SCALE,
            "stage_scale_y": 65229 / 65536,
            "stage_depths": {symbol: phase["stage_depth"] for symbol, phase in PHASES.items()},
            "pulse_frames": PULSE_COUNT,
            "live": pack(args.output, "live", {name: images[name] for name in live}),
            "effects": pack(args.output, "effects", {name: images[name] for name in effects}),
            "effect_source_frames": {"991_defeat": [990, 6, 18], "994_defeat": [993, 6, 43]},
            "smoke_emitters": smoke_layout(poses),
            "flash_tracks": flash_tracks(poses, 985, {12: (109, "986_core_flash"), 11: (129, "986_fade_flash")},
                                         FIRST_DEFEAT, [(1, 12), (7, 33)]),
            "defeat": defeat_metadata(poses),
            "sounds": verify_audio(ffdec, args.ffmpeg.resolve(), args.swf.resolve(), definitions, poses, scratch),
        }
    (args.output / "stage8-boss-manifest.json").write_text(json.dumps(manifest, indent=2) + "\n", encoding="utf-8")
    print("Exported Raiden HQ's three boss phases, original hit poses, wrecks, effects, and source cues.")


if __name__ == "__main__":
    main()
