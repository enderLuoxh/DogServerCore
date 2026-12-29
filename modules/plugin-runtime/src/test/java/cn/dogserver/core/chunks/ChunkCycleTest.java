package cn.dogserver.core.chunks;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.*;

final class ChunkCycleTest {
    private static final long NOW = 2_000_000_000_000L;
    private static final long OLD = NOW - ChunkIndex.QUIET_AGE_MS - 1;
    private static final ChunkIndex.Change OLD_ROW = new ChunkIndex.Change(OLD, OLD, 1, false);

    static void run(Path root) throws Exception {
        var clockStart = 42_000_000_000L;
        check(!ChunkCleanup.deadlineReached(clockStart, clockStart + 120_000_000_000L), "old deadline has not elapsed");
        check(!ChunkCleanup.deadlineReached(clockStart, clockStart + 299_999_999_999L), "still running at 300s minus 1ns");
        check(ChunkCleanup.deadlineReached(clockStart, clockStart + 300_000_000_000L), "300s deadline reached");
        check(ChunkCleanup.deadlineReached(clockStart, clockStart + 301_000_000_000L), "stop after deadline");
        System.out.println("PASS maintenance clock threshold: 120s and 300s minus 1ns continue; 300s and 301s stop");
        var handoff = new ChunkCleanup.CompletionHandoff<String>();
        check(!handoff.stopping() && handoff.take() == null, "no queued completion at idle");
        handoff.publish("normal");
        check("normal".equals(handoff.take()) && handoff.take() == null, "normal completion claimed once");
        handoff.stop();
        check(handoff.stopping() && handoff.take() == null, "do not restore while a stopped worker still owns disk");
        check(handoff.cleanServerStop(false, false), "no filesystem handoff is needed before sealing");
        check(!handoff.cleanServerStop(true, false), "server stop without disk outcome must keep the fence");
        handoff.publish("disabled");
        check(handoff.cleanServerStop(true, false), "sealed server stop has an acknowledged disk outcome");
        check(!handoff.cleanServerStop(true, true), "unexpected world load must keep the fence");
        check("disabled".equals(handoff.take()) && handoff.take() == null, "disable can claim an already published worker result without waiting for main scheduler");
        System.out.println("PASS maintenance shutdown completion handoff");
        Files.createDirectories(root);
        var paths = new LinkedHashMap<String, Path>();
        var rows = new HashMap<ChunkIndex.Key, ChunkIndex.Change>();
        byte[] original = RegionPruneTest.fixture();
        for (String name : ChunkMaintenance.dimensions()) {
            Path dir = Files.createDirectories(root.resolve(name).resolve("region"));
            paths.put(name, dir);
            for (int i = 0; i < 525; i++) rows.put(new ChunkIndex.Key(name, i * 32, 0), OLD_ROW);
            Files.write(dir.resolve("r.522.0.mca"), original);
            Files.write(Files.createDirectories(dir.resolveSibling("entities")).resolve("r.522.0.mca"), original);
            Files.write(dir.resolve("r.523.0.mca"), original);
            Files.write(dir.resolve("r.524.0.mca"), original);
            rows.put(new ChunkIndex.Key(name, 524 * 32 + 1, 0), new ChunkIndex.Change(OLD, OLD, 1, true));
        }
        try (var db = new ChunkIndex(root, "synthetic")) {
            db.flush(rows);
            for (String name : paths.keySet())
                db.advanceCleanupCursor(new ChunkIndex.Candidate(new ChunkIndex.Key(name, 32, 0), OLD, OLD));
            ChunkCycle cycle = normal();
            cycle.run(db, NOW, paths);
            check(cycle.complete && cycle.listed == 1575 && cycle.deleted == 6 && cycle.skipped == 1569
                    && cycle.missing == 1566 && cycle.forgotten == 6 && cycle.rounds >= 67, cycle.summary());
            for (var path : paths.values()) {
                check(Arrays.equals(original, Files.readAllBytes(path.resolve("r.522.0.mca"))), "entity preserved");
                var buf = java.nio.ByteBuffer.wrap(Files.readAllBytes(path.resolve("r.524.0.mca")));
                check(buf.getInt(0) == 0 && buf.getInt(4) != 0, "protected neighbor");
            }
            var again = normal();
            again.run(db, NOW, paths);
            check(again.complete && again.deleted == 0 && again.skipped == 1569, again.summary());
            ChunkCycle[] ref = new ChunkCycle[1];
            ref[0] = new ChunkCycle(() -> false, () -> ref[0].skipped >= 8, ChunkCycle.IO_BYTES_PER_DIMENSION);
            ref[0].run(db, NOW, paths);
            check(!ref[0].complete && ref[0].skipped == 8 && ref[0].summary().contains("未统计"), "deadline");
            var cancelled = new ChunkCycle(() -> true, () -> false, ChunkCycle.IO_BYTES_PER_DIMENSION);
            cancelled.run(db, NOW, paths);
            check(!cancelled.complete && cancelled.listed == 0 && cancelled.deleted == 0, "cancel");
            System.out.println("Cycle fixture: " + cycle.summary());
        }
        Path io = Files.createDirectories(root.resolve("io/region"));
        var only = Map.of("one", io);
        try (var db = new ChunkIndex(io.getParent(), "io")) {
            var more = new LinkedHashMap<ChunkIndex.Key, ChunkIndex.Change>();
            for (int i = 0; i < 3; i++) {
                more.put(new ChunkIndex.Key("one", i * 32, 0), OLD_ROW);
                Files.write(io.resolve("r." + i + ".0.mca"), original);
            }
            db.flush(more);
            var low = new ChunkCycle(() -> false, () -> false, 110_000);
            low.run(db, NOW, only);
            check(low.complete && low.deleted == 3 && low.rounds == 4, low.summary());
            db.flush(more);
            Files.write(io.resolve("r.0.0.mca"), new byte[]{1});
            Files.write(io.resolve("r.1.0.mca"), original);
            var bad = normal();
            try {
                bad.run(db, NOW, only);
                throw new AssertionError("disk corruption did not stop");
            } catch (IOException expected) {
                check(bad.failed == 1 && !bad.complete && bad.deleted == 0
                        && Arrays.equals(original, Files.readAllBytes(io.resolve("r.1.0.mca"))), "halt on disk error");
            }
        }
        Path dense = Files.createDirectories(root.resolve("dense/region"));
        Path related = Files.createDirectories(dense.resolveSibling("entities"));
        byte[] records = new byte[515 * 4096];
        var slots = java.nio.ByteBuffer.wrap(records);
        var denseRows = new HashMap<ChunkIndex.Key, ChunkIndex.Change>();
        for (int i = 0; i < 513; i++) {
            slots.putInt(i * 4, ((i + 2) << 8) | 1);
            slots.putInt((i + 2) * 4096, 2);
            records[(i + 2) * 4096 + 4] = 2;
            denseRows.put(new ChunkIndex.Key("dense", i % 32, i / 32), OLD_ROW);
        }
        Files.write(dense.resolve("r.0.0.mca"), records);
        Files.write(related.resolve("r.0.0.mca"), records);
        try (var db = new ChunkIndex(dense.getParent(), "entities")) {
            db.flush(denseRows);
            var protectedOnly = normal();
            protectedOnly.run(db, NOW, Map.of("dense", dense));
            check(protectedOnly.complete && protectedOnly.listed == 513 && protectedOnly.skipped == 513
                    && protectedOnly.deleted == 0 && protectedOnly.forgotten == 0 && protectedOnly.rounds == 3
                    && Arrays.equals(records, Files.readAllBytes(dense.resolve("r.0.0.mca")))
                    && Arrays.equals(records, Files.readAllBytes(related.resolve("r.0.0.mca"))), "513 entity records across pages");
            System.out.println("PASS 513 entity records unchanged across 2 pages, zero deleted");
        }
        Path resume = Files.createDirectories(root.resolve("resume/region"));
        try (var db = new ChunkIndex(resume.getParent(), "resume")) {
            var batch = new HashMap<ChunkIndex.Key, ChunkIndex.Change>();
            for (int i = 0; i < 10; i++) batch.put(new ChunkIndex.Key("resume", i * 32, 0), OLD_ROW);
            db.flush(batch);
            Files.write(resume.resolve("r.8.0.mca"), original);
            var calls = new java.util.concurrent.atomic.AtomicInteger();
            var cancelled = RegionPrune.delete(resume, List.of(new ChunkIndex.Key("resume", 256, 0)),
                    new RegionPrune.Budget(8, ChunkCycle.IO_BYTES_PER_DIMENSION), () -> calls.incrementAndGet() == 2);
            check(cancelled.deferred() && cancelled.attempted().isEmpty()
                    && Arrays.equals(original, Files.readAllBytes(resume.resolve("r.8.0.mca"))), "cancel before replace");
            ChunkCycle[] run = new ChunkCycle[1];
            run[0] = new ChunkCycle(() -> false, () -> run[0].skipped >= 8, ChunkCycle.IO_BYTES_PER_DIMENSION);
            run[0].run(db, NOW, Map.of("resume", resume));
            check(db.candidates(NOW, "resume").getFirst().key().x() == 256, "checkpoint resumes next region");
            var resumed = normal();
            resumed.run(db, NOW, Map.of("resume", resume));
            check(resumed.complete && resumed.listed == 10 && resumed.deleted == 1 && resumed.skipped == 9,
                    "resume and wrap only once");
            System.out.println("PASS checkpoint after 8 files, resume on ninth, cancel before atomic replace");
        }
        var seen = new HashSet<String>();
        var problems = ChunkCleanup.restore(paths, (name, path) -> {
            check(seen.add(name), "duplicate reload");
            if (seen.size() == 1) throw new IllegalStateException("simulated loader failure");
            return seen.size() == 3;
        });
        check(seen.size() == 3 && problems.size() == 2, "continue after throw and identity mismatch");
        check(ChunkCleanup.restore(paths, (name, path) -> true).isEmpty(), "clean recovery");
        System.out.println("PASS cycle, wrap, all skipped, deadline, cancel, I/O deferral, disk fault, reload");
    }

    private static ChunkCycle normal() {
        long start = System.nanoTime();
        return new ChunkCycle(() -> false, () -> System.nanoTime() - start > 30_000_000_000L,
                ChunkCycle.IO_BYTES_PER_DIMENSION);
    }

    private static void check(boolean ok, String detail) {
        if (!ok) throw new AssertionError(detail);
    }
}
