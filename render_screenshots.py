"""Truthful spec renders of the real UI (540x1200). Sample scanner labelled Example."""
from PIL import Image, ImageDraw, ImageFont
import os
W,H=540,1200
BG=(246,247,251); CARD=(255,255,255); BORDER=(230,233,242); INK=(28,36,48)
MUTED=(102,112,133); TEAL=(14,124,134); SOFT=(224,242,243); AMBER=(183,121,31)
OUT=os.path.join(os.path.dirname(__file__),'screenshots'); os.makedirs(OUT,exist_ok=True)
def font(sz,bold=False):
    for p in [f"/usr/share/fonts/truetype/dejavu/DejaVuSans{'-Bold' if bold else ''}.ttf"]:
        if os.path.exists(p): return ImageFont.truetype(p,sz)
    return ImageFont.load_default()
def wrap(d,text,f,width):
    words=text.split(); lines=[]; cur=""
    for w in words:
        t=(cur+" "+w).strip()
        if d.textlength(t,font=f)<=width: cur=t
        else: lines.append(cur); cur=w
    if cur: lines.append(cur)
    return lines
def text(d,x,y,s,sz=15,color=INK,bold=False,width=460,lh=1.25):
    f=font(sz,bold)
    for line in wrap(d,s,f,width):
        d.text((x,y),line,font=f,fill=color); y+=int(sz*lh)
    return y
def card(d,y,h):
    d.rounded_rectangle([16,y,W-16,y+h],radius=20,fill=CARD,outline=BORDER,width=1)
    return y+16
def button(d,y,label,primary=True):
    d.rounded_rectangle([32,y,W-32,y+48],radius=22,fill=TEAL if primary else SOFT)
    f=font(15,True); tw=d.textlength(label,font=f)
    d.text(((W-tw)/2,y+14),label,font=f,fill=(255,255,255) if primary else TEAL)
    return y+56
def chips(d,y,opts,sel):
    x=32
    for o in opts:
        f=font(13,o==sel); tw=int(d.textlength(o,font=f))+28
        d.rounded_rectangle([x,y,x+tw,y+36],radius=18,fill=TEAL if o==sel else CARD,
                            outline=None if o==sel else BORDER)
        d.text((x+14,y+9),o,font=f,fill=(255,255,255) if o==sel else INK)
        x+=tw+8
        if x>W-80: break
    return y+44
def header(d):
    d.rounded_rectangle([16,20,56,60],radius=12,fill=TEAL)
    f=font(20,True); d.text((29,28),"X",font=f,fill=(255,255,255))
    text(d,66,22,"Xscanner",18,INK,True); text(d,66,44,"Network scanner for mobile",12,MUTED)
    d.rounded_rectangle([W-76,28,W-16,52],radius=12,fill=SOFT)
    text(d,W-66,33,"v0.1.0",11,TEAL)
    return 76
def nav(d,sel):
    y=H-76
    d.rounded_rectangle([12,y,W-12,y+64],radius=32,fill=CARD,outline=BORDER)
    items=["Home","Scanner","Pages","History","Settings"]
    for i,label in enumerate(items):
        cx=12+int((W-24)*(i+0.5)/5)
        if label==sel:
            d.rounded_rectangle([cx-46,y+6,cx+46,y+58],radius=24,fill=SOFT)
        # simple glyph
        c=TEAL if label==sel else MUTED
        if label=="Home":
            d.polygon([(cx-9,y+24),(cx,y+14),(cx+9,y+24)],fill=c); d.rectangle([cx-6,y+24,cx+6,y+32],fill=c)
        elif label=="Scanner":
            for dx,dy in [(-9,-8),(9,-8),(-9,8),(9,8)]:
                d.line([cx+dx,y+23+dy,cx+dx-(6 if dx>0 else -6),y+23+dy],fill=c,width=2)
                d.line([cx+dx,y+23+dy,cx+dx,y+23+dy-(6 if dy>0 else -6)],fill=c,width=2)
            d.line([cx-10,y+23,cx+10,y+23],fill=c,width=2)
        elif label=="Pages":
            d.rounded_rectangle([cx-8,y+13,cx+8,y+33],radius=2,outline=c,width=2)
            d.line([cx-4,y+20,cx+4,y+20],fill=c,width=2); d.line([cx-4,y+25,cx+4,y+25],fill=c,width=2)
        elif label=="History":
            d.ellipse([cx-9,y+14,cx+9,y+32],outline=c,width=2)
            d.line([cx,y+23,cx,y+17],fill=c,width=2); d.line([cx,y+23,cx+5,y+26],fill=c,width=2)
        else:
            d.ellipse([cx-8,y+15,cx+8,y+31],outline=c,width=3); d.ellipse([cx-3,y+20,cx+3,y+26],fill=c)
        f=font(11,label==sel); tw=d.textlength(label,font=f)
        d.text((cx-tw/2,y+38),label,font=f,fill=c)
def base(sel):
    img=Image.new('RGB',(W,H),BG); d=ImageDraw.Draw(img)
    y=header(d); nav(d,sel); return img,d,y

# HOME
img,d,y=base("Home")
top=y; cy=card(d,y,292)
y=text(d,32,cy,"Scan from your network scanner",20,INK,True)+6
y=text(d,32,y,"For eSCL / AirScan / Mopria-compatible scanners and multifunction printers on the same Wi-Fi. Support depends on the model and protocol \u2014 not every brand or model works, and USB-only or WIA/TWAIN devices are not supported in this version.",13,MUTED)+10
y=button(d,y,"Find scanners on Wi-Fi"); y=button(d,y,"Connect by IP address",False); y=button(d,y,"Import an image instead",False)
y=top+292+12; top=y; cy=card(d,y,76)
y=text(d,32,cy,"Current document",15,INK,True)+4
y=text(d,32,y,"No pages yet. Scan or import an image to start.",13,MUTED)
y=top+76+12; top=y; cy=card(d,y,92)
y=text(d,32,cy,"Recent documents",15,INK,True)+4
y=text(d,32,y,"No documents yet. Your recent PDF and image exports will appear here.",13,MUTED)
y=top+92+12; top=y; cy=card(d,y,116)
y=text(d,32,cy,"How it works",15,INK,True)+6
for step in ["1. Connect phone and scanner to the same Wi-Fi.","2. Find the scanner, or enter its IP address.","3. Scan, edit pages, then export PDF, JPEG or PNG."]:
    y=text(d,32,y,step,13,MUTED)+4
y=top+116+12; top=y; cy=card(d,y,68)
text(d,32,cy,"Tip: if discovery finds nothing, turn off VPN, check the scanner is awake, and try manual IP.",12,MUTED,width=476)
img.save(f"{OUT}/home.png")

# SCANNER
img,d,y=base("Scanner")
top=y; cy=card(d,y,216)
y=text(d,32,cy,"Find scanners",16,INK,True)+4
y=text(d,32,y,"Searching this Wi-Fi for eSCL scanners (_uscan / _uscans).",13,MUTED)+8
y=button(d,y,"Search Wi-Fi")
d.rounded_rectangle([32,y,W-32,y+58],radius=14,fill=CARD,outline=BORDER)
text(d,46,y+8,"Example Office MFP (sample)",15,INK,True)
text(d,46,y+32,"http://192.168.1.50:80/eSCL",12,MUTED)
y=top+216+12; top=y; cy=card(d,y,496)
y=text(d,32,cy,"Manual connection",16,INK,True)+4
y=text(d,32,y,"Use the scanner IP from its panel or your router list.",13,MUTED)+12
for label,val in [("IP address or hostname","192.168.1.50"),("Port","80")]:
    y=text(d,32,y,label,12,MUTED,True)+2
    d.rounded_rectangle([32,y,W-32,y+48],radius=12,fill=CARD,outline=BORDER)
    text(d,44,y+14,val,15,INK); y+=60
y=text(d,32,y,"Connection",12,MUTED,True)+2
y=chips(d,y,["http","https"],"http")+4
y=text(d,32,y,"eSCL path",12,MUTED,True)+2
d.rounded_rectangle([32,y,W-32,y+48],radius=12,fill=CARD,outline=BORDER)
text(d,44,y+14,"/eSCL",15,INK); y+=60
y=button(d,y,"Connect")
img.save(f"{OUT}/scanner.png")

# SCAN (settings + progress state)
img,d,y=base("Scanner")
top=y; cy=card(d,y,170)
y=text(d,32,cy,"Example Office MFP (sample)",16,INK,True)+4
y=text(d,32,y,"Example Office MFP · 192.168.1.50:80",12,MUTED)+2
y=text(d,32,y,"Status: Idle · ADF Loaded",13,MUTED)+10
y=button(d,y,"Refresh status",False)
y=top+170+12; top=y; cy=card(d,y,540)
y=text(d,32,cy,"Scan settings",16,INK,True)+2
y=text(d,32,y,"Only options this scanner advertises are shown.",12,MUTED)+10
for label,opts,sel in [("Source",["ADF","Flatbed"],"ADF"),
                       ("Resolution (DPI)",["150","200","300","600"],"300"),
                       ("Color",["Color","Grayscale","Black & white"],"Color"),
                       ("Page size",["A4","Letter","Legal","A5"],"A4"),
                       ("Scanner sends",["JPEG","PNG","PDF"],"JPEG")]:
    y=text(d,32,y,label,12,MUTED,True)+2
    y=chips(d,y,opts,sel)+6
y=button(d,y,"Scan all pages (ADF)")
y=top+540+12; top=y; cy=card(d,y,176)
d.ellipse([W//2-18,cy,W//2+18,cy+36],outline=TEAL,width=4)
text(d,32,cy+48,"Scanning… 2 page(s) received",14,MUTED,width=476)
y=cy+76; button(d,y,"Cancel scan",False)
img.save(f"{OUT}/scan.png")

# EDIT
img,d,y=base("Pages")
x=16
for i in range(3):
    d.rounded_rectangle([x,y,x+76,y+116],radius=14,fill=CARD,outline=TEAL if i==0 else BORDER,width=2 if i==0 else 1)
    d.rectangle([x+14,y+10,x+62,y+84],fill=(238,241,246))
    for ly in range(y+22,y+76,10): d.line([x+20,ly,x+56,ly],fill=(180,188,200),width=2)
    f=font(11,i==0); d.text((x+16,y+92),f"Page {i+1}",font=f,fill=TEAL if i==0 else MUTED)
    x+=84
y+=128; top=y; cy=card(d,y,500)
d.rounded_rectangle([32,cy,W-32,cy+330],radius=14,fill=(238,241,246))
d.rectangle([150,cy+24,390,cy+306],fill=(255,255,255),outline=BORDER)
text(d,176,cy+44,"Sample page",16,INK,True,width=200)
ly=cy+84
for i in range(9):
    d.line([176,ly,364 if i%3 else 320,ly],fill=(160,168,182),width=3); ly+=22
y=cy+342
for row in [["Rotate left","Rotate right","Duplicate"],["Move left","Move right","Delete"]]:
    x=32
    for label in row:
        d.rounded_rectangle([x,y,x+150,y+44],radius=18,fill=SOFT)
        f=font(13); tw=d.textlength(label,font=f); d.text((x+(150-tw)/2,y+13),label,font=f,fill=TEAL)
        x+=158
    y+=52
y=top+500+12; top=y; cy=card(d,y,366)
y=text(d,32,cy,"Adjust page 1",15,INK,True)+8
for label,val in [("Crop left",0),("Brightness",100),("Contrast",100)]:
    y=text(d,32,y,label,13,INK)+4
    d.rounded_rectangle([32,y+8,W-32,y+14],radius=3,fill=BORDER)
    kx=32+int((W-64)*(val/200 if val else 0.02))
    d.ellipse([kx-10,y,kx+10,y+20],fill=TEAL)
    y+=36
y=button(d,y,"Save PDF to Downloads"); y=button(d,y,"Share PDF",False)
img.save(f"{OUT}/edit.png")

# SETTINGS
img,d,y=base("Settings")
top=y; cy=card(d,y,176)
y=text(d,32,cy,"App",15,INK,True)+4
y=text(d,32,y,"Xscanner For Mobile v0.1.0",13,MUTED)+2
y=text(d,32,y,"Updates are checked on open from GitHub Releases. No account, no server, documents stay on this phone unless you share them.",13,MUTED)+8
y=button(d,y,"Check for update")
y=top+176+12; top=y; cy=card(d,y,224)
y=text(d,32,cy,"Scanner support — honest limits",15,INK,True)+6
for line in ["Works with network scanners that expose eSCL / AirScan / Mopria Scan.",
             "Support depends on model and firmware; no brand is universally guaranteed.",
             "USB-only scanners and Windows WIA/TWAIN drivers do not work directly on Android.",
             "OCR and searchable PDF are planned for a later phase, not in this version."]:
    y=text(d,32,y,"•  "+line,13,MUTED)+6
y=top+224+12; top=y; cy=card(d,y,124)
y=text(d,32,cy,"Open-source licences",15,INK,True)+6
y=text(d,32,y,"Kotlin standard library — Apache License 2.0. Android platform APIs — Apache License 2.0. No paid SDKs, no vendor scanner SDKs, no cloud OCR.",13,MUTED)+8
y=top+124+12; top=y; cy=card(d,y,164)
y=text(d,32,cy,"Data",15,INK,True)+4
y=button(d,y,"Clear scan history",False); y=button(d,y,"Clear current document",False)
img.save(f"{OUT}/settings.png")
print("renders:",sorted(os.listdir(OUT)))
