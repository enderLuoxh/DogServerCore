raise SystemExit("Historical delivery/config tool disabled in this isolated refactor. Do not write original server or Downloads; use the candidate JAR and review evidence.")

"""Package our Core, optional config, and evidence. Never include test plugins or live data."""
from pathlib import Path
import json,hashlib,zipfile,shutil,gzip
root=Path(__file__).resolve().parents[1];release=root/'release';evidence=root/'build/evidence';evidence.mkdir(exist_ok=True)
jar=release/'[综合核心]DogServerCore-1.1.0-candidate.jar';report=json.loads((root/'build/build-report.json').read_text(encoding='utf-8'))
assert report['sha256']==hashlib.sha256(jar.read_bytes()).hexdigest()
shutil.copy2(root/'build/build-report.json',release/'build-report.json')
shutil.copy2(root/'build/chart-preview.png',release/'chart-preview.png')
(release/'SHA256.txt').write_text(report['sha256']+'  '+jar.name+'\n',encoding='utf-8')
lines=[]
full=(evidence/'native-rc10-full.log').read_text(encoding='utf-8',errors='replace')
recovery=(evidence/'native-rc9-recovery.log').read_text(encoding='utf-8',errors='replace')
assert 'DogServerCore v1.1.0-rc10' in full and 'CORE_ACCEPTANCE_PASS checks=143 payments=11' in full and 'BACKUP_ACCEPTANCE_PASS checks=31' in full and 'LANGUAGE_ACCEPTANCE_PASS checks=4' in full,'Current build acceptance evidence missing'
assert 'DogServerCore v1.1.0-rc9' in recovery and 'CORE_ACCEPTANCE_RECOVERY_PASS checks=7 payments=0' in recovery,'Current build recovery evidence missing'
for text in [full,recovery]:lines += [line for line in text.splitlines() if any(key in line for key in ['CORE_ACCEPTANCE_PASS','STOCK_UI_PASS','CORE_ACCEPTANCE_RECOVERY_PASS','BUYBACK_BENCH','BACKUP_ACCEPTANCE_PASS','LANGUAGE_ACCEPTANCE_PASS'])]
for filename in ['ChartTest-rc4.txt','MarketTest-rc6.txt','DailyTest-rc6.txt','MenuLinksTest-rc6.txt','MarketSnapshotTest-rc6.txt','MarketEconomyTest-rc6.txt','MarketPerformance-rc6.txt']:
 text=(evidence/filename).read_text(encoding='utf-8');lines.append(filename+'\n'+text.strip())
(release/'验收记录.txt').write_text('DogServerCore 1.1.0-rc10\nSHA256 '+report['sha256']+'\n\n'+'\n'.join(lines)+'\n\n真实Paper功能与重启测试使用隔离经济服务和模拟玩家。Windows 7za 加密备份已实测；Linux 仅测试程序名识别，未执行生产备份。历史算法性能样本不代表生产服TPS或真人并发保证。\n',encoding='utf-8')
package=release/'DogServerCore-1.1.0-rc10-update.zip'
with zipfile.ZipFile(package,'w',zipfile.ZIP_DEFLATED) as z:
 for name in [jar.name,'备份与语言更新说明-rc10.txt','SHA256.txt','build-report.json','最终审核.json','验收记录.txt','生产配置/config-备份调整审核.yml']:
  z.write(release/name,name)
source=release/'DogServerCore-1.1.0-rc10-source.zip'
with zipfile.ZipFile(source,'w',zipfile.ZIP_DEFLATED) as z:
 for folder in ['src','tools','tests','input']:
  for p in (root/folder).rglob('*'):
   if p.is_file() and '__pycache__' not in str(p):z.write(p,p.relative_to(root).as_posix())
 z.write(release/'备份与语言更新说明-rc10.txt','README.txt')
print('RELEASE_PACKAGE_OK sha256='+report['sha256']+' bytes='+str(package.stat().st_size))
