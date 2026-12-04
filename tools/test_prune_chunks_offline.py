import argparse
import json
from pathlib import Path
import subprocess
import sys
import tempfile
import unittest

import prune_chunks_offline as prune


class OfflineTest(unittest.TestCase):
    WORLD = "survival_world"

    def setUp(self):
        tmp = tempfile.TemporaryDirectory()
        self.addCleanup(tmp.cleanup)
        self.base = Path(tmp.name).resolve()
        self.root = self.base / "server"
        self.save = self.root / "home_world"
        self.dim = self.save / "dimensions" / "minecraft" / self.WORLD
        self.region = self.dim / "region"
        self.region.mkdir(parents=True)
        self.lock = self.save / "session.lock"
        self.lock.write_bytes(b"\xe2\x98\x83")
        self.level = self.save / "level.dat"
        self.level.write_bytes(b"synthetic finalized save")
        self.plan = self.base / "manifest.json"
        self.backup = self.base / "backup"
        self.main = self.region / "r.-1.0.mca"

    def manifest(self, entries, fingerprint=True):
        d = {"version": 1, "chunks": entries}
        if fingerprint:
            d["level_dat_sha256"] = prune.digest(self.level.read_bytes())
        self.plan.write_text(json.dumps(d), encoding="utf-8")

    def entry(self, x, z, raw, world=None):
        return {"world": world or self.WORLD, "x": x, "z": z, "sha256": prune.digest(raw)}

    def args(self, apply=False):
        return argparse.Namespace(server_root=self.root, manifest=self.plan,
                                  apply=apply, backup_dir=self.backup if apply else None)

    def record(self, payload, compression=3):
        return (len(payload) + 1).to_bytes(4, "big") + bytes([compression]) + payload

    def write_records(self, path, chunks):
        path.parent.mkdir(exist_ok=True)
        header = bytearray(prune.HEADER)
        sector = 2
        payloads = []
        for x, z, raw in chunks:
            slot = (x & 31) + 32 * (z & 31)
            count = (len(raw) + prune.SECTOR - 1) // prune.SECTOR
            start = slot * 4
            header[start:start + 4] = ((sector << 8) + count).to_bytes(4, "big")
            header[prune.SECTOR + start:prune.SECTOR + start + 4] = (100000 + slot).to_bytes(4, "big")
            payloads.append(raw.ljust(count * prune.SECTOR, b"\x00"))
            sector += count
        path.write_bytes(header + b"".join(payloads))
        return bytes(header) + b"".join(payloads)

    def test_report_never_writes_and_handles_negative_coords(self):
        victim, neighbor = self.record(b"untouched"), self.record(b"keep")
        whole = self.write_records(self.main, [(-1, 2, victim), (-2, 2, neighbor)])
        self.manifest([self.entry(-1, 2, victim)])
        outcome = prune.run(self.args())
        self.assertEqual("report", outcome["mode"])
        self.assertEqual(1, outcome["regions"][0]["eligible"])
        self.assertEqual(prune.SECTOR, outcome["regions"][0]["reclaim_bytes"])
        self.assertEqual(whole, self.main.read_bytes())
        self.assertFalse(self.backup.exists())

    def test_atomic_apply_preserves_neighbor_and_keeps_exact_backup(self):
        victim, neighbor = self.record(b"prune"), self.record(b"w" * 7000)
        whole = self.write_records(self.main, [(-1, 2, victim), (-2, 2, neighbor)])
        self.manifest([self.entry(-1, 2, victim)])
        outcome = prune.run(self.args(True))
        self.assertEqual(1, outcome["regions"][0]["eligible"])
        current, entries, _ = prune.read_region(self.main)
        self.assertEqual({94: neighbor}, entries)
        timestamp = prune.SECTOR + 94 * 4
        self.assertEqual(whole[timestamp:timestamp + 4], current[timestamp:timestamp + 4])
        label = self.WORLD + "." + self.main.name
        self.assertEqual(whole, (self.backup / (label + ".original")).read_bytes())
        journal = json.loads((self.backup / (label + ".prepared.json")).read_text())
        self.assertEqual(prune.digest(whole), journal["old_sha256"])
        self.assertEqual(prune.digest(current), journal["new_sha256"])
        self.assertTrue((self.backup / (label + ".applied")).is_file())

    def test_rejects_online_session_with_java_filechannel_lock(self):
        java = self.base / "HoldPaperLock.java"
        java.write_text("""import java.nio.channels.FileChannel;
import java.nio.file.*;
class HoldPaperLock {
 public static void main(String[] args) throws Exception {
  try (var f = FileChannel.open(Path.of(args[0]), StandardOpenOption.WRITE);
       var lock = f.lock()) {
   System.out.println("LOCKED"); System.out.flush(); System.in.read();
  }
 }
}""")
        self.manifest([])
        p = subprocess.Popen(["java", str(java), str(self.lock)], stdin=subprocess.PIPE,
                             stdout=subprocess.PIPE, stderr=subprocess.PIPE, text=True)
        try:
            self.assertEqual("LOCKED", p.stdout.readline().strip())
            with self.assertRaisesRegex(prune.Refuse, "Paper holds"):
                prune.run(self.args())
        finally:
            p.communicate(input="\n", timeout=15)

    def test_skip_stale_entities_poi_and_external(self):
        raw = self.record(b"untouched")
        whole = self.write_records(self.main, [(-1, z, raw) for z in range(4)])
        self.write_records(self.dim / "entities" / self.main.name, [(-1, 1, self.record(b"minecart"))])
        self.write_records(self.dim / "poi" / self.main.name, [(-1, 2, self.record(b"portal"))])
        (self.region / "c.-1.3.mcc").write_bytes(b"external")
        self.manifest([self.entry(-1, 0, self.record(b"stale"))] +
                      [self.entry(-1, z, raw) for z in range(1, 4)])
        r = prune.run(self.args(True))["regions"][0]
        self.assertEqual(0, r["eligible"])
        self.assertEqual(4, len(r["skipped"]))
        self.assertEqual(whole, self.main.read_bytes())
        self.assertFalse(list(self.backup.iterdir()))

    def test_skip_invalid_and_external_region_entries(self):
        bad, raw = self.record(b"external", 130), self.record(b"normal")
        whole = self.write_records(self.main, [(-1, 0, bad), (-1, 1, raw)])
        self.manifest([self.entry(-1, 1, raw)])
        result = prune.run(self.args(True))["regions"][0]
        self.assertIn("external", result["skipped_region"])
        self.assertEqual(whole, self.main.read_bytes())

    def test_cross_world_invalid_and_snapshot_changed_fail_closed(self):
        raw = self.record(b"fixture")
        whole = self.write_records(self.main, [(-1, 1, raw)])
        self.manifest([self.entry(-1, 1, raw, "home_world")])
        with self.assertRaisesRegex(prune.Refuse, "allowlist"):
            prune.run(self.args(True))
        self.manifest([self.entry(-1, 1, raw)])
        self.level.write_bytes(b"restarted save")
        with self.assertRaisesRegex(prune.Refuse, "fingerprint"):
            prune.run(self.args(True))
        self.assertFalse(self.backup.exists())
        self.assertEqual(whole, self.main.read_bytes())

    def test_missing_snapshot_prevents_apply(self):
        self.manifest([], fingerprint=False)
        with self.assertRaisesRegex(prune.Refuse, "requires"):
            prune.run(self.args(True))


if __name__ == "__main__":
    unittest.main()

