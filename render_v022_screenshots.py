"""Truthful spec renders for v0.2.2 (540x1200): Settings manual
collapsed/expanded + one editor, sliding nav indicator, red Delete.
Animation itself cannot be shown in a still; sample data labelled."""
from PIL import Image, ImageDraw, ImageFont
import os
W, H = 540, 1200
BG = (246, 247, 251); CARD = (255, 255, 255); BORDER = (230, 233, 242)
INK = (28, 36, 48); MUTED = (102, 112, 133); TEAL = (14, 124, 134)
SOFT = (224, 242, 243); GREEN = (18, 128, 92)
OUT = os.path.join(os.path.dirname(__file__), 'screenshots')
os.makedirs(OUT, exist_ok=True)

def font(sz, bold=False):
    p = f"/usr/share/fonts/truetype/dejavu/DejaVuSans{'-Bold' if bold else ''}.ttf"
    return ImageFont.truetype(p, sz) if os.path.exists(p) else ImageFont.load_default()

def wrap(d, text, f, width):
    lines, cur = [], ""
    for w in text.split():
        t = (cur + " " + w).strip()
        if d.textlength(t, font=f) <= width: cur = t
        else: lines.append(cur); cur = w
    if cur: lines.append(cur)
    return lines

def text(d, x, y, s, sz=15, color=INK, bold=False, width=460, lh=1.25):
    f = font(sz, bold)
    for line in wrap(d, s, f, width):
        d.text((x, y), line, font=f, fill=color); y += int(sz * lh)
    return y

def card(d, y, h):
    d.rounded_rectangle([16, y, W - 16, y + h], radius=20, fill=CARD, outline=BORDER, width=1)
    return y + 16

def button(d, y, label, primary=True, x=32, w=W - 64, h=48):
    d.rounded_rectangle([x, y, x + w, y + h], radius=22, fill=TEAL if primary else SOFT)
    f = font(15, True); tw = d.textlength(label, font=f)
    d.text((x + (w - tw) / 2, y + (h - 18) / 2), label, font=f,
           fill=(255, 255, 255) if primary else TEAL)
    return y + h + 8

def chips(d, y, opts, sel):
    x = 32
    for o in opts:
        f = font(13, o == sel); tw = int(d.textlength(o, font=f)) + 28
        d.rounded_rectangle([x, y, x + tw, y + 36], radius=18,
                            fill=TEAL if o == sel else CARD,
                            outline=None if o == sel else BORDER)
        d.text((x + 14, y + 9), o, font=f, fill=(255, 255, 255) if o == sel else INK)
        x += tw + 8
    return y + 44

def header(d):
    f = font(13, True); d.text((20, 10), "19:35", font=f, fill=INK)
    for i in range(4): d.rectangle([W - 96 + i * 7, 22 - i * 3, W - 92 + i * 7, 24], fill=INK)
    d.rounded_rectangle([W - 58, 11, W - 30, 23], radius=3, outline=INK, width=1)
    d.rectangle([W - 56, 13, W - 38, 21], fill=INK)
    d.rounded_rectangle([16, 52, 56, 92], radius=12, fill=TEAL)
    f = font(20, True); d.text((29, 60), "X", font=f, fill=(255, 255, 255))
    text(d, 66, 54, "Xscanner", 18, INK, True)
    text(d, 66, 76, "Network scanner for mobile", 12, MUTED)
    d.rounded_rectangle([W - 80, 60, W - 16, 84], radius=12, fill=SOFT)
    text(d, W - 70, 65, "v0.2.2", 11, TEAL)
    return 108

def nav(d, sel):
    y = H - 76
    d.rounded_rectangle([12, y, W - 12, y + 64], radius=32, fill=CARD, outline=BORDER)
    for i, label in enumerate(["Home", "Scanner", "Pages", "History", "Settings"]):
        cx = 12 + int((W - 24) * (i + 0.5) / 5)
        if label == sel:
            d.rounded_rectangle([cx - 46, y + 6, cx + 46, y + 58], radius=24, fill=SOFT)
        c = TEAL if label == sel else MUTED
        if label == "Home":
            d.polygon([(cx - 9, y + 24), (cx, y + 14), (cx + 9, y + 24)], fill=c)
            d.rectangle([cx - 6, y + 24, cx + 6, y + 32], fill=c)
        elif label == "Scanner":
            for dx, dy in [(-9, -8), (9, -8), (-9, 8), (9, 8)]:
                d.line([cx + dx, y + 23 + dy, cx + dx - (6 if dx > 0 else -6), y + 23 + dy], fill=c, width=2)
                d.line([cx + dx, y + 23 + dy, cx + dx, y + 23 + dy - (6 if dy > 0 else -6)], fill=c, width=2)
            d.line([cx - 10, y + 23, cx + 10, y + 23], fill=c, width=2)
        elif label == "Pages":
            d.rounded_rectangle([cx - 8, y + 13, cx + 8, y + 33], radius=2, outline=c, width=2)
            d.line([cx - 4, y + 20, cx + 4, y + 20], fill=c, width=2)
            d.line([cx - 4, y + 25, cx + 4, y + 25], fill=c, width=2)
        elif label == "History":
            d.ellipse([cx - 9, y + 14, cx + 9, y + 32], outline=c, width=2)
            d.line([cx, y + 23, cx, y + 17], fill=c, width=2)
            d.line([cx, y + 23, cx + 5, y + 26], fill=c, width=2)
        else:
            d.ellipse([cx - 8, y + 15, cx + 8, y + 31], outline=c, width=3)
            d.ellipse([cx - 3, y + 20, cx + 3, y + 26], fill=c)
        f = font(11, label == sel); tw = d.textlength(label, font=f)
        d.text((cx - tw / 2, y + 38), label, font=f, fill=c)

def base(sel):
    img = Image.new('RGB', (W, H), BG); d = ImageDraw.Draw(img)
    y = header(d); nav(d, sel); return img, d, y

def chevron(d, cx, cy, up):
    pts = [(cx - 9, cy + (6 if up else -6)), (cx + 9, cy + (6 if up else -6)),
           (cx, cy + (-7 if up else 7))]
    d.polygon(pts, fill=TEAL)

def theme_card(d, y):
    cy = card(d, y, 108)
    text(d, 32, cy, "Theme", 15, INK, True)
    x = 32
    for mode in ["System", "Light", "Dark"]:
        sel = mode == "System"
        d.rounded_rectangle([x, cy + 32, x + 150, cy + 76], radius=18,
                            fill=TEAL if sel else CARD, outline=None if sel else BORDER)
        f = font(13, sel); tw = d.textlength(mode, font=f)
        d.text((x + (150 - tw) / 2, cy + 45), mode, font=f,
               fill=(255, 255, 255) if sel else INK)
        x += 158
    return y + 108 + 12

def saved_card(d, y):
    cy = card(d, y, 196)
    text(d, 32, cy, "Saved scanners / printers", 15, INK, True)
    text(d, 32, cy + 24, "Every scanner you have connected to before. Tap one to connect.",
         12, MUTED, width=476)
    ry = cy + 72
    d.rounded_rectangle([32, ry, W - 32, ry + 96], radius=16, fill=CARD, outline=TEAL, width=2)
    d.ellipse([46, ry + 14, 58, ry + 26], fill=GREEN)
    text(d, 66, ry + 10, "Example Office MFP (sample)", 14, INK, True)
    text(d, W - 118, ry + 10, "Connected", 12, GREEN, True)
    text(d, 66, ry + 34, "https://192.168.1.50:443/eSCL", 12, MUTED)
    text(d, 66, ry + 54, "Idle \u00b7 Last seen: just now", 12, MUTED)
    return y + 196 + 12

def find_card(d, y):
    cy = card(d, y, 150)
    text(d, 32, cy, "Find printers / scanners", 15, INK, True)
    text(d, 32, cy + 24, "Searching this Wi-Fi for eSCL scanners.", 12, MUTED, width=476)
    button(d, cy + 56, "Search Wi-Fi")
    text(d, 32, cy + 116, "No scanners found yet.", 12, MUTED)
    return y + 150 + 12

# ---- Settings, Manual connection COLLAPSED ----
img, d, y = base("Settings")
y = theme_card(d, y); y = saved_card(d, y); y = find_card(d, y)
cy = card(d, y, 84)
text(d, 32, cy + 4, "Manual connection", 15, INK, True)
text(d, 32, cy + 30, "Connect by IP address \u00b7 tap to expand", 12, MUTED)
chevron(d, W - 48, cy + 26, up=False)
y += 84 + 12
cy = card(d, y, 150)
text(d, 32, cy, "App", 15, INK, True)
text(d, 32, cy + 24, "Xscanner For Mobile v0.2.2", 12, MUTED)
button(d, cy + 56, "Check for update", False)
img.save(f"{OUT}/settings-manual-collapsed.png")

# ---- Settings, Manual connection EXPANDED (scrolled) ----
img, d, y = base("Settings")
y = find_card(d, y)
top = y; cy = card(d, y, 560)
text(d, 32, cy + 4, "Manual connection", 15, INK, True)
text(d, 32, cy + 30, "Use the printer IP from its panel or your router list.", 12, MUTED, width=430)
chevron(d, W - 48, cy + 26, up=True)
yy = cy + 72
for label, val in [("IP address or hostname", "192.168.1.50"), ("Port", "443")]:
    text(d, 32, yy, label, 12, MUTED, True); yy += 20
    d.rounded_rectangle([32, yy, W - 32, yy + 48], radius=12, fill=CARD, outline=BORDER)
    text(d, 44, yy + 14, val, 15, INK); yy += 62
text(d, 32, yy, "Connection", 12, MUTED, True); yy += 22
yy = chips(d, yy, ["https", "http"], "https") + 4
text(d, 32, yy, "eSCL path", 12, MUTED, True); yy += 20
d.rounded_rectangle([32, yy, W - 32, yy + 48], radius=12, fill=CARD, outline=BORDER)
text(d, 44, yy + 14, "/eSCL", 15, INK); yy += 62
text(d, 32, yy, "Allow self-signed certificate", 14, INK, True)
text(d, 32, yy + 22, "Only for your own scanner on your LAN, if https fails.", 12, MUTED, width=400)
d.rounded_rectangle([W - 96, yy + 6, W - 40, yy + 36], radius=15, fill=BORDER)
d.ellipse([W - 94, yy + 8, W - 68, yy + 34], fill=CARD)
yy += 56
button(d, yy, "Connect")
y = top + 560 + 12
cy = card(d, y, 110)
text(d, 32, cy, "App", 15, INK, True)
text(d, 32, cy + 24, "Xscanner For Mobile v0.2.2", 12, MUTED)
img.save(f"{OUT}/settings-manual-expanded.png")

# ---- Pages: the ONE consolidated editor ----
img, d, y = base("Pages")
x = 16
for i in range(2):
    d.rounded_rectangle([x, y, x + 84, y + 118], radius=14, fill=CARD,
                        outline=TEAL if i == 0 else BORDER, width=2 if i == 0 else 1)
    d.rectangle([x + 16, y + 10, x + 68, y + 84], fill=(238, 241, 246))
    for ly in range(y + 22, y + 76, 10):
        d.line([x + 22, ly, x + 62, ly], fill=(180, 188, 200), width=2)
    f = font(11, i == 0); d.text((x + 20, y + 94), f"Page {i + 1}", font=f,
                                 fill=TEAL if i == 0 else MUTED)
    x += 92
d.rounded_rectangle([x, y, x + 84, y + 118], radius=14, fill=SOFT, outline=TEAL)
f = font(30, True); d.text((x + 32, y + 18), "+", font=f, fill=TEAL)
text(d, x + 10, y + 62, "Scan page", 11, TEAL, True, width=80)
text(d, x + 14, y + 80, "add to doc", 10, MUTED, width=80)
text(d, x + 6, y + 96, "Flatbed 300 DPI", 8, MUTED, width=84)
y += 130
text(d, 16, y, "Tap a page to open it in the editor \u00b7 long-press and drag to reorder",
     11, MUTED, width=508)
y += 24
top = y; cy = card(d, y, 706)
text(d, 32, cy, "Editor \u00b7 Page 1 of 2", 15, INK, True)
button(d, cy - 6, "Full screen", False, x=W - 168, w=136, h=44)
# one preview canvas with crop handles visible
vx, vy, vw, vh = 32, cy + 48, W - 64, 396
d.rounded_rectangle([vx, vy, vx + vw, vy + vh], radius=16, fill=SOFT)
px, py, pw, ph = vx + 92, vy + 18, vw - 184, vh - 36
d.rectangle([px, py, px + pw, py + ph], fill=(255, 255, 255), outline=BORDER)
text(d, px + 26, py + 26, "Sample page", 16, INK, True, width=200)
ly = py + 66
for i in range(11):
    d.line([px + 26, ly, px + pw - (56 if i % 3 else 96), ly],
           fill=(160, 168, 182), width=3); ly += 26
# crop rect + dim outside + grid + handles
cx0, cy0, cx1, cy1 = px + 30, py + 58, px + pw - 24, py + ph - 58
dim = Image.new('RGBA', (W, H), (0, 0, 0, 0)); dd = ImageDraw.Draw(dim)
for r in [(px, py, px + pw, cy0), (px, cy1, px + pw, py + ph),
          (px, cy0, cx0, cy1), (cx1, cy0, px + pw, cy1)]:
    dd.rectangle(r, fill=(0, 0, 0, 110))
img.paste(Image.alpha_composite(img.convert('RGBA'), dim).convert('RGB'), (0, 0))
d = ImageDraw.Draw(img)
for i in (1, 2):
    gx = cx0 + (cx1 - cx0) * i // 3; gy = cy0 + (cy1 - cy0) * i // 3
    d.line([gx, cy0, gx, cy1], fill=(255, 255, 255), width=1)
    d.line([cx0, gy, cx1, gy], fill=(255, 255, 255), width=1)
d.rectangle([cx0, cy0, cx1, cy1], outline=TEAL, width=3)
for hx, hy in [(cx0, cy0), (cx1, cy0), (cx0, cy1), (cx1, cy1),
               ((cx0 + cx1) // 2, cy0), ((cx0 + cx1) // 2, cy1),
               (cx0, (cy0 + cy1) // 2), (cx1, (cy0 + cy1) // 2)]:
    d.ellipse([hx - 12, hy - 12, hx + 12, hy + 12], fill=(255, 255, 255))
    d.ellipse([hx - 8, hy - 8, hx + 8, hy + 8], fill=TEAL)
yy = vy + vh + 10
yy = text(d, 32, yy, "Drag handles or edges to crop \u00b7 pinch to zoom, double-tap to reset zoom \u00b7 edits save automatically",
          11, MUTED, width=476) + 6
for row in [["Rotate left", "Rotate right", "Duplicate"],
            ["Move left", "Move right", "Delete"],
            ["Reset crop", "Reset zoom", "Reset all edits"]]:
    x = 32
    for label in row:
        if label == "Delete":
            d.rounded_rectangle([x, yy, x + 150, yy + 44], radius=22, fill=(254, 243, 242))
            f = font(15, True); tw = d.textlength(label, font=f)
            d.text((x + (150 - tw) / 2, yy + 13), label, font=f, fill=(180, 35, 24))
        else:
            button(d, yy, label, False, x=x, w=150, h=44)
        x += 158
    yy += 52
y = top + 706 + 12
cy = card(d, y, 120)
text(d, 32, cy, "Adjust page 1", 15, INK, True)
text(d, 32, cy + 30, "Brightness", 13, INK); text(d, W - 70, cy + 30, "0", 13, MUTED)
d.rounded_rectangle([32, cy + 60, W - 32, cy + 66], radius=3, fill=BORDER)
kx = W // 2
d.ellipse([kx - 11, cy + 52, kx + 11, cy + 74], fill=TEAL)
img.save(f"{OUT}/editor.png")
print("renders: settings-manual-collapsed.png settings-manual-expanded.png editor.png")
