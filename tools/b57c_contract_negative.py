from pathlib import Path
import zipfile,copy,json
from verify_b57c_jar import check
R=Path(__file__).resolve().parents[1];D=R/'.isolated/b57c-negative';D.mkdir(parents=True,exist_ok=True);original=R/'build-gradle/libs/DogServerCore-B57C-lang-crops.jar';rows=[]
for case in ['extra-resource','old-language-path','changed-language','changed-class']:
 p=D/(case+'.jar')
 with zipfile.ZipFile(original) as a,zipfile.ZipFile(p,'w') as b:
  for i in a.infolist():
   data=a.read(i.filename)
   if case=='changed-language' and i.filename=='lang/zh_CN.yml':data+=b'\n# unapproved\n'
   if case=='changed-class' and i.filename=='cn/dogserver/core/EditableMessages.class':data=data[:-1]+bytes([data[-1]^1])
   b.writestr(copy.copy(i),data)
  if case=='extra-resource':b.writestr('synthetic-extra.txt','NO')
  if case=='old-language-path':b.writestr('lang/zh-CN.yml','NO')
 try:result=check(p);assert result['result']=='FAIL',case
 except (ValueError,IndexError,AssertionError) as e:
  if isinstance(e,AssertionError):raise
  result={'result':'FAIL','parse_rejected':str(e)}
 rows.append({'case':case,'result':result})
(R/'migration/stage2/B57C/negative-contract.json').write_text(json.dumps(rows,indent=2),encoding='utf8');print('B57C_NEGATIVE_PASS cases=4')
