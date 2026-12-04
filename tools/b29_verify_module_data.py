from __future__ import annotations

import hashlib
import json
import sys
from pathlib import Path

ROOT = Path(__file__).resolve().parents[1] / "migration" / "stage2" / "B29"
FAILS: list[str] = []
CHECKS = 0


def check(name: str, condition: bool, detail: str = "") -> None:
    global CHECKS
    CHECKS += 1
    if not condition:
        FAILS.append(f"{name}: {detail}")


def load(name: str) -> dict:
    return json.loads((ROOT / name).read_text(encoding="utf-8"))


def text_of(evidence: dict, key: str) -> str:
    return evidence["file_" + key]["text"]


def sha_of(evidence: dict, key: str) -> str:
    return evidence["file_" + key]["sha256"]


def keys_in_order(text: str) -> list[str]:
    out = []
    for line in text.splitlines():
        stripped = line.strip()
        if stripped.startswith("'") and stripped.endswith(":"):
            value = stripped[1:-2]
            if len(value) >= 36 and value[8] == "-":
                out.append(value)
    return out


def main() -> int:
    default_old = load("default-rc14.json")
    default_new = load("default-candidate.json")
    write_old = load("write-rc14.json")
    read_old = load("read-rc14.json")
    write_new = load("write-candidate.json")
    read_new = load("read-candidate.json")
    extend_new = load("extend-candidate.json")
    read_old_candidate = load("read-candidate-by-rc14.json")

    for label, item in (("default-old", default_old), ("default-new", default_new)):
        check(f"{label}-module-enabled", item["module_enabled"] is True)
        check(f"{label}-empty-locations", item["locations"] == {}, repr(item["locations"]))
        check(f"{label}-no-file-before", item["file_before_stop"]["exists"] is False)
        check(f"{label}-empty-file", text_of(item, "after_save") == "{}\n", repr(text_of(item, "after_save")))
    check("default-equal-hash", sha_of(default_old, "after_save") == sha_of(default_new, "after_save"))

    for label, item in (("write-old", write_old), ("write-new", write_new)):
        check(f"{label}-module-enabled", item["module_enabled"] is True)
        check(f"{label}-no-file-before", item["file_before_stop"]["exists"] is False)
        check(f"{label}-path", item["file_after_save"]["path"].endswith("plugins/DogServerCore/data/world-travel.yml"))
    check("write-locations-equal", write_old["locations"] == write_new["locations"])
    check("write-size-equal", write_old["file_after_save"]["size"] == write_new["file_after_save"]["size"])
    check("write-hash-equal", sha_of(write_old, "after_save") == sha_of(write_new, "after_save"))
    check("write-text-equal", text_of(write_old, "after_save") == text_of(write_new, "after_save"))
    check("write-order", keys_in_order(text_of(write_old, "after_save")) == [
        "11111111-1111-1111-1111-111111111111",
        "22222222-2222-2222-2222-222222222222",
    ], repr(keys_in_order(text_of(write_old, "after_save"))))
    check("write-no-crlf", "\r" not in text_of(write_old, "after_save"))

    for label, item in (("restart-old", read_old), ("restart-new", read_new)):
        check(f"{label}-loaded-locations", item["locations"] == write_old["locations"])
        check(f"{label}-before-hash", item["file_before_stop"]["sha256"] == sha_of(write_old, "after_save"))
        check(f"{label}-after-hash", sha_of(item, "after_save") == sha_of(write_old, "after_save"))

    check("extend-read-rc14", extend_new["file_before_stop"]["sha256"] == sha_of(write_old, "after_save"))
    check("extend-preserves-ab", all(k in extend_new["locations"] for k in ("11111111-1111-1111-1111-111111111111", "22222222-2222-2222-2222-222222222222")))
    check("extend-adds-c", "33333333-3333-3333-3333-333333333333" in extend_new["locations"])
    check("extend-order", keys_in_order(text_of(extend_new, "after_save")) == [
        "11111111-1111-1111-1111-111111111111",
        "22222222-2222-2222-2222-222222222222",
        "33333333-3333-3333-3333-333333333333",
    ])

    check("rc14-reads-candidate-locations", read_old_candidate["locations"] == extend_new["locations"])
    check("rc14-reads-candidate-before", read_old_candidate["file_before_stop"]["sha256"] == sha_of(extend_new, "after_save"))
    check("rc14-reads-candidate-after", sha_of(read_old_candidate, "after_save") == sha_of(extend_new, "after_save"))
    check("rc14-reads-candidate-no-crlf", "\r" not in text_of(read_old_candidate, "after_save"))

    digest = hashlib.sha256()
    for name in (
        "default-rc14.json", "default-candidate.json", "write-rc14.json", "read-rc14.json",
        "write-candidate.json", "read-candidate.json", "extend-candidate.json", "read-candidate-by-rc14.json",
    ):
        digest.update((ROOT / name).read_bytes())

    if FAILS:
        print("B29_WORLD_TRAVEL_MODULE_FAIL")
        for failure in FAILS:
            print(" -", failure)
        return 1
    print(f"B29_WORLD_TRAVEL_MODULE_PASS checks={CHECKS} digest={digest.hexdigest()}")
    return 0


if __name__ == "__main__":
    sys.exit(main())