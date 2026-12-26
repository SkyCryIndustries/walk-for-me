"""Logo de Walk for Me, de la même famille que celui d'AI Clip This. Produit les SVG et les icônes Android."""
import subprocess, os
INK='#16191C'; CREAM='#FFFDF7'
FAR='M-200 800 L120 590 L230 690 L380 500 L520 660 L690 480 L810 620 L910 540 L1230 750 V1900 H-200Z'
SNOW='M380 500 L330 562 L366 552 L392 586 L424 550Z M690 480 L638 544 L678 534 L704 570 L742 541Z'
NEAR='M-200 890 L180 720 L350 820 L540 700 L760 815 L920 715 L1230 850 V1900 H-200Z'
FRONT='M-200 985 L230 880 L512 945 L800 865 L1230 965 V1900 H-200Z'
PIN='M398 122 H626 L786 282 V462 L512 862 L238 462 V282Z'
HOLE='M424 174 H600 L724 298 V474 L600 598 H424 L300 474 V298Z'
WALK=['M520.2 334.4 L488.2 436.8','M488.2 436.8 L543.6 477.4 L556.4 534.9','M488.2 436.8 L466.9 490.2 L413.5 530.7','M520.2 334.4 L562.8 387.7 L609.7 394.2','M520.2 334.4 L454.1 358 L430.7 415.5']
HEAD='M540.4 235.3 a37 37 0 1 0 .1 0Z'
def walk(c): return ''.join(f'<path d="{p}" fill="none" stroke="{c}" stroke-width="{54 if i==0 else 39}" stroke-linecap="round" stroke-linejoin="round"/>' for i,p in enumerate(WALK))+f'<path d="{HEAD}" fill="{c}"/>'
DEFS='''<defs><linearGradient id="sky" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#FFC400"/><stop offset=".6" stop-color="#FFE48A"/><stop offset="1" stop-color="#FFF6DA"/></linearGradient>
<linearGradient id="pin" x1="0" y1="0" x2="0" y2="1"><stop offset="0" stop-color="#3A4249"/><stop offset="1" stop-color="#101315"/></linearGradient></defs>'''
bg=f'<rect x="-200" y="-200" width="1424" height="1424" fill="url(#sky)"/><path d="{FAR}" fill="#EDB21C"/><path d="{SNOW}" fill="#FFF6DA"/><path d="{NEAR}" fill="#C98A0A"/><path d="{FRONT}" fill="{CREAM}"/>'
fg=f'<path d="{PIN}" fill="#fff" stroke="#fff" stroke-width="52" stroke-linejoin="round"/><path d="{PIN}" fill="url(#pin)"/><path d="{HOLE}" fill="#FFC400"/>{walk(INK)}'
c=150; OCT=f'M{c} 24 H{1024-c} L1000 {c} V{1024-c} L{1024-c} 1000 H{c} L24 {1024-c} V{c}Z'
svg=lambda b:f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1024 1024">{DEFS}{b}</svg>'
badge=f'<clipPath id="o"><path d="{OCT}"/></clipPath><g clip-path="url(#o)">{bg}</g><g transform="translate(0,28)">{fg}</g><path d="{OCT}" fill="none" stroke="{INK}" stroke-width="22"/>'
FT=(.108*.68, 54-512*.108*.68, 54-478*.108*.68)   # avant-plan : dans la zone sûre
BT=(.108*.74, 54-512*.108*.74, 54-545*.108*.74)
def adapt(mask): # aperçu : 72 des 108 dp sont visibles
    s=1024/72; m='<circle cx="54" cy="54" r="36"/>' if mask=='c' else '<rect x="18" y="18" width="72" height="72" rx="18"/>'
    g=lambda t,b:f'<g transform="translate({t[1]},{t[2]}) scale({t[0]})">{b}</g>'
    return svg(f'<g transform="scale({s}) translate(-18,-18)"><clipPath id="m">{m}</clipPath><g clip-path="url(#m)">{g(BT,"<rect x=-600 y=900 width=2400 height=900 />".replace("=-600","=\"-600\"").replace("=900 w","=\"900\" w").replace("=2400","=\"2400\"").replace("=900 /",f"=\"900\" fill=\"{CREAM}\" /")+bg)}{g(FT,fg)}</g></g>')
def render(n,s):
    open(n+'.svg','w').write(s); subprocess.run(['rsvg-convert','-w','1024',n+'.svg','-o',f'/tmp/logo_{n}.png'],check=True)
render('logo',svg(badge)); render('apercu-rond',adapt('c')); render('apercu-carre',adapt('q'))
# ---- icônes Android
R='../app/src/main/res/drawable/'
P=lambda d,f,x='':f'<path android:pathData="{d}" android:fillColor="{f}"{x}/>'
def grad(d,y0,y1,stops): return f'<path android:pathData="{d}"><aapt:attr name="android:fillColor"><gradient android:type="linear" android:startX="0" android:startY="{y0}" android:endX="0" android:endY="{y1}">'+''.join(f'<item android:offset="{o}" android:color="{k}"/>' for o,k in stops)+'</gradient></aapt:attr></path>'
def vwalk(k): return ''.join(f'<path android:pathData="{p}" android:strokeColor="{k}" android:strokeWidth="{54 if i==0 else 39}" android:strokeLineCap="round" android:strokeLineJoin="round"/>' for i,p in enumerate(WALK))+P(HEAD,k)
def vec(name,t,b,vp=108,dp=108): open(R+name+'.xml','w').write(f'<!-- Produit par design/logo.py -->\n<vector xmlns:android="http://schemas.android.com/apk/res/android" xmlns:aapt="http://schemas.android.com/aapt" android:width="{dp}dp" android:height="{dp}dp" android:viewportWidth="{vp}" android:viewportHeight="{vp}"><group android:scaleX="{t[0]:.5f}" android:scaleY="{t[0]:.5f}" android:translateX="{t[1]:.3f}" android:translateY="{t[2]:.3f}">{b}</group></vector>\n')
vec('ic_fond',BT,grad('M-600 -200 H1800 V1224 H-600Z',0,1024,[(0,'#FFC400'),(.6,'#FFE48A'),(1,'#FFF6DA')])+P(FAR,'#EDB21C')+P(SNOW,'#FFF6DA')+P(NEAR,'#C98A0A')+P(FRONT,CREAM))
vec('ic_premier_plan',FT,P(PIN,'#FFFFFF',' android:strokeColor="#FFFFFF" android:strokeWidth="52" android:strokeLineJoin="round"')+grad(PIN,122,862,[(0,'#3A4249'),(1,'#101315')])+P(HOLE,'#FFC400')+vwalk(INK))
vec('ic_mono',FT,P(PIN+' '+HOLE,'#FFFFFF',' android:fillType="evenOdd"')+vwalk('#FFFFFF'))
s=24/372; vec('ic_marche',(s,12-514*s,12-388*s),vwalk('#FFFFFF'),24,24)
