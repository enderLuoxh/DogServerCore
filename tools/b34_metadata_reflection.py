from pathlib import Path
import json,subprocess,hashlib
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B34';D=R/'build/b34-reflection';D.mkdir(parents=True,exist_ok=True)
locked=json.loads((R/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'))
for p,m in locked.items():assert hashlib.sha256((R/p).read_bytes()).hexdigest()==m['sha256']
names=['cn.dogserver.core.modules.StockMarketModule','cn.dogserver.experience.ExperienceMenus','cn.dogserver.experience.WarpWorldGuard','cn.dogserver.skins.DogSkinSync$SkinInputHolder','com.fluxcraft.MiaoMenu.bedrockmenu.BedrockMenu','com.fluxcraft.MiaoMenu.javamenu.JavaMenu','org.heroluex.qRTP.SafeLocationValidator']
subprocess.run(['D:/Java/25/bin/javac.exe','-encoding','UTF-8','-d',str(D),str(R/'tests/B34MetadataReflection.java')],check=True)
report={}
for label,jar in [('rc14',R/'baseline/rc14.jar'),('pure',R/'build-gradle/libs/DogServerCore.jar')]:
 cp=';'.join([str(D),str(jar)]+[str(R/p) for p in locked])
 p=subprocess.run(['D:/Java/25/bin/java.exe','-cp',cp,'B34MetadataReflection',*names],capture_output=True,text=True,encoding='utf8')
 (O/('reflection-'+label+'.log')).write_text(p.stdout+p.stderr,encoding='utf8');assert p.returncode==0,p.stderr
 rows={}
 for line in p.stdout.splitlines():
  name,mods,declared,host,nest=line.split('|');rows[name]={'modifiers':int(mods),'declared':declared.split(',') if declared else [],'nest_host':host,'nest_members':nest.split(',')}
 assert set(rows)==set(names);report[label]=rows
# Known true reflective differences are recorded, not treated as reflective equivalence.
report['changed']={n:{'rc14':report['rc14'][n],'pure':report['pure'][n]} for n in names if report['rc14'][n]!=report['pure'][n]}
assert set(report['changed'])=={'cn.dogserver.experience.ExperienceMenus','cn.dogserver.skins.DogSkinSync$SkinInputHolder','org.heroluex.qRTP.SafeLocationValidator'},report['changed']
(O/'reflection-observations.json').write_text(json.dumps(report,indent=2),encoding='utf8');print('B34_REFLECTION_OBSERVED expected differences=',list(report['changed']))
