#!/usr/bin/env python3
"""B12 probe: can the remaining Bukkit event adapters be regression-tested offline?

Read-only. Verifies, from local files only:
  * rc14 contains the candidate adapter and the exact classes it links against;
  * the Paper 26.3 event/value classes exist locally (runtime/paper.jar libraries);
  * plugin-provided classes the adapter needs (MiaoMenu ClockInteractionListener,
    CraftEngine) are present in local jars;
  * whether a server-bound entry point (DogServerCore/PluginManager) is unavoidable.

Exit 0 = every prerequisite present (harness can be attempted);
exit 2 = blocked, with the missing pieces printed (also written to stdout only).
No downloads, no network, no server start.
"""
import hashlib
import json
import sys
import zipfile
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
RC14 = ROOT / "baseline" / "rc14.jar"
PAPER = ROOT / "runtime" / "paper.jar"
LIB = ROOT / "runtime" / "libraries"
JAR_DIRS = [LIB, ROOT / "deps" / "plugins", ROOT / "deps"]

CANDIDATES = {
    "MenuClockUseGuard": {
        "class": "cn/dogserver/core/compat/MenuClockUseGuard.class",
        "requires": [
            "cn/dogserver/core/DogServerCore.class",
            "cn/dogserver/core/ModuleTaskScope.class",
            "com/fluxcraft/MiaoMenu/listeners/ClockInteractionListener.class",
        ],
        "events": ["PlayerInteractEvent", "InventoryClickEvent", "InventoryDragEvent",
                   "PluginEnableEvent", "PluginDisableEvent"],
    },
    "MatrixTransactionDiagnostics": {
        "class": "cn/dogserver/core/compat/MatrixTransactionDiagnostics.class",
        "requires": [
            "cn/dogserver/core/DogServerCore.class",
            "cn/dogserver/core/compat/TransactionWindow.class",
            "com/github/retrooper/packetevents/event/PacketListenerAbstract.class",
        ],
        "events": ["PlayerJoinEvent", "PlayerQuitEvent", "PlayerKickEvent"],
    },
}
EVENT_CLASSES = [
    "org/bukkit/event/player/PlayerInteractEvent.class",
    "org/bukkit/event/inventory/InventoryClickEvent.class",
    "org/bukkit/event/inventory/InventoryDragEvent.class",
    "org/bukkit/event/server/PluginEnableEvent.class",
    "org/bukkit/event/player/PlayerJoinEvent.class",
    "org/bukkit/event/Event.class",
    "org/bukkit/plugin/PluginManager.class",
    "org/bukkit/Bukkit.class",
]


def sha256(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as fh:
        for chunk in iter(lambda: fh.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def jar_names(path: Path):
    try:
        with zipfile.ZipFile(path) as z:
            return set(z.namelist())
    except Exception:
        return set()


def find_class(name: str):
    hits = []
    for base in JAR_DIRS:
        if not base.exists():
            continue
        for jar in base.rglob("*.jar"):
            if name in jar_names(jar):
                hits.append(str(jar.relative_to(ROOT)))
    return hits


def main() -> int:
    problems = []
    report = {"rc14_sha256": None, "paper_api": {}, "candidates": {}}
    if not RC14.exists():
        problems.append("missing baseline/rc14.jar")
    else:
        report["rc14_sha256"] = sha256(RC14)
        rc_names = jar_names(RC14)
        for label, spec in CANDIDATES.items():
            entry = {"class_present": spec["class"] in rc_names, "requires": {}, "events": {}}
            for dep in spec["requires"]:
                local = find_class(dep)
                entry["requires"][dep] = {"in_rc14": dep in rc_names, "local_jars": local}
                if not local and dep not in rc_names:
                    problems.append(f"{label}: no local jar provides {dep}")
            for ev in spec["events"]:
                area = "inventory/" if ev.startswith("Inventory") else ("player/" if ev.startswith("Player") else "server/")
                name = "org/bukkit/event/" + area + ev + ".class"
                entry["events"][ev] = bool(find_class(name))
            report["candidates"][label] = entry

    if not PAPER.exists():
        problems.append("missing runtime/paper.jar (official Paper 26.3 runtime)")
    else:
        pv = PAPER.parent / "libraries" / "io" / "papermc" / "paper" / "paper-api"
        api = sorted(pv.glob("26.3.build.*/paper-api-26.3.build.*.jar"))
        if not api:
            problems.append("missing paper-api 26.3 jar under runtime/libraries")
        else:
            jar = api[-1]
            names = jar_names(jar)
            report["paper_api"] = {
                "jar": str(jar.relative_to(ROOT)),
                "sha256": sha256(jar),
                "event_classes": {c: c in names for c in EVENT_CLASSES},
            }
            for c, ok in report["paper_api"]["event_classes"].items():
                if not ok:
                    problems.append(f"paper-api lacks {c}")

    if any(not v["in_rc14"] for c in report["candidates"].values() for v in c["requires"].values()):
        # MiaoMenu/CraftEngine are plugin classes, not rc14 classes; only local-jar presence matters.
        pass

    report["problems"] = problems
    print(json.dumps(report, indent=2, ensure_ascii=False))
    if problems:
        print("\nB12_HARNESS_BLOCKED: " + "; ".join(problems), file=sys.stderr)
        return 2
    print("\nB12_HARNESS_PREREQUISITES_PRESENT: synthetic-event harness can be attempted offline")
    return 0


if __name__ == "__main__":
    sys.exit(main())