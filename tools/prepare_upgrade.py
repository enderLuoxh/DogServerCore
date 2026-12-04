raise SystemExit("Historical delivery/config tool disabled in this isolated refactor. Do not write original server or Downloads; use the candidate JAR and review evidence.")

"""Optional config only; Core updates menus automatically at menu load time."""
from pathlib import Path
import argparse,yaml
root=Path(__file__).resolve().parents[1]
parser=argparse.ArgumentParser();parser.add_argument('--core-dir',type=Path,default=Path('D:/project/PaperGeyserSurvival/plugins/DogServerCore'));parser.add_argument('--output',type=Path,default=root/'release/配置合并')
args=parser.parse_args();out=args.output.resolve();assert out.is_relative_to(root) and not out.is_relative_to(args.core_dir.resolve())
out.mkdir(parents=True,exist_ok=True)
file=args.core_dir/'config.yml';config=yaml.safe_load(file.read_text(encoding='utf-8-sig')) if file.exists() else {}
data={'modules':{'stock-market':True,'daily-tasks':True},'stock-market':config.get('stock-market',{'capital-limit-cents':2000000,'risk-limit-cents':200000,'fee-bps':50,'bar-seconds':600}),'daily-tasks':config.get('daily-tasks',{'survival-worlds':['home_world','survival_world','survival_world_nether','survival_world_the_end']})}
(out/'config-仅合并这些项.yml').write_text(yaml.safe_dump(data,allow_unicode=True,sort_keys=False),encoding='utf-8')
print('Optional config prepared. Menus update automatically; do not overwrite full config.')
