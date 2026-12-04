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
            var report = db.scan(now, List.of(WORLD));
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
        fenceRegression();
        startupProtectionRegression(now, old);
        System.out.println("Chunk index regression OK");
    }

    private static void fenceRegression() throws Exception {
        var directory = Files.createTempDirectory("dogcore-chunk-fence-test");
        new TrackingFence(directory).recordDisabledRun();
        check(!Files.exists(directory.resolve("gap.flag")), "no DB means first enable is allowed");
        var fence = new TrackingFence(directory);
        fence.begin();
        try {
            new TrackingFence(directory).begin();
            throw new AssertionError("competing or crashed session accepted");
        } catch (java.nio.file.FileAlreadyExistsException expected) {}
        Files.writeString(directory.resolve("preview.tsv"), "test");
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

    private static void check(boolean value, String context) {
        if (!value) throw new AssertionError(context);
    }
}
