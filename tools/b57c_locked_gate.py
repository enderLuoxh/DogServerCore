from pathlib import Path
import subprocess,sys,hashlib,json,zipfile,io,shutil
R=Path(__file__).resolve().parents[1];F=R/'.isolated/locked-b55-source';D=R/'migration/stage2/B57C';commit='b94f97c5d46e9be24d00a06b6ffd0351b4ae402d'
if not (F/'tools/verify_b55c_combined_jar.py').exists():
 F.mkdir(parents=True,exist_ok=True);archive=subprocess.check_output(['git','archive','--format=zip',commit],cwd=R)
 expected=json.loads((D/'locked-gate-provenance.json').read_text(encoding='utf8'))['git_archive_sha256'];assert hashlib.sha256(archive).hexdigest()==expected
 with zipfile.ZipFile(io.BytesIO(archive)) as z:
  for n in z.namelist():assert not Path(n).is_absolute() and '..' not in Path(n).parts
  z.extractall(F)
 for dst,src in [('baseline/rc14.jar','baseline/rc14.jar'),('references/B51C-pure.jar','references/B51C-pure.jar'),('references/B52C-combined.jar','references/B52C-combined.jar'),('build-gradle/libs/DogServerCore-B55C-combined.jar','references/B55C-combined.jar')]:
  p=F/dst;p.parent.mkdir(parents=True,exist_ok=True);shutil.copyfile(R/src,p)
name='b55c_contract_negative.py' if '--negative' in sys.argv else 'verify_b52c_combined_jar.py' if '--b52' in sys.argv else 'verify_b55c_combined_jar.py'
for rel in ['tools/'+name,'tools/b55c_statistics_policy.py','modules/plugin-runtime/src/main/java/cn/dogserver/fixes/CraftEngineCrops.java']:
 expected=subprocess.check_output(['git','show',commit+':'+rel],cwd=R);assert (F/rel).read_text(encoding='utf8')==expected.decode('utf8').replace('\r\n','\n'),rel
assert hashlib.sha256((F/'build-gradle/libs/DogServerCore-B55C-combined.jar').read_bytes()).hexdigest()=='cd0c5a181c1a498c98e4539fad04b7385a6eab16493bc1d9c03a6dbeedd62b79'
args=[sys.executable,str(F/'tools'/name)]
if '--b52' in sys.argv:args+=['--candidate',str(F/'references/B52C-combined.jar'),'--report',str(F/'migration/stage2/B55C/locked-B52C-contract.json')]
label='locked-negative' if '--negative' in sys.argv else 'locked-B52C' if '--b52' in sys.argv else 'locked-positive'
q=subprocess.run(args,cwd=R,capture_output=True);(D/(label+'.log')).write_bytes(q.stdout+q.stderr);print(q.stdout.decode('utf8',errors='replace'));print(q.stderr.decode('utf8',errors='replace'));raise SystemExit(q.returncode)
