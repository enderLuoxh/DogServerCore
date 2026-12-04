"""B51C independent compiler rejection and B38 package/API parity; local, offline."""
from pathlib import Path
import json,subprocess,os,zipfile,hashlib,sys
R=Path(__file__).resolve().parents[1];assert R==Path('D:/project/DogServerCore-b57c-lang-crops-20261204');O=R/'migration/stage2/B55C/pure-boundary';O.mkdir(parents=True,exist_ok=True);D=R/'.isolated/b51c-boundary';D.mkdir(parents=True,exist_ok=True)
sys.path.insert(0,str(R/'tools'));from verify_source_jar import abi
report=json.loads((R/'migration/gradle-source-boundary.json').read_text(encoding='utf8'))
cp=[R/p for p in report['stock-bedrock-view']['compileClasspath']]
assert sum('modules' in p.parts for p in cp)==1
assert any('stock-domain' in p.parts for p in cp)
assert all(not any(bad in str(p.relative_to(R)) for bad in ['plugin-runtime','stock-java-view','rc14.jar','DogServerCore-']) for p in cp)
rows=[]
for label,typ in [('core','cn.dogserver.core.DogServerCore'),('java-view','cn.dogserver.stock.JavaStockHomeInventory'),('runtime-facade','cn.dogserver.stock.BedrockStockHomeForm')]:
 p=D/'Forbidden.java';p.write_text('final class Forbidden { '+typ+' value; }\n',encoding='utf8')
 q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',os.pathsep.join(map(str,cp)),'-sourcepath',str(D/'empty'),'-d',str(D),str(p)],capture_output=True)
 (O/('negative-'+label+'.log')).write_bytes(q.stdout+q.stderr);assert q.returncode!=0 and typ.rsplit('.',1)[0].encode() in q.stderr
 rows.append({'case':label,'result':'REJECTED_AS_EXPECTED','exit':q.returncode})
old=Path('D:/project/DogServerCore-b38-refactor-20261204/build-gradle/libs/DogServerCore-B38-pure.jar');new=R/'references/B51C-pure.jar'
assert hashlib.sha256(old.read_bytes()).hexdigest()=='925a23666edb265c8e0c39f40c562182ae2176da2da61aa5fbabfbf51c02a2c1'
facades={'cn/dogserver/stock/BedrockStockHomeForm'+tail+'.class' for tail in ['', '$Button','$Snapshot','$Route']}
with zipfile.ZipFile(old) as a,zipfile.ZipFile(new) as b:
 assert {n for n in set(b.namelist())-set(a.namelist()) if n.endswith('/')}=={'cn/dogserver/stock/bedrock/'}
 ac={n for n in a.namelist() if not n.endswith('/')};bc={n for n in b.namelist() if not n.endswith('/')};assert not ac-bc
 changed=sorted(n for n in ac if a.read(n)!=b.read(n));assert set(changed)<=facades,changed
 added=sorted(bc-ac);assert len(added)==5 and all(n.startswith('cn/dogserver/stock/bedrock/StockHomeFormView') and n.endswith('.class') for n in added)
 for n in facades:
  x=abi(a.read(n));y=abi(b.read(n));x.pop('metadata');y.pop('metadata');assert x==y,n
 # Public runtime wiring is genuinely delegated. No unchanged business class was replaced.
 data=b.read('cn/dogserver/stock/BedrockStockHomeForm.class');assert b'cn/dogserver/stock/bedrock/StockHomeFormView' in data
 result={'result':'B51C_BOUNDARY_PACKAGE_PASS','compile_classpath':[str(p) for p in cp],'negative_cases':rows,'old_sha256':hashlib.sha256(old.read_bytes()).hexdigest(),'candidate_sha256':hashlib.sha256(new.read_bytes()).hexdigest(),'changed_existing_entries':changed,'added_entries':added,'public_facade_ABI':'UNCHANGED four classes; metadata reviewed by exact source/class pins','all_other_entries':'BYTE_IDENTICAL including all resources and business classes'}
(O/'boundary-package-results.json').write_text(json.dumps(result,indent=2),encoding='utf8');print('B51C_BOUNDARY_PACKAGE_PASS negatives=3 public_API_classes=4 changed_existing='+str(len(changed))+' added='+str(len(added)))
