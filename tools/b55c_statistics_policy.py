"""Exact reviewed class membership and compiler-metadata policy; no wildcard exceptions."""
from pathlib import Path
import hashlib,json


def expected_metadata(root, baseline, parse_abi):
    path=root/'migration/stage2/B16/compiler-metadata-allowlist.json'
    assert hashlib.sha256(path.read_bytes()).hexdigest()=='c82f08551e517fc075e0c2b0f00fa0bb9593fd1e2625bd3589f46a7aeaa546b2', 'immutable B16 exceptions changed'
    expected=json.loads(path.read_text(encoding='utf8'))
    for name,pair in expected.items():
        assert json.loads(json.dumps(parse_abi(baseline.read(name))['metadata']))==pair['rc14'], name
    intent=json.loads((root/'migration/stage2/B34/metadata-intent.json').read_text(encoding='utf8'))
    for name,operations in intent.items():
        assert name not in expected, 'cannot replace an inherited B16 exception'
        assert set(operations)<= {'add_inner_classes','remove_inner_classes','add_nest_members'}
        before=json.loads(json.dumps(parse_abi(baseline.read(name))['metadata']))
        after=json.loads(json.dumps(before))
        for row in operations.get('remove_inner_classes',[]):
            assert after['inner_classes'].count(row)==1, (name,row)
            after['inner_classes'].remove(row)
        for row in operations.get('add_inner_classes',[]):
            assert row not in after.setdefault('inner_classes',[]), (name,row)
            after['inner_classes'].append(row)
        if 'inner_classes' in after:after['inner_classes'].sort(key=str)
        for member in operations.get('add_nest_members',[]):
            assert member not in after.setdefault('NestMembers',[]), (name,member)
            after['NestMembers'].append(member)
        if 'NestMembers' in after:after['NestMembers'].sort()
        expected[name]={'rc14':before,'source':after}
    references=json.loads((root/'migration/stage2/B38/metadata-reference.json').read_text(encoding='utf8'))
    for name,rows in references.items():
        assert name in expected and name not in json.loads(path.read_text(encoding='utf8'))
        for row in rows:
            assert row not in expected[name]['source']['inner_classes']
            expected[name]['source']['inner_classes'].append(row)
        expected[name]['source']['inner_classes'].sort(key=str)
    return expected


def added_class_problems(root, jar, added):
    reviewed=json.loads((root/'migration/stage2/B34/added-classes-reviewed.json').read_text(encoding='utf8'))
    extension=json.loads((root/'migration/stage2/B38/added-classes-reviewed.json').read_text(encoding='utf8'))
    assert not set(extension)&set(reviewed)
    reviewed.update(extension)
    bedrock=json.loads((root/'migration/stage2/B51C/added-classes-reviewed.json').read_text(encoding='utf8'))
    existing={'cn/dogserver/stock/BedrockStockHomeForm.class','cn/dogserver/stock/BedrockStockHomeForm$Button.class','cn/dogserver/stock/BedrockStockHomeForm$Snapshot.class','cn/dogserver/stock/BedrockStockHomeForm$Route.class'}
    assert set(bedrock)&set(reviewed)==existing
    for name in existing:assert bedrock[name]['previous_class_sha256']==reviewed[name]['class_sha256']
    reviewed.update(bedrock)
    statistics=json.loads((root/'migration/stage2/B55C/statistics-added-class.json').read_text(encoding='utf8'))
    assert set(statistics)=={'cn/dogserver/statistics/StatisticsTotals.class'} and not set(statistics)&set(reviewed)
    reviewed.update(statistics)


    problems=[]
    if set(added)!=set(reviewed):problems.append('unexpected archive/resource membership')
    for name in sorted(set(added)&set(reviewed)):
        entry=reviewed[name]
        if hashlib.sha256(jar.read(name)).hexdigest()!=entry['class_sha256']:
            problems.append('reviewed helper bytes changed: '+name)
        path=(root/entry['source']).resolve()
        if not path.is_relative_to(root.resolve()):raise ValueError('source outside worktree')
        if hashlib.sha256(path.read_text(encoding='utf8').encode('utf8')).hexdigest()!=entry['source_sha256_lf']:
            problems.append('reviewed helper source changed: '+name)
    return problems


def added_resource_problems(root, before, after):
    old={n for n in before.namelist() if not n.endswith(('.class','/'))}
    new={n for n in after.namelist() if not n.endswith(('.class','/'))}
    reviewed=json.loads((root/'migration/stage2/B34/added-resources-reviewed.json').read_text(encoding='utf8'))
    problems=[]
    if new-old!=set(reviewed):problems.append('unreviewed added resource')
    for name in sorted((new-old)&set(reviewed)):
        if hashlib.sha256(after.read(name)).hexdigest()!=reviewed[name]['sha256']:
            problems.append('reviewed added resource changed: '+name)
    return problems
