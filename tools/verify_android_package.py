"""Check the shipped ABIs, 16 KiB native alignment, and the absence of SWFs."""

import argparse
from pathlib import Path
import struct
from zipfile import ZIP_STORED, ZipFile


PAGE_SIZE = 16 * 1024
ABIS = {"arm64-v8a", "armeabi-v7a", "x86_64", "x86"}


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
    with ZipFile(package) as archive, package.open("rb") as package_file:
        for info in archive.infolist():
            if info.filename.lower().endswith(".swf"):
                raise ValueError(f"Release content contains a SWF: {info.filename}")
            if not info.filename.endswith(".so"):
                continue
            abis.add(info.filename.split("/")[-2])
            verify_elf(archive.read(info), info.filename)
            if package.suffix.lower() == ".apk":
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
