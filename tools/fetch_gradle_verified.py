"""Bounded, resumable official download. Never execute/extract without the published checksum."""
from pathlib import Path
import urllib.request,urllib.parse,hashlib,json,time,zipfile,stat
ROOT=Path(__file__).resolve().parents[1]
assert ROOT==Path('D:/project/DogServerCore-refactor-20261203')
expected='72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f'
part=ROOT/'.tooling/gradle-9.2.1-bin.zip.part';out=ROOT/'.tooling/gradle-9.2.1-bin.zip';url='https://downloads.gradle.org/distributions/gradle-9.2.1-bin.zip'
record={'url':url,'expected_sha256':expected,'checksum_source':'https://gradle.org/release-checksums/'}
try:
 if not out.exists():
  offset=part.stat().st_size if part.exists() else 0
  request=urllib.request.Request(url,headers={'Range':'bytes='+str(offset)+'-'})
  start=time.monotonic()
  with urllib.request.urlopen(request,timeout=20) as response:
   host=urllib.parse.urlparse(response.url).hostname;assert host in ('downloads.gradle.org','services.gradle.org','github.com','release-assets.githubusercontent.com')
   record['host']=host;cr=response.headers.get('Content-Range','');append=response.status==206 and cr.startswith('bytes '+str(offset)+'-')
   if not append and offset:raise RuntimeError('Range not honored; original partial preserved')
   with part.open('ab' if append else 'wb') as f:
    while chunk:=response.read(512*1024):
     f.write(chunk)
     if time.monotonic()-start>55:raise TimeoutError('bounded download slice; continue same tool later')
  assert hashlib.sha256(part.read_bytes()).hexdigest()==expected,'Incomplete/mismatched ZIP, not trusted'
  part.replace(out)
 assert hashlib.sha256(out.read_bytes()).hexdigest()==expected
 target=ROOT/'.tooling/gradle-9.2.1'
 with zipfile.ZipFile(out) as z:
  for info in z.infolist():
   destination=ROOT/'.tooling'/info.filename
   assert destination.resolve().is_relative_to(target.resolve())
   assert not stat.S_ISLNK(info.external_attr>>16)
  z.extractall(ROOT/'.tooling')
 record['status']='VERIFIED';record['bytes']=out.stat().st_size
 record['extracted_file_sha256']={p.relative_to(target).as_posix():hashlib.sha256(p.read_bytes()).hexdigest() for p in target.rglob('*') if p.is_file()}
except Exception as ex:
 record['status']='PENDING';record['reason']=type(ex).__name__+': '+str(ex);record['partial_bytes']=part.stat().st_size if part.exists() else 0
folder=ROOT/'migration/stage2/B16';folder.mkdir(exist_ok=True)
(folder/'gradle-distribution.json').write_text(json.dumps(record,indent=2),encoding='utf8')
print(json.dumps({k:v for k,v in record.items() if k!='extracted_file_sha256'}))
