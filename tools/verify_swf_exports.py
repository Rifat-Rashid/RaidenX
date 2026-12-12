"""Check FFDec export coverage against the original RaidenX character IDs."""

import argparse
from hashlib import sha256
from pathlib import Path
import struct
import wave
from xml.etree import ElementTree

from prepare_assets import PROJECT, SOURCE_DIGEST, visual_definitions


def check_svg(path, morph):
    svg = ElementTree.parse(path).getroot()
    if not any(element.get("d") for element in svg.iter("{http://www.w3.org/2000/svg}path")):
        raise ValueError(f"Missing vector paths in {path}")
    if morph and not any(element.tag.endswith("}animate") for element in svg.iter()):
        raise ValueError(f"Missing morph animation in {path}")
    for element in svg.iter():
        link = element.get("{http://www.w3.org/1999/xlink}href")
        if link and not link.startswith(("#", "data:")):
            raise ValueError(f"External SVG reference in {path}: {link}")


def verify(output):
    swf = (PROJECT / "r.swf").read_bytes()
    if sha256(swf).hexdigest() != SOURCE_DIGEST:
        raise ValueError("The supplied revision differs from the reference game")
    print(f"r.swf SHA-256 {SOURCE_DIGEST}")
    definitions = visual_definitions(swf)
    groups = {
        "vector/shapes": {2, 22, 32},
        "vector/morphshapes": {46},
        "resources/images": {6, 20, 21, 35, 36},
        "resources/texts": {11, 33, 37},
        "resources/sounds": {14},
        "resources/fonts": {48},
    }
    for folder, kinds in groups.items():
        expected = set()
        for kind, data in definitions:
            if kind not in kinds:
                continue
            symbol = struct.unpack_from("<H", data)[0]
            # DefineFont2 stores NumGlyphs directly after its length-prefixed name.
            if kind == 48 and struct.unpack_from("<H", data, 5 + data[4])[0] == 0:
                print(f"Font {symbol} has no embedded glyphs")
                continue
            expected.add(symbol)
        found = set()
        for path in (output / folder).iterdir():
            if folder == "resources/sounds" and path.name == "-1.wav":
                with wave.open(str(path)) as sound:
                    if sound.getnframes():
                        raise ValueError("Unexpected stream samples in -1.wav")
                continue
            symbol = int(path.stem.split("_")[0])
            if symbol in found or not path.stat().st_size:
                raise ValueError(f"Duplicate or empty export: {path}")
            if folder.startswith("vector/"):
                check_svg(path, folder == "vector/morphshapes")
            found.add(symbol)
        if expected != found:
            raise ValueError(f"{folder} missing {expected - found}, unexpected {found - expected}")
        print(f"{folder} matched {len(found)} source IDs")

    def script_paths(folder, suffix):
        base = output / folder / "scripts"
        return {path.relative_to(base).with_suffix("") for path in base.rglob("*" + suffix)}

    scripts = script_paths("actionscript", ".as")
    bytecode = script_paths("pcode", ".pcode")
    if scripts != bytecode or len(scripts) != 5966:
        raise ValueError(f"Expected 5966 pairs, got {len(scripts)} scripts and {len(bytecode)} P-code files")
    print(f"{len(scripts)} paired ActionScript and P-code paths")


if __name__ == "__main__":
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--output", type=Path, default=PROJECT / "reverse_engineering")
    verify(parser.parse_args().output)
