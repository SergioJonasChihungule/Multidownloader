import subprocess as sp, time, re, os, json, html, sys
T0=time.time()
import xml.etree.ElementTree as ET
P='com.sergio.multidownload'
def say(*a): print('LOG',int(time.time()-T0),*a,flush=True)
def sh(c,t=60):
    r=sp.run(['adb','shell',c],capture_output=True,text=True,timeout=t); return r.stdout+r.stderr
def adb(*a): return sp.run(['adb',*a],capture_output=True,text=True,timeout=300)
def shot(n): 
    d=sp.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout; open(f'out/{n}.png','wb').write(d)
def dump():
    for _ in range(2):
        r=sh('uiautomator dump /sdcard/u.xml')
        if 'dumped' in r:
            x=sh('cat /sdcard/u.xml')
            try: return ET.fromstring(x[x.index('<?xml'):])
            except Exception as e: say('xml',e)
        time.sleep(1)
    say('DUMP FALHOU',r); return ET.Element('x')
def c(n):
    a=list(map(int,re.findall(r'\d+',n.get('bounds')))); return (a[0]+a[2])//2,(a[1]+a[3])//2
def find(q,tree=None,nth=0):
    tree=dump() if tree is None else tree
    m=[n for n in tree.iter('node') if n.get('resource-id','').endswith('/'+q) or n.get('text')==q or n.get('content-desc')==q]
    return m[nth] if len(m)>nth else None
def tap(q,wait=1.2,nth=0,tree=None):
    n=find(q,tree,nth)
    if n is None: say('NAO ENCONTREI',q); shot('falta-'+re.sub(r'\W','_',q)); return False
    x,y=c(n); sh(f'input tap {x} {y}'); time.sleep(wait); return True
def state():
    d=sh('dumpsys media_session')
    i=d.find(P); d=d[i:i+3000]
    m=re.search(r'state=PlaybackState \{state=(\w+\(?\d*\)?), position=(\d+)',d); e=re.search(r'description=(.*)',d); q=re.search(r'queueTitle=.*size=(\d+)',d)
    return (m.group(1) if m else None, int(m.group(2)) if m else None, e.group(1).strip() if e else None, q and q.group(1))
def key(k): sh('cmd media_session dispatch '+k); time.sleep(.8)
os.makedirs('m',exist_ok=True); V=sys.argv[1]
sp.run('ffmpeg -v error -y -f lavfi -i testsrc=s=640x360:r=15:d=300 -f lavfi -i sine=frequency=500:duration=300 -c:v libx264 -preset ultrafast -pix_fmt yuv420p -c:a aac -movflags +faststart -shortest m/filme.mp4',shell=True)
open('m/v.html','w').write('<html><head><title>Teste</title><meta property="og:video" content="http://10.0.2.2:8000/filme.mp4"><script type="application/ld+json">{"@context":"https://schema.org","@type":"VideoObject","name":"Teste","description":"t","thumbnailUrl":"http://10.0.2.2:8000/t.jpg","uploadDate":"2026-01-01","duration":"PT5M0S","contentUrl":"http://10.0.2.2:8000/filme.mp4"}</script></head><body></body></html>')
open('m/w.html','w').write('<html><head></head><body><video src="/filme.mp4"></video></body></html>')
import http.server, threading
class H(http.server.SimpleHTTPRequestHandler):
    def __init__(self,*a,**k): super().__init__(*a,directory='m',**k)
    def log_message(self,*a): pass
    def do_GET(self):
        f='m'+self.path.split('?')[0]; r=self.headers.get('Range')
        if not r or not os.path.isfile(f): return super().do_GET()
        n=os.path.getsize(f); a,b=r.split('=')[1].split('-'); a=int(a); b=min(int(b) if b else n-1,n-1)
        self.send_response(206); self.send_header('Content-Type','video/mp4'); self.send_header('Accept-Ranges','bytes'); self.send_header('Content-Range',f'bytes {a}-{b}/{n}'); self.send_header('Content-Length',str(b-a+1)); self.end_headers()
        with open(f,'rb') as h:
            h.seek(a); left=b-a+1
            try:
                while left>0:
                    d=h.read(min(65536,left)); self.wfile.write(d); left-=len(d)
            except OSError: pass
threading.Thread(target=http.server.ThreadingHTTPServer(('',8000),H).serve_forever,daemon=True).start()
adb('root'); time.sleep(3); adb('wait-for-device')
for k in range(8):
    r=adb('install','-g','-r','app/build/outputs/apk/debug/app-debug.apk')
    if r.returncode==0: break
    say(r.stderr[-200:]); time.sleep(5)
sh(f'appops set {P} MANAGE_EXTERNAL_STORAGE allow')
UID=re.search(r'uid:(\d+)',sh(f'pm list packages -U {P}'))[1]
def audio(tag):
    d=sh('dumpsys audio'); pl=[re.sub(r'\s+',' ',l)[:150] for l in d.split('\n') if 'AudioPlaybackConfiguration' in l and f':{UID}/' in l and 'state:started' in l]
    mu=re.search(r'muted player piids[^\n]*\n?([^\n]*)',d); mode=re.search(r'mMode[^\n]*|- Requested mode[^\n]*|- Actual mode[^\n]*',d); fo=[re.search(r'(pack|client): [^ ]+',l) and re.sub(r'\s+',' ',l)[:110] for l in d.split('\n') if 'source:' in l and 'pack:' in l]
    piids=re.findall(r'piid:(\d+)',' '.join(pl)); m=re.findall(r'\d+',mu[0]) if mu else []
    if 'atendida' in tag or 'play' in tag: say('BRUTO',[re.sub(r'\s+',' ',l)[:140] for l in d.split('\n') if re.search(r'mode|muted player|piid.*'+UID+'|pack: ',l,re.I)][:14])
    say(V,tag,'A_TOCAR' if pl else 'parado','MUDO' if set(piids)&set(m) else '', 'piid',piids,'mudos',m,mode and mode[0][:60],'foco',[f and re.search(r'pack: (\S+)',f) and re.search(r'pack: (\S+)',f)[1] for f in fo])
def flinger(tag):
    d=sh('dumpsys media.audio_flinger'); potencia(tag,d); pid=sh(f'pidof {P}').strip(); h=[l for l in d.split('\n') if 'L dB' in l][:1]
    say(V,tag,'MISTURADOR',re.sub(r'\s+',' ',h[0]) if h else '',[re.sub(r'\s+',' ',l)[:230] for l in d.split('\n') if re.search(r'\b'+pid+r'\b',l) and ' dB' not in l][:8])
def potencia(tag,d):
    ls=d.split('\n'); say(V,tag,'POTENCIA',[re.sub(r'\s+',' ',x)[-150:] for i,l in enumerate(ls) if 'ignal power' in l for x in ls[i:i+30] if x.strip()][-14:])
def call(): sh('input keyevent WAKEUP'); r=adb('emu','gsm','call','912345678').stdout.strip(); time.sleep(4); return r
def accept():
    for k in range(5):
        adb('emu','gsm','accept','912345678'); time.sleep(3)
        if 'Actual mode = MODE_IN_CALL' in sh('dumpsys audio'): return
        sh('input keyevent CALL'); time.sleep(2)
        if 'Actual mode = MODE_IN_CALL' in sh('dumpsys audio'): return
    say('NAO ATENDEU')
def hang(): adb('emu','gsm','cancel','912345678'); time.sleep(5)

def tela(tag): t=dump(); say(V,tag,[n.get('text') or n.get('content-desc') for n in t.iter('node') if (n.get('text') or n.get('content-desc'))][:30]); shot(V+'-'+tag); return t
def play(): 
    n=find('clip_play'); 
    if n is None: say('sem play'); return
    say('botao',n.get('content-desc')); sh('input tap %d %d'%c(n)); time.sleep(3)
sh('pm disable com.android.vending'); sh('logcat -c')
def cena():
  sh(f"am start -n {P}/.ui.ShareActivity -a android.intent.action.SEND -t text/plain --es android.intent.extra.TEXT http://10.0.2.2:8000/v.html")
  for k in range(15):
    time.sleep(3); t=dump(); n=find('option_clip',t)
    if n is not None and n.get('enabled')=='true': break
  tela('opcoes'); tap('option_clip'); 
  for k in range(12):
    time.sleep(2)
    if find('clip_play') is not None: break
  tela('trecho'); p0=sh(f'pidof {P}').strip(); play(); audio('a tocar'); flinger('antes'); shot(V+'-tocar')
  call(); audio('a chamar'); accept(); audio('atendida'); sh(f'am start -n {P}/.ui.ShareActivity -f 0x20020000'); time.sleep(2); tela('atendida')
  play(); audio('play na chamada'); flinger('na chamada'); shot(V+'-na-chamada')
  for k in range(3):
    n=find('clip_speed'); say('velocidade',n is not None and (n.get('text'),n.get('content-desc'))); 
    if n is not None: sh('input tap %d %d'%c(n))
    time.sleep(1); shot(f'{V}-vel{k}'); a=time.time(); t1=find('clip_play'); time.sleep(4); shot(f'{V}-vel{k}b')
  audio('com velocidade'); flinger('com velocidade'); hang(); audio('depois de desligar'); flinger('depois de desligar'); shot(V+'-desligado'); call(); audio('segunda chamada'); accept(); sh(f'am start -n {P}/.ui.ShareActivity -f 0x20020000'); time.sleep(2); play(); audio('play na segunda'); flinger('segunda'); play(); audio('pausa na segunda'); hang(); audio('fim, pausado')
  return bool(p0) and sh(f'pidof {P}').strip()==p0
try:
  for t in range(3):
    if cena(): break
    say('APP MORTA PELO EMULADOR, REPETIR'); hang(); sh('input keyevent HOME'); time.sleep(5)
finally:
  g=sh('logcat -d -v time'); say('MORTE'); [print('LOG   ',l[:260]) for l in g.split('\n') if re.search(r'has died|Killing|lowmemorykiller|F/DEBUG|F/libc|Fatal signal|clip: |RenderProcess|crash_dump|CONSOLE',l) and ('ultidownload' in l or 'webview' in l or 'chromium' in l or 'DEBUG' in l)][-45:]; open('out/logcat.txt','w').write(g); say('crash' if 'FATAL EXCEPTION' in g else 'sem crash',[l[-200:] for l in g.split('\n') if 'E/AndroidRuntime' in l][:12])
