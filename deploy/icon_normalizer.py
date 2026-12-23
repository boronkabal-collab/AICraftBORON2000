"""Alpha-preserving inventory sprites. Never infer transparency from RGB."""
import io
from PIL import Image

VERSION='alpha-area-16-v1'


def normalize_icon(content):
    with Image.open(io.BytesIO(content)) as source:
        source.load()
        image=source.convert('RGBA')
    if image.size==(16,16):
        result=image
    else:
        # Ignore only nearly invisible outside glow for framing. The original
        # alpha inside the crop is retained; holes and dark pixels are not erased.
        bbox=image.getchannel('A').point(lambda a:255 if a>=24 else 0).getbbox()
        if not bbox:raise ValueError('Generated icon has no visible pixels')
        sprite=image.crop(bbox)
        scale=min(14/sprite.width,14/sprite.height)
        size=(max(1,int(sprite.width*scale+.5)),max(1,int(sprite.height*scale+.5)))
        # Pillow resizes RGBA in premultiplied-alpha space. Area averaging keeps
        # thin diagonals and avoids importing RGB from fully transparent pixels.
        sprite=sprite.resize(size,Image.Resampling.BOX)
        result=Image.new('RGBA',(16,16),(0,0,0,0))
        result.paste(sprite,((16-size[0])//2,(16-size[1])//2))
    if not result.getchannel('A').point(lambda a:255 if a>=24 else 0).getbbox():
        raise ValueError('Generated icon disappeared at inventory resolution')
    output=io.BytesIO();result.save(output,format='PNG');return output.getvalue()


def inventory_request(data):
    # Material atlases share the API endpoint/model and must retain their layout.
    prompt=str(data.get('prompt','')).lower()
    if any(s in prompt for s in ('texture atlas','surface atlas','3 columns','2 rows')):return False
    size=str(data.get('size','1024x1024')).lower().split('x')
    return len(size)==2 and size[0].isdigit() and size[0]==size[1]
