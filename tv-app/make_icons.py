# Иконка и баннер FreasyMore TV: сетка из иконок игр
import os
from PIL import Image, ImageDraw, ImageFont
D = os.path.dirname(os.path.abspath(__file__)); S = os.path.join(D, '..')
R = os.path.join(D, 'app/src/main/res')
def grad(w, h):
    im = Image.new('RGB', (w, h)); px = im.load()
    a, b = (167, 139, 250), (251, 146, 60)
    for y in range(h):
        for x in range(w):
            t = (x / w * .55 + y / h * .45)
            px[x, y] = tuple(int(a[i] + (b[i] - a[i]) * t) for i in range(3))
    return im.convert('RGBA')
def rounded(im, r):
    m = Image.new('L', im.size, 0); ImageDraw.Draw(m).rounded_rectangle([0, 0, im.size[0]-1, im.size[1]-1], radius=r, fill=255)
    out = im.copy(); out.putalpha(m); return out
def grid(size):
    icons = ['draw/icon.png', 'croc/icon.png', 'race/icon.png', 'icon.png']
    g = Image.new('RGBA', (size, size), (0, 0, 0, 0)); gap = size // 14; cell = (size - gap) // 2
    for k, p in enumerate(icons):
        ic = Image.open(os.path.join(S, p)).convert('RGBA').resize((cell, cell), Image.LANCZOS)
        g.alpha_composite(ic, ((k % 2) * (cell + gap), (k // 2) * (cell + gap)))
    return g
big = 512
icon = grad(big, big); icon.alpha_composite(grid(380), (66, 66)); icon = rounded(icon, 110)
icon.save(os.path.join(S, 'tv/icon.png'))
for name, sz in [('mdpi', 48), ('hdpi', 72), ('xhdpi', 96), ('xxhdpi', 144), ('xxxhdpi', 192)]:
    icon.resize((sz, sz), Image.LANCZOS).save(f'{R}/mipmap-{name}/ic_launcher.png')
ban = Image.new('RGBA', (640, 360), (15, 17, 23, 255))
ban.alpha_composite(grad(640, 360).point(lambda v: int(v * .35)).convert('RGBA'))
ban.alpha_composite(grid(230), (34, 65))
d = ImageDraw.Draw(ban); f = ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial Bold.ttf', 50)
d.text((290, 128), 'FreasyMore', font=f, fill=(255, 255, 255))
d.text((292, 196), 'TV · все игры', font=ImageFont.truetype('/System/Library/Fonts/Supplemental/Arial Bold.ttf', 30), fill=(253, 224, 71))
ban.convert('RGB').resize((320, 180), Image.LANCZOS).save(f'{R}/drawable/banner.png')
print('ok')
