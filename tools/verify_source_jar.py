"""Read-only classfile/public ABI and default-resource parity for source-built JAR."""
from pathlib import Path
import struct,zipfile,json,hashlib
ROOT=Path(__file__).resolve().parents[1]
class Reader:
 def __init__(self,b):self.b=b;self.i=0
 def take(self,n):r=self.b[self.i:self.i+n];self.i+=n;return r
 def u1(self):return self.take(1)[0]
 def u2(self):return int.from_bytes(self.take(2),'big')
 def u4(self):return int.from_bytes(self.take(4),'big')
def abi(data):
 r=Reader(data);assert r.u4()==0xcafebabe;r.take(4);count=r.u2();cp=[None]*count;i=1
 while i<count:
  t=r.u1()
  if t==1:cp[i]=r.take(r.u2()).decode('utf8',errors='replace')
  elif t==3:cp[i]=int.from_bytes(r.take(4),'big',signed=True)
  elif t==4:cp[i]=struct.unpack('>f',r.take(4))[0]
  elif t in (5,6):cp[i]=r.take(8).hex();i+=1
  elif t in (7,8,16,19,20):cp[i]=r.u2()
  elif t in (9,10,11,12,17,18):cp[i]=(r.u2(),r.u2())
  elif t==15:r.take(3)
  else:raise ValueError(t)
  i+=1
 def cls(n):return cp[cp[n]] if n else None
 def attrs():
  a={}
  for _ in range(r.u2()):
   name=cp[r.u2()];a[name]=r.take(r.u4())
  return a
 def annotations(data):
  ar=Reader(data)
  def value():
   tag=chr(ar.u1())
   if tag=='e':return [tag,cp[ar.u2()],cp[ar.u2()]]
   if tag=='@':return [tag,annotation()]
   if tag=='[':return [tag,[value() for _ in range(ar.u2())]]
   return [tag,cp[ar.u2()]]
  def annotation():
   name=cp[ar.u2()];pairs={}
   for _ in range(ar.u2()):
    key=cp[ar.u2()];pairs[key]=value()
   return [name,pairs]
  return sorted([annotation() for _ in range(ar.u2())],key=str)
 flags=r.u2();name=cls(r.u2());parent=cls(r.u2());interfaces=[cls(r.u2()) for _ in range(r.u2())];members={}
 for kind in ['fields','methods']:
  ms=[]
  for _ in range(r.u2()):
   f=r.u2();n=cp[r.u2()];d=cp[r.u2()];a=attrs()
   if f&5:
    extra={}
    if 'RuntimeVisibleAnnotations' in a:extra['annotations']=annotations(a['RuntimeVisibleAnnotations'])
    if 'Signature' in a:extra['signature']=cp[int.from_bytes(a['Signature'],'big')]
    if 'Exceptions' in a:
     ar=Reader(a['Exceptions']);extra['throws']=[cls(ar.u2()) for _ in range(ar.u2())]
    ms.append((n,d,f,extra))
  members[kind]=sorted(ms)
 a=attrs();extra={}
 if 'RuntimeVisibleAnnotations' in a:extra['annotations']=annotations(a['RuntimeVisibleAnnotations'])
 if 'Signature' in a:extra['signature']=cp[int.from_bytes(a['Signature'],'big')]
 if 'InnerClasses' in a:
  ar=Reader(a['InnerClasses']);extra['inner_classes']=sorted([(cls(ar.u2()),cls(ar.u2()),cp[ar.u2()],ar.u2()) for _ in range(ar.u2())],key=str)
 for key in ['NestHost','NestMembers']:
  if key in a:
   ar=Reader(a[key]);extra[key]=cls(ar.u2()) if key=='NestHost' else sorted(cls(ar.u2()) for _ in range(ar.u2()))
 return {'flags':flags,'parent':parent,'interfaces':sorted(interfaces),**members,'metadata':extra}
def main():
 import argparse
 from source_contract_policy import expected_metadata, added_class_problems, added_resource_problems
 parser=argparse.ArgumentParser()
 parser.add_argument('--candidate',type=Path,default=ROOT/'build-gradle/libs/DogServerCore-B51C-pure.jar')
 parser.add_argument('--report',type=Path,default=ROOT/'migration/stage2/B51C/source-jar-parity.json')
 args=parser.parse_args();before=ROOT/'baseline/rc14.jar';after=args.candidate.resolve();out=args.report.resolve()
 assert after.is_relative_to(ROOT.resolve()) and out.is_relative_to(ROOT.resolve())
 with zipfile.ZipFile(before) as a,zipfile.ZipFile(after) as b:
  ac={n for n in a.namelist() if n.endswith('.class')};bc={n for n in b.namelist() if n.endswith('.class')}
  resources={n for n in a.namelist() if not n.endswith(('/','.class')) and n!='META-INF/MANIFEST.MF'}
  resource_delta=[n for n in sorted(resources) if n not in b.namelist() or a.read(n)!=b.read(n)]
  deltas={}
  for n in sorted(ac&bc):
   aa,bb=abi(a.read(n)),abi(b.read(n))
   if aa!=bb:deltas[n]={'rc14':aa,'source':bb}
  missing=sorted(ac-bc);added=sorted(bc-ac)
  report={'baseline_sha256':hashlib.sha256(before.read_bytes()).hexdigest(),'candidate_sha256':hashlib.sha256(after.read_bytes()).hexdigest(),'baseline_classes':len(ac),'source_classes':len(bc),'resources':len(resources),'resource_delta':resource_delta,'missing_classes':missing,'added_classes':added,'abi_deltas':deltas,'embedded_zip4j_identical':all(n in bc and a.read(n)==b.read(n) for n in ac if n.startswith('net/lingala/'))}
  abi_problems={n:d for n,d in deltas.items() if {k:v for k,v in d['rc14'].items() if k!='metadata'}!={k:v for k,v in d['source'].items() if k!='metadata'}}
  expected=expected_metadata(ROOT,a,abi)
  report['binary_contract_pass']=not abi_problems
  report['compiler_metadata_deltas']=sorted(set(deltas)-set(abi_problems))
  problems=[]
  if abi_problems:problems.append('public/protected ABI or annotation delta')
  actual={n:{'rc14':d['rc14']['metadata'],'source':d['source']['metadata']} for n,d in deltas.items() if d['rc14']['metadata']!=d['source']['metadata']}
  if json.loads(json.dumps(actual))!=expected:problems.append('unreviewed class metadata delta')
  if report['baseline_sha256']!='61b8744e23f98031445c02791fc75a108fa685e7d44de7331441c5023b8c1a70':problems.append('reference baseline changed')
  problems.extend(added_class_problems(ROOT,b,added))
  problems.extend(added_resource_problems(ROOT,a,b))
  if resource_delta or missing!=['cn/dogserver/experience/ExperienceMenus$1.class']:problems.append('unexpected archive/resource membership')
  if not report['embedded_zip4j_identical']:problems.append('embedded Zip4j changed')
  if any(not abi(a.read(n))['flags']&0x1000 for n in missing):problems.append('omitted class is not compiler synthetic')
 report['problems']=problems;report['result']='SOURCE_CONTRACT_PASS' if not problems else 'SOURCE_CONTRACT_FAIL'
 out.parent.mkdir(parents=True,exist_ok=True);out.write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf8')
 print(report['result'],{'classes':len(bc),'resources':len(resources),'added':len(added),'problems':problems})
 if problems:raise SystemExit(1)
if __name__=='__main__':main()
