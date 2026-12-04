from pathlib import Path
import json,subprocess,os,hashlib,sys
from verify_source_jar import abi
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B57C';D=R/'.isolated/b57c-crops';C=D/'classes';C.mkdir(parents=True,exist_ok=True)
jar=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar';lock=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'));libs=[R/p for p in lock]
sources=list((R/'tests/b57c/crops').rglob('*.java'));q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',os.pathsep.join(map(str,[jar]+libs)),'-d',str(C),*map(str,sources)],capture_output=True);(O/'crop-compile.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0,q.stderr
snapshots=json.loads((O/'local-crop-plugin-api.json').read_text(encoding='utf8'));actual=next(row['api'] for row in snapshots if any('ImmutableBlockState' in k for k in row['api']))
used={'net/momirealms/craftengine/bukkit/api/CraftEngineBlocks.class':{'isCustomBlock','getCustomBlockState'},'net/momirealms/craftengine/core/block/ImmutableBlockState.class':{'owner','getProperty','get'},'net/momirealms/craftengine/core/registry/Holder.class':{'value'},'net/momirealms/craftengine/core/block/BlockDefinition.class':{'id'},'net/momirealms/craftengine/core/util/Key.class':{'namespace','value'}}
verified=[]
for name,methods in used.items():
 original={(m[0],m[1]) for m in actual[name]['methods']};stub=abi((C/name).read_bytes())
 for method in stub['methods']:
  if method[0] in methods:assert (method[0],method[1]) in original,(name,method);verified.append([name,method[0],method[1]])
assert len(verified)==9
loads=D/'classloads.log';q=subprocess.run(['D:/Java/25/bin/java.exe','-Dfile.encoding=UTF-8','-Xlog:class+load=info:file='+loads.relative_to(R).as_posix(),'-cp',os.pathsep.join(map(str,[C,jar]+libs)),'cn.dogserver.fixes.CropManifestProbe',str(R/'tests/b57c/crop-corpus.tsv'),str(R/'tests/b57c/crop-negative-corpus.txt')],capture_output=True,cwd=R);(O/'crop-api-simulation.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0,(q.stdout,q.stderr)
assert b'CROP_MANIFEST_API_SIMULATION_PASS' in q.stdout
origins={}
for name in ['cn.dogserver.fixes.CraftEngineCrops','cn.dogserver.fixes.DogSurvivalFixes']:
 row=[l for l in loads.read_text(encoding='utf8').splitlines() if ' '+name+' source:' in l];assert len(row)==1 and jar.name in row[0];origins[name]=row[0]
(O/'crop-result.json').write_text(json.dumps({'result':'PASS','sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),'stdout':q.stdout.decode('utf8',errors='replace'),'actual_api_signatures_matched':verified,'production_class_origins':origins,'scope':'API-shaped simulation with descriptors compared to local CraftEngine26.11; NO real plugin lifecycle/drop/replant/Residence or client acceptance'},indent=2),encoding='utf8');print(q.stdout.decode('utf8',errors='replace'))
