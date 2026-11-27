# Рисует иконку и баннер Google TV для FreasyCast
import os
from PIL import Image, ImageDraw, ImageFont
R = os.path.join(os.path.dirname(os.path.abspath(__file__)), 'android/app/src/main/res')
def grad(w, h):
    im = Image.new('RGB', (w, h))
    px = im.load()
    a, b = (124, 58, 237), (37, 99, 235)
    for y in range(h):
        for x in range(w):
            t = (x / w + y / h) / 2
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return im
def cast_glyph(d, x, y, s, col=(255, 255, 255)):
    # экран
    lw = max(2, int(s * 0.09))
    d.rounded_rectangle([x + s*0.18, y + s*0.12, x + s, y + s*0.8], radius=int(s*0.08), outline=col, width=lw)
    # волны трансляции
    for k, r in enumerate([0.16, 0.34, 0.52]):
        cx, cy = x, y + s*0.98
        if k == 0:
            d.pieslice([cx - r*s, cy - r*s, cx + r*s, cy + r*s], 270, 360, fill=col)
        else:
            d.arc([cx - r*s, cy - r*s, cx + r*s, cy + r*s], 270, 360, fill=col, width=lw)
def font(sz):
    for f in ['/System/Library/Fonts/SFNSRounded.ttf', '/System/Library/Fonts/Supplemental/Arial Bold.ttf', '/Library/Fonts/Arial Bold.ttf']:
        if os.path.exists(f): return ImageFont.truetype(f, sz)
    return ImageFont.load_default()
big = 512
icon = grad(big, big).convert('RGBA')
mask = Image.new('L', (big, big), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, big, big], radius=110, fill=255)
icon.putalpha(mask)
cast_glyph(ImageDraw.Draw(icon), 120, 130, 270)
for name, px in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
    os.makedirs(f'{R}/mipmap-{name}', exist_ok=True)
    icon.resize((px, px), Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher.png')
icon.save(os.path.join(os.path.dirname(R), '../../../../icon-512.png'))
ban = grad(640, 360)
d = ImageDraw.Draw(ban)
cast_glyph(d, 60, 105, 150)
d.text((250, 140), 'FreasyCast', font=font(64), fill='white')
d.text((252, 215), 'экран телефона на ТВ', font=font(26), fill=(230, 225, 255))
ban.resize((320, 180), Image.LANCZOS).save(f'{R}/drawable/banner.png')
