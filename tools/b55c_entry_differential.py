"""Real packaged StatsModule.execute differential with identical offline Paper/Language fixtures."""
from pathlib import Path
import json,hashlib,subprocess,os,shutil
R=Path(__file__).resolve().parents[1];assert R==Path('D:/project/DogServerCore-b57c-lang-crops-20261204');O=R/'migration/stage2/B55C';D=R/'.isolated/statistics';D.mkdir(parents=True,exist_ok=True);C=D/'classes';C.mkdir(exist_ok=True)
old=R/'references/B52C-combined.jar';new=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar';assert hashlib.sha256(old.read_bytes()).hexdigest()=='d0d8bf0643fd6f844c2ab21a6c9aaf4e7e3eefcf5b1fba867b6866542252ea14'
lock=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'));libs=[]
for rel,m in lock.items():
 p=R/rel;assert hashlib.sha256(p.read_bytes()).hexdigest()==m['sha256'];libs.append(p)
sources=[R/'tests/b54c/StatisticsEntryProbe.java',R/'tests/b54c/StatisticsRegistry.java',R/'modules/stock-java-view/src/test/java/org/heroluex/qRTP/SyntheticInternalAPIBridge.java']
q=subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-cp',os.pathsep.join(map(str,[old]+libs)),'-d',str(C),*map(str,sources)],capture_output=True);(O/'entry-compile.log').write_bytes(q.stdout+q.stderr);assert q.returncode==0,q.stderr[-1800:]
services=C/'META-INF/services';services.mkdir(parents=True,exist_ok=True);(services/'io.papermc.paper.registry.RegistryAccess').write_text('cn.dogserver.statistics.fixture.StatisticsRegistry\n',encoding='utf8');(services/'io.papermc.paper.InternalAPIBridge').write_text('org.heroluex.qRTP.SyntheticInternalAPIBridge\n',encoding='utf8')
results={}
for label,jar in [('B52C',old),('B55C',new)]:
 trace=D/(label+'.trace');load=D/(label+'-classes.log');q=subprocess.run(['D:/Java/25/bin/java.exe','-Xlog:class+load=info:file='+load.relative_to(R).as_posix(),'-cp',os.pathsep.join(map(str,[C,jar]+libs)),'cn.dogserver.statistics.fixture.StatisticsEntryProbe',str(trace)],capture_output=True,cwd=R,timeout=40);(O/(label+'-entry.log')).write_bytes(q.stdout+q.stderr);assert q.returncode==0,(label,q.stdout[-1000:],q.stderr[-1500:]);assert b'STATS_ENTRY_TRACE_PASS cases=1800' in q.stdout,q.stdout
 origin=[l for l in load.read_text(encoding='utf8').splitlines() if ' cn.dogserver.core.modules.StatsModule source:' in l];assert len(origin)==1 and jar.name in origin[0],origin
 results[label]={'jar_sha256':hashlib.sha256(jar.read_bytes()).hexdigest(),'trace_sha256':hashlib.sha256(trace.read_bytes()).hexdigest(),'source':origin[0],'stdout':q.stdout.decode('utf8',errors='replace').strip()}
assert (D/'B52C.trace').read_bytes()==(D/'B55C.trace').read_bytes(),'actual entry trace differs'
(O/'entry-differential.json').write_text(json.dumps({'result':'STATISTICS_ACTUAL_ENTRY_DIFFERENTIAL_PASS','cases_per_jar':1800,'runs':results,'scope':'Actual execute+LanguageService under identical fake Paper classification/players; Java fallback; no real Bedrock transport/server'},indent=2),encoding='utf8');print('STATISTICS_ACTUAL_ENTRY_DIFFERENTIAL_PASS cases_per_jar=1800 digest='+results['B55C']['trace_sha256'])
