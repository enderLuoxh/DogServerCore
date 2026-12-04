package cn.dogserver.core.chunks;

import java.io.BufferedWriter;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.SQLException;
import java.time.Instant;
import java.util.Map;
import java.util.Properties;
import org.sqlite.JDBC;

/** All methods are called by the single database worker. This index cannot authorize deletion. */
final class ChunkIndex implements AutoCloseable {
    static final long STAY_LIMIT_MS = 600_000L;
    static final long QUIET_AGE_MS = 604_800_000L;
    private static final int REPORT_LIMIT = 5_000;

    record Key(String dimension, int x, int z) {}
    record Change(long generatedAt, long visitedAt, long stayMs, boolean protect) {
        Change merge(Change b) {
            long first = generatedAt == 0 ? b.generatedAt : b.generatedAt == 0
                    ? generatedAt : Math.min(generatedAt, b.generatedAt);
            return new Change(first, Math.max(visitedAt, b.visitedAt),
                    Math.min(STAY_LIMIT_MS, stayMs + b.stayMs), protect || b.protect);
        }
    }
    record Scan(int listed, boolean truncated) {}
    private final Connection db;
    private final Path directory;
    private final boolean priorGap;

    ChunkIndex(Path directory, String identity) throws SQLException, IOException {
        this.directory = directory;
        Files.createDirectories(directory);
        db = new JDBC().connect("jdbc:sqlite:" + directory.resolve("chunks.sqlite").toAbsolutePath(), new Properties());
        try {
            try (var s = db.createStatement()) {
                s.execute("PRAGMA busy_timeout=2000");
                s.execute("PRAGMA journal_mode=WAL");
                s.execute("PRAGMA synchronous=FULL");
                s.execute("CREATE TABLE IF NOT EXISTS epoch (id INTEGER PRIMARY KEY CHECK (id=1), identity TEXT NOT NULL, gap INTEGER NOT NULL, dirty INTEGER NOT NULL)");
                s.execute("CREATE TABLE IF NOT EXISTS chunks (dimension TEXT NOT NULL, x INTEGER NOT NULL, z INTEGER NOT NULL, "
                        + "created INTEGER NOT NULL, visited INTEGER NOT NULL, stay_ms INTEGER NOT NULL, protected INTEGER NOT NULL,"
                        + " PRIMARY KEY (dimension,x,z)) WITHOUT ROWID");
                s.execute("CREATE INDEX IF NOT EXISTS candidates ON chunks(dimension,visited,created,x,z) WHERE protected=0 AND stay_ms<600000");
            }
            try (var insert = db.prepareStatement("INSERT OR IGNORE INTO epoch VALUES(1,?,0,0)")) {
                insert.setString(1, identity);
                insert.executeUpdate();
            }
            try (var s = db.createStatement(); var row = s.executeQuery("SELECT identity,gap,dirty FROM epoch WHERE id=1")) {
                if (!row.next() || !identity.equals(row.getString(1))) throw new SQLException("地图身份与索引档期不符");
                priorGap = row.getInt(2) != 0 || row.getInt(3) != 0;
            }
            try (var update = db.prepareStatement("UPDATE epoch SET gap=?, dirty=1 WHERE id=1")) {
                update.setInt(1, priorGap ? 1 : 0);
                update.executeUpdate(); // durable before callbacks may record anything
            }
        } catch (SQLException | RuntimeException e) {
            try { db.close(); } catch (SQLException close) { e.addSuppressed(close); }
            throw e;
        }
    }

    boolean hasGap() { return priorGap; }

    void flush(Map<Key, Change> changes) throws SQLException {
        if (changes.isEmpty()) return;
        db.setAutoCommit(false);
        try (var add = db.prepareStatement("INSERT OR IGNORE INTO chunks VALUES(?,?,?,?,?,?,?)");
             var update = db.prepareStatement("UPDATE chunks SET visited=MAX(visited,?),"
                     + " stay_ms=MIN(600000,stay_ms+?), protected=MAX(protected,?)"
                     + " WHERE dimension=? AND x=? AND z=? AND protected=0 AND (stay_ms<600000 OR ?=1)")) {
            for (var item : changes.entrySet()) {
                Key k = item.getKey();
                Change c = item.getValue();
                if (c.generatedAt() != 0) {
                    bindKey(add, 1, k);
                    add.setLong(4, c.generatedAt());
                    add.setLong(5, c.generatedAt());
                    add.setInt(6, 0);
                    add.setInt(7, 0);
                    add.addBatch();
                }
                if (c.visitedAt() != 0 || c.protect()) {
                    update.setLong(1, c.visitedAt());
                    update.setLong(2, c.stayMs());
                    update.setInt(3, c.protect() ? 1 : 0);
                    bindKey(update, 4, k);
                    update.setInt(7, c.protect() ? 1 : 0);
                    update.addBatch();
                }
            }
            add.executeBatch(); // UPDATE alone can never insert old chunks
            update.executeBatch();
            db.commit();
        } catch (SQLException e) {
            db.rollback();
            throw e;
        } finally {
            db.setAutoCommit(true);
        }
    }

    private static void bindKey(PreparedStatement query, int index, Key k) throws SQLException {
        query.setString(index, k.dimension());
        query.setInt(index + 1, k.x());
        query.setInt(index + 2, k.z());
    }

    Scan scan(long now, Iterable<String> dimensions) throws SQLException, IOException {
        if (priorGap) throw new SQLException("索引存在未验证的记录断档");
        Path report = directory.resolve("preview.tsv");
        Path temporary = directory.resolve("preview.tsv.tmp");
        int count = 0;
        boolean more = false;
        try (var q = db.prepareStatement("SELECT x,z,created,visited,stay_ms FROM chunks"
                + " WHERE dimension=? AND protected=0 AND stay_ms<600000 AND visited<=? AND created<=?"
                + " ORDER BY visited,created,x,z LIMIT ?");
             BufferedWriter out = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            out.write("# advisory only, never use as a deletion manifest; " + Instant.ofEpochMilli(now) + "\n");
            out.write("dimension\tx\tz\tcreated_ms\tlast_visit_ms\tstay_ms\n");
            for (String dimension : dimensions) {
                q.setString(1, dimension);
                q.setLong(2, now - QUIET_AGE_MS);
                q.setLong(3, now - QUIET_AGE_MS);
                q.setInt(4, REPORT_LIMIT - count + 1);
                try (var row = q.executeQuery()) {
                    while (row.next()) {
                        if (count == REPORT_LIMIT) { more = true; break; }
                        out.write(dimension + "\t" + row.getInt(1) + "\t" + row.getInt(2)
                                + "\t" + row.getLong(3) + "\t" + row.getLong(4) + "\t" + row.getLong(5) + "\n");
                        count++;
                    }
                }
                if (more) break;
            }
            if (more) out.write("# truncated at " + REPORT_LIMIT + "\n");
        }
        Files.move(temporary, report, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        return new Scan(count, more);
    }

    void finish(boolean safe) throws SQLException {
        boolean clean = safe && !priorGap;
        try (var s = db.createStatement()) {
            s.executeUpdate(clean ? "UPDATE epoch SET dirty=0 WHERE id=1"
                    : "UPDATE epoch SET gap=1 WHERE id=1");
            if (!clean) return;
            // The caller keeps the external gap marker until checkpoint and close both succeed.
            s.execute("PRAGMA busy_timeout=750");
            try (var checkpoint = s.executeQuery("PRAGMA wal_checkpoint(TRUNCATE)")) {
                if (checkpoint.next() && checkpoint.getInt(1) == 0
                        && checkpoint.getInt(2) == 0 && checkpoint.getInt(3) == 0) return;
            }
            s.executeUpdate("UPDATE epoch SET gap=1, dirty=1 WHERE id=1");
            throw new SQLException("Chunk index WAL could not be cleanly checkpointed");
        }
    }

    @Override public void close() throws SQLException { db.close(); }
}
