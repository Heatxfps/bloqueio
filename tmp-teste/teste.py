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
def hidekb():
    # Com o teclado aberto, toques na parte de baixo caem numa tecla e sujam o campo.
    if 'mInputShown=true' in sh('dumpsys input_method | grep mInputShown'): sh('input keyevent 4'); time.sleep(1)
def admin():
    hidekb()
    if 'Senha mestra' not in texts(): tap('Admin',last=True)
def trancar():
    for _ in range(8):
        t=texts()
        if 'Senha mestra' in t: return
        if any('Desbloqueado' in x for x in t): tap('Bloquear'); continue
        sh('input swipe 540 700 540 1700 250'); time.sleep(.6)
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
    admin()
    trancar()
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
    hidekb()
    for _ in range(6): sh('input swipe 540 1700 540 500 250')
    time.sleep(1)
def log():
    restart(); hidekb(); t=texts()
    for lb in ('Cancelar','Já anotei'):
        if lb in t: tap(lb)
    admin()
    trancar()
    sh('input swipe 540 1700 540 900 250'); time.sleep(1); shot('registro')
    return ' | '.join(texts())
def change(cur,new,rep=None):
    down(); tap('Trocar senha mestra'); fill('Senha atual',cur); fill('Nova senha',new)
    if rep is not None: fill('Repetir nova senha',rep)
    hidekb(); shot('troca'); tap('Salvar'); time.sleep(3); t=texts(); shot('troca-fim'); return t
print(adb('install','v105.apk')); print(sh(f'dpm set-device-owner {P}/.admin.BloqueioAdminReceiver'))
sh(f'pm grant {P} android.permission.WRITE_SECURE_SETTINGS; pm grant {P} android.permission.POST_NOTIFICATIONS; appops set {P} GET_USAGE_STATS allow')
sh(f'am start -W -n {P}/.ui.MainActivity'); time.sleep(4)
fill('Senha',A); fill('Confirmar senha',A); sh('input keyevent 66'); time.sleep(4)
code=next((x for x in texts() if re.fullmatch(r'(\w{5}-){3}\w{5}',x)),''); check('codigo lido',code)
if not code: shot('inicio'); raise SystemExit('a senha nao foi criada')
tap('Já anotei'); time.sleep(1); tap('Continuar sem ativar',5) or tap('Começar a usar',3)
print('pid antes/depois do force-stop',restart())
r=login('errada99','erro105'); r=login(A,'certa105',fresh=False); check('1.0.5 tem o defeito (certa recusada apos erro)','FALHOU' in r,r)
adb('install','-r','v105.apk'); time.sleep(4)
check('1.0.5 entra com A',login(A,'a')=='ENTROU'); change(A,B)
adb('install','-r','v106.apk'); time.sleep(4)
print('versao',sh(f'dumpsys package {P} | grep versionName'))
l=log(); check('sem registro antigo','Nenhuma desde que o registro' in l)
r=login(A,'antiga'); check('atualizou: antiga recusada','FALHOU' in r,r)
r=login(B,'nova'); check('atualizou: ultima senha entra',r=='ENTROU',r)
r=login('errada99','erro106'); r=login(B,'certa106',fresh=False); check('1.0.6: certa logo apos um erro entra',r=='ENTROU',r)
t=change(B,C,'Outra-coisa1'); check('confirmacao diferente recusada',any('não são iguais' in x for x in t))
login(B,'x'); change(B,C,C)
l=log(); check('registro: com a senha anterior','com a senha anterior' in l,l[-260:])
login('errada99','e'); l=log(); a=vault()
check('conta tentativa errada',a.get('fails')=='1',str(a.get('fails')))
adb('install','-r','v107.apk'); time.sleep(4); b=vault()
check('cofre igual apos atualizar',a==b)
l=log(); check('registro continua apos atualizar','com a senha anterior' in l and re.search(r'\d\d/01/2027 às \d\d:\d\d',l),l[-260:])
r=login(C,'c'); check('nova entra apos atualizar',r=='ENTROU',r)
r=login(B,'b'); check('anterior recusada',"FALHOU" in r,r)
log(); sh('input swipe 540 700 540 1700 250'); fill('Senha mestra','Visivel77'); tap('Mostrar Senha mestra'); shot('olho'); check('olho mostra',any('Visivel77' in (x.get('text') or '') for x in nodes()))
hidekb(); tap('Esqueci a senha'); fill('XXXXX-XXXXX-XXXXX-XXXXX',code); fill('Nova senha',D); fill('Repetir nova senha',D); hidekb(); tap('Redefinir'); time.sleep(4); shot('novo-codigo'); print(texts()[:12])
l=log(); check('registro: codigo de recuperacao','pelo código de recuperação' in l,l[-260:])
adb('install','-r','v107.apk'); time.sleep(4)
r=login(D,'d'); check('redefinida entra apos atualizar',r=='ENTROU',r)
print('RESULTADO','TUDO OK' if ok else 'HA FALHAS'); raise SystemExit(0 if ok else 1)
