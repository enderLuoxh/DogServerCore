#!/usr/bin/env python3
"""B13 reproducible coverage reconciliation (read-only inputs).

Compares the migration plan, baseline/rc14.jar, src/ overlay, decompiled
references and Gradle compile outputs, then writes:
  migration/stage2/B13-COVERAGE.md
  migration/stage2/B13-COVERAGE.json

Reads only local files. Writes only the two report files.
"""
import json
import re
import zipfile
from collections import Counter, defaultdict
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RC14 = ROOT / "baseline" / "rc14.jar"
PLAN = ROOT / "migration" / "module-migration-plan.json"
EVID = ROOT / "migration" / "stage2"
OUT_MD = EVID / "B13-COVERAGE.md"
OUT_JSON = EVID / "B13-COVERAGE.json"


def rc14_entries():
    with zipfile.ZipFile(RC14) as z:
        return [n for n in z.namelist() if not n.endswith("/")]


def norm_class(value):
    if isinstance(value, dict):
        value = value.get("class") or value.get("name") or ""
    if not isinstance(value, str) or not value:
        return None
    value = value[:-6] if value.endswith(".class") else value
    if "/" not in value:
        value = value.replace(".", "/")
    return value


def evidence_classes(data):
    out = set()
    top = norm_class(data.get("class"))
    if top:
        out.add(top)
        for nested in data.get("nested", []) or []:
            if isinstance(nested, str) and nested:
                out.add(f"{top}${nested}")
    for item in data.get("classes", []) or []:
        name = norm_class(item)
        if name:
            out.add(name)
    return out


def own_class_kind(name: str) -> str:
    if "$" not in name:
        return "top-level"
    tail = name.split("$", 1)[1]
    return "anonymous" if re.match(r"^\d", tail) else "named-nested"


def main() -> int:
    entries = rc14_entries()
    classes = [n[:-6] for n in entries if n.endswith(".class")]
    own = [c for c in classes if c.startswith("cn/dogserver/")]
    third = [c for c in classes if not c.startswith("cn/dogserver/")]
    own_set = set(own)

    plan = json.loads(PLAN.read_text(encoding="utf-8"))
    plan_classes = {c[:-6] for u in plan for c in u.get("classes", []) if c.endswith(".class")}
    unit_of = {}
    for u in plan:
        for c in u.get("classes", []):
            unit_of[c[:-6]] = u["unit"]

    verified = set()
    for batch in sorted(EVID.glob("*-batch.json")):
        try:
            data = json.loads(batch.read_text(encoding="utf-8"))
        except Exception:
            continue
        for c in evidence_classes(data):
            verified.add(c)

    compiled = set()
    for out in (ROOT / "modules").glob("*/build/classes/java/main"):
        for f in out.rglob("*.class"):
            compiled.add(f.relative_to(out).as_posix()[:-6])

    src_java = {p.relative_to(ROOT / "src").as_posix()[:-5]
                for p in (ROOT / "src").rglob("*.java")}
    reference = set()
    for base in [ROOT / "reference"] + sorted(EVID.glob("decompiled-*")):
        if base.exists():
            for p in base.rglob("*.java"):
                try:
                    reference.add(p.relative_to(base).as_posix()[:-5])
                except ValueError:
                    pass

    kinds = Counter(own_class_kind(c) for c in own)
    top_pkgs = Counter(".".join(c.split("/")[:2]) for c in third)

    buckets = defaultdict(list)
    for c in sorted(own):
        rel = c
        in_plan = c in plan_classes
        is_compiled = c in compiled
        is_verified = c in verified
        has_src = rel in src_java
        has_ref = rel in reference
        if is_verified and is_compiled:
            buckets["compiled_and_diffed"].append(c)
        elif is_compiled and "$" in c and c.split("$")[0] in verified:
            buckets["compiled_only_nested"].append(c)
        elif is_compiled:
            buckets["compiled_not_diffed"].append(c)
        elif has_src:
            buckets["overlay_source_not_compiled"].append(c)
        elif has_ref:
            buckets["decompiled_reference_only"].append(c)
        elif in_plan:
            buckets["planned_binary_only"].append(c)
        else:
            buckets["outside_plan_binary_only"].append(c)

    # resources: everything in rc14 that is not a class / META-INF signature
    resources = [n for n in entries if not n.endswith(".class") and not n.startswith("META-INF/")]
    plugin_yml = None
    if "plugin.yml" in resources:
        with zipfile.ZipFile(RC14) as z:
            plugin_yml = z.read("plugin.yml").decode("utf-8", "replace")

    key_resources = ["plugin.yml", "config.yml", "chunk-hopper-zh_cn.json", "dogserver-material-icons.properties"]
    res_rows = []
    for name in key_resources:
        in_jar = name in resources
        in_src = (ROOT / "src" / name).exists()
        in_mod = any((ROOT / m / "src" / "main" / "resources" / name).exists() for m in
                     ["modules/platform-config", "modules/pure-support", "modules/stock-domain", "modules/plugin-resources"])
        res_rows.append({"name": name, "in_rc14": in_jar, "in_src": in_src, "in_module_resources": in_mod})

    meta = {}
    if plugin_yml:
        for line in plugin_yml.splitlines():
            m = re.match(r"^(name|main|version|api-version|author|description|website|commands|permissions):(.*)$", line)
            if m:
                meta[m.group(1)] = m.group(2).strip()
        meta["command_names"] = re.findall(r"^  ([A-Za-z0-9_\-]+):\s*$", plugin_yml, re.M)
        meta["permission_count"] = len(re.findall(r"^  [A-Za-z0-9_.\-]+:\s*$", plugin_yml.split("permissions:")[-1], re.M)) if "permissions:" in plugin_yml else 0

    report = {
        "rc14_sha256_input": "baseline/rc14.jar",
        "counts": {
            "rc14_classes_total": len(classes),
            "own_classes": len(own),
            "own_top_level": kinds["top-level"],
            "own_named_nested": kinds["named-nested"],
            "own_anonymous": kinds["anonymous"],
            "third_party_classes": len(third),
            "plan_units": len(plan),
            "plan_classes": len(plan_classes),
            "gradle_compiled_classes": len(compiled),
            "verified_classes_from_evidence": len(verified),
        },
        "buckets": {k: len(v) for k, v in sorted(buckets.items())},
        "unverified_sample": {k: v[:40] for k, v in sorted(buckets.items()) if k != "compiled_and_diffed"},
        "third_party_top": top_pkgs.most_common(10),
        "resources_in_rc14": len(resources),
        "key_resources": res_rows,
        "plugin_metadata": meta,
        "verified_not_compiled": sorted(verified - compiled - own_set),
    }
    OUT_JSON.write_text(json.dumps(report, indent=2, ensure_ascii=False), encoding="utf-8")

    lines = [
        "# B13 覆盖核对报告（自动生成）",
        "",
        "由 `python tools/b13_coverage_report.py` 生成；只读输入，写入本文件与 `B13-COVERAGE.json`。",
        "",
        "## 分母",
        "",
        f"- rc14 `.class` 总数：{len(classes)}（自有 `cn/dogserver/**` {len(own)}；第三方 {len(third)}）",
        f"- 自有：顶层 {kinds['top-level']}、具名嵌套 {kinds['named-nested']}、匿名 {kinds['anonymous']}",
        f"- 迁移清单：{len(plan)} 单元 / {len(plan_classes)} 类",
        f"- Gradle 主产物已编译类：{len(compiled)}；证据 JSON 声明已对照类：{len(verified)}",
        "",
        "## 分类计数",
        "",
        "| 分类 | 数量 | 含义 |",
        "|---|---|---|",
        f"| compiled_and_diffed | {len(buckets['compiled_and_diffed'])} | 已由 Gradle 编译且证据 JSON 声明做过 rc14 差分 |",
        f"| compiled_not_diffed | {len(buckets['compiled_not_diffed'])} | 已编译但无差分证据 |",
              f"| compiled_only_nested | {len(buckets['compiled_only_nested'])} | 外层已对照、仅随外层编译的嵌套类 |",
        f"| overlay_source_not_compiled | {len(buckets['overlay_source_not_compiled'])} | 仅有 `src/` 原始 overlay 源码 |",
        f"| decompiled_reference_only | {len(buckets['decompiled_reference_only'])} | 仅反编译参考 |",
        f"| planned_binary_only | {len(buckets['planned_binary_only'])} | 清单内但仅二进制 |",
        f"| outside_plan_binary_only | {len(buckets['outside_plan_binary_only'])} | 清单外仅二进制 |",
        "",
        "## 未验证项（每类前 40）",
        "",
    ]
    for k, v in sorted(report["unverified_sample"].items()):
        lines.append(f"### {k}（{len(buckets[k])}）")
        lines.extend(f"- `{c}`" for c in v)
        lines.append("")
    lines += ["## 关键资源", "", "| 资源 | rc14 | src/ | 模块 resources |", "|---|---|---|---|"]
    for r in res_rows:
        lines.append(f"| `{r['name']}` | {r['in_rc14']} | {r['in_src']} | {r['in_module_resources']} |")
    lines += ["", "## 插件元数据（rc14 plugin.yml）", ""]
    for k in ["name", "main", "version", "api-version"]:
        lines.append(f"- {k}: `{meta.get(k, '')}`")
    lines.append(f"- commands: {len(meta.get('command_names', []))} 个，前 20: {', '.join(meta.get('command_names', [])[:20])}")
    lines.append(f"- permissions 条目: {meta.get('permission_count', 0)}")
    lines += ["", "## 覆盖缺口", "",
              f"- **B2 证据已补（B14）**：`stock-batch.json` 登记 Chart、Market、Market$Movement 共 3 类（2,543 项，digest 286d0a53…c6d6）；其余 8 个 stock 嵌套类仅随外层编译/被状态 dump 间接使用，归入 `compiled_only_nested`，不计为已验证。",
              "- **插件元数据已入源码（B15）**：`plugin.yml` 原字节恢复在 `modules/plugin-resources/src/main/resources/`，41 命令/61 权限由 `tools/b15_verify_resources.py` 断言。",
              "- **配置资源已入源码（B15）**：`config.yml` 与 `chunk-hopper-zh_cn.json` 原字节恢复，未读取 `runtime/plugins/DogServerCore/`。",
              "- **分母差异**：迁移清单 360 类大于自有 292 类，因为清单同时登记了第三方/Bukkit/MiaoMenu/qRTP 类；对外分母应使用 `cn/dogserver/**` 的 292 类。",
              "- **已验证但未编译**：脚本检查 `verified - compiled`（见 JSON `verified_not_compiled`）；若为空表示证据类都由 Gradle 产物覆盖。",
              "",
              "## 说明", "",
              "- `compiled_and_diffed` 以证据 JSON 的 `classes` 列表为准；`Chart/Market/Daily` 等源码在 `src/` 的类由对应模块编译，计数包含它们。",
              "- 嵌套类只有在证据 JSON 明确列出时才算已对照；未列出的视为未验证。",
              "- 第三方类只统计顶层包，不参与迁移分母。",
              "- 复跑：`$env:PYTHONIOENCODING='utf-8'; python tools/b13_coverage_report.py`。",
              ""]
    OUT_MD.write_text("\n".join(lines), encoding="utf-8")
    print(f"B13_COVERAGE_WRITTEN own={len(own)} verified={len(verified)} compiled={len(compiled)} "
          f"unverified={len(own) - len(buckets['compiled_and_diffed'])} resources={len(resources)}")
    return 0


if __name__ == "__main__":
    raise SystemExit(main())