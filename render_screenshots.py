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
        if x>W-32:
            x=32; y+=44
    return y+44
def header(d):
    # status bar (36px) kept clear: time left, icons right, header below it
    f=font(13,True); d.text((20,10),"18:03",font=f,fill=INK)
    for i in range(4): d.rectangle([W-96+i*7,22-i*3,W-92+i*7,24],fill=INK)
    d.rounded_rectangle([W-58,11,W-30,23],radius=3,outline=INK,width=1)
    d.rectangle([W-56,13,W-38,21],fill=INK)
    d.rounded_rectangle([16,52,56,92],radius=12,fill=TEAL)
    f=font(20,True); d.text((29,60),"X",font=f,fill=(255,255,255))
    text(d,66,54,"Xscanner",18,INK,True); text(d,66,76,"Network scanner for mobile",12,MUTED)
    d.rounded_rectangle([W-76,60,W-16,84],radius=12,fill=SOFT)
    text(d,W-66,65,"v0.1.3",11,TEAL)
    return 108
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

# HOME (simple: status + big Scan + recent)
img,d,y=base("Home")
top=y; cy=card(d,y,250)
y=text(d,32,cy,"Example Office MFP (sample)",18,INK,True)+4
y=text(d,32,y,"Idle \u00b7 ADF Loaded",13,MUTED)+2
y=text(d,32,y,"ADF \u00b7 300 DPI \u00b7 Color \u00b7 A4 \u00b7 PDF",13,MUTED)+12
d.rounded_rectangle([32,y,W-32,y+72],radius=24,fill=TEAL)
f=font(20,True); tw=d.textlength("Scan",font=f); d.text(((W-tw)/2,y+24),"Scan",font=f,fill=(255,255,255)); y+=84
y=button(d,y,"Change source / settings",False)
y=top+250+12; top=y; cy=card(d,y,92)
y=text(d,32,cy,"Recent documents",15,INK,True)+4
y=text(d,32,y,"No documents yet. Your scans will appear here.",13,MUTED)
img.save(f"{OUT}/home.png")

# SCANNER (Scan page: printer, source big options, chips, big Scan)
img,d,y=base("Scanner")
top=y; cy=card(d,y,150)
y=text(d,32,cy,"Printer / scanner",15,INK,True)+4
y=text(d,32,y,"Example Office MFP (sample)",16,INK,True)+2
y=text(d,32,y,"192.168.1.50:443 \u00b7 Idle \u00b7 ADF Loaded",12,MUTED)+8
y=button(d,y,"Change printer",False)
y=top+150+12; top=y; cy=card(d,y,590)
y=text(d,32,cy,"Scan from",15,INK,True)+10
for i,(t1,t2,sel) in enumerate([("Flatbed glass","One page on the glass",False),("ADF feeder","Many pages on top",True)]):
    x=32+i*242
    d.rounded_rectangle([x,y,x+234,y+88],radius=18,fill=TEAL if sel else CARD,outline=None if sel else BORDER)
    c=(255,255,255) if sel else INK
    f=font(15,True); tw=d.textlength(t1,font=f); d.text((x+(234-tw)/2,y+24),t1,font=f,fill=c)
    f=font(12); tw=d.textlength(t2,font=f); d.text((x+(234-tw)/2,y+48),t2,font=f,fill=c if sel else MUTED)
y+=100
for label,opts,sel in [("Page size",["A4","Letter","Legal","A5","Max area"],"A4"),
                       ("Color mode",["Color","Grayscale","Black & white"],"Color"),
                       ("DPI",["150","200","300","600"],"300"),
                       ("Format",["JPEG","PNG","PDF"],"JPEG")]:
    y=text(d,32,y,label,12,MUTED,True)+2
    y=chips(d,y,opts,sel)+6
y=button(d,y,"Advanced",False)
d.rounded_rectangle([32,y,W-32,y+72],radius=24,fill=TEAL)
f=font(20,True); tw=d.textlength("Scan",font=f); d.text(((W-tw)/2,y+24),"Scan",font=f,fill=(255,255,255))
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

# SETTINGS (setup first)
img,d,y=base("Settings")
top=y; cy=card(d,y,150)
y=text(d,32,cy,"Connected printer / scanner",15,INK,True)+4
y=text(d,32,y,"Example Office MFP (sample)",14,INK)+2
y=text(d,32,y,"https://192.168.1.50:443/eSCL",12,MUTED)+2
y=text(d,32,y,"Status: Idle \u00b7 ADF Loaded",13,MUTED)+8
y=button(d,y,"Refresh status",False)
y=top+150+12; top=y; cy=card(d,y,210)
y=text(d,32,cy,"Find printers / scanners",16,INK,True)+4
y=text(d,32,y,"Searching this Wi-Fi for eSCL scanners. One entry per device (best connection kept).",13,MUTED)+8
y=button(d,y,"Search Wi-Fi")
d.rounded_rectangle([32,y,W-32,y+58],radius=14,fill=CARD,outline=BORDER)
text(d,46,y+8,"Example Office MFP (sample)",15,INK,True)
text(d,46,y+32,"https://192.168.1.50:443/eSCL",12,MUTED)
y=top+210+12; top=y; cy=card(d,y,345)
y=text(d,32,cy,"Manual connection",16,INK,True)+4
y=text(d,32,y,"Use the printer IP from its panel or your router list.",13,MUTED)+12
for label,val in [("IP address or hostname","192.168.1.50"),("Port","443")]:
    y=text(d,32,y,label,12,MUTED,True)+2
    d.rounded_rectangle([32,y,W-32,y+48],radius=12,fill=CARD,outline=BORDER)
    text(d,44,y+14,val,15,INK); y+=60
y=text(d,32,y,"Connection",12,MUTED,True)+2
y=chips(d,y,["https","http"],"https")+4
y=button(d,y,"Connect")
img.save(f"{OUT}/settings.png")
print("renders:",sorted(os.listdir(OUT)))
