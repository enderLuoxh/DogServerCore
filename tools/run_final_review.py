from pathlib import Path
import subprocess,zipfile,json,hashlib,yaml
root=Path(__file__).resolve().parents[1];out=root/'build/final-review';out.mkdir(exist_ok=True)
jar=root/'release/[综合核心]DogServerCore-1.1.0-candidate.jar';java=Path('D:/Java/25/bin')
cp=str(jar)+';'+(root/'build/classes.args').read_text(encoding='utf8').splitlines()[3].strip('"')
with zipfile.ZipFile(jar) as z:version=yaml.safe_load(z.read('plugin.yml'))['version']
tag=version.rsplit('-',1)[-1]
names=['SnapshotFileTest','MarketLimitsTest','MarketTest','DailyTest','MarketEconomyTest','MarketSnapshotTest','MenuLinksTest','ChartTest','MarketPerformance','LanguagePerformance']
args=['-encoding','UTF-8','-cp',cp,'-d',str(out),*[str(root/'tests'/(name+'.java')) for name in names]]
argfile=out/'compile.args';argfile.write_text('\n'.join('"'+a.replace('\\','/')+'"' for a in args),encoding='utf8')
subprocess.run([str(java/'javac.exe'),'@'+str(argfile)],check=True)
for name in names:
 result=subprocess.run([str(java/'java.exe'),'-Xmx768M','-cp',str(out)+';'+cp,name],stdout=subprocess.PIPE,stderr=subprocess.STDOUT,text=True,encoding='utf8',errors='replace',timeout=240,cwd=root)
 (root/'build/evidence'/(name+'-'+tag+'.txt')).write_text(result.stdout,encoding='utf8')
 if result.returncode:raise RuntimeError(name+': '+result.stdout[-2000:])
 print(name+': '+ '\n'.join(line for line in result.stdout.splitlines() if 'PASS' in line or '_PERF' in line),flush=True)
with zipfile.ZipFile(jar) as z,zipfile.ZipFile(root/'input/DogServerCore-local-original.jar') as original:
 forbidden=['CareerService','CareerTask','DailyProfessionService','BlockStamp','SeasonTaskModule','BackupRetention']
 residual=[n for n in z.namelist() if n.endswith('.class') and any(t in n for t in forbidden)]
 assert not residual,residual
 retained=sum(1 for n in original.namelist() if n.endswith('.class') and n in z.namelist() and original.read(n)==z.read(n))
 old_readers=[]
 for n in z.namelist():
  if n.endswith('.class'):
   for token in [b'cn/dogcoin/activities/CareerService',b'cn/dogcoin/activities/DailyProfessionService',b'cn/dogserver/backup/BackupRetention']:
    if token in z.read(n):old_readers.append(n)
 assert not old_readers,old_readers
 report={'version':version,'sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),'retired_classes_remaining':residual,'retired_class_references':old_readers,'unchanged_original_classes':retained,'checks':names}
(root/'build/evidence/final-code-review-rc9.json').write_text(json.dumps(report,indent=2),encoding='utf8')
print('FINAL_CODE_REVIEW_PASS unchanged_original_classes='+str(retained),flush=True)
