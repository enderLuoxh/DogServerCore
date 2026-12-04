"""Negative archive fixtures exercise the real strict CLI; no fixture is loaded/executed."""
from pathlib import Path
import json,struct,subprocess,sys,zipfile
R=Path(__file__).resolve().parents[1];D=R/'.isolated/b34/contracts';D.mkdir(parents=True,exist_ok=True);OUT=R/'migration/stage2/B51C/negative'
C=R/'build-gradle/libs/DogServerCore-B51C-pure.jar';TARGET='cn/dogserver/core/modules/StockMarketModule.class'

def positions(data):
 b=bytearray(data);pos=8;count=int.from_bytes(b[pos:pos+2],'big');pos+=2;cp={};i=1
 while i<count:
  tag=b[pos];pos+=1
  if tag==1:
   n=int.from_bytes(b[pos:pos+2],'big');pos+=2;cp[i]=bytes(b[pos:pos+n]).decode('utf8',errors='replace');pos+=n
  elif tag in (3,4,9,10,11,12,17,18):pos+=4
  elif tag in (5,6):pos+=8;i+=1
  elif tag in (7,8,16,19,20):pos+=2
  elif tag==15:pos+=3
  else:raise ValueError(tag)
  i+=1
 flags=pos;pos+=6;n=int.from_bytes(b[pos:pos+2],'big');pos+=2+2*n
 for kind in range(2):
  n=int.from_bytes(b[pos:pos+2],'big');pos+=2
  for _ in range(n):
   pos+=6;m=int.from_bytes(b[pos:pos+2],'big');pos+=2
   for _ in range(m):nbytes=int.from_bytes(b[pos+2:pos+6],'big');pos+=6+nbytes
 n=int.from_bytes(b[pos:pos+2],'big');pos+=2;attrs={}
 for _ in range(n):
  name=cp[int.from_bytes(b[pos:pos+2],'big')];size=int.from_bytes(b[pos+2:pos+6],'big');attrs[name]=(pos+6,size);pos+=6+size
 return b,flags,attrs

src=D/'Unreviewed.java';src.write_text('package cn.dogserver.contractnegative; public final class Unreviewed {}\n',encoding='utf8')
subprocess.run(['D:/Java/25/bin/javac.exe','-d',str(D),str(src)],check=True)
extra=(D/'cn/dogserver/contractnegative/Unreviewed.class').read_bytes()
rows=[]
for label,expected in [('control',None),('unlisted-class','unexpected archive/resource membership'),('allowed-class-extra-metadata','unreviewed class metadata delta'),('existing-api-change','public/protected ABI or annotation delta'),('listed-helper-change','reviewed helper bytes changed:'),('unlisted-resource','unreviewed added resource'),('listed-resource-change','reviewed added resource changed:')]:
 jar=D/(label+'.jar')
 with zipfile.ZipFile(C) as old,zipfile.ZipFile(jar,'w') as new:
  for item in old.infolist():
   data=old.read(item.filename)
   if item.filename==TARGET and label in ('allowed-class-extra-metadata','existing-api-change'):
    b,flags,attrs=positions(data)
    if label=='existing-api-change':b[flags+1]^=0x10
    else:
     start,length=attrs['InnerClasses'];assert int.from_bytes(b[start:start+2],'big')>0;b[start+9]^=2
    data=bytes(b)
   if item.filename=='cn/dogserver/menu/model/ChoiceSet.class' and label=='listed-helper-change':
    b,flags,attrs=positions(data);b[flags+1]^=0x10;data=bytes(b)
   if item.filename=='META-INF/licenses/MiaoMenu-LICENSE.txt' and label=='listed-resource-change':data+=b'\nSYNTHETIC_NEGATIVE_ONLY'
   new.writestr(item,data)
  if label=='unlisted-resource':new.writestr('META-INF/services/java.lang.Runnable','synthetic.unknown.Provider\n')
  if label=='unlisted-class':new.writestr('cn/dogserver/contractnegative/Unreviewed.class',extra)
 report=OUT/('negative-'+label+'.json')
 p=subprocess.run([sys.executable,str(R/'tools/verify_source_jar.py'),'--candidate',str(jar),'--report',str(report)],capture_output=True,text=True,encoding='utf8')
 evidence=json.loads(report.read_text(encoding='utf8'))
 assert p.returncode==(0 if expected is None else 1),(label,p.returncode,p.stdout,p.stderr)
 if expected:assert any(x.startswith(expected) for x in evidence['problems']),(label,evidence['problems'])
 rows.append({'case':label,'exit':p.returncode,'problems':evidence['problems'],'expected_rejection':expected is not None})
 print(label, 'PASS' if expected is None else 'REJECTED_AS_EXPECTED',flush=True)
(OUT/'negative-tests.json').write_text(json.dumps({'result':'STRICT_CONTRACT_NEGATIVE_PASS','cases':rows},indent=2),encoding='utf8')
