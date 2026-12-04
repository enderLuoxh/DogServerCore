from pathlib import Path
import json,hashlib,subprocess
R=Path(__file__).resolve().parents[1]; O=R/'migration/stage2/B33';report={}
for flavor in ['pure','rc14']:
 result=(O/(flavor+'-165-result.txt')).read_text(encoding='utf8').strip();assert result=='PASS checks=165 payments=15';report[flavor+'_165']=result
 result=(O/(flavor+'-b17-result.txt')).read_text(encoding='utf8').strip();assert result=='COMPAT_PASS scenario=B17 known_rc14_reload_interactions=2';report[flavor+'_b17']=result
 for suite in ['165','b17']:
  sockets=json.loads((O/(flavor+'-'+suite+'-sockets.json')).read_text(encoding='utf8'));assert sockets['listeners']==['127.0.0.1:25843'] and not sockets['external_established_or_pending']
assert (O/'pure-b17-evidence.txt').read_bytes()==(O/'rc14-b17-evidence.txt').read_bytes()
report['b17_evidence_identical']=True;report['b17_trace_digest']='136ba1e357f61c9c63653480391e3675b72f0329467f4b05a552c5211490ffdf'
report['world_travel_three_phase']=(O/'world-travel/result.txt').read_text(encoding='utf8').strip()
for f in (O/'world-travel').glob('*-sockets.json'):
 s=json.loads(f.read_text());assert set(s['listeners'])=={'127.0.0.1:25843'} and not s['external']
jar=R/'build-gradle/libs/DogServerCore.jar';digest=hashlib.sha256(jar.read_bytes()).hexdigest();assert digest=='6e7ba74e60973dc9637cc839aee858024eaac59a1029c7f4b5fbf5c068f212ab';report['jar']={'path':str(jar),'bytes':jar.stat().st_size,'sha256':digest,'bit_identical_to_locked_pure':True}
assert 'BUILD SUCCESSFUL' in (O/'source-build.log').read_text(encoding='utf8');report['source_build']='stage1Check dogServerCoreJar --rerun-tasks PASS, 51 tasks'
archive=json.loads((O/'candidate.json').read_text(encoding='utf8'));assert archive['result']=='B31_PURE_CANDIDATE_PASS';report['resources_public_protected_abi']=archive['result']
strict=json.loads((O/'strict-source-jar-parity.json').read_text(encoding='utf8'));assert strict['result']=='SOURCE_CONTRACT_FAIL';report['strict_contract']={'result':strict['result'],'problems':strict['problems']}
report['full_build_pass']=False;report['player_fixes_merged']=False;report['real_clients_verified']=False;report['tps_verified']=False
report['checkpoints']={'base':'41a991abbc91a1a499440b2ad754c6816ed1157d','fixture_commit':'f9eb18d','branch':'migration/codex-b33-pure-acceptance'}
(O/'final-results.json').write_text(json.dumps(report,ensure_ascii=False,indent=2),encoding='utf8')
p=O/'HANDOFF.md';s=p.read_text(encoding='utf-8-sig').replace('rc14 fresh 165/B17 comparison: pending at time of initial checkpoint; see final-results.json and rc14-*-result.txt for definitive results.','rc14 fresh 165/B17 comparison: both PASS on the same isolated fixture; B17 evidence byte-identical to pure candidate. See final-results.json and rc14-*-result.txt. All isolated test JVMs exited; no local Java/Gradle/Git build process or 25843 listener remained at final inspection.');p.write_text(s,encoding='utf8')
p=R/'REFACTOR-STATUS.md';s=p.read_text(encoding='utf8').replace('pure Paper165/B17 + three-phase WorldTravel rollback PASS.','both pure and rc14 Paper165/B17 PASS with identical B17 evidence; three-phase WorldTravel rollback PASS.');p.write_text(s,encoding='utf8')
for f in [R/'tools/b33_worldtravel_subset.py',R/'tools/b33_protected_inputs.py',Path(__file__)]:compile(f.read_text(encoding='utf-8-sig'),str(f),'exec')
manifest={str(p.relative_to(O)).replace('\\','/'):hashlib.sha256(p.read_bytes()).hexdigest() for p in sorted(O.rglob('*')) if p.is_file() and p.name!='evidence-sha256.json'}
(O/'evidence-sha256.json').write_text(json.dumps(manifest,indent=2),encoding='utf8')
print('B33_FINAL_EVIDENCE_PASS; strict contract remains FAIL; explicit review pending')
