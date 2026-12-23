import io
import unittest

from PIL import Image

from subscription_sprites import render_atlas, render_sprite


PALETTE = ['291822', '843927', 'ffbd64', 'fff2c4']
ATLAS = dict(palette=['aa6940', '#91898d', 'a8b8c2', '67cbd4', '2a1e45', 'ffd752'],
             rows=['...11...', '..1111..', '.111111.', '111..111',
                   '111..111', '.111111.', '..1111..', '...11...'])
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
    def test_atlas_preserves_six_materials_and_glass_at_game_resolution(self):
        data = render_atlas(ATLAS)
        with Image.open(io.BytesIO(data)) as png:
            self.assertEqual((png.format, png.mode, png.size), ('PNG', 'RGBA', (1536, 1024)))
            atlas = png.resize((96, 64), getattr(Image, 'Resampling', Image).NEAREST)
        alpha = atlas.getchannel('A')
        self.assertEqual(alpha.getpixel((16, 48)), 0)
        self.assertEqual(alpha.getpixel((0, 32)), 255)
        self.assertEqual(alpha.crop((0, 0, 96, 32)).getextrema(), (255, 255))
        self.assertEqual(alpha.crop((32, 32, 96, 64)).getextrema(), (255, 255))
        cells = [atlas.crop((x, y, x + 32, y + 32)) for y in (0, 32) for x in (0, 32, 64)]
        self.assertEqual(len({tile.tobytes() for tile in cells}), 6)
        self.assertTrue(all(len(tile.getcolors()) > 1 for tile in cells))
        self.assertIn((255, 215, 82, 255), [color for _, color in cells[5].getcolors()])
        self.assertNotEqual(data, render_atlas(dict(ATLAS, rows=['1111....']*8)))

    def test_atlas_rejects_bad_palette_and_unbounded_or_empty_masks(self):
        for sample in ({}, dict(ATLAS, palette=PALETTE), dict(ATLAS, rows=['1' * 100] * 8),
                       dict(ATLAS, rows=['........'] * 8), dict(ATLAS, rows=['11111111'] * 8),
                       dict(ATLAS, rows=['download'] * 8)):
            with self.subTest(sample=sample), self.assertRaises(ValueError):
                render_atlas(sample)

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
