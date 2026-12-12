"""Build Android streams using Flash's sample windows. Check by decoding every FLAC."""

from argparse import ArgumentParser
from pathlib import Path
import struct
import subprocess

from prepare_assets import PROJECT, visual_definitions


def main():
    parser = ArgumentParser(description=__doc__)
    parser.add_argument("--ffmpeg", default="ffmpeg")
    parser.add_argument("--swf", type=Path, default=PROJECT / "r.swf")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args()
    source = {body[9:]: body[:9] for kind, body in visual_definitions(args.swf.read_bytes())
              if kind == 14 and body[2] >> 4 == 2}
    output = PROJECT / "app/src/main/assets/music"
    if not args.check:
        output.mkdir(parents=True, exist_ok=True)

    def decode(path):
        return subprocess.check_output([args.ffmpeg, "-v", "error", "-i", str(path), "-f", "s16le", "-"])

    def stream(name, rate, audio, symbol):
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
    for track in sorted((PROJECT / "core/assets/audio").glob("*.mp3")):
        symbol, flags, samples, seek = struct.unpack("<HBIh", source[track.read_bytes()])
        if flags not in (0x26, 0x2a) or seek < 0:
            raise ValueError(f"Unexpected mono music header for {symbol}")
        rate = 11025 if flags == 0x26 else 22050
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


if __name__ == "__main__":
    main()
