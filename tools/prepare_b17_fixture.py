"""Verify or prepare only the B17 synthetic local optional-plugin fixture.
Default is read-only; --prepare copies the already pinned local PAPI JAR and
writes its default config with cloud/update features disabled. No download.
"""
from pathlib import Path
import hashlib,json,zipfile,shutil,sys,yaml
root=Path(__file__).resolve().parents[1]
assert root==Path('D:/project/DogServerCore-refactor-20261203')
for p in root.rglob('*'):assert not p.is_symlink() and not p.is_junction(),p
run=root/'runtime'
props=dict(l.split('=',1) for l in (run/'server.properties').read_text().splitlines() if '=' in l and not l.startswith('#'))
assert props['server-ip']=='127.0.0.1' and props['server-port']=='25743'
assert props['enable-rcon']=='false' and props['enable-query']=='false'
lock=json.loads((root/'migration/stage2/B16/runtime-dependencies.json').read_text(encoding='utf8'))
rel=next(p for p in lock if 'PlaceholderAPI' in p);src=root/rel
assert hashlib.sha256(src.read_bytes()).hexdigest()==lock[rel]['sha256']=='fde03259f5af6938f3c33eeb4d814000a1adabf1d2304ce14970be81f609a437'
dest=run/'plugins/B17-PlaceholderAPI.jar';cfgfile=run/'plugins/PlaceholderAPI/config.yml'
if '--prepare' in sys.argv:
 assert not dest.exists() or dest.read_bytes()==src.read_bytes()
 shutil.copyfile(src,dest)
 if not cfgfile.exists():
  with zipfile.ZipFile(src) as z:cfg=yaml.safe_load(z.read('config.yml'))
  cfg['check_updates']=False;cfg['cloud_enabled']=False
  cfgfile.parent.mkdir(parents=True,exist_ok=True);cfgfile.write_text(yaml.safe_dump(cfg,allow_unicode=True),encoding='utf8')
assert dest.read_bytes()==src.read_bytes()
cfg=yaml.safe_load(cfgfile.read_text(encoding='utf8'))
assert cfg['check_updates'] is False and cfg['cloud_enabled'] is False
assert cfg.get('detect_malicious_expansions',True) is True
metrics=yaml.safe_load((run/'plugins/bStats/config.yml').read_text(encoding='utf8'));assert metrics['enabled'] is False
print('B17_FIXTURE_VERIFY_PASS local_jar_sha256='+lock[rel]['sha256']+' cloud=false updates=false safety_check=preserved metrics=false')
