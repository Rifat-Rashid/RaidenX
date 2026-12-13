"""Check Android artwork, API 23 desugaring, audio packaging, ABIs and 16 KiB alignment."""

import argparse
import json
import math
from pathlib import Path
import struct
import wave
from zipfile import ZIP_STORED, ZipFile


PAGE_SIZE = 16 * 1024
ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}


def verify_vectors(archive, prefix, bank, expected):
    name = f"gfx/{bank}.rxv"
    data = archive.read(prefix + name)
    source = Path(__file__).resolve().parents[1]
    if data != (source / 'app/src/main/assets' / name).read_bytes():
        raise ValueError(f'Packaged {bank} data differs from the generated bank')
    magic, count = struct.unpack_from(">4sH", data)
    if magic != b'RXV1' or count != expected:
        raise ValueError('Unexpected vector artwork bank')
    sizes = {}
    pos = 6
    for _ in range(count):
        length, = struct.unpack_from(">H", data, pos)
        pos += 2
        path = data[pos:pos+length].decode('ascii')
        pos += length
        width, height, size = struct.unpack_from(">HHI", data, pos)
        pos += 8 + size
        if path in sizes or prefix + path in archive.namelist() or prefix + path + '.ref' in archive.namelist():
            raise ValueError(f'Duplicate vector texture {path}')
        with (source / 'core/assets' / path).open('rb') as original:
            if (width, height) != struct.unpack_from(">II", original.read(24), 16):
                raise ValueError(f'Wrong vector dimensions for {path}')
        sizes[path] = width, height
    print(f'  Verified {count} {bank} textures, {archive.getinfo(prefix + name).compress_size:,} packaged bytes')
    return sizes


def verify_cinematics(archive, prefix):
    """Check every display list and atlas reference as shipped, including the empty index zero."""
    names = {s[len(prefix):] for s in archive.namelist() if s.startswith(prefix)}
    for stem in ("menu-motion", "factory-takeoff", "ending-scene", "menu-button-start",
                 "menu-launch-confirm", "startup-intro"):
        if any(s.startswith(f"gfx/{stem}-") and s.endswith((".png", ".jpg")) for s in names):
            raise ValueError(f"Legacy frame sheets still packaged for {stem}")
    vectors = verify_vectors(archive, prefix, 'portraits', 108)
    pages = [vectors[f"gfx/cinema-{page}.png"] for page in range(3)]
    entry = struct.Struct(">B4H6f7hbf")
    for name, symbol, frames in (("menu-motion", 1188, 2329), ("factory-takeoff", 1674, 1486),
                                 ("ending-scene", 1819, 1428)):
        data = archive.read(prefix + name + ".layers")
        magic, source, count, placements = struct.unpack_from(">4sHHH", data)
        if (magic, source, count) != (b"RX01", symbol, frames + 1) or not placements:
            raise ValueError(f"Unexpected timeline header for {name}")
        pos = 10
        for _ in range(placements):
            page, x, y, w, h, *transform = entry.unpack_from(data, pos)
            if (page >= len(pages) or not w or not h or x + w > pages[page][0]
                    or y + h > pages[page][1] or not all(map(math.isfinite, transform))):
                raise ValueError(f"Invalid image placement in {name} at byte {pos}")
            pos += entry.size
        used = set()
        for _ in range(count):
            size = data[pos]
            used.update(struct.unpack_from(f">{size}H", data, pos + 1))
            pos += 1 + size * 2
        if pos != len(data) or used != set(range(placements)):
            raise ValueError(f"Incorrect frame or placement references in {name}")
    print("  Cinematic display lists and atlas bounds verified")


def verify_gameplay(archive, prefix):
    names = {s[len(prefix):] for s in archive.namelist() if s.startswith(prefix)}
    assets = json.loads(archive.read(prefix + "asset-manifest.json"))
    if [stage["id"] for stage in assets["stages"]] != list(range(1, 9)):
        raise ValueError("Missing stage in the campaign")
    required = {"gfx/boss-damage-smoke.png", "boss-damage-smoke.json", "red-bomb-layers.json",
                "gfx/weapons/red-bomb-launch.png", "gfx/weapons/red-bomb-glows.png"}
    for stage in assets["stages"]:
        required.update(f'{stage["strip_prefix"]}{index}.png' for index in range(stage["strip_count"]))
    projectiles = json.loads(archive.read(prefix + "projectile-atlas.json"))
    required.add(projectiles["texture"])
    effects = json.loads(archive.read(prefix + "boss-effects.json"))
    required.add(effects["path"])
    if sum(map(len, effects["bursts"].values())) != 263:
        raise ValueError("Missing boss animation frames")
    logical = names.union(verify_vectors(archive, prefix, 'combat', 233))
    terrain = verify_vectors(archive, prefix, 'terrain', 58)
    scenery = {"gfx/forest-launch.png", "gfx/intro-doors.png", "gfx/factory-interior.png",
               "gfx/factory-underlay.png", "gfx/galaxy.png", *(f"gfx/galaxy-{n}.png" for n in range(2, 5))}
    for stage in assets["stages"]:
        scenery.update(f'{stage["strip_prefix"]}{index}.png' for index in range(stage["strip_count"]))
    if scenery != terrain.keys():
        raise ValueError(f"Stage background mismatch: {scenery ^ terrain.keys()}")
    logical.update(terrain)
    for name in names:
        if name.endswith((".webp", ".pal.png")):
            png = name.removesuffix(".webp").removesuffix(".pal.png") + ".png"
            if png in logical:
                raise ValueError(f"Duplicate texture encodings for {png}")
            logical.add(png)
    if required - logical:
        raise ValueError(f"Missing lightweight artwork: {sorted(required - logical)}")
    redundant = set(projectiles["regions"])
    redundant.update("gfx/" + s + ".png" for s in (
        "stage2-boss-smoke", "stage3-boss-smoke", "stage2-boss-effects", "stage3-boss-defeat",
        "stage4-effects", "stage5-boss-effects", "stage8-boss-effects"))
    redundant.update(name for name in names if name.startswith(("gfx/weapons/bomb-red-atlas-", "gfx/bomb-blast-")))
    if redundant & logical:
        raise ValueError(f"Redundant artwork: {sorted(redundant & logical)}")
    size = sum(item.file_size for item in archive.infolist() if item.filename.startswith(prefix + "gfx/"))
    print(f"  Found eight stages and {len(projectiles['regions'])} packed projectile regions, {size:,} graphics bytes")


def verify_desugaring(archive):
    """Check the Java 8 APIs used by startup, gameplay and saves across all DEX files."""
    # Compare method owners as well as names. The desugared j$.util methods
    # have the same names as their API 24 java.util counterparts.
    unsupported = {
        b"Ljava/util/Comparator;": {b"comparingInt", b"reversed", b"thenComparingInt"},
        b"Ljava/util/Collection;": {b"removeIf"},
        b"Ljava/util/List;": {b"removeIf", b"sort"},
        b"Ljava/util/Set;": {b"removeIf"},
        b"Ljava/util/Map;": {b"computeIfAbsent"},
        b"Ljava/lang/Math;": {b"floorMod"},
        b"Ljava/lang/Double;": {b"isFinite"},
    }
    referenced = set()
    defined = set()
    dex_files = [name for name in archive.namelist() if name.endswith(".dex")]
    if not dex_files:
        raise ValueError("No DEX files found")
    for name in dex_files:
        data = archive.read(name)
        if not data.startswith(b"dex\n"):
            raise ValueError(f"Unexpected DEX header in {name}")
        strings, type_count, types = struct.unpack_from("<III", data, 60)
        method_count, methods, class_count, classes = struct.unpack_from("<IIII", data, 88)

        def string_at(index):
            offset = struct.unpack_from("<I", data, strings + index * 4)[0]
            # Skip the variable-length UTF-16 size. All descriptors we match are ASCII.
            while data[offset] & 0x80:
                offset += 1
            return data[offset + 1:data.index(0, offset + 1)]

        owners = [string_at(struct.unpack_from("<I", data, types + i * 4)[0]) for i in range(type_count)]
        referenced.update(owner for owner in owners if owner.startswith((b"Lj$/", b"Ljava/util/function/")))
        defined.update(owners[struct.unpack_from("<I", data, classes + i * 32)[0]] for i in range(class_count))
        for i in range(method_count):
            owner_index, _, method_index = struct.unpack_from("<HHI", data, methods + i * 8)
            owner = owners[owner_index]
            if owner in unsupported and string_at(method_index) in unsupported[owner]:
                raise ValueError(f"{name} references API 24 method {owner.decode()}->{string_at(method_index).decode()}")
    # D8 may put the dispatch stubs and functional interfaces in a separate DEX.
    missing = referenced - defined
    if missing:
        raise ValueError(f"Missing desugared classes: {sorted(missing)}")
    print(f"  API 23 Java 8 regression checks passed across {len(dex_files)} DEX files")


def verify_elf(data, name):
    if data[:4] != b"\x7fELF" or data[4] not in (1, 2) or data[5] != 1:
        raise ValueError(f"Unexpected ELF header in {name}")
    is_64_bit = data[4] == 2
    header_offset = struct.unpack_from("<Q" if is_64_bit else "<I", data, 32 if is_64_bit else 28)[0]
    entry_size, entry_count = struct.unpack_from("<HH", data, 54 if is_64_bit else 42)
    load_segments = 0
    for index in range(entry_count):
        entry = header_offset + index * entry_size
        if struct.unpack_from("<I", data, entry)[0] != 1:
            continue
        load_segments += 1
        offset, address = struct.unpack_from("<QQ" if is_64_bit else "<II", data, entry + (8 if is_64_bit else 4))
        alignment = struct.unpack_from("<Q" if is_64_bit else "<I", data, entry + (48 if is_64_bit else 28))[0]
        if alignment < PAGE_SIZE or (offset - address) % PAGE_SIZE:
            raise ValueError(f"Unaligned ELF LOAD segment in {name}")
    if not load_segments:
        raise ValueError(f"No ELF LOAD segments in {name}")


def verify_audio(archive, prefix, is_apk):
    bank = json.loads(archive.read(prefix + "audio-bank.json"))
    aliases = bank["aliases"]
    effects = bank["effects"]
    root = Path(__file__).resolve().parents[1]
    source = root / "core/assets/audio"
    android = root / "app/src/main/assets"
    payload = archive.read(prefix + "effects.bin")
    if bank != json.loads((android / "audio-bank.json").read_bytes()) or payload != (android / "effects.bin").read_bytes():
        raise ValueError("Packaged Flash audio differs from the generated bank")
    if archive.read(prefix + "nellymoser-license.txt") != (android / "nellymoser-license.txt").read_bytes():
        raise ValueError("Missing Nellymoser attribution")
    offset = 0
    ranges = {}
    for name, spec in sorted(effects.items(), key=lambda item: item[1]["offset"]):
        symbol = spec["symbol"]
        region = (spec["offset"], spec["length"], spec["codec"])
        if symbol not in ranges:
            if spec["offset"] != offset or spec["length"] <= 0:
                raise ValueError(f"Invalid effect range for {name}")
            ranges[symbol] = region
            offset += spec["length"]
        if (ranges[symbol] != region or spec["codec"] not in ("adpcm", "nellymoser", "mp3")
                or (spec["codec"] == "mp3" and spec["seek"] < 0)):
            raise ValueError(f"Invalid SWF sound window for {name}")
        with wave.open(str(source / name)) as clip:
            if clip.getparams()[:4] != (spec.get("channels", 1), 2, spec["rate"], spec["samples"]):
                raise ValueError(f"Incorrect effect timing for {name}")
    if offset != len(payload) or len(ranges) != 53 or len(effects) != 54:
        raise ValueError("Incomplete SWF effect bank")
    originals = {p.name: p for p in source.iterdir() if p.suffix in (".mp3", ".wav")}
    names = {s[len(prefix + "audio/"):] for s in archive.namelist() if s.startswith(prefix + "audio/")}
    if any(s.startswith(prefix) and s.endswith(".flac") for s in archive.namelist()):
        raise ValueError("Reference FLACs were packaged")
    canonical = names | effects.keys()
    if (set(originals) - aliases.keys() != canonical or not set(aliases.values()) <= canonical
            or names & effects.keys()):
        raise ValueError("Missing or duplicate audio files")
    music = {p.stem for p in originals.values() if p.suffix == ".mp3"}
    if set(bank["tracks"]) != music or len(music) != 17 or len(originals) != 86:
        raise ValueError("Expected all 17 music tracks and 69 effect names")
    for name, path in originals.items():
        target = aliases.get(name, name)
        if target in effects:
            if target != name:
                with wave.open(str(path)) as left, wave.open(str(source / target)) as right:
                    if left.getparams() != right.getparams() or left.readframes(left.getnframes()) != right.readframes(right.getnframes()):
                        raise ValueError(f"Effect alias differs for {name}")
            continue
        item = archive.getinfo(prefix + "audio/" + target)
        if path.read_bytes() != archive.read(item):
            raise ValueError(f"Audio data differs for {name}")
        if is_apk and name.endswith(".wav") and item.compress_type != ZIP_STORED:
            raise ValueError(f"SoundPool requires an uncompressed asset for {name}")
    print(f"  All {len(originals)} audio names verified, {len(effects)} effect windows in {len(ranges)} SWF sounds")


def verify_package(package):
    abis = {"libgdx.so": set(), "libraiden_music.so": set()}
    is_apk = package.suffix.lower() == ".apk"
    with ZipFile(package) as archive, package.open("rb") as package_file:
        verify_desugaring(archive)
        prefix = "assets/" if is_apk else "base/assets/"
        verify_cinematics(archive, prefix)
        verify_gameplay(archive, prefix)
        verify_audio(archive, prefix, is_apk)
        for info in archive.infolist():
            if info.filename.lower().endswith(".swf"):
                raise ValueError(f"Release content contains a SWF: {info.filename}")
            if not info.filename.endswith(".so"):
                continue
            abis.setdefault(Path(info.filename).name, set()).add(info.filename.split("/")[-2])
            verify_elf(archive.read(info), info.filename)
            if is_apk:
                if info.compress_type != ZIP_STORED:
                    raise ValueError(f"APK native library is compressed: {info.filename}")
                package_file.seek(info.header_offset + 26)
                name_length, extra_length = struct.unpack("<HH", package_file.read(4))
                if (info.header_offset + 30 + name_length + extra_length) % PAGE_SIZE:
                    raise ValueError(f"APK native library starts off page boundary: {info.filename}")
            print(f"  {info.filename}: ELF aligned to 16 KiB")
    for lib, targets in abis.items():
        if targets != ABIS:
            raise ValueError(f"Expected ABIs {sorted(ABIS)} for {lib}, found {sorted(targets)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("package", type=Path, nargs="+")
    for package in parser.parse_args().package:
        print(f"{package} ({package.stat().st_size:,} bytes)")
        verify_package(package)


if __name__ == "__main__":
    main()
