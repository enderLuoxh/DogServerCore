from pathlib import Path
import json,hashlib,subprocess,os,sys
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B57C';D=R/'.isolated/b57c-language';C=D/'classes';C.mkdir(parents=True,exist_ok=True)
lock=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'));jar=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar';libs=[R/p for p in lock]
q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',os.pathsep.join(map(str,[jar]+libs)),'-d',str(C),str(R/'tests/b57c/DogServerCore.java'),str(R/'tests/b57c/LanguageAcceptance.java')],capture_output=True);(O/'language-compile.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0,q.stderr
# New fixture per run; no deletion/reuse of prior fixture state.
import uuid
fixture=D/('cases-'+uuid.uuid4().hex)
q=subprocess.run(['D:/Java/25/bin/java.exe','-Dfile.encoding=UTF-8','-Xlog:class+load=info:file='+str(D/'classloads.log').replace('\\','/'),'-cp',os.pathsep.join(map(str,[C,jar]+libs)),'cn.dogserver.core.LanguageAcceptance',str(jar),str(fixture)],capture_output=True)
(O/'language-acceptance.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0,(q.stdout,q.stderr)
loads=(D/'classloads.log').read_text(encoding='utf8');origins={}
for cls in ['cn.dogserver.core.EditableMessages','cn.dogserver.core.LanguageService']:
 line=[l for l in loads.splitlines() if ' '+cls+' source:' in l];assert len(line)==1 and jar.name in line[0];origins[cls]=line[0]
assert b'LANGUAGE_ACCEPTANCE_PASS' in q.stdout
(O/'language-result.json').write_text(json.dumps({'result':'PASS','candidate_sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),'stdout':q.stdout.decode('utf8',errors='replace'),'production_origins':origins,'scope':'real language entry methods with test-only file/resource host; no JavaPlugin lifecycle; Windows only, Linux not run'},indent=2),encoding='utf8');print(q.stdout.decode('utf8',errors='replace'))
