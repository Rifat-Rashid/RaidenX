"""Exercise timeline and sprite parsing without the original movie."""

from pathlib import Path
import struct
from tempfile import TemporaryDirectory
import unittest
import zlib

from swf_tags import root_tags, tagged, tags


class SwfTagsTest(unittest.TestCase):
    def test_compressed_and_plain_movies_keep_the_same_frame_numbers(self):
        header = b"\x08\x00" + struct.pack("<HH", 30 * 256, 2)
        body = header + tagged(1) + tagged(12, b"x" * 63) + tagged(1) + tagged(0)
        for signature, payload in ((b"FWS", body), (b"CWS", zlib.compress(body))):
            with self.subTest(signature=signature), TemporaryDirectory() as directory:
                path = Path(directory) / "test.swf"
                path.write_bytes(signature + b"\x06" + struct.pack("<I", len(body) + 8) + payload)
                self.assertEqual((b"\x06" + header, [
                    (1, 1, b""), (2, 12, b"x" * 63), (2, 1, b""), (3, 0, b"")
                ]), root_tags(path))

    def test_sprite_tags_skip_the_header_and_reject_partial_payloads(self):
        sprite = struct.pack("<HH", 7, 1) + tagged(12, b"x" * 62)
        self.assertEqual([(12, b"x" * 62)], list(tags(sprite, 4)))
        with self.assertRaisesRegex(ValueError, "Incomplete SWF tag"):
            list(tags(sprite[:-1], 4))


if __name__ == "__main__":
    unittest.main()
