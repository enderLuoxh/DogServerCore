"""Retained B51C pure negatives plus exact combined-profile rejection cases; no jars executed."""
from pathlib import Path
import sys,json,subprocess,zipfile,hashlib,ast,copy
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B52C';D=R/'.isolated/b52c-negative';D.mkdir(parents=True,exist_ok=True)
original=R/'tools/b34_contract_negative.py';raw=original.read_text(encoding='utf8');tracked=subprocess.check_output(['git','show','182b934:tools/b34_contract_negative.py']).decode('utf8').replace('\r\n','\n');assert raw==tracked
raw=raw.replace('build-gradle/libs/DogServerCore-B51C-pure.jar','references/B51C-pure.jar').replace('migration/stage2/B51C/negative','migration/stage2/B52C/pure-negative')
exec(compile(raw,str(original),'exec'),{'__file__':str(original),'__name__':'__main__'})
source=original.read_text(encoding='utf8');tree=ast.parse(source);fn=next(n for n in tree.body if isinstance(n,ast.FunctionDef) and n.name=='positions');ns={};exec(compile(ast.Module(body=[fn],type_ignores=[]),str(original),'exec'),ns);positions=ns['positions']
rows=[];candidate=R/'build-gradle/libs/DogServerCore-B52C-combined.jar'
for label,expect in [('unknown-class','unexpected archive/resource membership'),('unknown-resource','unreviewed added resource'),('unapproved-api','unreviewed public/protected ABI delta:'),('modified-helper','combined helper bytes changed:')]:
 target=D/(label+'.jar')
 with zipfile.ZipFile(candidate) as old,zipfile.ZipFile(target,'w') as new:
  extra=old.read('cn/dogserver/fixes/CraftEngineCrops.class')
  for info in old.infolist():
   data=old.read(info.filename)
   if label=='unapproved-api' and info.filename=='cn/dogserver/fixes/DogSurvivalFixes.class':
    b,flags,attrs=positions(data);b[flags+1]^=0x10;data=bytes(b)
   if label=='modified-helper' and info.filename=='cn/dogserver/fixes/CraftEngineCrops.class':data=data[:-1]+bytes([data[-1]^1])
   new.writestr(copy.copy(info),data)
  if label=='unknown-class':new.writestr('synthetic/Unlisted.class',extra)
  if label=='unknown-resource':new.writestr('META-INF/services/java.lang.Runnable','synthetic.Unlisted\n')
 report=O/('combined-negative-'+label+'.json');q=subprocess.run([sys.executable,str(R/'tools/verify_b52c_combined_jar.py'),'--candidate',str(target),'--report',str(report)],capture_output=True)
 evidence=json.loads(report.read_text(encoding='utf8'));assert q.returncode==1 and any(x.startswith(expect) for x in evidence['problems']),(label,q.returncode,q.stdout,q.stderr)
 rows.append({'case':label,'exit':q.returncode,'expected':expect,'problems':evidence['problems']});print('B52C_COMBINED_REJECTED_AS_EXPECTED',label)
(O/'combined-negatives.json').write_text(json.dumps({'result':'B52C_COMBINED_NEGATIVE_PASS','cases':rows},indent=2),encoding='utf8')
