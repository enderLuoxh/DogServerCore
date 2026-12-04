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
        System.out.println("Chunk index regression OK");
    }

    private static void check(boolean value, String context) {
        if (!value) throw new AssertionError(context);
    }
}
