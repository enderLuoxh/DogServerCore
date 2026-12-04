#!/usr/bin/env python3
"""B15: verify the plugin's default resources against the untouched rc14 baseline.

Read-only on baseline/rc14.jar; the module resources are byte-compared with the
JAR entries. Only default resources shipped inside the plugin JAR are read --
never runtime/plugins configuration.
"""
import hashlib
import json
import pathlib
import re
import sys
import zipfile

ROOT = pathlib.Path(__file__).resolve().parents[1]
JAR = ROOT / "baseline" / "rc14.jar"
RES = ROOT / "modules" / "plugin-resources" / "src" / "main" / "resources"
OUT = ROOT / "migration" / "stage2" / "B15-RESOURCES.json"
ENTRIES = [
    ("plugin.yml", RES),
    ("config.yml", RES),
    ("chunk-hopper-zh_cn.json", RES),
    ("dogserver-material-icons.properties", ROOT / "modules" / "platform-config" / "src" / "main" / "resources"),
]


def sha(data):
    return hashlib.sha256(data).hexdigest()


def top_scalar(text, key):
    m = re.search(rf"^{re.escape(key)}:\s*(.+)$", text, re.M)
    return m.group(1).strip().strip("'\"") if m else None


def block_keys(text, key, indent):
    lines = text.splitlines()
    try:
        start = next(i for i, line in enumerate(lines) if line.rstrip() == f"{key}:")
    except StopIteration:
        return []
    out = []
    prefix = " " * indent
    for line in lines[start + 1:]:
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if not line.startswith(prefix):
            break
        body = line[indent:]
        if body.startswith(" ") or not body.endswith(":"):
            continue
        out.append(body[:-1].strip().strip("'\""))
    return out


def block_list(text, key):
    lines = text.splitlines()
    try:
        start = next(i for i, line in enumerate(lines) if line.rstrip() == f"{key}:")
    except StopIteration:
        return []
    out = []
    for line in lines[start + 1:]:
        if not line.strip() or line.lstrip().startswith("#"):
            continue
        if not line.startswith(" "):
            break
        s = line.strip()
        if s.startswith("- "):
            out.append(s[2:].strip().strip("'\""))
    return out


def main():
    problems = []
    if not JAR.is_file():
        print("B15_RESOURCES_FAIL missing baseline/rc14.jar")
        return 1
    z = zipfile.ZipFile(JAR)
    entries = {}
    for name, res_dir in ENTRIES:
        try:
            jar_bytes = z.read(name)
        except KeyError:
            problems.append(f"missing in rc14.jar: {name}")
            continue
        local = res_dir / name
        if not local.is_file():
            problems.append(f"missing in module resources: {name}")
            continue
        local_bytes = local.read_bytes()
        if local_bytes != jar_bytes:
            problems.append(f"byte mismatch: {name}")
        entries[name] = {
            "bytes": len(jar_bytes),
            "sha256": sha(jar_bytes),
            "byte_identical": local_bytes == jar_bytes,
        }

    plugin = (RES / "plugin.yml").read_text(encoding="utf-8")
    commands = block_keys(plugin, "commands", 2)
    permissions = block_keys(plugin, "permissions", 2)
    softdepend = block_list(plugin, "softdepend")
    metadata = {
        "name": top_scalar(plugin, "name"),
        "main": top_scalar(plugin, "main"),
        "version": top_scalar(plugin, "version"),
        "api_version": top_scalar(plugin, "api-version"),
        "commands": commands,
        "command_count": len(commands),
        "permissions": permissions,
        "permission_count": len(permissions),
        "softdepend": softdepend,
    }

    if metadata["name"] != "DogServerCore":
        problems.append(f"plugin name changed: {metadata['name']!r}")
    if metadata["main"] != "cn.dogserver.core.DogServerCore":
        problems.append(f"main class changed: {metadata['main']!r}")
    if metadata["command_count"] != 41:
        problems.append(f"command count != 41: {metadata['command_count']}")
    if metadata["permission_count"] != 61:
        problems.append(f"permission count != 61: {metadata['permission_count']}")

    report = {
        "batch": "S2-B15",
        "baseline_sha256": sha(JAR.read_bytes()),
        "source": "default resources inside baseline/rc14.jar only; runtime/plugins config was never read",
        "resources": entries,
        "metadata": metadata,
        "problems": problems,
        "result": "B15_RESOURCES_PASS" if not problems else "B15_RESOURCES_FAIL",
    }
    OUT.parent.mkdir(parents=True, exist_ok=True)
    OUT.write_text(json.dumps(report, ensure_ascii=False, indent=2) + "\n", encoding="utf-8")

    print(
        f"{report['result']} resources={len(entries)} "
        f"commands={metadata['command_count']} permissions={metadata['permission_count']} "
        f"name={metadata['name']} main={metadata['main']}"
    )
    for name, info in entries.items():
        print(f"  {name} bytes={info['bytes']} sha256={info['sha256']} identical={info['byte_identical']}")
    for p in problems:
        print("  PROBLEM:", p)
    return 0 if not problems else 1


if __name__ == "__main__":
    sys.exit(main())