"""Run ordinary synthetic regressions against packaged B52C production classes, never a server."""
from pathlib import Path
import subprocess,json,os,hashlib
R=Path(__file__).resolve().parents[1];assert R==Path('D:/project/DogServerCore-b57c-lang-crops-20261204');O=R/'migration/stage2/B55C/packaged';O.mkdir(parents=True,exist_ok=True);D=R/'.isolated/b55c-classloads';D.mkdir(parents=True,exist_ok=True)
jar=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar';h=hashlib.sha256(jar.read_bytes()).hexdigest();lock=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'))
for rel,m in lock.items():assert hashlib.sha256((R/rel).read_bytes()).hexdigest()==m['sha256'],rel
cases=[('bedrock','plugin-runtime','cn.dogserver.stock.BedrockHomeDifferential','BEDROCK_HOME_DIFFERENTIAL_PASS checks=2022',['cn.dogserver.stock.BedrockStockHomeForm','cn.dogserver.stock.bedrock.StockHomeFormView']),('java','stock-java-view','cn.dogserver.stock.JavaStockHomeDifferential','JAVA_STOCK_HOME_DIFFERENTIAL_PASS checks=644',['cn.dogserver.stock.JavaStockHomeInventory']),('crop','plugin-runtime','cn.dogserver.fixes.CraftEngineCropChainTest','CRAFT_ENGINE_CROP_CHAIN_PASS checks=18',['cn.dogserver.fixes.CraftEngineCrops']),('identity-meta','plugin-runtime','cn.dogserver.buyback.BuybackIdentityTest','BUYBACK_IDENTITY_PASS checks=11',['cn.dogserver.buyback.ShulkerBuyback']),('identity-stack','plugin-runtime','cn.dogserver.buyback.ItemStackIdentityRuntimeTest','BUYBACK_IDENTITY_RUNTIME_PASS checks=14',['cn.dogserver.buyback.ShulkerBuyback']),('quote','plugin-runtime','cn.dogserver.buyback.BuybackQuoteRuntimeTest','BUYBACK_QUOTE_RUNTIME_PASS checks=29',['cn.dogserver.buyback.ShulkerBuyback']),('bedrock-original','plugin-runtime','cn.dogserver.stock.BedrockStockHomeFormTest','STOCK_HOME_FORM_PASS checks=24',['cn.dogserver.stock.BedrockStockHomeForm'])]
results=[]
for label,module,main,expected,targets in cases:
 cp=[R/'modules'/module/'build/classes/java/test',R/'modules'/module/'build/resources/test',jar]+[R/p for p in lock];assert all('classes/java/main' not in str(p).replace('\\','/') for p in cp)
 log=D/(label+'.log');q=subprocess.run(['D:/Java/25/bin/java.exe','-Xlog:class+load=info:file='+log.relative_to(R).as_posix(),'-cp',os.pathsep.join(map(str,cp)),main],cwd=R,capture_output=True)
 (O/(label+'.log')).write_bytes(q.stdout+q.stderr);out=(q.stdout+q.stderr).decode('utf8',errors='replace')
 # Fixed positive line is checked; no skip or compile-only result can pass.
 assert q.returncode==0 and expected in out,(label,q.returncode,out[-1600:])
 loads=log.read_text(encoding='utf8');proof={}
 for target in targets:
  lines=[l for l in loads.splitlines() if ' '+target+' source:' in l];assert len(lines)==1 and jar.name in lines[0] and 'DogServerCore-b55c-statistics-combined-20261204' in lines[0],(target,lines);proof[target]=lines[0]
 results.append({'case':label,'main':main,'jar_sha256':h,'exit':0,'positive':expected,'production_class_origins':proof,'output':out.strip()});print('B55C_PACKAGED_PASS',label,flush=True)
assert hashlib.sha256(jar.read_bytes()).hexdigest()==h
(O/'results.json').write_text(json.dumps({'result':'B55C_PACKAGED_SYNTHETIC_PASS','jar':str(jar),'sha256':h,'cases':results,'scope':'offline test objects; no server/plugin startup/transport/commit or real client'},indent=2),encoding='utf8')
