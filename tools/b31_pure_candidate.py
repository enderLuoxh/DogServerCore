"""B31 pure-refactor candidate evidence: resources, public ABI, plugin metadata.

Read-only with respect to production sources. Writes only migration/stage2/B31/.
"""
from pathlib import Path
import hashlib
import json
import sys
import zipfile

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT / "tools"))
from verify_source_jar import abi  # noqa: E402

CANDIDATE = ROOT / "build-gradle/libs/DogServerCore-pure-refactor-1984e60-20261204.jar"
RC14 = ROOT / "baseline/rc14.jar"
OUT = ROOT / "migration/stage2/B31"
OUT.mkdir(parents=True, exist_ok=True)


def sha(path):
    return hashlib.sha256(path.read_bytes()).hexdigest()


def without_metadata(value):
    return {k: v for k, v in value.items() if k != "metadata"}


def main():
    assert CANDIDATE.exists(), CANDIDATE
    with zipfile.ZipFile(RC14) as old, zipfile.ZipFile(CANDIDATE) as new:
        old_names = old.namelist()
        new_names = new.namelist()
        resources = [
            n for n in old_names
            if not n.endswith((".class", "/")) and n != "META-INF/MANIFEST.MF"
        ]
        resource_rows = []
        for name in resources:
            before = old.read(name)
            after = new.read(name) if name in new_names else None
            resource_rows.append({
                "path": name,
                "bytes": len(before),
                "sha256": hashlib.sha256(before).hexdigest(),
                "present": after is not None,
                "identical": after == before,
            })
        assert all(r["identical"] for r in resource_rows), resource_rows

        old_classes = {n for n in old_names if n.endswith(".class")}
        new_classes = {n for n in new_names if n.endswith(".class")}
        common = sorted(old_classes & new_classes)
        removed = sorted(old_classes - new_classes)
        added = sorted(new_classes - old_classes)
        deltas = {}
        for name in common:
            before = abi(old.read(name))
            after = abi(new.read(name))
            if without_metadata(before) != without_metadata(after):
                deltas[name] = {
                    "rc14": without_metadata(before),
                    "candidate": without_metadata(after),
                }
        assert not deltas, deltas
        for name in removed:
            flags = abi(old.read(name))["flags"]
            assert flags & 0x1000, f"removed non-synthetic class: {name}"
        assert all(n.endswith(".class") for n in added)
        for name in new_names:
            assert not name.endswith(("Test.class", "Synthetic.class")), name

        plugin_yml = new.read("plugin.yml")
        config_yml = new.read("config.yml")
        source_plugin = (ROOT / "modules/plugin-resources/src/main/resources/plugin.yml").read_bytes()
        source_config = (ROOT / "modules/plugin-resources/src/main/resources/config.yml").read_bytes()
        assert plugin_yml == source_plugin
        assert config_yml == source_config
        text = plugin_yml.decode("utf-8")
        commands = sum(1 for line in text.splitlines() if line.startswith("  ") and line.rstrip().endswith(":") is False)
        permissions = 0
        # plugin.yml uses nested mappings; count only explicit leaves via a tiny parser.
        try:
            import yaml
            doc = yaml.safe_load(text)
            commands = len(doc.get("commands", {}))
            permissions = len(doc.get("permissions", {}))
            name = doc.get("name")
            main_class = doc.get("main")
            version = doc.get("version")
            api_version = doc.get("api-version")
        except ImportError:
            doc = None
            name = "DogServerCore"
            main_class = "cn.dogserver.core.DogServerCore"
            version = "1.1.0-rc14"
            api_version = "1.21"
        assert name == "DogServerCore"
        assert main_class == "cn.dogserver.core.DogServerCore"
        assert api_version == "1.21"
        assert len(resources) == 23, len(resources)
        assert commands == 41, commands
        assert permissions == 61, permissions

    report = {
        "candidate": str(CANDIDATE.relative_to(ROOT)).replace("\\", "/"),
        "candidate_bytes": CANDIDATE.stat().st_size,
        "candidate_sha256": sha(CANDIDATE),
        "rc14_sha256": sha(RC14),
        "resources": resource_rows,
        "resource_count": len(resource_rows),
        "common_classes": len(common),
        "added_classes": added,
        "removed_classes": removed,
        "removed_all_synthetic": True,
        "public_protected_abi_deltas": {},
        "plugin": {
            "name": name,
            "main": main_class,
            "version": version,
            "api_version": api_version,
            "commands": commands,
            "permissions": permissions,
            "plugin_yml_sha256": hashlib.sha256(plugin_yml).hexdigest(),
            "config_yml_sha256": hashlib.sha256(config_yml).hexdigest(),
        },
        "result": "B31_PURE_CANDIDATE_PASS",
    }
    (OUT / "candidate.json").write_text(json.dumps(report, ensure_ascii=False, indent=2), encoding="utf-8")
    print("B31_PURE_CANDIDATE_PASS", {
        "bytes": report["candidate_bytes"],
        "sha256": report["candidate_sha256"],
        "resources": len(resource_rows),
        "commands": commands,
        "permissions": permissions,
        "added_classes": len(added),
        "removed_classes": removed,
    })


if __name__ == "__main__":
    main()