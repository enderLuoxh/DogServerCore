"""Compare candidate against the preserved rc14 package; no server operations."""
from pathlib import Path
import hashlib,json,subprocess,zipfile
ROOT=Path(__file__).resolve().parents[1]
old=ROOT/'baseline/rc14.jar';candidate=ROOT/'release/[综合核心]DogServerCore-1.1.0-candidate.jar'
allowed=('cn/dogserver/core/modules/ShopLanguageModule','cn/dogserver/core/modules/StockMarketModule','cn/dogserver/core/modules/DailyQuestsModule','cn/dogserver/stock/ProgressBridge')
added_expected={p+'.class' for p in ('cn/dogserver/core/integration/ProgressReports','cn/dogserver/core/io/AtomicJsonFile','cn/dogserver/core/shop/EconomyShopBoundary','cn/dogserver/core/shop/ShopLocalization','cn/dogserver/core/shop/ShopProductNames')}
with zipfile.ZipFile(old) as before,zipfile.ZipFile(candidate) as after:
    a=set(before.namelist());b=set(after.namelist())
    changed=sorted(n for n in a&b if before.read(n)!=after.read(n))
    added=sorted(b-a);removed=sorted(a-b)
    assert not removed and set(added)==added_expected
    assert all(n.endswith('.class') for n in changed+added), 'Resource changed'
    assert all(any(n==p+'.class' or n.startswith(p+'$') for p in allowed) for n in changed),changed
    signatures={}
    for entry in changed:
        name=entry[:-6].replace('/','.')
        output=[subprocess.run(['D:/Java/25/bin/javap.exe','-classpath',str(jar),'-protected',name],capture_output=True,check=True).stdout.decode('utf8',errors='replace') for jar in (old,candidate)]
        assert output[0]==output[1],name+' public/protected signature changed'
        signatures[name]=output[0]
    manifest=json.loads((ROOT/'baseline/source-manifest.json').read_text(encoding='utf8'))
    legacy_unchanged=hashlib.sha256((ROOT/'tools/BuildCore.java').read_bytes()).hexdigest()==manifest['source_hashes']['tools/BuildCore.java']
    assert legacy_unchanged
    report={'rc14_sha256':hashlib.sha256(old.read_bytes()).hexdigest(),'candidate_sha256':hashlib.sha256(candidate.read_bytes()).hexdigest(),'changed':changed,'added':added,'removed':removed,'resources_identical':True,'changed_class_public_protected_signatures_identical':True,'legacy_patch_source_unchanged':legacy_unchanged,'unchanged_existing_classes':sum(n.endswith('.class') and before.read(n)==after.read(n) for n in a&b)}
folder=ROOT/'build/evidence';folder.mkdir(exist_ok=True)
(folder/'compatibility.json').write_text(json.dumps(report,indent=2),encoding='utf8')
(folder/'public-protected-api.json').write_text(json.dumps(signatures,indent=2),encoding='utf8')
print('COMPATIBILITY_PASS unchanged_existing_classes='+str(report['unchanged_existing_classes']))
