# Рисует иконку и баннер Google TV для «Крокодила»
import os
from PIL import Image, ImageDraw, ImageFont
D = os.path.dirname(os.path.abspath(__file__))
R = os.path.join(D, 'app/src/main/res')
def grad(w, h):
    im = Image.new('RGB', (w, h)); px = im.load()
    a, b = (190, 242, 100), (14, 116, 144)
    for y in range(h):
        for x in range(w):
            t = (x / w * .4 + y / h * .6)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return im.convert('RGBA')
EMOJI = ImageFont.truetype('/System/Library/Fonts/Apple Color Emoji.ttc', 160)
def emoji(ch, size):
    im = Image.new('RGBA', (200, 200), (0, 0, 0, 0))
    ImageDraw.Draw(im).text((100, 100), ch, font=EMOJI, embedded_color=True, anchor='mm')
    return im.crop(im.getbbox()).resize((size, size), Image.LANCZOS)
def bubble(d, x, y, r):
    d.ellipse([x - r, y - r * .8, x + r, y + r * .8], fill=(255, 255, 255))
    d.polygon([(x - r * .5, y + r * .55), (x - r * .9, y + r * 1.1), (x - r * .1, y + r * .7)], fill=(255, 255, 255))
    f = ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial Bold.ttf', int(r * 1.1))
    d.text((x, y), '?', font=f, fill=(22, 101, 52), anchor='mm')
big = 512
icon = grad(big, big); d = ImageDraw.Draw(icon)
bubble(d, 360, 130, 78)
c = emoji('🐊', 330); icon.alpha_composite(c, (60, 170))
mask = Image.new('L', (big, big), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, big-1, big-1], radius=110, fill=255)
icon.putalpha(mask)
icon.save(os.path.join(D, '../croc/icon.png'))
for name, sz in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
    os.makedirs(f'{R}/mipmap-{name}', exist_ok=True)
    icon.resize((sz, sz), Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher.png')
bw, bh = 640, 360
ban = grad(bw, bh); d = ImageDraw.Draw(ban)
ban.alpha_composite(emoji('🐊', 220), (40, 70))
f = ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial Bold.ttf', 70)
d.text((290, 180), 'Крокодил', font=f, fill=(255, 255, 255), anchor='lm', stroke_width=3, stroke_fill=(22, 101, 52))
ban.convert('RGB').resize((320, 180), Image.LANCZOS).save(f'{R}/drawable/banner.png')
print('ok')
