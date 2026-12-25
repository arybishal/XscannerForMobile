"""Xscanner v0.2.3 animation storyboards (SPEC, sample data, not device).

Designer re-gate fixes:
1. Bottom nav FIXED while content slides: only the content layer
   (y 44..1116, below the system status strip, above the nav) is
   offset; the status strip and the nav bar are drawn once, unmoved,
   on every frame. Only the nav indicator pill follows the swipe.
   This matches the app: nav is a sibling of the sliding column in
   MainActivity.render(), only col/oldCol get translationX.
2. Version pill repainted v0.2.3 on every frame (source renders were
   v0.1.3 home/scanner and v0.2.2 settings); App-card version too.
3. Dropdown middle frame is a true ~50% state: card at mid height,
   body clipped + alpha-faded, chevron half-rotated (90 deg), the
   card below pushed down by the same amount. Same scroll position
   in all three frames.
"""
from PIL import Image, ImageDraw, ImageFont
import os

S = os.path.expanduser('~/workspace/xscanner-for-mobile/screenshots')
W, H = 540, 1200
BG = (246, 247, 251); CARD = (255, 255, 255); BORDER = (230, 233, 242)
INK = (28, 36, 48); MUTED = (102, 112, 133); TEAL = (14, 124, 134)
SOFT = (224, 242, 243)
STATUS_H = 44          # system status strip: fixed, never slides
NAV_TOP = 1116         # content slides only above this; nav fixed below

def font(n, b=False):
    p = f"/usr/share/fonts/truetype/dejavu/DejaVuSans{'-Bold' if b else ''}.ttf"
    return ImageFont.truetype(p, n) if os.path.exists(p) else ImageFont.load_default()

def load(name, app_text_y=None):
    img = Image.open(f'{S}/{name}').convert('RGB')
    d = ImageDraw.Draw(img)
    # repaint version pill -> v0.2.3
    d.rectangle([454, 54, 530, 90], fill=BG)
    d.rounded_rectangle([460, 60, 524, 84], radius=12, fill=SOFT)
    f = font(11); t = 'v0.2.3'
    d.text((492 - d.textlength(t, font=f) / 2, 65), t, font=f, fill=TEAL)
    if app_text_y is not None:  # App card "Xscanner For Mobile vX" line
        d.rectangle([30, app_text_y - 2, 240, app_text_y + 18], fill=CARD)
        d.text((32, app_text_y), 'Xscanner For Mobile v0.2.3',
               font=font(12), fill=MUTED)
    return img

home = load('home.png'); scan = load('scanner.png')
exp = load('settings-manual-expanded.png', app_text_y=882)

def draw_nav(frame, pill_pos):
    """Fixed bottom nav; only the indicator pill sits at pill_pos (0..4)."""
    d = ImageDraw.Draw(frame)
    y = H - 76
    d.rectangle([0, NAV_TOP, W, H], fill=BG)
    d.rounded_rectangle([12, y, W - 12, y + 64], radius=32,
                        fill=CARD, outline=BORDER)
    sel = round(pill_pos)
    pcx = 12 + (W - 24) * (pill_pos + 0.5) / 5
    d.rounded_rectangle([pcx - 46, y + 6, pcx + 46, y + 58], radius=24, fill=SOFT)
    for i, label in enumerate(['Home', 'Scanner', 'Pages', 'History', 'Settings']):
        cx = 12 + int((W - 24) * (i + 0.5) / 5)
        c = TEAL if i == sel else MUTED
        if label == 'Home':
            d.polygon([(cx - 9, y + 24), (cx, y + 14), (cx + 9, y + 24)], fill=c)
            d.rectangle([cx - 6, y + 24, cx + 6, y + 32], fill=c)
        elif label == 'Scanner':
            for dx, dy in [(-9, -8), (9, -8), (-9, 8), (9, 8)]:
                d.line([cx + dx, y + 23 + dy, cx + dx - (6 if dx > 0 else -6),
                        y + 23 + dy], fill=c, width=2)
                d.line([cx + dx, y + 23 + dy, cx + dx,
                        y + 23 + dy - (6 if dy > 0 else -6)], fill=c, width=2)
            d.line([cx - 10, y + 23, cx + 10, y + 23], fill=c, width=2)
        elif label == 'Pages':
            d.rounded_rectangle([cx - 8, y + 13, cx + 8, y + 33], radius=2,
                                outline=c, width=2)
            d.line([cx - 4, y + 20, cx + 4, y + 20], fill=c, width=2)
            d.line([cx - 4, y + 25, cx + 4, y + 25], fill=c, width=2)
        elif label == 'History':
            d.ellipse([cx - 9, y + 14, cx + 9, y + 32], outline=c, width=2)
            d.line([cx, y + 23, cx, y + 17], fill=c, width=2)
            d.line([cx, y + 23, cx + 5, y + 26], fill=c, width=2)
        else:
            d.ellipse([cx - 8, y + 15, cx + 8, y + 31], outline=c, width=3)
            d.ellipse([cx - 3, y + 20, cx + 3, y + 26], fill=c)
        f = font(11, i == sel)
        d.text((cx - d.textlength(label, font=f) / 2, y + 38), label,
               font=f, fill=c)
    return frame

def swipe_frame(pairs, pill_pos):
    """pairs: (img, x-offset fraction). Content layer slides; status
    strip + nav stay fixed; pill follows at pill_pos."""
    f = Image.new('RGB', (W, H), BG)
    for img, off in pairs:
        content = img.crop((0, STATUS_H, W, NAV_TOP))
        f.paste(content, (int(off * W), STATUS_H))
    f.paste(home.crop((0, 0, W, STATUS_H)), (0, 0))  # fixed status strip
    return draw_nav(f, pill_pos)

# ---- dropdown frames, one scroll position (from the expanded render) ----
# Manual card: top 270, collapsed height 84, expanded height 560,
# body starts 342, App card top 842 in the expanded render.
MTOP, MCOL_H, MEXP_H, MBODY, APP_TOP = 270, 84, 560, 342, 842

def dropdown_frame(frac):
    """frac 0=collapsed, 0.5=mid-expansion, 1=expanded."""
    f = Image.new('RGB', (W, H), BG)
    f.paste(exp.crop((0, 0, W, MTOP)), (0, 0))          # header + Find card
    card_h = int(MCOL_H + (MEXP_H - MCOL_H) * frac)
    d = ImageDraw.Draw(f)
    d.rounded_rectangle([16, MTOP, W - 16, MTOP + card_h], radius=20,
                        fill=CARD, outline=BORDER)
    d.text((32, MTOP + 16), 'Manual connection', font=font(15, True), fill=INK)
    sub = ('Connect by IP address \u00b7 tap to expand' if frac == 0
           else 'Use the printer IP from its panel or your router list.')
    d.text((32, MTOP + 46), sub, font=font(12), fill=MUTED)
    # chevron rotates 0 -> 180 with frac (down / right / up)
    cx, cy = W - 48, MTOP + 42
    if frac == 0:
        pts = [(cx - 9, cy - 6), (cx + 9, cy - 6), (cx, cy + 7)]
    elif frac == 1:
        pts = [(cx - 9, cy + 6), (cx + 9, cy + 6), (cx, cy - 7)]
    else:  # half-rotated, pointing right
        pts = [(cx - 6, cy - 9), (cx - 6, cy + 9), (cx + 7, cy)]
    d.polygon(pts, fill=TEAL)
    if frac > 0:
        # body clipped to the card's current height, alpha-faded:
        # overall alpha follows frac, plus a fade-out at the clip edge
        clip_h = MTOP + card_h - MBODY - 8
        body = exp.crop((17, MBODY, W - 17, MBODY + clip_h)).convert('RGBA')
        alpha = Image.new('L', body.size, 0)
        ad = ImageDraw.Draw(alpha)
        for row in range(body.height):
            edge = min(1.0, (body.height - row) / 60.0)  # fade at clip edge
            ad.line([(0, row), (body.width, row)],
                    fill=int(255 * (0.35 + 0.65 * frac) * edge))
        body.putalpha(alpha)
        f.paste(body, (17, MBODY), body)
    # App card pushed down by exactly the card's current height
    app_y = MTOP + card_h + 12
    f.paste(exp.crop((0, APP_TOP, W, APP_TOP + 110)), (0, app_y))
    return draw_nav(f, 4)  # Settings pill, nav fixed

def sheet(frames, labels, title, out):
    tw = 360; th = int(H * tw / W); pad = 16; lh = 92
    img = Image.new('RGB', (pad + (tw + pad) * len(frames), th + lh + 70),
                    (255, 255, 255))
    d = ImageDraw.Draw(img)
    d.text((pad, 14), title, fill=INK, font=font(26, True))
    d.text((pad, 46), 'SPEC STORYBOARD - sample data, not a device capture',
           fill=(180, 35, 24), font=font(17, True))
    for i, (fr, lab) in enumerate(zip(frames, labels)):
        x = pad + i * (tw + pad)
        img.paste(fr.resize((tw, th)), (x, 70))
        d.rectangle([x, 70, x + tw, 70 + th], outline=(180, 188, 200), width=2)
        for j, line in enumerate(lab.split('\n')):
            d.text((x, 78 + th + j * 24), line, fill=INK, font=font(17, True))
    img.save(out); print(out, img.size)

sheet([swipe_frame([(home, 0)], 0),
       swipe_frame([(home, -0.30)], 0.30),
       swipe_frame([(home, -0.65), (scan, 0.35)], 0.65),
       swipe_frame([(scan, 0)], 1)],
      ['1 Home settled\nnav fixed, pill on Home',
       '2 Drag: content follows finger\nnav fixed, pill follows',
       '3 Release: slide continues\nnav fixed, pill glides',
       '4 Scanner settled\nnav fixed, pill on Scanner'],
      'Xscanner v0.2.3 - swipe tab (finger follow, nav fixed)',
      f'{S}/anim-swipe-storyboard.png')

sheet([dropdown_frame(0), dropdown_frame(0.5), dropdown_frame(1)],
      ['Collapsed\nchevron down',
       'Expanding ~50%: mid height\n+ fade, chevron half-turned',
       'Expanded\nchevron up'],
      'Xscanner v0.2.3 - Manual dropdown',
      f'{S}/anim-dropdown-storyboard.png')
