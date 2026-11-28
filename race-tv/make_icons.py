# Рисует иконку и баннер Google TV для «Гонок на диване»
import os
from PIL import Image, ImageDraw, ImageFont
D = os.path.dirname(os.path.abspath(__file__))
R = os.path.join(D, 'app/src/main/res')
def grad(w, h):
    im = Image.new('RGB', (w, h)); px = im.load()
    a, b = (250, 204, 21), (225, 29, 72)
    for y in range(h):
        for x in range(w):
            t = (x / w * .4 + y / h * .6)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return im.convert('RGBA')
def car(d, cx, cy, s):
    # машинка сверху, носом вправо
    w, h = s, s * .52
    d.rounded_rectangle([cx - w*.42, cy - h*.62, cx - w*.18, cy - h*.42], radius=int(s*.03), fill=(17, 17, 17))
    d.rounded_rectangle([cx + w*.14, cy - h*.62, cx + w*.38, cy - h*.42], radius=int(s*.03), fill=(17, 17, 17))
    d.rounded_rectangle([cx - w*.42, cy + h*.42, cx - w*.18, cy + h*.62], radius=int(s*.03), fill=(17, 17, 17))
    d.rounded_rectangle([cx + w*.14, cy + h*.42, cx + w*.38, cy + h*.62], radius=int(s*.03), fill=(17, 17, 17))
    d.rounded_rectangle([cx - w/2, cy - h/2, cx + w/2, cy + h/2], radius=int(s*.16), fill=(255, 255, 255))
    d.rectangle([cx - w*.38, cy - h*.1, cx + w*.38, cy + h*.1], fill=(225, 29, 72))
    d.rounded_rectangle([cx + w*.06, cy - h*.38, cx + w*.24, cy + h*.38], radius=int(s*.04), fill=(30, 41, 59))
def flag(d, x, y, cell, n=4, m=3):
    for i in range(n):
        for j in range(m):
            d.rectangle([x + i*cell, y + j*cell, x + (i+1)*cell, y + (j+1)*cell], fill=(17,17,17) if (i+j) % 2 else (255,255,255))
def font(sz):
    for f in ['/System/Library/Fonts/Supplemental/Arial Bold.ttf']:
        if os.path.exists(f): return ImageFont.truetype(f, sz)
    return ImageFont.load_default()
big = 512
icon = grad(big, big); d = ImageDraw.Draw(icon)
flag(d, 300, 70, 36)
car(d, 256, 300, 330)
mask = Image.new('L', (big, big), 0); ImageDraw.Draw(mask).rounded_rectangle([0, 0, big-1, big-1], radius=110, fill=255)
icon.putalpha(mask)
icon.save(os.path.join(D, '../race/icon.png'))
for name, sz in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
    os.makedirs(f'{R}/mipmap-{name}', exist_ok=True)
    icon.resize((sz, sz), Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher.png')
bw, bh = 640, 360
ban = grad(bw, bh); d = ImageDraw.Draw(ban)
car(d, 150, 180, 200)
f = font(56)
d.text((280, 112), 'Гонки', font=f, fill=(255, 255, 255))
d.text((280, 182), 'на диване', font=f, fill=(255, 255, 255))
ban.convert('RGB').resize((320, 180), Image.LANCZOS).save(f'{R}/drawable/banner.png')
print('ok')
