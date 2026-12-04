"""Separate combined profile: pure B34 rules and manifests remain immutable."""
from pathlib import Path
import argparse,hashlib,json,subprocess,sys,zipfile
from verify_source_jar import abi
from b55c_statistics_policy import expected_metadata,added_class_problems,added_resource_problems
R=Path(__file__).resolve().parents[1];D=R/'migration/stage2/B55C'

def main():
 parser=argparse.ArgumentParser();parser.add_argument('--candidate',type=Path,default=R/'build-gradle/libs/DogServerCore-B55C-combined.jar');parser.add_argument('--report',type=Path,default=D/'combined-parity.json');args=parser.parse_args()
 candidate=args.candidate.resolve();report=args.report.resolve();assert candidate.is_relative_to(R) and report.is_relative_to(R)
 policy=json.loads((D/'combined-contract-additions.json').read_text(encoding='utf8'));problems=[]
 with zipfile.ZipFile(R/'baseline/rc14.jar') as old,zipfile.ZipFile(candidate) as new:
  ac={n for n in old.namelist() if n.endswith('.class')};bc={n for n in new.namelist() if n.endswith('.class')};added=bc-ac;missing=ac-bc;metadata={};api=[]
  for name in sorted(ac&bc):
   before=json.loads(json.dumps(abi(old.read(name))));after=json.loads(json.dumps(abi(new.read(name))));bm=before.pop('metadata');am=after.pop('metadata')
   if bm!=am:metadata[name]={'rc14':bm,'source':am}
   additions=policy['api_additions'].get(name,[])
   for method in additions:
    if method in before['methods']:raise ValueError('approval is not additive')
    before['methods'].append(method)
   before['methods'].sort()
   if before!=after:api.append(name)
  if api:problems.append('unreviewed public/protected ABI delta: '+str(api))
  if metadata!=expected_metadata(R,old,abi):problems.append('unreviewed class metadata delta')
  helpers=policy['new_helpers']
  if set(helpers)-added:problems.append('missing combined helper')
  problems.extend(added_class_problems(R,new,added-set(helpers)))
  for name,entry in helpers.items():
   if name in added and hashlib.sha256(new.read(name)).hexdigest()!=entry['class_sha256']:problems.append('combined helper bytes changed: '+name)
   src=(R/entry['source']).resolve();assert src.is_relative_to(R)
   if hashlib.sha256(src.read_text(encoding='utf8').encode()).hexdigest()!=entry['source_sha256_lf']:problems.append('combined helper source changed: '+name)
  if missing!={'cn/dogserver/experience/ExperienceMenus$1.class'}:problems.append('unexpected removed class')
  resources={n for n in old.namelist() if not n.endswith(('.class','/')) and n!='META-INF/MANIFEST.MF'}
  if any(n not in new.namelist() or old.read(n)!=new.read(n) for n in resources):problems.append('default resource changed')
  problems.extend(added_resource_problems(R,old,new))
  if any(n not in bc or old.read(n)!=new.read(n) for n in ac if n.startswith('net/lingala/')):problems.append('embedded dependency changed')
  if hashlib.sha256((R/'baseline/rc14.jar').read_bytes()).hexdigest()!='61b8744e23f98031445c02791fc75a108fa685e7d44de7331441c5023b8c1a70':problems.append('baseline changed')
  if len(new.namelist())!=len(set(new.namelist())):problems.append('duplicate archive entry')
 scope=json.loads((R/'migration/stage2/B52C/expected-package-changes.json').read_text(encoding='utf8'))
 extension=json.loads((D/'statistics-package-extension.json').read_text(encoding='utf8'))
 assert set(extension)=={'cn/dogserver/core/modules/StatsModule.class','cn/dogserver/statistics/StatisticsTotals.class'}
 scope['changed']['cn/dogserver/core/modules/StatsModule.class']=extension['cn/dogserver/core/modules/StatsModule.class']
 scope['added']['cn/dogserver/statistics/StatisticsTotals.class']=extension['cn/dogserver/statistics/StatisticsTotals.class']
 pure=R/'references/B51C-pure.jar'
 if hashlib.sha256(pure.read_bytes()).hexdigest()!='66d886b2e26b2ff5e8b76432fe32b790ad0daa7f3b9ef8d59f02676438b848fb':raise ValueError('pure reference changed')
 with zipfile.ZipFile(pure) as a,zipfile.ZipFile(candidate) as b:
  scope_old={n for n in a.namelist() if not n.endswith('/')};scope_new={n for n in b.namelist() if not n.endswith('/')}
  scope_changed={n for n in scope_old&scope_new if a.read(n)!=b.read(n)};scope_added=scope_new-scope_old
  if scope_old-scope_new or scope_changed!=set(scope['changed']) or scope_added!=set(scope['added']):problems.append('unreviewed B51C package scope delta')
  for n,h in {**scope['changed'],**scope['added']}.items():
   if n not in scope_new or hashlib.sha256(b.read(n)).hexdigest()!=h:problems.append('reviewed B35 implementation bytes changed: '+n)
 reference=R/'references/B52C-combined.jar'
 if hashlib.sha256(reference.read_bytes()).hexdigest()!='d0d8bf0643fd6f844c2ab21a6c9aaf4e7e3eefcf5b1fba867b6866542252ea14':raise ValueError('locked B52C changed')
 with zipfile.ZipFile(reference) as a,zipfile.ZipFile(candidate) as b:
  oldfiles={n for n in a.namelist() if not n.endswith('/')};newfiles={n for n in b.namelist() if not n.endswith('/')}
  if {n for n in set(b.namelist())-set(a.namelist()) if n.endswith('/')}!={'cn/dogserver/statistics/'} or {n for n in set(a.namelist())-set(b.namelist()) if n.endswith('/')}:problems.append('unreviewed archive directory delta')
  if oldfiles-newfiles or {n for n in oldfiles&newfiles if a.read(n)!=b.read(n)}!={'cn/dogserver/core/modules/StatsModule.class'} or newfiles-oldfiles!={'cn/dogserver/statistics/StatisticsTotals.class'}:problems.append('unreviewed delta from locked B52C')
 result={'result':'COMBINED_CONTRACT_FAIL' if problems else 'COMBINED_CONTRACT_PASS','candidate_sha256':hashlib.sha256(candidate.read_bytes()).hexdigest(),'classes':len(bc),'added_classes':len(added),'resources':len(resources),'api_additions':policy['api_additions'],'problems':problems}
 report.write_text(json.dumps(result,indent=2),encoding='utf8');print(result['result'],result)
 return bool(problems)
if __name__=='__main__':raise SystemExit(main())
