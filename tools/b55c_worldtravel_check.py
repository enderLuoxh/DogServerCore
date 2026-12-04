"""One actual WorldTravel old/new/write/old-read/rollback sample for locked B55C."""
from pathlib import Path
import hashlib,json,os,subprocess,uuid,copy
R=Path(__file__).resolve().parents[1];assert R==Path('D:/project/DogServerCore-b55c-statistics-combined-20261204');O=R/'migration/stage2/B55C';D=R/'.isolated/b55c-data';C=D/'classes';C.mkdir(exist_ok=True)
old=R/'baseline/rc14.jar';new=R/'build-gradle/libs/DogServerCore-B55C-combined.jar';assert hashlib.sha256(old.read_bytes()).hexdigest()=='61b8744e23f98031445c02791fc75a108fa685e7d44de7331441c5023b8c1a70';H=hashlib.sha256(new.read_bytes()).hexdigest();assert H==json.loads((O/'combined-parity.json').read_text(encoding='utf8'))['candidate_sha256']
lock=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'));libs=[]
for rel,m in lock.items():
 p=R/rel;assert hashlib.sha256(p.read_bytes()).hexdigest()==m['sha256'];libs.append(p)
q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',os.pathsep.join(map(str,[new]+libs)),'-d',str(C),str(R/'tests/b55c/B41ModuleProbe.java')],capture_output=True);(O/'data-compile.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0
root=D/'runs'/uuid.uuid4().hex;root.mkdir(parents=True);rows=[]
def run(label,jar,mode):
 q=subprocess.run(['D:/Java/25/bin/java.exe','--add-exports','jdk.unsupported/sun.misc=ALL-UNNAMED','--add-opens','java.base/java.lang=ALL-UNNAMED','-cp',os.pathsep.join(map(str,[C,jar]+libs)),'B41ModuleProbe',mode,str(root)],capture_output=True,timeout=20);(O/(label+'.log')).write_bytes(q.stdout+q.stderr);assert q.returncode==0
 data=next(json.loads(l) for l in q.stdout.decode('utf8',errors='replace').splitlines() if l.startswith('{'));assert not data.get('error'),data;assert jar.name in data['module_class_source'];rows.append({'label':label,'sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),'result':data});return data
run('travel-seed',old,'init');a=run('travel-old-write',old,'write');file=root/'world-travel.yml';snapshot=file.read_bytes();(O/'travel-old-write.yml').write_bytes(snapshot)
b=run('travel-new-read',new,'read');assert a['saved']==b['loaded'] and len(b['loaded'])==3 and file.read_bytes()==snapshot
c=run('travel-new-write',new,'write-next');newbytes=file.read_bytes();(O/'travel-new-write.yml').write_bytes(newbytes);expected=copy.deepcopy(b['loaded']);expected['33333333-3333-3333-3333-333333333333']['home_world']['x']=8.25;assert c['saved']==expected and newbytes!=snapshot
d=run('travel-old-read-new',old,'read');assert d['loaded']==expected
file.write_bytes(snapshot);e=run('travel-old-rollback',old,'read');assert e['loaded']==b['loaded'] and file.read_bytes()==snapshot
assert hashlib.sha256(new.read_bytes()).hexdigest()==H
(O/'worldtravel-results.json').write_text(json.dumps({'result':'B55C_WORLDTRAVEL_SAMPLE_PASS','old_sha256':hashlib.sha256(old.read_bytes()).hexdigest(),'new_sha256':H,'old_file_sha256':hashlib.sha256(snapshot).hexdigest(),'new_file_sha256':hashlib.sha256(newbytes).hexdigest(),'runs':rows,'scope':'actual loadData/remember/saveNow; synthetic objects/direct file, not teleport/login/full migration/complete data/lifecycle'},indent=2),encoding='utf8');print('B55C_WORLDTRAVEL_SAMPLE_PASS normal cross-read/write/snapshot-rollback; new hash='+H)
