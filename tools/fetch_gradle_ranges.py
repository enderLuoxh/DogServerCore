"""Continue already-recorded official ranges; accept only full published checksum."""
from pathlib import Path
import urllib.request,urllib.parse,concurrent.futures,time,json,hashlib
ROOT=Path(__file__).resolve().parents[1]
ledger=ROOT/'migration/stage2/B16/gradle-ranges.json';meta=json.loads(ledger.read_text());prefix=ROOT/'.tooling/gradle-9.2.1-bin.zip.part';total=meta['total_bytes']
assert prefix.stat().st_size==meta['base_bytes']
url='https://downloads.gradle.org/distributions/gradle-9.2.1-bin.zip'
def fetch(part):
 target=ROOT/part['file'];done=target.stat().st_size if target.exists() else 0;start=part['start']+done;end=part['end'];record=dict(part)
 if start>end:return record|{'status':'complete','bytes':done}
 try:
  begin=time.monotonic();request=urllib.request.Request(url,headers={'Range':f'bytes={start}-{end}'})
  with urllib.request.urlopen(request,timeout=20) as response:
   assert urllib.parse.urlparse(response.url).hostname in ('downloads.gradle.org','services.gradle.org','github.com','release-assets.githubusercontent.com')
   assert response.status==206 and response.headers['Content-Range']==f'bytes {start}-{end}/{total}'
   with target.open('ab') as f:
    while data:=response.read(256*1024):
     f.write(data)
     if time.monotonic()-begin>55:raise TimeoutError('bounded range slice')
  assert target.stat().st_size==end-part['start']+1
  record['status']='complete'
 except Exception as ex:record.update(status='pending',reason=type(ex).__name__+': '+str(ex))
 record['bytes']=target.stat().st_size if target.exists() else 0;return record
with concurrent.futures.ThreadPoolExecutor(max_workers=4) as pool:results=list(pool.map(fetch,meta['parts']))
meta['last_results']=results;ledger.write_text(json.dumps(meta,indent=2),encoding='utf8');print(json.dumps(results))
if all(x['status']=='complete' for x in results):
 out=ROOT/'.tooling/gradle-9.2.1-complete.zip'
 with out.open('wb') as f:
  for file in [prefix,*[ROOT/p['file'] for p in meta['parts']]]:
   with file.open('rb') as src:
    while data:=src.read(1024*1024):f.write(data)
 digest=hashlib.sha256(out.read_bytes()).hexdigest();assert digest=='72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f'
 out.replace(ROOT/'.tooling/gradle-9.2.1-bin.zip');print('OFFICIAL_GRADLE_DISTRIBUTION_VERIFIED')
