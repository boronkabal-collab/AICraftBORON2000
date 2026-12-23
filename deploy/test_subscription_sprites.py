import io
import unittest

from PIL import Image

from subscription_sprites import render_sprite


PALETTE = ['291822', '843927', 'ffbd64', 'fff2c4']
# A 12x10 ring with uneven transparent padding and a 4x2 hole.
RING = [
    '........',
    '....111111...',
    '...14443331',
    '..1433333321..',
    '.143211112221',
    '.1321....1221..',
    '.1321....1221',
    '.132211112221',
    '..1322222221',
    '...13222221',
    '....111111',
]


class SpriteTests(unittest.TestCase):
    def test_centered_ring_preserves_palette_and_hole(self):
        data = render_sprite({'palette': PALETTE.copy(), 'rows': RING.copy()})
        self.assertIsInstance(data, bytes)
        with Image.open(io.BytesIO(data)) as png:
            self.assertEqual((png.format, png.mode, png.size), ('PNG', 'RGBA', (16, 16)))
            alpha = png.getchannel('A')
            self.assertEqual(alpha.getbbox(), (2, 3, 14, 13))
            self.assertEqual(alpha.crop((6, 7, 10, 9)).getextrema(), (0, 0))
            self.assertFalse(any(alpha.histogram()[1:255]))
            expected = {(x + 1, y + 2): tuple(bytes.fromhex(PALETTE[int(c) - 1])) + (255,)
                        for y, row in enumerate(RING) for x, c in enumerate(row) if c != '.'}
            self.assertEqual(alpha.histogram()[255], len(expected))
            for point, color in expected.items():
                self.assertEqual(png.getpixel(point), color, point)

    def test_invalid_or_low_contrast_palette(self):
        for palette in ([], ['zzzzzz', *PALETTE[1:]], ['12345678', *PALETTE[1:]],
                        [None, *PALETTE[1:]], ['484848', '494949', '4a4a4a', '4b4b4b']):
            with self.subTest(palette=palette), self.assertRaises(ValueError):
                render_sprite({'palette': palette, 'rows': RING.copy()})

    def test_invalid_symbols_and_silhouettes(self):
        islands = ['123.....123', '234.....234', '321.....321']
        cases = {
            'unknown symbol': [row.replace('4', '?') for row in RING],
            'missing color': [row.replace('4', '5') for row in RING],
            'empty': [],
            'transparent': ['.' * 16] * 16,
            'too few pixels': ['1234321234'],
            'too short': ['1234321'] * 4,
            'disconnected': islands + ['.' * 11] * 5 + islands,
            'solid canvas': ['1234' * 4] * 16,
            'oversized': ['.' * 40] + ['.' + '1234' * 9 + '12.'] * 38 + ['.' * 40],
        }
        for case, rows in cases.items():
            with self.subTest(case=case), self.assertRaises(ValueError):
                render_sprite({'palette': PALETTE.copy(), 'rows': rows})


if __name__ == '__main__':
    unittest.main()
