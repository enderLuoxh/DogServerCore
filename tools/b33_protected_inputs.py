from pathlib import Path
import hashlib,json
R=Path(__file__).resolve().parents[1];O=R/'migration/stage2/B33'
original=Path('D:/project/DogServerCore-refactor-20261203');dsh=Path('D:/project/DogServerCore-dsh-b18-20261203')
compare=json.loads((O/'start-comparison.json').read_text(encoding='utf8'))
rows=[]
for name,item in compare['comparison'].items():
 p=original/name;actual=hashlib.sha256(p.read_bytes()).hexdigest();assert actual==item['dirty_sha256'];rows.append({'path':str(p),'sha256':actual,'unchanged_from_start':True})
for p,expected in [(original/'release-source/DogServerCore.jar','213288a4e09b69c2d64c474a5b6a3b49fb3ecf7fa503020d6cc9892582d29f20'),(dsh/'build-gradle/libs/DogServerCore-pure-refactor-1984e60-20261204.jar','6e7ba74e60973dc9637cc839aee858024eaac59a1029c7f4b5fbf5c068f212ab'),(dsh/'build-gradle/libs/DogServerCore-candidate-20261204.jar','1c99531a8c93f97479c28e3bdd957cc0f6cab6c51a3ee448919fe7174d5a1abc')]:
 actual=hashlib.sha256(p.read_bytes()).hexdigest();assert actual==expected;rows.append({'path':str(p),'sha256':actual,'matches_locked_hash':True})
(O/'protected-input-check.json').write_text(json.dumps(rows,ensure_ascii=False,indent=2),encoding='utf8')
metadata=json.loads((O/'strict-source-jar-parity.json').read_text(encoding='utf8'))
(O/'metadata-review.md').write_text('''# Strict contract review — no allowlist edits

The original dirty SafeLocationValidator and LandingRules text equals 933e77e (line endings differ). The original dirty verifier additionally consumes explicit InnerClasses removals/additions and NestMembers additions from metadata-nesting.json. DSH 933e77e/41a991a does not consume that file. Original dirty files have not been copied into this candidate.

The B18 contract-additions.json still names only ChoiceSet and ChoiceSet$Entry, whereas the pure candidate has 18 added helper classes (listed in strict-source-jar-parity.json), including landing and stock-home slices. This explains archive membership rejection without certifying that a broader allowlist is correct.

Seven common classes have compiler metadata differences: StockMarketModule, ExperienceMenus, WarpWorldGuard, DogSkinSync$SkinInputHolder, BedrockMenu, JavaMenu, SafeLocationValidator. All 477 common classes preserve parsed public/protected ABI; 23 resources are byte-identical. The removed ExperienceMenus$1 is synthetic. B31's independent resource/ABI check passes; it intentionally excludes compiler metadata. The strict B18 check FAILS on metadata and membership and is not a full-build pass.

Next: derive expected metadata ONLY from pinned rc14 plus reviewed explicit references/nest changes for landing/menu/stock helpers; preserve immutable B16 exceptions for ExperienceMenus/WarpWorldGuard/DogSkinSync. Review every changed metadata row and verify the exact added-class manifest. Do not regenerate the allowlist from candidate output. Then rerun sourceContract/full build. No production code or metadata rules were changed in B33.
''',encoding='utf8')
