import os
import json, struct, base64
from playwright.sync_api import sync_playwright
ROM = bytearray(0x1000000)
HUFF, MSG, CHAR, CLASS, ITEM = 0x356004, 0x35B8AC, 0xF00000, 0xF033AC, 0xF05DAC
# huffman over a small alphabet, node = {u16 left,u16 right}, leaf 0x8000|ch, child = node index, root = last node
import heapq
names = {10:"Eirika", 11:"Seth", 12:"Franz", 13:"Lord", 14:"Great Lord", 15:"Iron Sword", 16:"Vulnerary"}
def syms(txt):
    b=[ord(c) for c in txt]; o=[]
    for i in range(0,len(b),2): o.append(b[i] | ((b[i+1]<<8) if i+1<len(b) else 0))
    return o+[0]
freq = {}
for tx in names.values():
    for sy in syms(tx): freq[sy]=freq.get(sy,0)+1
order=sorted(freq); leafidx={sy:i for i,sy in enumerate(order)}
heap=[(f,i,("leaf",leafidx[sy])) for i,(sy,f) in enumerate(sorted(freq.items()))]; heapq.heapify(heap); n=len(heap)
nodes=[(sy,0xFFFF) for sy in order]
def emit(t):
    if t[0]=="leaf": return t[1]
    l=emit(t[1]); r=emit(t[2]); nodes.append((l,r)); return len(nodes)-1
while len(heap)>1:
    f1,_,a=heapq.heappop(heap); f2,_,b=heapq.heappop(heap); n+=1; heapq.heappush(heap,(f1+f2,n,("node",a,b)))
root=emit(heap[0][2]); codes={}
def walk(t,pre):
    if t[0]=="leaf": codes[t[1]]=pre; return
    walk(t[1],pre+"0"); walk(t[2],pre+"1")
walk(heap[0][2],"")
for i,(l,r) in enumerate(nodes): ROM[HUFF+4*i:HUFF+4*i+4]=struct.pack("<HH",l,r)
off=0x400000
for tid,t in names.items():
    bits="".join(codes[leafidx[sy]] for sy in syms(t)); bs=bytearray((len(bits)+7)//8)
    for i,b in enumerate(bits):
        if b=="1": bs[i>>3]|=1<<(i&7)               # LSB first
    ROM[off:off+len(bs)]=bs; ROM[MSG+4*tid:MSG+4*tid+4]=struct.pack("<I",0x08000000+off); off+=64
def chardata(i,nm,no,cls): ROM[CHAR+0x34*i:CHAR+0x34*i+4]=struct.pack("<HH",nm,0); ROM[CHAR+0x34*i+4]=no
def clsdata(i,nm,no,mov,con): ROM[CLASS+0x54*i:CLASS+0x54*i+4]=struct.pack("<HH",nm,0); ROM[CLASS+0x54*i+4]=no; ROM[CLASS+0x54*i+0x12]=mov; ROM[CLASS+0x54*i+0x11]=con
chardata(0,10,1,0); chardata(1,11,2,0); chardata(2,12,3,0); clsdata(0,13,1,5,6); clsdata(1,14,2,6,9)
ROM[ITEM+0x24*1:ITEM+0x24*1+4]=struct.pack("<HH",15,0); ROM[ITEM+0x24*0x6B:ITEM+0x24*0x6B+4]=struct.pack("<HH",16,0)
EW = bytearray(0x40000)
def unit(i,cp,kp,lv,hp,mhp):
    o=0x2BE4C+0x48*i
    EW[o:o+8]=struct.pack("<II",0x08000000+cp,0x08000000+kp); EW[o+8]=lv; EW[o+9]=40; EW[o+11]=i+1; EW[o+0x10]=5; EW[o+0x11]=7
    EW[o+0x12]=mhp; EW[o+0x13]=hp; EW[o+0x14:o+0x1A]=bytes([5,8,9,3,2,7]); EW[o+0x1E:o+0x22]=struct.pack("<HH",0x0501,0x1E6B)
unit(0,CHAR,CLASS,1,16,16); unit(1,CHAR+0x34,CLASS+0x54,3,28,30); unit(2,CHAR+0x68,CLASS,2,9,20)
EW[0x2BCF0:0x2BCF0+16]=bytes.fromhex("63470000a7470000050000000000010400000000")[:16]
EW[0x2BCB0+0x14:0x2BCB0+0x18]=struct.pack("<HH",5,7)
EW[0x2BCF0+8:0x2BCF0+12]=struct.pack("<I",1250)

EW[0x2E4D4:0x2E4D4+4]=struct.pack("<HH",12,8); EW[0x2E4D4+8:0x2E4D4+12]=struct.pack("<I",0x0202F000)
for y in range(8):
    EW[0x2F000+4*y:0x2F000+4*y+4]=struct.pack("<I",0x0202F100+16*y)
    for x in range(12): EW[0x2F100+16*y+x]= 3 if (x==6 and y<6) else 1
ROM[0x900000:0x900004]=bytes([255,1,2,255])
for i in range(2): ROM[CLASS+0x54*i+0x38:CLASS+0x54*i+0x3C]=struct.pack("<I",0x08900000)
ROM[ITEM+0x24*1+7]=0; ROM[ITEM+0x24*1+8]=1; ROM[ITEM+0x24*1+0x19]=0x11
def red(i,cp,kp,lv,hp,x,y,drop):
    o=0x2CFBC+0x48*i
    EW[o:o+8]=struct.pack("<II",0x08000000+cp,0x08000000+kp); EW[o+8]=lv; EW[o+0x10]=x; EW[o+0x11]=y; EW[o+0x12]=hp; EW[o+0x13]=hp
    EW[o+0x1E:o+0x22]=struct.pack("<HH",0x1E01,0x1E6B); EW[o+0xC:o+0x10]=struct.pack("<I",0x1000 if drop else 0)
red(0,CHAR+0x34,CLASS,2,18,3,3,True); red(1,CHAR+0x68,CLASS+0x54,3,24,9,2,False)

SD=0x300000
ROM[SD:SD+0x16]=bytes([2,3,0,0,0,0,0, 25,25,0,0,0,0,0, 2,3,0,0,0,0,0, 2])
ROM[CHAR+0x2C:CHAR+0x30]=struct.pack("<I",0x08000000+SD)
ROM[CHAR+0x1C:CHAR+0x23]=bytes([70,40,60,60,30,30,60])
EW[0x2BE4C+0x32]=85; EW[0x2BE4C+0x33]=30
EW[0x2BE4C+0x48+0x10]=6

# ---- map graphics + portraits mock ----
W_,H_=12,8; P_=0x32F8C
for y in range(H_+1): EW[P_+4*y:P_+4*y+4]=struct.pack("<I",0x02032F8C+4*(H_+1)+2*W_*y)
for y in range(H_):
    for x in range(W_): EW[P_+4*(H_+1)+2*(W_*y+x):P_+4*(H_+1)+2*(W_*y+x)+2]=struct.pack("<H",4*((x+y)%3))
for m in range(3):
    for k in range(4): EW[0x30B8C+2*(4*m+k):0x30B8C+2*(4*m+k)+2]=struct.pack("<H",1+m*4+k)
VR=bytearray(0x18000)
for n in range(0x20):
    ci=(n%15)+1; VR[0x8000+n*32:0x8000+n*32+32]=bytes([ci|(ci<<4)])*32
PR=bytearray(0x400)
for ci in range(16): PR[(11*16+ci)*2:(11*16+ci)*2+2]=struct.pack("<H",(ci*2)|((31-ci*2)<<5)|((ci*2)<<10))
PTB=0x700000
for i in range(10):
    o=PTB+28*i; ROM[o:o+20]=struct.pack("<IIIII",0x08710000,0x08700800,0x08720000,0x08730000,0); ROM[o+20:o+25]=bytes([2,5,3,3,1])
ROM[CHAR+6:CHAR+8]=struct.pack("<H",2); ROM[CHAR+0x34+6:CHAR+0x34+8]=struct.pack("<H",3); ROM[CHAR+0x68+6:CHAR+0x68+8]=struct.pack("<H",4)
tiles=bytearray()
for n in range(128): tiles+=bytes([((n%15)+1)*17])*32
lz=bytearray([0x00,(len(tiles)+4)&255,((len(tiles)+4)>>8)&255,0])+tiles      # raw "fk" blob: type 00, size incl. header, then tiles
ROM[0x710000:0x710000+len(lz)]=lz
for blk in range(2):
    o=0x740000+0xB8*blk; ROM[o]=9; ROM[o+1]=8
    for k in range(90): ROM[o+2+2*k:o+4+2*k]=struct.pack("<H",(k*3+blk)%128)
ROM[0x720000:0x720020]=b"".join(struct.pack("<H",(ci*2)|((ci)<<5)|((31-ci*2)<<10)) for ci in range(16))
roms={"%d"%a:base64.b64encode(bytes(ROM[a:a+4096])).decode() for a in []}
MOCK = """(function(){ var R=new Uint8Array(0x1000000), E=new Uint8Array(0x40000), sent=[]; window.__sent=sent; window.__E=E; window.__I=new Uint8Array(0x8000);
 function put(t,h){ for(var i=0;i<h.length/2;i++) t[i]=parseInt(h.substr(i*2,2),16); }
 var ROMH="%s", EWH="%s"; put(R,ROMH); put(E,EWH);
 function hx(a){var s='';for(var i=0;i<a.length;i++)s+=(a[i]<16?'0':'')+a[i].toString(16);return s;}
 window.Native={source:function(){return 'builtin'},setSource:function(){},version:function(){return '0.6'},problem:function(){return ''},
 mem:function(sp){ var o=''; sp.split(',').forEach(function(p){ var q=p.split(':'),a=parseInt(q[0],16),n=+q[1]; if((a>>>24)==2) o+=hx(E.subarray(a-0x2000000,a-0x2000000+n)); else if((a>>>24)==6&&window.__V) o+=hx(window.__V.subarray(a-0x6000000,a-0x6000000+n)); else if((a>>>24)==3&&window.__I) o+=hx(window.__I.subarray(a-0x3000000,a-0x3000000+n)); else if((a>>>24)==5&&window.__P) o+=hx(window.__P.subarray(a-0x5000000,a-0x5000000+n)); else o+=Array(n+1).join('00'); }); return o; },
 rom:function(off,len){ var s=''; var b=R.subarray(off,off+len); for(var i=0;i<b.length;i++) s+=String.fromCharCode(b[i]); return btoa(s); },
 romName:function(){return 'fe8.gba'},pickRom:function(){},begin:function(){},diag:function(){return ''},exit:function(){},fastForward:function(){return false},toggleFastForward:function(){return false},setFastForwardGuess:function(){},
 labelAB:function(){return true},setLabelAB:function(){},stateMenu:function(){},slots:function(){return '0,0,0,0,0,0,0,0'},saveSlot:function(){},loadSlot:function(){}};})();""" % (ROM.hex(), EW.hex())

import re as _re
def _dump(f, name):
    t=open("/tmp/f8/fe8u/data/fonts/%s.h"%f).read(); gs={}
    for nm,w,b in _re.findall(r'struct Glyph (\w+) =\s*\{.*?\.width = (\d+),.*?\.bitmap =\s*\{(.*?)\}',t,_re.S): gs[nm]=(int(w),[int(x,16) for x in _re.findall(r'0x([0-9A-Fa-f]+)',b)])
    i=t.index('struct Glyph *TextGlyphs_%s[]'%name); ents=[x.strip().rstrip(',') for x in t[i:t.index('};',i)].split('{',1)[1].split('\n') if x.strip()]
    o=""
    for c,e in enumerate(ents):
        if e=='NULL' or e.lstrip('&') not in gs: continue
        w,rows=gs[e.lstrip('&')]; o+="%02x%02x"%(c,w)+"".join(struct.pack("<I",r).hex() for r in rows)
    return o
FONTMOCK = "window.Native.fontTables=function(){return '8a0000,8b0000'};window.Native.fontDump=function(a){return a===0x8a0000?'%s':'%s'};window.Native.crumb=function(){};window.Native.gfBlocked=function(){return false};window.Native.lastCrumb=function(){return ''};var FF=3;window.Native.font=function(){return FF};window.Native.setFont=function(v){FF=v};" % (_dump("glyphs_1","System"), _dump("glyphs_2","Talk"))
with sync_playwright() as p:
    b=p.chromium.launch(); pg=b.new_page(viewport={"width":1240,"height":1080}); errs=[]
    pg.on("pageerror", lambda e: errs.append(str(e))); pg.on("console", lambda m: errs.append(m.text) if m.type=="error" else None)
    RA = """
    (function(){var st={login:0,lerr:"",game:0},ev=[];
    window.__ra=st; var N=window.Native; var L=0;N.filter=function(){return L};N.setFilter=function(v){L=v};N.gbaColor=function(){return false};N.ffMusic=function(){return false};var MG=true;N.mapGfx=function(){return MG};N.setMapGfx=function(v){MG=v};N.portraits=function(){return '700000'};N.faceTsa=function(){return '740000'};N.faceTsaList=function(){return '740000'};var CM=0;N.cheats=function(){return CM};N.setCheats=function(v){CM=v};N.cheated=function(){return CM!=0||(window.__pokes||[]).length>0};window.__pokes=[];N.poke=function(a,h){window.__pokes.push(a+'='+h)};var X=4;N.ffx=function(){return X};N.setFfx=function(v){X=v};N.setFfMusic=function(){};N.font=function(){return 3};N.setFont=function(){};N.musicProbe=function(){return "n/a"};N.setGbaColor=function(){};N.ambient=function(){return true};N.setAmbient=function(){};N.raPrompt=function(){N.raLogin("zu","good")};
    N.raUser=function(){return "zu"}; N.raStatus=function(){return JSON.stringify(st)};
    N.raLogin=function(u,p){st.login=1;setTimeout(function(){ if(p==="bad"){st.login=0;st.lerr="Invalid user/password"} else {st.login=2;st.user=u;st.name=u;st.game=1; setTimeout(function(){st.game=2;st.title="Fire Emblem: The Sacred Stones";st.gid=3;st.count=2;st.unlocked=1;st.pts=15;st.ptsu=5;st.img="";ev.push(JSON.stringify({t:"game"}))},400)} },300)};
    N.raLogout=function(){st.login=0;st.game=0}; N.raPoll=function(){return ev.shift()||""};
    N.raList=function(){return JSON.stringify([{b:"Unlocked",a:[{id:1,t:"A New Journey",d:"Clear the prologue",p:5,u:1,img:"",pr:""}]},{b:"Locked",a:[{id:2,t:"Tactician",d:"Clear Ch 1 in 8 turns",p:10,u:0,img:"",pr:"3/8"}]}])};
    window.__ev=ev;})();
    """
    pg.add_init_script('window.__V=new Uint8Array(0x18000);window.__P=new Uint8Array(0x400);(function(h,a){for(var i=0;i<h.length/2;i++)a[i]=parseInt(h.substr(i*2,2),16)})("%s",window.__V);(function(h,a){for(var i=0;i<h.length/2;i++)a[i]=parseInt(h.substr(i*2,2),16)})("%s",window.__P);' % (VR.hex(), PR.hex()))
    pg.add_init_script(MOCK); pg.add_init_script(RA); pg.add_init_script('window.addEventListener("DOMContentLoaded",function(){' + FONTMOCK + '});')
    errs=[]; pg.on("pageerror", lambda e: errs.append(str(e)))
    pg.goto("file://" + os.path.abspath(os.path.join(os.path.dirname(__file__), "..", "..", "assets", "index.html")) + ""); pg.wait_for_timeout(1500)
    pg.click("[data-tab=gear]"); pg.wait_for_timeout(400); print("GEAR:", pg.inner_text("#view").replace("\n"," | ")); pg.screenshot(path="/tmp/g0.png")
    pg.click("[data-set=filter]"); pg.wait_for_timeout(300); print("LCD:", pg.inner_text("[data-set=filter]").replace("\n"," | "))
    pg.click("[data-gsub=ra]"); pg.wait_for_timeout(400); print("RA0:", pg.inner_text("#view").replace("\n"," | "))
    pg.click("[data-ra=login]"); pg.wait_for_timeout(1800); print("RA-in:", pg.inner_text("#view").replace("\n"," | ")); print("toast:", pg.inner_text("#toast")); pg.screenshot(path="/tmp/g1.png")
    pg.click("[data-gsub='']"); pg.click("[data-gsub=cheat]"); pg.wait_for_timeout(300); print("CHEAT:", pg.inner_text("#view")[:160].replace("\n"," | "))
    pg.click("[data-ch='tog:1']"); pg.click("[data-ch='do:gold']"); pg.click("[data-ch='do:stats']"); pg.click("[data-ch='do:heal']"); pg.wait_for_timeout(300)
    print("CH after:", pg.inner_text("#view")[:120].replace("\n"," | "), "| pokes:", pg.evaluate("window.__pokes"), "| mask", pg.evaluate("window.Native.cheats()"))
    pg.click("[data-ch='item1']"); pg.wait_for_timeout(200); print("UNITS:", pg.inner_text("#view")[:100].replace("\n"," | "))
    pg.click("[data-ch^='pickunit']"); pg.wait_for_timeout(500); print("ITEMS:", pg.inner_text("#view")[:140].replace("\n"," | "))
    pg.click("[data-ch^='give:']"); pg.wait_for_timeout(300); print("GIVE pokes:", pg.evaluate("window.__pokes.slice(-1)")); pg.screenshot(path="/tmp/gc.png")
    pg.click("[data-gsub='']"); pg.click("[data-gsub=debug]"); pg.wait_for_timeout(500); print("DEBUG:", pg.inner_text("#view")[:120].replace("\n"," | ")); pg.screenshot(path="/tmp/g2.png")
    pg.evaluate("window.__ev.push(JSON.stringify({t:'ach',title:'Tactician',desc:'Clear Ch 1 fast',pts:10,img:''}))"); pg.wait_for_timeout(5600)
    pg.evaluate("window.__ev.push(JSON.stringify({t:'ach',title:'Tactician',desc:'Clear Ch 1 fast',pts:10,img:''}))"); pg.wait_for_timeout(900); print("toast2:", pg.inner_text("#toast")); pg.screenshot(path="/tmp/ra2.png")
    pg.click("[data-tab=danger]"); pg.wait_for_timeout(2600)
    print("DANGER px:", pg.evaluate("(function(){var c=document.getElementById('dmap');var g=c.getContext('2d');var t=c.width/12;var a=g.getImageData(2,2,1,1).data, b=g.getImageData(t+2,2,1,1).data;return [c.width,c.height,Array.from(a),Array.from(b)]})()")); pg.screenshot(path="/tmp/danger.png")
    pg.click("[data-tab=cursor]"); pg.wait_for_timeout(900)
    print("CURSOR face:", pg.evaluate("(function(){var c=document.querySelector('canvas.face');if(!c)return 'no canvas';var d=c.getContext('2d').getImageData(1,1,1,1).data;return [c.width,c.height,Array.from(d),c.style.display]})()")); pg.screenshot(path="/tmp/cursor.png")
    pg.click("[data-tab=gear]"); pg.click("[data-gsub=debug]"); pg.wait_for_timeout(600)
    print("DEBUG gfx:", [l for l in pg.inner_text("#view").split(chr(10)) if "map graphics" in l or "portraits" in l][:4])
    for k in range(2):
        pg.click("[data-gsub='']") if pg.query_selector("[data-gsub='']") else None
        pg.evaluate("window.Native.setFont(%d)"%(4+k)); pg.wait_for_timeout(2800)
        print("GAMEFONT", k, pg.evaluate("[document.documentElement.className, document.fonts.check('16px GameMenu'), document.fonts.size]"))
        pg.click("[data-tab=cursor]"); pg.wait_for_timeout(700); pg.screenshot(path="/tmp/font%d.png"%k)
    pg.click("[data-tab=gear]"); pg.click("[data-gsub=debug]"); pg.wait_for_timeout(500)
    print("FONT DEBUG:", [l for l in pg.inner_text("#view").split(chr(10)) if "game font" in l or "ready" in l][:3])
    pg.evaluate("window.Native.slots=function(){return '1764000000000,1764100000000,0,1764200000000,0,0,0,1764300000000'};window.Native.thumb=function(n){return n==2?'':'data:image/svg+xml;base64,'+btoa('<svg xmlns=\\'http://www.w3.org/2000/svg\\' width=\\'120\\' height=\\'80\\'><rect width=\\'120\\' height=\\'80\\' fill=\\'#3a8\\'/><circle cx=\\'60\\' cy=\\'40\\' r=\\'20\\' fill=\\'#fc3\\'/></svg>')}")
    pg.click("#st"); pg.wait_for_timeout(900); t1=pg.inner_text("#body").replace(chr(10)," | "); print("STATES p1:", t1[:300], "| imgs:", pg.evaluate("document.querySelectorAll('.sth img').length")); pg.screenshot(path="/tmp/st1.png")
    pg.click("[data-act=page][data-n='1']"); pg.wait_for_timeout(700); print("STATES p2:", pg.inner_text("#body").replace(chr(10)," | ")[:260], "| imgs:", pg.evaluate("document.querySelectorAll('.sth img').length")); pg.screenshot(path="/tmp/st2.png")
    pg.click("#st"); pg.wait_for_timeout(500); pg.click("[data-tab=gear]"); pg.wait_for_timeout(300); print("AUTO btn:", [l for l in pg.inner_text("#view").split(chr(10)) if "BATTLE CARD" in l])
    pg.click("[data-tab=roster]"); pg.wait_for_timeout(500)
    pg.evaluate("(function(){var I=window.__I;I[0x4E60]=0x4C;I[0x4E61]=0xBE;I[0x4E62]=0x02;I[0x4E63]=0x02;var E=window.__E;E[0x2BCB0+0x14]=3;E[0x2BCB0+0x16]=3;})()"); pg.wait_for_timeout(1500)
    print("AUTO fight tab:", pg.evaluate("document.querySelector('#tabs button.on').getAttribute('data-tab')"))
    pg.evaluate("(function(){var E=window.__E;E[0x2BCB0+0x14]=5;E[0x2BCB0+0x16]=7;})()"); pg.wait_for_timeout(1500)
    print("AUTO after tab:", pg.evaluate("document.querySelector('#tabs button.on').getAttribute('data-tab')"))
    print("ERRORS:", errs)
    b.close()
