from pathlib import Path
import hashlib,json,subprocess,zipfile,shutil,threading,yaml
R=Path(__file__).resolve().parents[1]; run=R/'.isolated/pure/runtime'; out=R/'migration/stage2/B33/world-travel';out.mkdir(parents=True,exist_ok=True)
assert R==Path('D:/project/DogServerCore-codex-b33-20261204')
assert run.resolve().is_relative_to(R)
for p in run.rglob('*'): assert not p.is_symlink() and not p.is_junction(),p
props=dict(l.split('=',1) for l in (run/'server.properties').read_text().splitlines() if '=' in l and not l.startswith('#'))
assert props['server-ip']=='127.0.0.1' and props['server-port']=='25843' and props['online-mode']=='true'
assert props['enable-rcon']=='false' and props['enable-query']=='false'
pure=R/'references/DogServerCore-pure-refactor-1984e60-20261204.jar';old=R/'baseline/rc14.jar'
assert hashlib.sha256(pure.read_bytes()).hexdigest()=='6e7ba74e60973dc9637cc839aee858024eaac59a1029c7f4b5fbf5c068f212ab'
assert hashlib.sha256(old.read_bytes()).hexdigest()=='61b8744e23f98031445c02791fc75a108fa685e7d44de7331441c5023b8c1a70'
locked=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'))
for p,m in locked.items():assert hashlib.sha256((R/p).read_bytes()).hexdigest()==m['sha256'],p
cp=';'.join([str(pure)]+[str(R/p) for p in locked]);classes=R/'build/b33-module-probe';classes.mkdir(exist_ok=True)
subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',cp,'-d',str(classes),str(R/'tests/B29ModuleProbe.java')],check=True)
with zipfile.ZipFile(run/'plugins/B29ModuleProbe.jar','w') as z:
 z.write(R/'tests/B29ModuleProbe.plugin.yml','plugin.yml')
 for p in classes.rglob('*.class'):z.write(p,p.relative_to(classes).as_posix())
probe=run/'plugins/CoreProbe.jar'
if probe.exists():probe.unlink()
cfg=run/'plugins/DogServerCore/config.yml';doc=yaml.safe_load(cfg.read_text(encoding='utf8'));doc['modules']['world-travel']=True;doc['world-travel']['home-world']='home_world';doc['world-travel']['survival-world']='survival_world';cfg.write_text(yaml.safe_dump(doc,allow_unicode=True,sort_keys=False),encoding='utf8')
data=run/'plugins/DogServerCore/data/world-travel.yml';assert data.resolve().is_relative_to(run)
if data.exists(): data.unlink()
evidences=[]
for label,phase,jar in [('write-rc14','write',old),('extend-pure','write-candidate',pure),('rollback-rc14','read',old)]:
 shutil.copy2(jar,run/'plugins/DogServerCore-candidate.jar');seen=set();stop=threading.Event()
 def monitor():
  while not stop.is_set():
   net=subprocess.run(['netstat','-ano'],capture_output=True,text=True,creationflags=subprocess.CREATE_NO_WINDOW)
   seen.update(l.strip() for l in net.stdout.splitlines() if l.split() and l.split()[-1]==str(p.pid));stop.wait(1)
 with (out/(label+'-console.log')).open('w',encoding='utf8') as log:
  p=subprocess.Popen(['D:/Java/25/bin/java.exe','-Xms256M','-Xmx768M','-Db29.phase='+phase,'-Dhttp.proxyHost=127.0.0.1','-Dhttp.proxyPort=9','-Dhttps.proxyHost=127.0.0.1','-Dhttps.proxyPort=9','-DsocksProxyHost=127.0.0.1','-DsocksProxyPort=9','-Dhttp.nonProxyHosts=localhost|127.*','-Dcom.mojang.eula.agree=true','-jar','paper.jar','--nogui'],cwd=run,stdin=subprocess.PIPE,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
  t=threading.Thread(target=monitor,daemon=True);t.start()
  try:p.wait(timeout=90)
  except subprocess.TimeoutExpired:
   p.stdin.write(b'stop\n');p.stdin.flush();p.wait(timeout=30);raise
  finally:stop.set();t.join(timeout=10)
 rows=[l.split() for l in sorted(seen)];listeners=[r[1] for r in rows if 'LISTENING' in r];external=[r for r in rows if r[0]=='TCP' and r[3] in ('ESTABLISHED','SYN_SENT') and not r[2].startswith(('127.','[::1]:'))]
 (out/(label+'-sockets.json')).write_text(json.dumps({'pid':p.pid,'rows':sorted(seen),'external':external,'listeners':listeners},indent=2))
 assert listeners and set(listeners)=={'127.0.0.1:25843'} and not external
 assert p.returncode==0,p.returncode
 e=json.loads((run/('plugins/B29ModuleProbe/evidence-'+phase+'.json')).read_text(encoding='utf8'));assert 'error' not in e,e;assert e['module_enabled'] is True,e
 e['tested_jar_sha256']=hashlib.sha256(jar.read_bytes()).hexdigest();(out/(label+'.json')).write_text(json.dumps(e,ensure_ascii=False,indent=2),encoding='utf8');evidences.append(e);print(label,'PASS',flush=True)
a,b,c=evidences
assert len(a['locations'])==2 and len(b['locations'])==3
assert all(b['locations'][k]==v for k,v in a['locations'].items())
assert b['file_before_stop']['sha256']==a['file_after_save']['sha256']
assert c['locations']==b['locations']
assert c['file_before_stop']['sha256']==b['file_after_save']['sha256']==c['file_after_save']['sha256']
assert all(e['file_after_save']['path'].endswith('plugins/DogServerCore/data/world-travel.yml') for e in evidences)
(out/'result.txt').write_text('PASS three-phase actual WorldTravelModule write/read/extend/save/rc14 rollback; not the full B29 35-check matrix\n')
print((out/'result.txt').read_text())

