"""Canonical verified Gradle Wrapper entry, isolated caches and local JDK25."""
from pathlib import Path
import hashlib,subprocess,sys
sys.stdout.reconfigure(encoding='utf8',errors='replace')
ROOT=Path(__file__).resolve().parents[1]
assert ROOT==Path('D:/project/DogServerCore-b57c-lang-crops-20261204')
for p in ROOT.rglob('*'):assert not p.is_symlink() and not p.is_junction(),p
wrapper=ROOT/'gradle/wrapper/gradle-wrapper.jar'
assert hashlib.sha256(wrapper.read_bytes()).hexdigest()=='423cb469ccc0ecc31f0e4e1c309976198ccb734cdcbb7029d4bda0f18f57e8d9'
properties=(ROOT/'gradle/wrapper/gradle-wrapper.properties').read_text()
assert 'gradle-9.2.1-bin.zip' in properties and 'distributionSha256Sum=72f44c9f8ebcb1af43838f45ee5c4aa9c5444898b3468ab3f4af7b6076c5bc3f' in properties
args=['D:/Java/25/bin/java.exe','--enable-native-access=ALL-UNNAMED','-cp',str(wrapper),'org.gradle.wrapper.GradleWrapperMain','--offline','--no-daemon','--no-watch-fs','--console=plain','--gradle-user-home',str(ROOT/'.gradle-user-home')]
args+=sys.argv[1:] or ['build']
result=subprocess.run(args,cwd=ROOT,stdout=subprocess.PIPE,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
(ROOT/'migration/stage2/B16/wrapper-last.log').write_bytes(result.stdout)
print(result.stdout.decode('utf8',errors='replace'))
raise SystemExit(result.returncode)
