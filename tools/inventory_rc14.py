"""Read-only class/source inventory; emits only Java provenance and binary metadata."""
from pathlib import Path
import collections,hashlib,json,re,struct,zipfile
ROOT=Path(__file__).resolve().parents[1]
SOURCE=Path('D:/project/DogServerCore-work')
OUT=ROOT/'migration';OUT.mkdir(exist_ok=True)
def sha(b):return hashlib.sha256(b).hexdigest()
def sourcefile(data):
    pos=8;count=struct.unpack_from('>H',data,pos)[0];pos+=2;cp={};i=1
    while i<count:
        tag=data[pos];pos+=1
        if tag==1:
            n=struct.unpack_from('>H',data,pos)[0];pos+=2;cp[i]=data[pos:pos+n].decode('utf8',errors='replace');pos+=n
        elif tag in (3,4):pos+=4
        elif tag in (5,6):pos+=8;i+=1
        elif tag in (7,8,16,19,20):pos+=2
        elif tag in (9,10,11,12,17,18):pos+=4
        elif tag==15:pos+=3
        else:raise ValueError(tag)
        i+=1
    def u2():
        nonlocal pos
        v=struct.unpack_from('>H',data,pos)[0];pos+=2;return v
    def attributes(find=False):
        nonlocal pos
        found=None
        for _ in range(u2()):
            key=u2();n=struct.unpack_from('>I',data,pos)[0];pos+=4
            if find and cp[key]=='SourceFile':found=cp[struct.unpack_from('>H',data,pos)[0]]
            pos+=n
        return found
    pos+=6;interfaces=u2();pos+=2*interfaces
    for _ in range(2):
        for _ in range(u2()):pos+=6;attributes()
    return attributes(True)
def logical(data):
    text=data.decode('utf8',errors='replace');m=re.search(r'^\s*package\s+([\w.]+)\s*;',text,re.M)
    return (m.group(1).replace('.','/')+'/' if m else '')
local=collections.defaultdict(list)
for folder in ('src','reference','reference-warzone'):
    base=ROOT/folder if (ROOT/folder).exists() else SOURCE/folder
    if not base.exists():continue
    for p in base.rglob('*.java'):
        data=p.read_bytes();local[logical(data)+p.name].append({'path':str(p),'kind':'available_overlay_source' if folder=='src' else 'decompiled_reference_only','sha256':sha(data)})
archives=[];arch=collections.defaultdict(list)
for p in [*sorted((SOURCE/'release').glob('*source.zip')),*sorted((SOURCE/'backups').glob('*source.zip'))]:
    with zipfile.ZipFile(p) as z:
        entries=[n for n in z.namelist() if n.endswith('.java')]
        archives.append({'path':str(p),'sha256':sha(p.read_bytes()),'java_entries':len(entries)})
        for n in entries:
            data=z.read(n);arch[logical(data)+n.rsplit('/',1)[-1]].append({'archive':p.name,'entry':n,'sha256':sha(data)})
direct={'cn/dogserver/core/DogServerCore':'core','cn/dogserver/backup/DogServerBackup':'backup','cn/dogserver/core/modules/BountyMarketModule':'bounty','cn/dogcoin/activities/DogActivities':'activities','cn/dogserver/core/OptionalDependencies':'dependency','cn/dogserver/core/modules/MenuClockModule':'clockGuard','cn/dogserver/experience/CageShop':'cage','com/fluxcraft/MiaoMenu/MiaoMenu':'menu','cn/dogserver/core/features/FeatureService':'oldContent(false)','cn/dogserver/core/migration/LayoutMigration':'oldContent(true)'}
groups={'cn/dogserver/backup/':'backup','cn/dogserver/core/modules/DailyQuestsModule':'daily-tasks','cn/dogserver/core/modules/StockMarketModule':'stock-market','cn/dogserver/stock/ChartMaps':'stock-market','cn/dogserver/buyback/ShulkerBuyback':'buyback','cn/dogserver/shopform/BedrockEconomyShopForm':'shop','cn/dogserver/experience/CageShop':'shop'}
rows=[]
with zipfile.ZipFile(ROOT/'baseline/rc14.jar') as z,zipfile.ZipFile(ROOT/'input/DogServerCore-local-original.jar') as original:
    old=set(original.namelist())
    for name in sorted(n for n in z.namelist() if n.endswith('.class')):
        data=z.read(name);sf=sourcefile(data);key=name.rsplit('/',1)[0]+'/'+sf if sf else None
        local_sources=local.get(key,[]);archive_sources=arch.get(key,[])
        ownership='third_party_library' if name.startswith('net/lingala/zip4j/') else 'integrated_upstream_plugin' if name.startswith(('com/fluxcraft/MiaoMenu/','org/heroluex/qRTP/')) else 'dogserver_owned'
        status='third_party_dependency' if ownership=='third_party_library' else 'available_compilable_overlay' if any(s['kind']=='available_overlay_source' for s in local_sources) else 'decompiled_reference_only' if local_sources else 'archive_only_unverified' if archive_sources else 'binary_only_no_source_found_in_audited_scope'
        actions=[]
        if name[:-6] in direct:actions.append(direct[name[:-6]])
        if any(s['kind']=='available_overlay_source' for s in local_sources):actions.append('javac source overlay (current provenance; rc14 baseline pre-refactor recorded in source-manifest)')
        for prefix,group in groups.items():
            if name.startswith(prefix):actions.append('editable('+group+'): Chinese constants/concat to EditableMessages')
        rows.append({'class':name,'ownership':ownership,'source_status':status,'source_file':sf,'local_sources':local_sources,'source_archives':archive_sources,'asm_or_overlay_actions':actions,'rc14_sha256':sha(data),'in_original_jar':name in old,'original_bytes_identical':name in old and original.read(name)==data})
    removed=sorted(n for n in old if n.endswith('.class') and n not in z.namelist())
summary={'classes':len(rows),'ownership':dict(collections.Counter(r['ownership'] for r in rows)),'source_status':dict(collections.Counter(r['source_status'] for r in rows)),'source_files_in_scope':sum(map(len,local.values())),'archives':archives,'retired_original_classes':removed,'limitations':['SourceFile links identify compilation unit, not semantic parity of decompiled text','Only current overlay sources were previously compiled; references are NOT validated complete sources','Archive-only sources require version selection and compilation before use','Source absence is scoped to inspected DogServerCore source/release archives and references, not a claim about all disks']}
(OUT/'rc14-class-inventory.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf8')
(OUT/'rc14-source-summary.json').write_text(json.dumps(summary,ensure_ascii=False,indent=2),encoding='utf8')
(OUT/'rc14-class-inventory.tsv').write_text('class\townership\tstatus\tsource_file\tASM\n'+'\n'.join('\t'.join((r['class'],r['ownership'],r['source_status'],r['source_file'] or '', '; '.join(r['asm_or_overlay_actions']))) for r in rows)+'\n',encoding='utf8')
print(json.dumps({k:summary[k] for k in ('classes','ownership','source_status')},indent=2))
