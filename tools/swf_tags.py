"""Read SWF movie and sprite tags without loading the art or browser tools."""

import struct
import zlib


def tags(data, start=0):
    offset = start
    while offset < len(data):
        word, = struct.unpack_from("<H", data, offset)
        offset += 2
        kind, length = word >> 6, word & 63
        if length == 63:
            length, = struct.unpack_from("<I", data, offset)
            offset += 4
        end = offset + length
        if end > len(data):
            raise ValueError(f"Incomplete SWF tag {kind} at byte {offset}")
        yield kind, data[offset:end]
        offset = end


def tagged(kind, body=b""):
    size = len(body)
    header = struct.pack("<H", (kind << 6) | min(size, 63))
    if size >= 63:
        header += struct.pack("<I", size)
    return header + body


def movie_tags(swf):
    """Return the version and frame header, followed by an iterator over root tags."""
    if swf.startswith(b"CWS"):
        body = zlib.decompress(swf[8:])
    elif swf.startswith(b"FWS"):
        body = swf[8:]
    else:
        raise ValueError("Expected a zlib-compressed or uncompressed SWF")
    if not body:
        raise ValueError("Missing SWF frame header")
    rect_bits = 5 + (body[0] >> 3) * 4
    offset = (rect_bits + 7) // 8 + 4  # RECT, frame rate and frame count
    if offset > len(body):
        raise ValueError("Incomplete SWF frame header")
    return swf[3:4] + body[:offset], tags(body, offset)


def root_tags(path):
    """Associate each root tag with its one-based timeline frame."""
    header, records = movie_tags(path.read_bytes())
    frame = 1
    timeline = []
    for kind, payload in records:
        timeline.append((frame, kind, payload))
        if kind == 1:  # ShowFrame
            frame += 1
    return header, timeline
