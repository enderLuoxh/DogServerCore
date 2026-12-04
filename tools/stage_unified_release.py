raise SystemExit("Historical delivery/config tool disabled in this isolated refactor. Do not write original server or Downloads; use the candidate JAR and review evidence.")

from pathlib import Path
import zipfile,yaml,shutil,json,hashlib
root=Path(__file__).resolve().parents[1];release=root/'release'
jar=release/'[综合核心]DogServerCore-1.1.0-candidate.jar'
upload=Path('C:/Users/lenovo/下载/plugins');folder=upload/'DogServerCore/lang'
folder.mkdir(parents=True,exist_ok=True)
backup=root/'backups/lang-before-unified-rc10';backup.mkdir(parents=True,exist_ok=True)
with zipfile.ZipFile(jar) as z:merged=yaml.safe_load(z.read('lang/zh-CN.yml'))
def overlay(target,other):
 for key,value in other.items():
  if isinstance(value,dict) and isinstance(target.get(key),dict):overlay(target[key],value)
  else:target[key]=value
old=[]
for name in ['zh_CN.yml','backup.yml','daily-tasks.yml','stock-market.yml','buyback.yml','shop.yml']:
 p=folder/name
 if not p.exists():continue
 data=yaml.safe_load(p.read_text(encoding='utf-8-sig')) or {}
 if name=='zh_CN.yml':overlay(merged,data)
 else:overlay(merged.setdefault(p.stem,{}),data)
 old.append(p)
unified=folder/'zh-CN.yml'
if unified.exists():overlay(merged,yaml.safe_load(unified.read_text(encoding='utf-8-sig')) or {})
for p in [*old,*([unified] if unified.exists() else [])]:shutil.copy2(p,backup/p.name)
text='# 统一中文语言文件，支持 & 颜色代码；请保留动态参数，修改后 /dogcore reload\n'+yaml.safe_dump(merged,allow_unicode=True,sort_keys=False)
assert yaml.safe_load(text)==merged
unified.write_text(text,encoding='utf8')
for p in old:
 assert p.resolve().parent==folder.resolve()
 p.unlink()
shutil.copy2(jar,upload/'[综合核心]DogServerCore.jar')
shutil.copy2(release/'生产配置/config.yml',upload/'DogServerCore/config.yml')
shutil.copy2(jar,release/'[综合核心]DogServerCore-1.1.0-rc10.jar')
shutil.copy2(release/'生产配置/config-备份调整审核.yml',Path('C:/Users/lenovo/下载/config-备份调整审核.yml'))
assert hashlib.sha256((upload/'[综合核心]DogServerCore.jar').read_bytes()).digest()==hashlib.sha256(jar.read_bytes()).digest()
print(json.dumps({'version':'1.1.0-rc10','language_file':str(unified),'old_files_merged':[p.name for p in old],'source_backup':str(backup),'production_changed':False},ensure_ascii=False))
