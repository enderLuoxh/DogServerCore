from pathlib import Path
import zipfile,hashlib
R=Path(__file__).resolve().parents[1];res=R/'modules/plugin-resources/src/main/resources';original=R/'migration/stage2/B57C/original-zh-CN.yml'
assert (res/'lang/zh_CN.yml').read_bytes()==original.read_bytes()
assert not (res/'lang/zh-CN.yml').exists()
with zipfile.ZipFile(R/'references/B55C-combined.jar') as old:
 for p in res.rglob('*'):
  if p.is_file() and p.relative_to(res).as_posix()!='lang/zh_CN.yml':assert old.read(p.relative_to(res).as_posix())==p.read_bytes(),p
print('B57C_RESOURCES_PASS latest hyphen bytes preserved; other resources unchanged')
