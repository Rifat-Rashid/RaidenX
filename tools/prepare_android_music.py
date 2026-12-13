"""Pack original SWF sound data after matching playback windows to desktop music and effects."""

from argparse import ArgumentParser
from pathlib import Path
import json
import struct
import subprocess
import wave

from prepare_assets import PROJECT, SOURCE_DIGEST, visual_definitions
from hashlib import sha256


def wav_samples(path):
    with wave.open(str(path)) as clip:
        return clip.getparams()[:3], clip.readframes(clip.getnframes())


def pack_effects(source, seen, ffmpeg):
    # Use only original MP3s whose complete Flash playback window matches a WAV.
    effects = {}
    payload = bytearray()
    for mp3, header in source.items():
        if (".mp3", mp3) in seen:
            continue
        symbol, flags, count, seek = struct.unpack("<HBIh", header)
        if flags not in (0x26, 0x2a) or seek < 0:
            raise ValueError(f"Unexpected effect format for sound {symbol}")
        rate = 11025 if flags == 0x26 else 22050
        pcm = subprocess.check_output([ffmpeg, "-v", "error", "-f", "mp3", "-i", "pipe:0",
                                       "-f", "s16le", "-"], input=mp3)
        window = pcm[2*seek:2*(seek+count)]
        name = seen.get((".wav", ((1, 2, rate), window)))
        if not name:
            continue
        if len(window) != 2*count or name in effects:
            raise ValueError(f"Ambiguous or truncated MP3 for {name}")
        effects[name] = dict(codec="mp3", symbol=symbol, rate=rate, seek=seek, samples=count,
                             offset=len(payload), length=len(mp3))
        payload.extend(mp3)
    if len(effects) != 21:
        raise ValueError(f"Expected 21 matching Flash effect clips, found {len(effects)}")
    return effects, payload


def pack_flash_effects(movie, seen, ffmpeg, effects, payload):
    # A single FLV audio tag exposes the SWF sound flags and raw coded bytes to
    # the reference decoder. Only the bytes after the DefineSound header ship.
    added = 0
    for kind, body in visual_definitions(movie):
        if kind != 14 or body[2] >> 4 not in (1, 6):
            continue
        symbol, flags, count = struct.unpack_from("<HBI", body)
        if flags not in (0x16, 0x1b, 0x66, 0x6a):
            raise ValueError(f"Unexpected Flash sound flags for {symbol}")
        codec = "adpcm" if flags >> 4 == 1 else "nellymoser"
        channels = 1 + (flags & 1)
        rate = 11025 if flags & 12 == 4 else 22050
        sound = body[7:]
        size = len(sound) + 1
        tag = (b"FLV\x01\x04" + (9).to_bytes(4, "big") + bytes(4) +
               b"\x08" + size.to_bytes(3, "big") + bytes(7) + bytes([flags]) + sound +
               (size + 11).to_bytes(4, "big"))
        pcm = subprocess.check_output([ffmpeg, "-v", "error", "-f", "flv", "-i", "pipe:0",
                                       "-f", "s16le", "-"], input=tag)
        # The score counter plays a 1471-frame clip fifteen times. The old
        # title export of sound 46 also plays the two codes in the final padding.
        plays = 15 if symbol == 1060 else 1
        windows = (count, count + 2) if symbol == 46 else (count,)
        start = len(payload)
        for frames in windows:
            size = frames * 2 * channels
            if len(pcm) < size:
                raise ValueError(f"Truncated Flash sound {symbol}")
            name = seen.get((".wav", ((channels, 2, rate), pcm[:size] * plays)))
            if not name:
                if symbol in (181, 239, 246):  # Unused by this port.
                    continue
                raise ValueError(f"Cannot match {codec} sound {symbol}, {frames} frames")
            if name in effects:
                raise ValueError(f"Ambiguous sound {symbol} for {name}")
            if len(payload) == start:
                payload.extend(sound)
            spec = dict(codec=codec, symbol=symbol, rate=rate, samples=frames * plays,
                        offset=start, length=len(sound))
            if plays != 1:
                spec["plays"] = plays
            if channels != 1:
                spec["channels"] = channels
            effects[name] = spec
            added += 1
    if added != 33:
        raise ValueError(f"Expected 33 Nellymoser and ADPCM windows, found {added}")


def save_or_check(path, data, check):
    if check:
        if json.loads(path.read_bytes()) != data:
            raise ValueError(f"Stale {path}. Run prepare_android_music.py after exporting audio.")
    else:
        path.parent.mkdir(parents=True, exist_ok=True)
        if path.stem == "audio-probes":
            text = "{\n" + ",\n".join(f"  {json.dumps(k)}: {json.dumps(v)}" for k, v in data.items()) + "\n}"
        else:
            text = json.dumps(data, indent=2)
        path.write_text(text + "\n", encoding="utf8", newline="\n")


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--check", action="store_true")
    parser.add_argument("--reference-dir", type=Path, help="Write or check optional full-length FLAC references")
    parser.add_argument("--decoded-dir", type=Path, help="Compare PCM exported by the Android audio tests")
    args = parser.parse_args()
    movie = args.swf.read_bytes()
    if sha256(movie).hexdigest() != SOURCE_DIGEST:
        parser.error("Expected the supplied RaidenX SWF")
    source = {body[9:]: body[:9] for kind, body in visual_definitions(movie)
              if kind == 14 and body[2] >> 4 == 2}
    output = args.reference_dir
    if output and not args.check:
        output.mkdir(parents=True, exist_ok=True)
    directory = PROJECT / "core/assets/audio"
    aliases, seen, tracks, checks = {}, {}, {}, {}
    for path in sorted(directory.iterdir()):
        if path.suffix not in (".mp3", ".wav"):
            continue
        # Different WAV headers can describe exactly the same playback samples.
        audio = wav_samples(path) if path.suffix == ".wav" else path.read_bytes()
        canonical = seen.setdefault((path.suffix, audio), path.name)
        if canonical != path.name:
            aliases[path.name] = canonical

    def decode(path):
        return subprocess.check_output([args.ffmpeg, "-v", "error", "-i", str(path), "-f", "s16le", "-"])

    def stream(name, rate, audio, symbol):
        count = len(audio) // 2
        # A compact set of independent PCM probes for the on-device decoder.
        offsets = [0, count // 4, count // 2, 3 * count // 4, count - 96]
        if name == "menu-cycle":
            offsets.extend([1024, len(converted) // 2 - 48])
        checks[name] = {"rate": rate, "samples": count, "probes": [
            [i, *struct.unpack_from("<96h", audio, 2*i)] for i in offsets]}
        if args.decoded_dir:
            decoded = (args.decoded_dir / (name + ".pcm")).read_bytes()
            if len(decoded) != len(audio):
                raise ValueError(f"Incorrect sample count for {name}")
            differences = (abs(a[0] - b[0]) for a, b in zip(struct.iter_unpack("<h", audio),
                                                             struct.iter_unpack("<h", decoded)))
            peak = max(differences)
            print(f"{name}: {count} samples, peak 16-bit difference {peak}")
            if peak > (12 if name == "menu-cycle" else 4):
                raise ValueError(f"Incorrect sample window or waveform for {name}")
        if not output:
            return
        target = output / (name + ".flac")
        if not args.check:
            subprocess.run([args.ffmpeg, "-v", "error", "-y", "-f", "s16le", "-ar", str(rate),
                            "-ac", "1", "-i", "-", "-map_metadata", "-1", "-bitexact", str(target)],
                           input=audio, check=True)
        header = target.read_bytes()[:26]
        if (header[:4] != b"fLaC" or int.from_bytes(header[18:21], "big") >> 4 != rate
                or decode(target) != audio):
            raise ValueError(f"Music differs from SWF sound {symbol}: {target}")
        print(f"{target.name} matches sound {symbol}: {len(audio) // 2} samples at {rate} Hz")

    cycle = {}
    for track in sorted(directory.glob("*.mp3")):
        symbol, flags, samples, seek = struct.unpack("<HBIh", source[track.read_bytes()])
        if flags not in (0x26, 0x2a) or seek < 0:
            raise ValueError(f"Unexpected mono music header for {symbol}")
        rate = 11025 if flags == 0x26 else 22050
        tracks[track.stem] = dict(symbol=symbol, rate=rate, seek=seek, samples=samples)
        audio = decode(track)[seek * 2:(seek + samples) * 2]
        if len(audio) != samples * 2:
            raise ValueError(f"Incomplete audio in {track}")
        if track.stem in ("title", "menu"):
            cycle[track.stem] = rate, audio
        else:
            stream(track.stem, rate, audio, symbol)

    # Flash continues into the menu without opening a second Android player.
    rate, intro = cycle["title"]
    menu_rate, menu = cycle["menu"]
    converted = subprocess.check_output([args.ffmpeg, "-v", "error", "-f", "s16le", "-ar", str(rate),
                                         "-ac", "1", "-i", "-", "-ar", str(menu_rate), "-f", "s16le", "-"],
                                        input=intro)
    if len(converted) * rate != len(intro) * menu_rate:
        raise ValueError("Menu intro duration changed during resampling")
    stream("menu-cycle", menu_rate, converted + menu, "1055 + 1057")
    effects, payload = pack_effects(source, seen, args.ffmpeg)
    pack_flash_effects(movie, seen, args.ffmpeg, effects, payload)
    # Stage 8 stops the satellite sound early using an OutPoint in 44.1 kHz units.
    defeat = json.loads((directory.parent / "stage8-diamonds-manifest.json").read_bytes())["defeat_sound"]
    name = Path(defeat["path"]).name
    full = effects["satellite-flash.wav"]
    fmt, pcm = wav_samples(directory / "satellite-flash.wav")
    short_fmt, short_pcm = wav_samples(directory / name)
    if (full["symbol"] != defeat["symbol"] or full["seek"] != defeat["seek_samples"]
            or full["rate"] != defeat["sample_rate"] or fmt != short_fmt
            or defeat["out_point"] * full["rate"] != defeat["samples"] * 44100
            or len(short_pcm) != 2 * defeat["samples"] or not pcm.startswith(short_pcm)):
        raise ValueError("Stage 8 defeat cue differs from its original Flash sound window")
    effects[name] = dict(full, samples=defeat["samples"])
    bank = PROJECT / "app/src/main/assets/effects.bin"
    if args.check:
        if bank.read_bytes() != payload:
            raise ValueError("Stale SWF effects bank")
    else:
        bank.write_bytes(payload)
    print(f"{len(effects)} original effects in {len(payload):,} bytes")
    save_or_check(PROJECT / "app/src/main/assets/audio-bank.json",
                  {"tracks": tracks, "aliases": aliases, "effects": effects}, args.check)
    save_or_check(PROJECT / "app/src/androidTest/assets/audio-probes.json", checks, args.check)
    print(f"{len(tracks)} original MP3 windows, {len(checks)} playback streams and {len(aliases)} aliases")


if __name__ == "__main__":
    main()
