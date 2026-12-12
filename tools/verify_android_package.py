"""Check Android artwork, API 23 desugaring, audio packaging, ABIs and 16 KiB alignment."""

import argparse
import json
import math
from pathlib import Path
import struct
from zipfile import ZIP_STORED, ZipFile


PAGE_SIZE = 16 * 1024
ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}


def verify_cinematics(archive, prefix):
    """Check every display list and atlas reference as shipped, including the empty index zero."""
    names = {s[len(prefix):] for s in archive.namelist() if s.startswith(prefix)}
    for stem in ("menu-motion", "factory-takeoff", "ending-scene", "menu-button-start",
                 "menu-launch-confirm", "startup-intro"):
        if any(s.startswith(f"gfx/{stem}-") and s.endswith((".png", ".jpg")) for s in names):
            raise ValueError(f"Legacy frame sheets still packaged for {stem}")
    pages = []
    for page in range(3):
        header = archive.read(prefix + f"gfx/cinema-{page}.png")
        pages.append(struct.unpack_from(">II", header, 16))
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
    logical = set(names)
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


def verify_package(package):
    abis = set()
    is_apk = package.suffix.lower() == ".apk"
    with ZipFile(package) as archive, package.open("rb") as package_file:
        verify_desugaring(archive)
        prefix = "assets/" if is_apk else "base/assets/"
        verify_cinematics(archive, prefix)
        verify_gameplay(archive, prefix)
        tracks = {Path(name).stem for name in archive.namelist()
                  if name.startswith(prefix + "audio/") and name.endswith(".mp3")}
        streams = {prefix + "music/" + name + ".flac"
                   for name in (tracks - {"title", "menu"}) | {"menu-cycle"}}
        missing = streams.difference(archive.namelist())
        if not {"title", "menu"} <= tracks or missing:
            raise ValueError(f"Missing Android music streams: {sorted(missing)}")
        print(f"  Found {len(streams)} Android streams for {len(tracks)} tracks")
        for info in archive.infolist():
            if info.filename.lower().endswith(".swf"):
                raise ValueError(f"Release content contains a SWF: {info.filename}")
            if is_apk and info.filename.lower().endswith(".flac") and info.compress_type != ZIP_STORED:
                raise ValueError(f"Compressed FLAC cannot be opened with AssetManager.openFd: {info.filename}")
            if not info.filename.endswith(".so"):
                continue
            abis.add(info.filename.split("/")[-2])
            verify_elf(archive.read(info), info.filename)
            if is_apk:
                if info.compress_type != ZIP_STORED:
                    raise ValueError(f"APK native library is compressed: {info.filename}")
                package_file.seek(info.header_offset + 26)
                name_length, extra_length = struct.unpack("<HH", package_file.read(4))
                if (info.header_offset + 30 + name_length + extra_length) % PAGE_SIZE:
                    raise ValueError(f"APK native library starts off page boundary: {info.filename}")
            print(f"  {info.filename}: ELF aligned to 16 KiB")
    if abis != ABIS:
        raise ValueError(f"Expected ABIs {sorted(ABIS)}, found {sorted(abis)}")


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("package", type=Path, nargs="+")
    for package in parser.parse_args().package:
        print(f"{package} ({package.stat().st_size:,} bytes)")
        verify_package(package)


if __name__ == "__main__":
    main()
