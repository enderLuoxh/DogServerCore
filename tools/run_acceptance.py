from pathlib import Path
import subprocess,zipfile,yaml,sys,os,shutil,threading,json
root=Path(os.environ.get('DOGCORE_ACCEPTANCE_ROOT',Path(__file__).resolve().parents[1])).resolve();run=Path(os.environ.get('DOGCORE_ACCEPTANCE_RUNTIME',str(root/'runtime'))).resolve();java=Path('D:/Java/25/bin')

# This destructive harness is restricted to a synthetic local copy. The B17
# entry point separately asserts that its realpath is the designated isolated
# runtime; this guard keeps the runner itself inside that same tree.
assert run.is_relative_to(root)
for entry in run.rglob('*'):
 assert not entry.is_symlink() and not entry.is_junction(), entry
properties=dict(line.split('=',1) for line in (run/'server.properties').read_text().splitlines() if '=' in line and not line.startswith('#'))
assert properties['server-ip']=='127.0.0.1' and properties['server-port']=='25843'
assert properties['online-mode']=='true'
assert properties['enable-query']=='false' and properties['enable-rcon']=='false'

resume='--resume-fixture' in sys.argv
recovery='--recovery' in sys.argv or resume
if resume:assert (run/'recovery-mode').read_text(encoding='utf8')=='isolated recovery fixture'
if not recovery:
 for name in ['daily-tasks','stock-market','shulker-buyback']:
  target=(run/'plugins/DogServerCore/data'/name).resolve()
  assert target.is_relative_to(run.resolve()) and target.name==name
  if target.exists():shutil.rmtree(target)
 if (run/'recovery-mode').exists():(run/'recovery-mode').unlink()
elif not resume:
 import json,uuid,time
 data=run/'plugins/DogServerCore/data';player='11111111-1111-1111-1111-111111111111'
 dailyfile=data/'daily-tasks'/f'{player}.json';daily=json.loads(dailyfile.read_text(encoding='utf-8'));daily['tasks'][0]['status']='DUE';daily['tasks'][0]['progress']=daily['tasks'][0]['goal']
 daily['pending']={'id':str(uuid.uuid4()),'kind':'REWARD','slot':0,'cents':daily['tasks'][0]['reward']};dailyfile.write_text(json.dumps(daily,ensure_ascii=False),encoding='utf-8')
 marketfile=data/'stock-market/state.json';market=json.loads(marketfile.read_text(encoding='utf-8'));tx=str(uuid.uuid4());market['pending'][tx]={'id':tx,'player':player,'type':'DEPOSIT','cents':10000,'created':int(time.time()*1000)};marketfile.write_text(json.dumps(market,ensure_ascii=False),encoding='utf-8')
 with (data/'shulker-buyback/audit.jsonl').open('a',encoding='utf-8') as f:f.write(json.dumps({'transaction':str(uuid.uuid4()),'player':player,'status':'PREPARED'})+'\n')
 (run/'recovery-mode').write_text('isolated recovery fixture',encoding='utf-8')
if (run/'acceptance.txt').exists():(run/'acceptance.txt').unlink()
candidate=Path(os.environ['DOGCORE_ACCEPTANCE_JAR']).resolve() if 'DOGCORE_ACCEPTANCE_JAR' in os.environ else (root/'baseline/rc14.jar') if '--rc14' in sys.argv else (root/'build-gradle/libs/DogServerCore.jar') if '--source' in sys.argv else root/'release/[综合核心]DogServerCore-1.1.0-candidate.jar'
assert candidate.is_file(),candidate
shutil.copy2(candidate,run/'plugins/DogServerCore-candidate.jar')
# The probe compiles against only the selected artifact and exact declared APIs.
# In --source mode no rc14/Core binary is on the compiler classpath.
locked=json.loads((root/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'))
import hashlib
for rel,meta in locked.items():
 assert hashlib.sha256((root/rel).read_bytes()).hexdigest()==meta['sha256'],rel
 assert 'baseline/' not in rel and 'input/' not in rel,rel
cp=';'.join([str(candidate)]+[str(root/rel) for rel in locked])
out=root/'build/probe';out.mkdir(exist_ok=True)
argfile=root/'build/probe.args';argfile.write_text('\n'.join('"'+s.replace('\\','/')+'"' for s in ['-encoding','UTF-8','-cp',cp,'-d',str(out),str(root/'tests/CoreProbe.java'),str(root/'tests/QrtpNativeTest.java'),str(root/'tests/RestoredContractNativeTest.java'),str(root/'tests/B17CompatibilityTest.java'),str(root/'tests/BackupNativeTest.java'),str(root/'tests/LanguageNativeTest.java'),str(root/'tests/AuditLifecycleTest.java'),str(root/'tests/MatrixLifecycleTest.java'),str(root/'tests/MenuClockGuardTest.java'),str(root/'tests/ShopBoundaryTest.java'),str(root/'tests/com/economyshop/gui/ForeignShopHolder.java')]),encoding='utf-8')
if subprocess.run([java/'javac.exe','@'+str(argfile)]).returncode:raise SystemExit('Probe compile failed')
with zipfile.ZipFile(run/'plugins/CoreProbe.jar','w') as z:
 z.writestr('plugin.yml',yaml.safe_dump({'name':'DogArena','version':'0.0-test','main':'CoreProbe','api-version':'1.21','depend':['Vault'],'loadbefore':['EconomyShop','DogServerCore']}))
 for p in out.rglob('*.class'):z.write(p,p.relative_to(out).as_posix())
b17_args=[]
if '--b17' in sys.argv:
 # Select the actual compiled outer result callback by its runLater call.
 # The replay attaches this production callback to the real Cumulus decoder;
 # neither the callback behavior nor Floodgate authentication is replaced.
 import re
 cp_inspect=str(candidate)+';'+cp
 dump=subprocess.check_output([java/'javap.exe','-p','-c','-classpath',cp_inspect,'com.fluxcraft.MiaoMenu.bedrockmenu.BedrockMenuManager$FloodgateSender']).decode('utf8',errors='replace')
 blocks=re.split(r'(?m)(?=  private static void )',dump)
 matches=[re.search(r'void (lambda\$send\$\d+)\(',block).group(1) for block in blocks if re.search(r'void (lambda\$send\$\d+)\([^\n]*long',block) and 'Method com/fluxcraft/MiaoMenu/MiaoMenu.runLater:' in block]
 assert len(matches)==1,matches
 b17_args=['-Ddogcore.b17=true','-Ddogcore.b17.callback='+matches[0],'-Ddogcore.b17.isolation.root='+str(run.parent).replace('\\','/')]
 (root/'migration/stage2/B17'/('callback-rc14.txt' if '--rc14' in sys.argv else 'callback-source.txt')).write_text(dump,encoding='utf8')
with (run/'console.log').open('w',encoding='utf-8') as log:
 p=subprocess.Popen([java/'java.exe',*b17_args,'-Xms256M','-Xmx768M','-Dfile.encoding=UTF-8','-Dhttp.proxyHost=127.0.0.1','-Dhttp.proxyPort=9','-Dhttps.proxyHost=127.0.0.1','-Dhttps.proxyPort=9','-DsocksProxyHost=127.0.0.1','-DsocksProxyPort=9','-Dhttp.nonProxyHosts=localhost|127.*','-Dcom.mojang.eula.agree=true','-Ddogcore.audit.lifecycle='+str('--audit-lifecycle' in sys.argv).lower(),'-jar','paper.jar','--nogui'],cwd=run,stdin=subprocess.PIPE,stdout=log,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
 (run/'pid.txt').write_text(str(p.pid))
 print('Acceptance runtime PID',p.pid,flush=True)
 seen=set();monitorStop=threading.Event()
 def sample_sockets():
  while not monitorStop.is_set():
   result=subprocess.run(['netstat','-ano'],capture_output=True,text=True,errors='replace',creationflags=subprocess.CREATE_NO_WINDOW,timeout=10)
   for line in result.stdout.splitlines():
    parts=line.split()
    if len(parts)>=4 and parts[-1]==str(p.pid):seen.add(line.strip())
   monitorStop.wait(1)
 monitor=threading.Thread(target=sample_sockets,daemon=True);monitor.start()

 try:p.wait(timeout=180)
 except subprocess.TimeoutExpired:
  p.stdin.write(b'stop\n');p.stdin.flush()
  try:p.wait(timeout=45)
  except subprocess.TimeoutExpired:raise SystemExit('Server still stopping; inspect PID and console.log')
monitorStop.set();monitor.join(timeout=12)
rows=[line.split() for line in sorted(seen)]
listeners=[row[1] for row in rows if 'LISTENING' in row]
external=[row for row in rows if row[0]=='TCP' and row[3] in ('ESTABLISHED','SYN_SENT') and not row[2].startswith(('127.','[::1]:'))]
(root/'build/evidence/socket-observation.json').write_text(json.dumps({'pid':p.pid,'rows':sorted(seen),'listeners':listeners,'external_established_or_pending':external},indent=2),encoding='utf8')
assert listeners and set(listeners)=={'127.0.0.1:25843'},listeners
assert not external,external
result=(run/'acceptance.txt').read_text(encoding='utf-8') if (run/'acceptance.txt').exists() else 'Acceptance did not finish; inspect console.log'
print(result)
if p.returncode or not result.startswith(('PASS ', 'RECOVERY_PASS ', 'COMPAT_PASS ')):raise SystemExit('Acceptance failed')
