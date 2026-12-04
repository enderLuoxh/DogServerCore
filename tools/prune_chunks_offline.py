#!/usr/bin/env python3
"""Conservative, OFFLINE Paper 26.3 Anvil compactor for DogCore-approved chunks.

The SHA-256 in the manifest is an additional stale-plan guard, not proof that a
chunk is disposable. A trusted tracker must make that decision independently.
Never operate on a live server, a shared/world-symlink layout, or an unverified
manifest. Intended for a local Linux filesystem with working POSIX file locks.
"""
import argparse
import contextlib
import fcntl
import hashlib
import json
import os
from pathlib import Path
import stat
import sys
import tempfile

SECTOR = 4096
HEADER = 2 * SECTOR
REGION_LIMIT = 32 * 1024 * 1024
MAX_CANDIDATES = 4096
WORLD_NAMES = frozenset(("survival_world", "survival_world_nether", "survival_world_the_end"))
HEX = frozenset("0123456789abcdef")


class Refuse(ValueError):
    pass


def digest(blob):
    return hashlib.sha256(blob).hexdigest()


def regular(path):
    st = path.lstat()
    if not stat.S_ISREG(st.st_mode) or st.st_nlink != 1:
        raise Refuse(f"not a private regular file: {path}")
    return st


def directory(path):
    if path.resolve(strict=True) != path or not path.is_dir():
        raise Refuse(f"unexpected directory or symlink: {path}")
    return path


def optional(path):
    # lexists distinguishes an absent path from a dangling symlink.
    try:
        path.lstat()
        return True
    except FileNotFoundError:
        return False


def sha256_string(value):
    return type(value) is str and len(value) == 64 and set(value) <= HEX


def checked_manifest(path, apply=False):
    def unique(pairs):
        out = {}
        for name, obj in pairs:
            if name in out:
                raise Refuse(f"duplicate manifest member: {name}")
            out[name] = obj
        return out

    if regular(path).st_size > 1024 * 1024:
        raise Refuse("manifest exceeds 1 MiB")
    data = json.loads(path.read_text(encoding="utf-8"), object_pairs_hook=unique)
    if type(data) is not dict or not {"version", "chunks"} <= set(data) <= {"version", "chunks", "level_dat_sha256"} or type(data["version"]) is not int or data["version"] != 1:
        raise Refuse("expected version 1 manifest")
    snapshot = data.get("level_dat_sha256")
    if (apply or "level_dat_sha256" in data) and not sha256_string(snapshot):
        raise Refuse("apply requires the finalized offline level.dat SHA-256")
    if type(data["chunks"]) is not list or len(data["chunks"]) > MAX_CANDIDATES:
        raise Refuse(f"max {MAX_CANDIDATES} selected chunks per run")
    grouped = {}
    for entry in data["chunks"]:
        if type(entry) is not dict or set(entry) != {"world", "x", "z", "sha256"}:
            raise Refuse("malformed chunk entry")
        world, x, z, fingerprint = (entry[k] for k in ("world", "x", "z", "sha256"))
        if type(world) is not str or world not in WORLD_NAMES:
            raise Refuse("world not on exact allowlist")
        if any(type(v) is not int or not (-1875000 <= v < 1875000) for v in (x, z)):
            raise Refuse("invalid chunk coordinates")
        if not sha256_string(fingerprint):
            raise Refuse("expected lowercase SHA-256")
        slot = (x & 31) + 32 * (z & 31)
        slots = grouped.setdefault((world, x >> 5, z >> 5), {})
        if slot in slots:
            raise Refuse("duplicate chunk entry")
        slots[slot] = (x, z, fingerprint)
    return grouped, snapshot


@contextlib.contextmanager
def stopped_world(lock):
    regular(lock)
    fd = os.open(lock, os.O_RDWR | os.O_NOFOLLOW | os.O_CLOEXEC)
    try:
        # Minecraft/Paper's Java FileChannel.tryLock uses a POSIX record lock on
        # Linux (not BSD flock); hold the matching exclusive lock through writes.
        try:
            fcntl.lockf(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
        except BlockingIOError as exc:
            raise Refuse("Paper holds session.lock. Stop the server before pruning.") from exc
        first = os.fstat(fd)
        now = regular(lock)
        if (first.st_dev, first.st_ino) != (now.st_dev, now.st_ino):
            raise Refuse("session.lock changed underneath the offline tool")
        yield
    finally:
        os.close(fd)


def read_region(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW | os.O_CLOEXEC | os.O_NONBLOCK)
    with os.fdopen(fd, "rb") as stream:
        attrs = os.fstat(stream.fileno())
        size = attrs.st_size
        if not stat.S_ISREG(attrs.st_mode) or attrs.st_nlink != 1:
            raise Refuse(f"unsafe file type: {path}")
        if size < HEADER or size > REGION_LIMIT or size % SECTOR:
            raise Refuse(f"invalid or over-size region: {path}")
        buf = stream.read()
        if len(buf) != size:
            raise Refuse(f"region changed while reading: {path}")
    occupied = {0, 1}
    records = {}
    for slot in range(1024):
        offset = 4 * slot
        location = int.from_bytes(buf[offset:offset + 4], "big")
        start, count = location >> 8, location & 255
        if not location:
            continue
        if start < 2 or not count or start + count > size // SECTOR:
            raise Refuse(f"invalid sector allocation: {path} slot {slot}")
        allocated = set(range(start, start + count))
        if allocated & occupied:
            raise Refuse(f"overlapping sectors: {path} slot {slot}")
        occupied.update(allocated)
        byte_start = start * SECTOR
        length = int.from_bytes(buf[byte_start:byte_start + 4], "big")
        if length < 1 or 4 + length > count * SECTOR:
            raise Refuse(f"invalid record length: {path} slot {slot}")
        mode = buf[byte_start + 4]
        # Unknown/sidecar-backed records are left alone: refuse the whole file.
        if mode not in (1, 2, 3, 4):
            raise Refuse(f"external or unknown record encoding: {path} slot {slot}")
        records[slot] = memoryview(buf)[byte_start:byte_start + 4 + length]
    return buf, records, stat.S_IMODE(attrs.st_mode)


def compact(buf, records, drop):
    head = bytearray(HEADER)
    payload = bytearray()
    for slot in sorted(records.keys() - drop):
        raw = records[slot]
        count = (len(raw) + SECTOR - 1) // SECTOR
        block = 2 + len(payload) // SECTOR
        if not 1 <= count <= 255 or block >= (1 << 24):
            raise Refuse("record no longer fits in an Anvil sector header")
        offset = 4 * slot
        head[offset:offset + 4] = ((block << 8) + count).to_bytes(4, "big")
        head[SECTOR + offset:SECTOR + offset + 4] = buf[SECTOR + offset:SECTOR + offset + 4]
        payload.extend(raw)
        payload.extend(bytes(count * SECTOR - len(raw)))
    return head + payload


def assess(dimensions, world, rx, rz, slots):
    dim = directory(dimensions / world)
    fname = f"r.{rx}.{rz}.mca"
    region_folder = directory(dim / "region")
    primary = region_folder / fname
    if not optional(primary):
        raise Refuse("primary region file absent")
    original, records, mode = read_region(primary)
    siblings = [region_folder]
    blockers = set()
    for kind in ("entities", "poi"):
        folder = dim / kind
        if not optional(folder):
            continue
        siblings.append(directory(folder))
        sibling = folder / fname
        if optional(sibling):
            blockers.update(read_region(sibling)[1])
    reason = {}
    dropping = set()
    for slot, (x, z, fingerprint) in slots.items():
        if slot not in records:
            message = "absent on disk"
        elif digest(records[slot]) != fingerprint:
            message = "stale plan: primary record SHA-256 mismatch"
        elif slot in blockers:
            message = "entities or POI record present"
        elif any(optional(folder / f"c.{x}.{z}.mcc") for folder in siblings):
            message = "external chunk sidecar present"
        else:
            dropping.add(slot)
            continue
        reason[f"{x},{z}"] = message
    return primary, original, records, mode, dropping, reason


def sync_directory(path):
    fd = os.open(path, os.O_RDONLY | os.O_DIRECTORY | os.O_NOFOLLOW | os.O_CLOEXEC)
    try:
        os.fsync(fd)
    finally:
        os.close(fd)


def save_new(path, content, mode):
    # Exclusive creation, then persist both file data and directory entry.
    fd = os.open(path, os.O_CREAT | os.O_EXCL | os.O_WRONLY | os.O_NOFOLLOW | os.O_CLOEXEC, mode)
    with os.fdopen(fd, "wb") as out:
        os.fchmod(out.fileno(), mode)
        out.write(content)
        out.flush()
        os.fsync(out.fileno())
    sync_directory(path.parent)


def stage_region(primary, content, mode, group):
    fd, name = tempfile.mkstemp(prefix=".dogcore-prune-" + primary.name + "-", dir=primary.parent)
    path = Path(name)
    try:
        with os.fdopen(fd, "wb") as out:
            if os.fstat(out.fileno()).st_gid != group:
                os.fchown(out.fileno(), -1, group)
            os.fchmod(out.fileno(), mode)
            out.write(content)
            out.flush()
            os.fsync(out.fileno())
        return path
    except BaseException:
        path.unlink(missing_ok=True)
        raise


def apply_region(primary, old, new, mode, backup_dir, world):
    # Each region is its own atomic transaction. Do not replace terrain until
    # the full original, plus journal hashes, are durable in the backup folder.
    attrs = regular(primary)
    if attrs.st_uid != os.geteuid():
        raise Refuse("run apply as the Minecraft service file owner, not a different user")
    label = f"{world}.{primary.name}"
    original = backup_dir / (label + ".original")
    oldsha, newsha = digest(old), digest(new)
    save_new(original, old, 0o600)
    if digest(original.read_bytes()) != oldsha:
        raise Refuse(f"backup verification failed: {original.name}")
    plan = {"world": world, "file": primary.name, "original": original.name,
            "old_sha256": oldsha, "new_sha256": newsha, "original_mode": mode}
    save_new(backup_dir / (label + ".prepared.json"), json.dumps(plan, sort_keys=True).encode() + b"\n", 0o600)
    staged = stage_region(primary, new, mode, attrs.st_gid)
    try:
        present = regular(primary)
        if ((present.st_dev, present.st_ino, present.st_gid, stat.S_IMODE(present.st_mode))
                != (attrs.st_dev, attrs.st_ino, attrs.st_gid, mode)
                or digest(read_region(primary)[0]) != oldsha):
            raise Refuse(f"source changed before replacement: {label}")
        os.replace(staged, primary)
        sync_directory(primary.parent)
    finally:
        staged.unlink(missing_ok=True)
    save_new(backup_dir / (label + ".applied"), b"1\n", 0o600)


def run(args):
    if not sys.platform.startswith("linux"):
        raise Refuse("offline tool requires Linux; it cannot verify the Paper session lock on this platform")
    if args.apply != bool(args.backup_dir):
        raise Refuse("--apply and --backup-dir must be supplied together")
    root = Path(os.path.abspath(args.server_root))
    directory(root)
    save_root = directory(root / "home_world")
    dimensions = directory(save_root / "dimensions" / "minecraft")
    grouped, snapshot = checked_manifest(Path(os.path.abspath(args.manifest)), args.apply)
    backup = Path(os.path.abspath(args.backup_dir)) if args.backup_dir else None
    results = []
    with stopped_world(save_root / "session.lock"):
        if snapshot is not None:
            level_dat = save_root / "level.dat"
            if regular(level_dat).st_size > 16 * 1024 * 1024 or digest(level_dat.read_bytes()) != snapshot:
                raise Refuse("save fingerprint mismatch: offline level.dat changed")
        if backup:
            if backup.is_relative_to(save_root) or backup == root:
                raise Refuse("backup directory must not be inside the world save")
            directory(backup.parent)
            backup.mkdir(mode=0o700)  # Existing backups must not be overwritten.
            sync_directory(backup.parent)
        for (world, rx, rz), slots in sorted(grouped.items()):
            try:
                path, old, records, mode, drop, reasons = assess(dimensions, world, rx, rz, slots)
                new_bytes = HEADER + sum(((len(raw) + SECTOR - 1) // SECTOR) * SECTOR
                  for slot, raw in records.items() if slot not in drop) if drop else len(old)
            except (FileNotFoundError, Refuse) as ex:
                results.append({"world": world, "rx": rx, "rz": rz, "checked": len(slots),
                                "skipped_region": str(ex), "eligible": 0, "reclaim_bytes": 0})
                continue
            if drop and backup:
                apply_region(path, old, compact(old, records, drop), mode, backup, world)
            results.append({"world": world, "rx": rx, "rz": rz, "checked": len(slots),
                            "skipped": reasons, "eligible": len(drop),
                            "reclaim_bytes": max(0, len(old) - new_bytes)})
    eligible = sum(row["eligible"] for row in results)
    return {"mode": "apply" if args.apply else "report", "eligible_chunks": eligible,
            "applied_chunks": eligible if args.apply else 0, "regions": results}


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("server_root")
    parser.add_argument("manifest")
    parser.add_argument("--apply", action="store_true")
    parser.add_argument("--backup-dir")
    args = parser.parse_args()
    try:
        print(json.dumps(run(args), ensure_ascii=False))
    except (Refuse, OSError, ValueError) as exc:
        print(f"Pruner stopped: {exc}. If applying, inspect the fresh backup journal before retrying.", file=sys.stderr)
        return 2
    return 0


if __name__ == "__main__":
    sys.exit(main())

