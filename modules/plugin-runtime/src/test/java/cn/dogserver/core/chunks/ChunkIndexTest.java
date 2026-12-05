package cn.dogserver.core.chunks;

import java.nio.file.Files;
import java.util.List;
import java.util.Map;

public final class ChunkIndexTest {
    private static final String WORLD = "survival_world";
    public static void main(String[] args) throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-index-test");
        long now = 2_000_000_000_000L;
        long old = now - ChunkIndex.QUIET_AGE_MS - 1;
        try (var db = new ChunkIndex(directory, "test-world-ids")) {
            var untouched = new ChunkIndex.Key(WORLD, -1, -2);
            var edited = new ChunkIndex.Key(WORLD, 11, 0);
            var tenMinutes = new ChunkIndex.Key(WORLD, 12, 0);
            var recentlyVisited = new ChunkIndex.Key(WORLD, 13, 0);
            var oldUntracked = new ChunkIndex.Key(WORLD, 14, 0);
            var newChunk = new ChunkIndex.Key(WORLD, 15, 0);
            db.flush(Map.of(untouched, new ChunkIndex.Change(old, old, 599_999, false),
                edited, new ChunkIndex.Change(old, old, 1, false).merge(new ChunkIndex.Change(0, 0, 0, true)),
                tenMinutes, new ChunkIndex.Change(old, old, 595_000, false),
                recentlyVisited, new ChunkIndex.Change(old, now, 1, false),
                oldUntracked, new ChunkIndex.Change(0, old, 1, false),
                newChunk, new ChunkIndex.Change(now, now, 0, false)));
            db.flush(Map.of(tenMinutes, new ChunkIndex.Change(0, old, 5_000, false),
                edited, new ChunkIndex.Change(0, old, 1, false)));
            var events = new java.util.ArrayList<String>();
            String nether = "survival_world_nether";
            var report = db.scan(now, List.of(WORLD, nether), new ChunkIndex.ScanProgress() {
                @Override public void started(String dimension) { events.add(dimension + ":start"); }

                @Override public void completed(String dimension, int listed, boolean truncated) {
                    events.add(dimension + ":" + listed + ":" + truncated);
                }
            });
            check(events.equals(List.of(WORLD + ":start", WORLD + ":1:false",
                    nether + ":start", nether + ":0:false")), "progress includes empty dimensions in order");
            check(report.listed() == 1 && !report.truncated(), "only untouched below 10 minutes and old enough");
            check(Files.readString(directory.resolve("preview.tsv")).contains(WORLD + "\t-1\t-2"), "negative coordinates");
            db.finish(true);
        }
        try (var db = new ChunkIndex(directory, "test-world-ids")) {
            check(!db.hasGap(), "successful shutdown persists");
            // Omit finish to simulate an interrupted session.
        }
        try (var db = new ChunkIndex(directory, "test-world-ids")) {
            check(db.hasGap(), "unclean prior session blocks candidates");
            try {
                db.scan(now, List.of(WORLD));
                throw new AssertionError("gap scan was not blocked");
            } catch (java.sql.SQLException expected) {}
        }
        try (var ignored = new ChunkIndex(directory, "different-world-ids")) {
            throw new AssertionError("changed worlds were accepted");
        } catch (java.sql.SQLException expected) {}
        cleanupPagingRegression(now, old);
        permanentProtectionRegression(now, old);
        fenceRegression();
        startupProtectionRegression(now, old);
        snapshotRestoreRegression(now, old);
        busyCheckpointRegression(old);
        System.out.println("Chunk index regression OK");
    }

    private static void cleanupPagingRegression(long now, long old) throws Exception {
        var directory = Files.createTempDirectory("dogcore-cleanup-paging");
        String nether = "survival_world_nether";
        try (var db = new ChunkIndex(directory, "same-worlds")) {
            var rows = new java.util.HashMap<ChunkIndex.Key, ChunkIndex.Change>();
            for (int x = 0; x < ChunkIndex.DELETE_PAGE + 1; x++)
                rows.put(new ChunkIndex.Key(WORLD, x, 0), new ChunkIndex.Change(old, old, 1, false));
            rows.put(new ChunkIndex.Key(nether, 7, 0), new ChunkIndex.Change(old, old, 1, false));
            db.flush(rows);
            var head = db.candidates(now, WORLD);
            check(head.size() == ChunkIndex.DELETE_PAGE && db.candidates(now, nether).size() == 1,
                    "overworld backlog cannot block nether");
            db.advanceCleanupCursor(head.getLast()); // attempts failed; no rows forgotten
            db.finish(true);
        }
        try (var db = new ChunkIndex(directory, "same-worlds")) {
            var tail = db.candidates(now, WORLD);
            check(tail.size() == 1 && tail.getFirst().key().x() == ChunkIndex.DELETE_PAGE,
                    "failed head does not starve later eligible rows, even after restart");
            db.advanceCleanupCursor(tail.getFirst());
            check(db.candidates(now, WORLD).getFirst().key().x() == 0, "cursor wraps to retry older failures");
            db.finish(true);
        }
    }

    private static void permanentProtectionRegression(long now, long old) throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-permanent-test");
        var dimensions = List.of(WORLD, "survival_world_nether", "survival_world_the_end");
        try (var db = new ChunkIndex(directory, "three-world-ids")) {
            for (String dimension : dimensions) {
                var key = new ChunkIndex.Key(dimension, 0, 0);
                db.flush(Map.of(key, new ChunkIndex.Change(old, old, ChunkIndex.STAY_LIMIT_MS, false)));
                db.flush(Map.of(key, new ChunkIndex.Change(0, 0, 0, true)));
                db.flush(Map.of(key, new ChunkIndex.Change(0, now, 1, false)));
            }
            try (var conn = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("chunks.sqlite"));
                 var statement = conn.createStatement();
                 var rows = statement.executeQuery("SELECT COUNT(*) FROM chunks WHERE protected=1 AND stay_ms=600000")) {
                check(rows.next() && rows.getInt(1) == 3, "permanent protection also persists above stay limit in all dimensions");
            }
            db.finish(true);
        }
        try (var db = new ChunkIndex(directory, "three-world-ids")) {
            check(db.scan(now + ChunkIndex.QUIET_AGE_MS + 1, dimensions).listed() == 0,
                    "protection survives restart and a further seven days");
            db.finish(true);
        }
    }
    private static void fenceRegression() throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-fence-test").resolve("index");
        new TrackingFence(directory).recordDisabledRun();
        check(!Files.exists(directory.resolve("gap.flag")), "no DB means first enable is allowed");
        var fence = new TrackingFence(directory);
        fence.begin();
        try {
            new TrackingFence(directory).begin();
            throw new AssertionError("competing or crashed session accepted");
        } catch (java.nio.file.FileAlreadyExistsException expected) {}
        Files.writeString(directory.resolve("preview.tsv"), "test");
        try (var db = new ChunkIndex(directory, "test-world-ids")) { db.finish(true); }
        fence.finish();
        check(!Files.exists(directory.resolve("preview.tsv")), "clean close invalidates report");
        new TrackingFence(directory).begin(); // simulated startup error before SQLite opens
        try {
            new TrackingFence(directory).begin();
            throw new AssertionError("startup error did not persist");
        } catch (java.nio.file.FileAlreadyExistsException expected) {}
        var disabled = Files.createTempDirectory("dogcore-chunk-disabled-test");
        try (var db = new ChunkIndex(disabled, "test-world-ids")) {
            db.finish(true);
        }
        new TrackingFence(disabled).recordDisabledRun();
        try {
            new TrackingFence(disabled).begin();
            throw new AssertionError("disabled run did not invalidate older candidates");
        } catch (java.nio.file.FileAlreadyExistsException expected) {}
    }

    private static void startupProtectionRegression(long now, long old) throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-startup-test");
        var indexed = new ChunkIndex.Key(WORLD, 31, 32);
        var unindexed = new ChunkIndex.Key(WORLD, 33, 34);
        try (var db = new ChunkIndex(directory, "test-world-ids")) {
            db.flush(Map.of(indexed, new ChunkIndex.Change(old, old, 1, false)));
            db.finish(true);
        }
        try (var db = new ChunkIndex(directory, "test-world-ids")) {
            var bufferedProtection = new ChunkIndex.Change(0, 0, 0, true);
            db.flush(Map.of(indexed, bufferedProtection, unindexed, bufferedProtection));
            check(db.scan(now, List.of(WORLD)).listed() == 0, "startup touches protect existing indexed chunks");
            try (var conn = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("chunks.sqlite"));
                 var st = conn.createStatement(); var rows = st.executeQuery("SELECT COUNT(*) FROM chunks")) {
                check(rows.next() && rows.getInt(1) == 1, "startup touches do not enroll historic chunks");
            }
            db.finish(true);
        }
    }

    private static void snapshotRestoreRegression(long now, long old) throws Exception {
        var source = Files.createTempDirectory("dogcore-chunk-snapshot-source");
        var target = Files.createTempDirectory("dogcore-chunk-snapshot-restore");
        var k = new ChunkIndex.Key(WORLD, -25, 72);
        try (var db = new ChunkIndex(source, "three-world-ids")) {
            db.flush(Map.of(k, new ChunkIndex.Change(old, old, 12, false)));
            db.finish(true);
            Files.copy(source.resolve("chunks.sqlite"), target.resolve("chunks.sqlite"));
        }
        try (var restored = new ChunkIndex(target, "three-world-ids")) {
            check(!restored.hasGap(), "checkpoint preserved the clean epoch in the copy");
            check(restored.scan(now, List.of(WORLD)).listed() == 1, "checkpoint preserved candidate data");
            restored.finish(true);
        }
        try (var ignored = new ChunkIndex(target, "other-world-ids")) {
            throw new AssertionError("copy accepted a different world identity");
        } catch (java.sql.SQLException expected) {}
    }

    private static void busyCheckpointRegression(long old) throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-snapshot-busy").resolve("index");
        var fence = new TrackingFence(directory);
        fence.begin();
        try (var db = new ChunkIndex(directory, "three-world-ids");
             var reader = java.sql.DriverManager.getConnection("jdbc:sqlite:" + directory.resolve("chunks.sqlite"))) {
            reader.setAutoCommit(false);
            try (var statement = reader.createStatement(); var held = statement.executeQuery("SELECT dirty FROM epoch")) {
                check(held.next(), "reader holds a consistent transaction");
                var k = new ChunkIndex.Key(WORLD, 1, 2);
                db.flush(Map.of(k, new ChunkIndex.Change(old, old, 12, false)));
                try {
                    db.finish(true);
                    throw new AssertionError("blocked checkpoint was treated as a clean exit");
                } catch (java.sql.SQLException expected) {
                    check(expected.getMessage().contains("checkpointed"), "failure is checkpoint-related");
                }
            }
            reader.rollback();
        }
        check(Files.exists(directory.resolve("gap.flag")), "failed checkpoint retained the external marker");
        try (var db = new ChunkIndex(directory, "three-world-ids")) {
            check(db.hasGap(), "failed checkpoint persisted the database gap");
        }
    }

    private static void check(boolean value, String context) {
        if (!value) throw new AssertionError(context);
    }
}
