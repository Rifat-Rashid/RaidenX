"""Small compiler fixtures use the same JPEXS SVG subset as the game."""
import struct
import tempfile
import unittest
from pathlib import Path

from prepare_vector_art import Bank, IDENTITY, path_bytes, place


class VectorCompilerTest(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.work = Path(folder.name)
        (self.work / 'labels.json').write_text('[]')
        self.bank = Bank(self.work)

    def scene(self, body, transform=IDENTITY):
        (self.work / 'test.svg').write_text(
            '<svg xmlns:xlink="http://www.w3.org/1999/xlink">' + body + '</svg>')
        return self.bank.scene('test', transform)

    def test_twips_and_repeated_control_points(self):
        self.assertEqual(bytes([0, 2, 1, 1, 4, 2, 2, 3, 4, 0, 3, 2, 0, 2, 0, 2, 3]),
                         path_bytes('M0.05 -0.05 L0.15 0 Q0.05 0.1 0.05 0 0.05 0.05 0.05 0.1 Z'))
        with self.assertRaises(ValueError):
            path_bytes('M0 0 C1 2 3 4 5 6')

    def test_game_strokes_keep_the_swf_width(self):
        self.scene("""<path xmlns:ffdec="https://www.free-decompiler.com/flash"
            d="M0 0 L0 20" fill="none" stroke="#43deff" stroke-width="4"
            ffdec:original-stroke-width="1"/>""")
        self.bank.scene("test", IDENTITY, source_strokes=True)
        self.assertEqual([4, 1], [struct.unpack_from(">f", paint)[0] for paint in self.bank.paints])

    def test_nested_placements_share_outlines_and_keep_text_colors(self):
        commands = self.scene("""
            <g transform="matrix(1,0,0,1,10,20)">
              <use xlink:href="#glyph" fill="#0011ff" fill-opacity="0.5"/>
              <use xlink:href="#glyph" fill="#ffffff" transform="matrix(1,0,0,1,9,0)"/>
            </g>
            <defs><g id="glyph"><path d="M0 0 L1 2 3 4 Z" stroke="none"/></g></defs>""",
                              place(3, 4, 2))
        self.assertEqual((0, 0, 2, 0, 0, 2, 23, 44), struct.unpack('>HH6f', commands[0]))
        self.assertEqual((0, 1, 2, 0, 0, 2, 41, 44), struct.unpack('>HH6f', commands[1]))
        self.assertEqual(bytes.fromhex('800011ff'), next(iter(self.bank.paints))[-4:])

    def test_mask_is_scoped_to_group(self):
        commands = self.scene("""
            <clipPath id="mask"><path d="M0 0 L2 0 2 2 Z"/></clipPath>
            <g clip-path="url(#mask)"><path d="M0 0 L5 0 5 5 Z"/></g>
            <path d="M2 2 L4 2 4 4 Z"/>""")
        self.assertEqual(4, len(commands))
        self.assertEqual(b'\xff\xff', commands[0][2:4])
        self.assertEqual(b'\xff\xff', commands[2])
        self.assertEqual(28, len(commands[3]))

    def test_title_sprite_bitmap_fill_in_inline_style(self):
        self.scene("""
            <pattern id="sky" patternTransform="matrix(1,0,0,1,-150,-175)">
              <image xlink:href="data:image/PNG;base64,iVBORw=="/>
            </pattern>
            <path style="fill:url(#sky)" d="M0 0 L50 50 50 0 Z"/>""")
        paint, = self.bank.paints
        self.assertEqual((0, 3, 1, 0, 0, 1, -150, -175), struct.unpack('>fB6f', paint[:-4]))
        self.assertEqual(b'\x89PNG', paint[-4:])


if __name__ == '__main__':
    unittest.main()
