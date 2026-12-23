import io
import unittest
from PIL import Image,ImageDraw
from icon_normalizer import normalize_icon,inventory_request


def normalize(image):
    stream=io.BytesIO();image.save(stream,format='PNG')
    return Image.open(io.BytesIO(normalize_icon(stream.getvalue()))).convert('RGBA')


class IconTests(unittest.TestCase):
    def test_dark_diagonal_survives_real_transparency_and_large_canvas(self):
        image=Image.new('RGBA',(512,512),(0,0,0,0))
        ImageDraw.Draw(image).line((110,400,400,110),fill=(45,25,8,230),width=35)
        result=normalize(image)
        self.assertEqual(result.size,(16,16))
        for n in range(2,14):self.assertGreater(result.getpixel((n,15-n))[3],50)
        self.assertEqual(result.getpixel((0,0))[3],0)
    def test_intentional_hole_is_not_filled(self):
        image=Image.new('RGBA',(128,128));draw=ImageDraw.Draw(image)
        draw.rectangle((16,16,111,111),fill=(30,30,30,255));draw.rectangle((48,48,79,79),fill=(0,0,0,0))
        self.assertEqual(normalize(image).getpixel((8,8))[3],0)
    def test_hidden_rgb_does_not_bleed_into_visible_pixels(self):
        image=Image.new('RGBA',(128,128),(0,255,0,0))
        ImageDraw.Draw(image).rectangle((20,20,107,107),fill=(90,40,10,180))
        result=normalize(image)
        for y in range(16):
            for x in range(16):
                r,g,b,a=result.getpixel((x,y))
                if a:self.assertLess(g,60)
    def test_existing_sixteen_pixel_sprite_is_unchanged(self):
        image=Image.new('RGBA',(16,16));image.putpixel((3,9),(1,2,3,100))
        self.assertEqual(normalize(image).tobytes(),image.tobytes())
    def test_empty_image_rejected(self):
        with self.assertRaisesRegex(ValueError,'visible pixels'):normalize(Image.new('RGBA',(64,64)))
    def test_material_atlas_is_not_an_inventory_icon(self):
        self.assertTrue(inventory_request({'size':'1024x1024','prompt':'16x16 item sprite'}))
        self.assertFalse(inventory_request({'size':'1536x1024','prompt':'block material'}))
        self.assertFalse(inventory_request({'size':'1024x1024','prompt':'texture atlas, 3 columns'}))


if __name__=='__main__':unittest.main()
