raise SystemExit("Historical delivery/config tool disabled in this isolated refactor. Do not write original server or Downloads; use the candidate JAR and review evidence.")

from pathlib import Path
import re,yaml,hashlib,json
source=Path('C:/Users/lenovo/下载/config.yml')
text=source.read_text(encoding='utf-8-sig')
remove={
 'retention-days':'拟删除：按天数自动删除整服备份，新版不再自动删除整服备份',
 'max-backups':'拟删除：按数量自动删除整服备份，设为 0 的旧开关也不再需要',
 'cleanup-before-backup':'拟删除：创建新备份前删除旧整服备份，新版取消此逻辑',
 'failed-part-retention-days':'拟删除：定时删除历史备份 .part 文件；仅保留本次任务失败时清理自己的不完整文件',
}
keep={
 'backup-password':'保留：空字符串不加密；非空至少 8 字符；ZIP 用英文数字符号，7z 还支持中文',
 'inventory-backup-folder':'保留：玩家背包备份的清理目录，与整服备份目录不是同一用途',
 'inventory-backup-retention-days':'保留：玩家背包备份的定时清理天数',
 'server-log-folder':'保留：服务器日志清理目录',
 'server-log-retention-days':'保留：历史日志定时清理天数',
 'coreprotect-retention-days':'保留：CoreProtect 日志清理天数',
 'coreprotect-optimize':'保留：true 会给 co purge 附加 #optimize，额外整理数据库并尝试回收磁盘空间；耗时可能明显增加，建议 false；false 不会关闭旧记录清理',
 'cleanup-hour':'保留：按服务器本地时区，达到该小时后在当日首次可执行的定时检查中清理；不是准点执行，每小时检查，备份忙碌时延后；每天一次',
 'luckperms-export-wait-seconds':'拟合并：后续放入 luckperms.wait-seconds，原等待秒数保留，不删除 LP 导出功能',
}
original=yaml.safe_load(text)
if original.get('backup',{}).get('inventory-backup-folder')==original.get('backup',{}).get('backup-folder'):
 keep['inventory-backup-folder']+='；注意：当前与整服备份目录相同，清理会跳过该目录。若生产服 IRP 使用默认目录，可改为 plugins/InventoryRollbackPlus/backups，须先核对实际路径'
wait=original['backup'].get('luckperms-export-wait-seconds',30)
result=['# 备份配置审核版：保留原配置值和删除标注，已写入新版需要新增的配置',
 '# “拟删除”只指整服备份自动删除功能；其他三类定时清理功能保留',
 '# 新增项已合并：backup.format、backup.compression-level、backup.luckperms.enabled 和 wait-seconds',
 '# 本文件用于审核，不会因为添加这些注释而关闭旧版插件的自动删除功能',*[]]
inside=False;marked=[]
for line in text.splitlines():
 if re.match(r'^backup:\s*(?:#.*)?$',line):inside=True
 elif inside and re.match(r'^\S',line) and not line.startswith('#'):inside=False
 if inside:
  match=re.match(r'^(\s+)([\w-]+):',line)
  if match:
   indent,key=match.groups()
   note=remove.get(key) or keep.get(key)
   if note:
    result.append(indent+'# '+note)
    if key in remove:marked.append(key)
 result.append(line)
 if re.match(r'^backup:\s*(?:#.*)?$',line):
  result += [
   '  # 新增：zip 或 7z，两种格式统一使用下方说明的 7-Zip 程序',
   '  # Windows：plugins/DogServerCore/data/backup/7za.exe；Linux：同目录放 7zz',
   '  # 也兼容直接放在 data/ 下；Linux 会尝试补充程序所有者的执行权限',
   '  # 密码沿用 backup-password，留空不加密；ZIP 和 7z 均支持 AES-256',
   '  # ZIP 密码使用英文、数字及英文符号；7z 还支持中文密码，并加密文件名',
   '  format: zip',
   '  # 新增：0=不压缩，1=极速，3=快速，5=标准，7=最大，9=极限；等级越高通常越耗时、耗内存',
   '  compression-level: 5',
   '  # 新增：备份前导出 LuckPerms 权限数据；没有安装 LP 时自动跳过',
   '  luckperms:',
   '    enabled: true',
   '    # 最多等待导出完成的秒数；启用导出但超时会取消本次备份，避免缺少权限快照',
   f'    wait-seconds: {wait}',
  ]
output='\n'.join(result)+'\n'
expected=yaml.safe_load(text)
expected['backup'].update({'format':'zip','compression-level':5,'luckperms':{'enabled':True,'wait-seconds':wait}})
assert yaml.safe_load(output)==expected,'Unexpected configuration changes'
assert set(marked)==set(remove),marked
target=Path('D:/project/DogServerCore-work/release/生产配置/config-备份调整审核.yml')
target.parent.mkdir(exist_ok=True,parents=True);target.write_text(output,encoding='utf8')
print(json.dumps({'marked_for_removal':marked,'original_values_unchanged':True,'new_options':['format','compression-level','luckperms'],'source_sha256':hashlib.sha256(source.read_bytes()).hexdigest()},ensure_ascii=False))
