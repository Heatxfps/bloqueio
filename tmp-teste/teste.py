import subprocess,re,time,os,xml.etree.ElementTree as ET,html
os.makedirs('telas',exist_ok=True)
P='dev.foco.bloqueio'; PW='Senha-Teste9'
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
        m=[a for a in nodes() if label in (a.get('text'),a.get('content-desc'))]
        if m:
            x1,y1,x2,y2=map(int,re.findall(r'\d+',m[-1 if last else 0]['bounds'])); sh(f'input tap {(x1+x2)//2} {(y1+y2)//2}'); time.sleep(.8); return True
        time.sleep(.5)
    print('  !! nao achei',label,texts()[:25]); shot('falta'); return False
def vault():
    x=sh(f'cat /data/data/{P}/shared_prefs/vault.xml')
    return dict(re.findall(r'name="(\w+)"(?: value="|>)([^"<]*)',x)) or x
def show(v): return {k:(s[:10] if isinstance(s,str) else s) for k,s in v.items()} if isinstance(v,dict) else v
def login(pw,tag):
    sh(f'am force-stop {P}'); sh(f'am start -W -n {P}/.ui.MainActivity'); time.sleep(3)
    t=texts()
    if 'Bem-vindo' in t: shot(tag); return 'PEDIU PARA CRIAR SENHA'
    tap('Admin',last=True); tap('Senha mestra'); sh(f"input text '{pw}'"); time.sleep(.5); sh('input keyevent 66'); time.sleep(3)
    t=texts(); shot(tag)
    if any('restantes' in x and 'Desbloqueado' in x for x in t): return 'ENTROU'
    return 'FALHOU '+str([x for x in t if 'ncorreta' in x or 'tentativas' in x] or t[:15])
adb('root'); time.sleep(3); adb('wait-for-device')
sh('settings put global auto_time 0; date 010612002027.00')
print(adb('install','v1.0.0.apk')); print(sh(f'dpm set-device-owner {P}/.admin.BloqueioAdminReceiver'))
sh(f'pm grant {P} android.permission.WRITE_SECURE_SETTINGS; pm grant {P} android.permission.POST_NOTIFICATIONS; appops set {P} GET_USAGE_STATS allow')
sh(f'am start -W -n {P}/.ui.MainActivity'); time.sleep(4)
tap('Senha'); sh(f"input text '{PW}'"); tap('Confirmar senha'); sh(f"input text '{PW}'"); sh('input keyevent 66'); time.sleep(4); shot('criada')
tap('Já anotei'); time.sleep(1); tap('Continuar sem ativar',5) or tap('Começar a usar',3)
base=vault(); print('cofre 1.0.0',show(base)); print('1.0.0 login:',login(PW,'100'))
for v in range(1,6):
    r=adb('install','-r',f'v1.0.{v}.apk'); time.sleep(4)
    d=vault(); same=isinstance(d,dict) and all(d.get(k)==base.get(k) for k in('hash','salt','rec_hash','rec_salt'))
    print(f'1.0.{v}:',r.splitlines()[-1],'| cofre igual:',same,'| login:',login(PW,f'10{v}'),flush=True)
print('senha errada:',login('errada99','errada')); print('certa de novo:',login(PW,'certa'))
print('cofre final',show(vault()))
