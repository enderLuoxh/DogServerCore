"""B54C empty-classpath boundary, exact archive scope and existing public ABI verification."""
from pathlib import Path
import json,subprocess,zipfile,hashlib,sys
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B55C';D=R/'.isolated/statistics-negative';D.mkdir(parents=True,exist_ok=True);sys.path.insert(0,str(R/'tools'));from verify_source_jar import abi
report=json.loads((R/'migration/gradle-source-boundary.json').read_text(encoding='utf8'));assert report['statistics-domain']['compileClasspath']==[]
source=R/'modules/statistics-domain/src/main/java/cn/dogserver/statistics/StatisticsTotals.java';assert all(l.startswith('import java.') for l in source.read_text(encoding='utf8').splitlines() if l.startswith('import '))
rows=[]
for name,typ in [('core','cn.dogserver.core.DogServerCore'),('bukkit','org.bukkit.entity.Player'),('runtime','cn.dogserver.core.modules.StatsModule')]:
 p=D/'Forbidden.java';p.write_text('final class Forbidden { '+typ+' x; }\n',encoding='utf8');q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',str(D/'empty'),'-sourcepath',str(D/'empty'),'-d',str(D),str(p)],capture_output=True);(O/('negative-'+name+'.log')).write_bytes(q.stdout+q.stderr);assert q.returncode!=0 and typ.rsplit('.',1)[0].encode() in q.stderr;rows.append({'case':name,'result':'REJECTED_AS_EXPECTED','exit':q.returncode})
old=R/'references/B52C-combined.jar';new=R/'build-gradle/libs/DogServerCore-B55C-combined.jar';assert hashlib.sha256(old.read_bytes()).hexdigest()=='d0d8bf0643fd6f844c2ab21a6c9aaf4e7e3eefcf5b1fba867b6866542252ea14'
with zipfile.ZipFile(old) as a,zipfile.ZipFile(new) as b:
 assert {n for n in set(b.namelist())-set(a.namelist()) if n.endswith('/')}=={'cn/dogserver/statistics/'}
 ac={n for n in a.namelist() if not n.endswith('/')};bc={n for n in b.namelist() if not n.endswith('/')};changed=sorted(n for n in ac&bc if a.read(n)!=b.read(n));added=sorted(bc-ac)
 assert not ac-bc and changed==['cn/dogserver/core/modules/StatsModule.class'] and added==['cn/dogserver/statistics/StatisticsTotals.class'],(changed,added)
 x=abi(a.read(changed[0]));y=abi(b.read(changed[0]));x.pop('metadata');y.pop('metadata');assert x==y
 assert b'cn/dogserver/statistics/StatisticsTotals' in b.read(changed[0])
 data=b.read(added[0]);assert b'cn/dogserver/core' not in data and b'org/bukkit' not in data
 result={'result':'STATISTICS_BOUNDARY_SCOPE_PASS','compile_classpath':[],'negative_cases':rows,'old_sha256':hashlib.sha256(old.read_bytes()).hexdigest(),'candidate_sha256':hashlib.sha256(new.read_bytes()).hexdigest(),'changed':changed,'added':added,'existing_public_ABI':'UNCHANGED','all_other_archive_files':'BYTE_IDENTICAL to B52C','actual_wiring':'StatsModule bytecode references StatisticsTotals; domain has no Core/Bukkit references'}
(O/'boundary-package-results.json').write_text(json.dumps(result,indent=2),encoding='utf8');print('STATISTICS_BOUNDARY_SCOPE_PASS negatives=3 changed=StatsModule.class added=StatisticsTotals.class')
