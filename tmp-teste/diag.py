import subprocess,re,time,os,xml.etree.ElementTree as ET,html
os.makedirs('telas',exist_ok=True)
P='dev.foco.bloqueio'; A,B,C,D='Senha-Um1','Senha-Dois2','Senha-Tres3','Senha-Quatro4'
def adb(*a,t=90):
    r=subprocess.run(['adb',*a],capture_output=True,text=True,timeout=t); return (r.stdout+r.stderr).strip()
def sh(c): return adb('shell',c)
n=0
def shot(name):
    global n; n+=1
    open(f'telas/{n:02}-{name}.png','wb').write(subprocess.run(['adb','exec-out','screencap','-p'],capture_output=True).stdout)
def nodes():
    for _ in range(4):
        sh('uiautomator dump /sdcard/u.xml'); x=adb('exec-out','cat','/sdcard/u.xml')
        try: return [e.attrib for e in ET.fromstring(x[x.index('<?xml'):]).iter('node')]
        except Exception: time.sleep(1)
    return []
def texts(): return [a.get('text') or a.get('content-desc') for a in nodes() if a.get('text') or a.get('content-desc')]
def tap(label,wait=10,last=False):
    end=time.time()+wait
    while time.time()<end:
        ns=nodes(); w=[a for a in ns if a.get('text')=='Wait']
        if w and any("isn't responding" in (a.get('text') or '') for a in ns):
            x1,y1,x2,y2=map(int,re.findall(r'\d+',w[0]['bounds'])); sh(f'input tap {(x1+x2)//2} {(y1+y2)//2}'); time.sleep(2); continue
        m=[a for a in ns if label in (a.get('text'),a.get('content-desc'))]
        if m:
            x1,y1,x2,y2=map(int,re.findall(r'\d+',m[-1 if last else 0]['bounds'])); sh(f'input tap {(x1+x2)//2} {(y1+y2)//2}'); time.sleep(.8); return True
        time.sleep(.5)
    print('  !! nao achei',label,texts()[:25]); shot('falta'); return False
def vault():
    x=sh(f'cat /data/data/{P}/shared_prefs/vault.xml')
    return dict(re.findall(r'name="(\w+)"(?: value="|>)([^"<]*)',x)) or x
def show(v): return {k:(s[:10] if isinstance(s,str) else s) for k,s in v.items()} if isinstance(v,dict) else v
def restart():
    a=sh(f'pidof {P}'); sh(f'am force-stop {P}'); time.sleep(1); b=sh(f'pidof {P}'); sh(f'am start -W -n {P}/.ui.MainActivity'); time.sleep(3); return a,b
def field():
    m=[a.get('text') for a in nodes() if '•' in (a.get('text') or '')]; return m[0] if m else ''
def login(pw,tag,fresh=True):
    if fresh: restart()
    t=texts()
    if 'Bem-vindo' in t: shot(tag); return 'PEDIU PARA CRIAR SENHA'
    for lb in ('Cancelar','Já anotei'):
        if lb in t: tap(lb)
    tap('Admin',last=True)
    if 'Bloquear' in texts(): sh('input swipe 540 700 540 1700 250'); tap('Bloquear')
    tap('Senha mestra'); antes=field(); sh(f"input text '{pw}'"); time.sleep(.5)
    f=field(); print(f'   [{tag}] campo antes={len(antes or "")} depois={len(f or "")} senha={len(pw)}',flush=True)
    sh('input keyevent 66'); time.sleep(3)
    t=texts(); shot(tag)
    if any('restantes' in x and 'Desbloqueado' in x for x in t): return 'ENTROU'
    return 'FALHOU '+str([x for x in t if 'ncorreta' in x or 'tentativas' in x] or t[:15])
adb('root'); time.sleep(3); adb('wait-for-device')
sh('settings put global hide_error_dialogs 1'); time.sleep(15)
sh('settings put global auto_time 0; date 010612002027.00')

ok=True
def check(nome,cond,extra=''):
    global ok; ok&=bool(cond); print('OK   ' if cond else 'FALHA',nome,extra,flush=True)
def fill(label,v): tap(label,last=True); sh(f"input text '{v}'"); time.sleep(.4)
def down():
    for _ in range(6): sh('input swipe 540 1700 540 500 250')
    time.sleep(1)
def log():
    restart(); t=texts()
    for lb in ('Cancelar','Já anotei'):
        if lb in t: tap(lb)
    tap('Admin',last=True)
    if 'Bloquear' in texts(): sh('input swipe 540 700 540 1700 250'); tap('Bloquear')
    sh('input swipe 540 1700 540 900 250'); time.sleep(1); shot('registro')
    return ' | '.join(texts())
def change(cur,new,rep=None):
    down(); tap('Trocar senha mestra'); fill('Senha atual',cur); fill('Nova senha',new)
    if rep is not None: fill('Repetir nova senha',rep)
    shot('troca'); tap('Salvar'); time.sleep(3); t=texts(); shot('troca-fim'); return t
print(adb('install','v106.apk')); print(sh(f'dpm set-device-owner {P}/.admin.BloqueioAdminReceiver'))
sh(f'pm grant {P} android.permission.WRITE_SECURE_SETTINGS; pm grant {P} android.permission.POST_NOTIFICATIONS; appops set {P} GET_USAGE_STATS allow')
sh(f'am start -W -n {P}/.ui.MainActivity'); time.sleep(4)
fill('Senha',A); fill('Confirmar senha',A); sh('input keyevent 66'); time.sleep(4)
code=next((x for x in texts() if re.fullmatch(r'(\w{5}-){3}\w{5}',x)),''); check('codigo lido',code)
if not code: shot('inicio'); raise SystemExit('a senha nao foi criada')
tap('Já anotei'); time.sleep(1); tap('Continuar sem ativar',5) or tap('Começar a usar',3)

import hashlib,base64,itertools
def raw():
    x=sh(f'cat /data/data/{P}/shared_prefs/vault.xml'); return dict(re.findall(r'<string name="(\w+)">([^<]*)',x))
def h(pw,salt): return hashlib.pbkdf2_hmac('sha256',pw.encode(),salt,120000,32)

def conteudo():
    for a in nodes():
        if a.get('text') and (a.get('class','').endswith('EditText')): return a['text']
    return ''
def passo(pw,como):
    tap('Senha mestra'); sh(f"input text '{pw}'"); time.sleep(.6)
    tap('Mostrar Senha mestra',3); c=conteudo(); shot('visto')
    if como=='enter': sh('input keyevent 66')
    else: tap('Desbloquear')
    time.sleep(3); t=texts(); shot('fim')
    print('PASSO',como,'digitei',repr(pw),'campo',repr(c),'->',[x for x in t if 'ncorreta' in x or 'tentativas.' in x or 'Desbloqueado' in x],'| depois',repr(conteudo()),'fails',vault().get('fails'),flush=True)
    if 'Bloquear' in t: tap('Bloquear')
tap('Admin',last=True)
for como in ('enter','botao'):
    passo(A,como); passo('errada99',como); passo(A,como); passo(A,como); passo('errada99',como); restart(); passo(A,como)
