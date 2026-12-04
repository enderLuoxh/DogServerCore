"""Run the exact retained B52C negative profile, then candidate B55C-specific rejections."""
from pathlib import Path
import subprocess,hashlib,json,zipfile,copy,sys
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B55C';locked=O/'locked-negative';locked.mkdir(parents=True,exist_ok=True)
path=R/'tools/b52c_contract_negative.py';raw=path.read_text(encoding='utf8');assert raw==subprocess.check_output(['git','show','8a4ff6d:tools/b52c_contract_negative.py']).decode('utf8').replace('\r\n','\n')
rebound=raw.replace('migration/stage2/B52C','migration/stage2/B55C/locked-negative').replace('build-gradle/libs/DogServerCore-B52C-combined.jar','references/B52C-combined.jar');ns={'__file__':str(path),'__name__':'__main__'};exec(compile(rebound,str(path),'exec'),ns)
# Reuse only the combined-case body and parser, without rerunning the same pure fixtures.
newout=O/'candidate-negative';newout.mkdir(exist_ok=True);d=R/'.isolated/b55c-negative';d.mkdir(parents=True,exist_ok=True);ns['O']=newout;ns['D']=d
body=raw[raw.index('rows=[];candidate='):].replace('DogServerCore-B52C-combined.jar','DogServerCore-B55C-combined.jar').replace('verify_b52c_combined_jar.py','verify_b55c_combined_jar.py').replace('B52C_COMBINED','B55C_COMBINED');exec(compile(body,str(path),'exec'),ns)
candidate=R/'build-gradle/libs/DogServerCore-B55C-combined.jar';target=d/'statistics-helper.jar'
with zipfile.ZipFile(candidate) as a,zipfile.ZipFile(target,'w') as b:
 for info in a.infolist():
  data=a.read(info.filename)
  if info.filename=='cn/dogserver/statistics/StatisticsTotals.class':data=data[:-1]+bytes([data[-1]^1])
  b.writestr(copy.copy(info),data)
report=newout/'statistics-helper.json';q=subprocess.run([sys.executable,str(R/'tools/verify_b55c_combined_jar.py'),'--candidate',str(target),'--report',str(report)],capture_output=True);result=json.loads(report.read_text(encoding='utf8'));assert q.returncode==1 and any(p.startswith('reviewed helper bytes changed:') for p in result['problems']),result
(O/'statistics-helper-negative.json').write_text(json.dumps(result,indent=2),encoding='utf8');print('B55C_NEGATIVE_PASS preserved pure6+locked combined4+new combined4+statistics-helper1')

unknown=d/'unknown-directory.jar'
with zipfile.ZipFile(candidate) as a,zipfile.ZipFile(unknown,'w') as b:
 for info in a.infolist():b.writestr(copy.copy(info),a.read(info.filename))
 b.writestr('synthetic-unapproved-directory/',b'')
report=newout/'unknown-directory.json';q=subprocess.run([sys.executable,str(R/'tools/verify_b55c_combined_jar.py'),'--candidate',str(unknown),'--report',str(report)],capture_output=True);result=json.loads(report.read_text(encoding='utf8'));assert q.returncode==1 and 'unreviewed archive directory delta' in result['problems']
(O/'directory-negative.json').write_text(json.dumps(result,indent=2),encoding='utf8');print('B55C_DIRECTORY_REJECTED_AS_EXPECTED')
