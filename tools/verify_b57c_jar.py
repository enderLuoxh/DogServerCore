from pathlib import Path
import argparse,json,zipfile,hashlib,sys
from verify_source_jar import abi
R=Path(__file__).resolve().parents[1]
def check(candidate):
 scope=json.loads((R/'migration/stage2/B57C/active-package-scope.json').read_text(encoding='utf8'));problems=[]
 old=R/'references/B55C-combined.jar';assert hashlib.sha256(old.read_bytes()).hexdigest()=='cd0c5a181c1a498c98e4539fad04b7385a6eab16493bc1d9c03a6dbeedd62b79'
 with zipfile.ZipFile(old) as a,zipfile.ZipFile(candidate) as b:
  x=set(a.namelist());y=set(b.namelist());changed={n for n in x&y if a.read(n)!=b.read(n)}
  if len(b.namelist())!=len(y):problems.append('duplicate entry')
  if changed!=set(scope['changed']) or y-x!=set(scope['added']) or x-y!=set(scope['removed']):problems.append('unapproved exact archive delta')
  for n,h in {**scope['changed'],**scope['added']}.items():
   if n not in y or hashlib.sha256(b.read(n)).hexdigest()!=h:problems.append('approved entry bytes differ: '+n)
  for n in x&y:
   if n.endswith('.class') and abi(a.read(n))!=abi(b.read(n)):problems.append('public ABI/compiler metadata differs: '+n)
  if b.read('lang/zh_CN.yml')!=a.read('lang/zh-CN.yml') or 'lang/zh-CN.yml' in y:problems.append('latest canonical language not exact')
 for rel,h in scope['source'].items():
  if hashlib.sha256((R/rel).read_text(encoding='utf8').encode()).hexdigest()!=h:problems.append('reviewed source differs: '+rel)
 return {'result':'FAIL' if problems else 'PASS','sha256':hashlib.sha256(candidate.read_bytes()).hexdigest(),'problems':problems,'changed':sorted(changed),'added':sorted(y-x),'removed':sorted(x-y),'entries':len(y),'scope':'all entries exact vs locked B55C, full class ABI/metadata unchanged, latest canonical language exact; no wildcard'}
if __name__=='__main__':
 p=argparse.ArgumentParser();p.add_argument('--candidate',type=Path,default=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar');p.add_argument('--report',type=Path,default=R/'migration/stage2/B57C/strict-contract.json');a=p.parse_args();result=check(a.candidate);a.report.write_text(json.dumps(result,indent=2),encoding='utf8');print(result);raise SystemExit(bool(result['problems']))
