# Рисует иконку и баннер Google TV для «Рисовалки»
import os
from PIL import Image, ImageDraw, ImageFont
D = os.path.dirname(os.path.abspath(__file__))
R = os.path.join(D, 'app/src/main/res')
def grad(w, h):
    im = Image.new('RGB', (w, h)); px = im.load()
    a, b = (244, 114, 182), (109, 40, 217)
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
def font(sz):
    return ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial Bold.ttf', sz)
big = 512
icon = grad(big, big); d = ImageDraw.Draw(icon)
d.rounded_rectangle([70, 110, 442, 400], radius=34, fill=(255, 255, 255))
d.line([(120, 330), (180, 230), (240, 300), (300, 190), (390, 280)], fill=(17, 17, 17), width=18, joint='curve')
icon.alpha_composite(emoji('🖌️', 190), (300, 270))
q = emoji('❓', 120); icon.alpha_composite(q, (40, 40))
mask = Image.new('L', (big, big), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, big-1, big-1], radius=110, fill=255)
icon.putalpha(mask)
icon.save(os.path.join(D, '../draw/icon.png'))
for name, sz in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
    os.makedirs(f'{R}/mipmap-{name}', exist_ok=True)
    icon.resize((sz, sz), Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher.png')
bw, bh = 640, 360
ban = grad(bw, bh)
ban.alpha_composite(icon.resize((230, 230), Image.LANCZOS), (40, 65))
d = ImageDraw.Draw(ban)
d.text((300, 135), 'Рисовалка', font=font(62), fill=(255, 255, 255))
d.text((302, 210), 'рисуй и угадывай', font=font(30), fill=(253, 230, 245))
ban.convert('RGB').resize((320, 180), Image.LANCZOS).save(f'{R}/drawable/banner.png')
print('ok')
