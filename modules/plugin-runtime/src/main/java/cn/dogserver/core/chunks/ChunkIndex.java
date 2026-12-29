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
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import org.sqlite.JDBC;
import org.sqlite.SQLiteConfig;
import org.sqlite.SQLiteOpenMode;

/**
 * All methods are called by the single database worker.
 *
 * <p>{@link #scan} and {@link #candidates} share one predicate; only {@code candidates} may feed a
 * deletion, and only after the target dimensions have been unloaded and the query was repeated.</p>
 */
final class ChunkIndex implements AutoCloseable {
    static final long STAY_LIMIT_MS = 600_000L;
    static final long QUIET_AGE_MS = 604_800_000L;
    static final int REPORT_LIMIT = 5_000;
    static final int DELETE_PAGE = 512; // per dimension per page
    private static final String CANDIDATE_PREDICATE =
            " WHERE dimension=? AND protected=0 AND stay_ms<600000 AND visited<=? AND created<=?";

    record Key(String dimension, int x, int z) {}
    record Candidate(Key key, long visited, long created) {}
    record Change(long generatedAt, long visitedAt, long stayMs, boolean protect) {
        Change merge(Change b) {
            long first = generatedAt == 0 ? b.generatedAt : b.generatedAt == 0
                    ? generatedAt : Math.min(generatedAt, b.generatedAt);
            return new Change(first, Math.max(visitedAt, b.visitedAt),
                    Math.min(STAY_LIMIT_MS, stayMs + b.stayMs), protect || b.protect);
        }
    }
    record Scan(int listed, boolean truncated) {}
    interface ScanProgress {
        void started(String dimension);
        void completed(String dimension, int listed, boolean truncated);
    }
    private final Connection db;
    private final Path directory;
    private final boolean priorGap;

    ChunkIndex(Path directory, String identity) throws SQLException, IOException {
        this.directory = directory;
        Files.createDirectories(directory);
        TrackingFence.requireIndexIfInitialized(directory);
        Path database = directory.resolve("chunks.sqlite");
        boolean existing = Files.exists(database);
        if (existing && (!Files.isRegularFile(database) || Files.size(database) == 0)) {
            throw new SQLException("Existing chunk database is empty or invalid; refusing to recreate it");
        }
        var config = new SQLiteConfig();
        if (existing) config.resetOpenMode(SQLiteOpenMode.CREATE); // never recreate an existing file lost during open
        db = new JDBC().connect("jdbc:sqlite:" + database.toAbsolutePath(), config.toProperties());
        try {
            try (var s = db.createStatement()) {
                s.execute("PRAGMA busy_timeout=2000");
                if (existing) {
                    // A missing table/epoch is lost history, never an invitation to repair an index.
                    try (var check = s.executeQuery("PRAGMA quick_check")) {
                        if (!check.next() || !"ok".equals(check.getString(1)) || check.next()) {
                            throw new SQLException("Chunk database integrity check failed");
                        }
                    }
                    try (var columns = s.executeQuery("SELECT dimension,x,z,created,visited,stay_ms,protected FROM chunks LIMIT 0")) {
                        // Preparing the query validates all persisted tracking columns without repairing schema.
                    }
                    try (var count = s.executeQuery("SELECT COUNT(*) FROM epoch")) {
                        if (!count.next() || count.getInt(1) != 1) throw new SQLException("Chunk tracking epoch is missing or invalid");
                    }
                }
                try (var mode = s.executeQuery("PRAGMA journal_mode=WAL")) {
                    if (!mode.next() || !"wal".equalsIgnoreCase(mode.getString(1))) throw new SQLException("Chunk database requires WAL mode");
                }
                s.execute("PRAGMA synchronous=FULL");
                if (!existing) {
                    s.execute("CREATE TABLE epoch (id INTEGER PRIMARY KEY CHECK (id=1), identity TEXT NOT NULL, gap INTEGER NOT NULL, dirty INTEGER NOT NULL)");
                    s.execute("CREATE TABLE chunks (dimension TEXT NOT NULL, x INTEGER NOT NULL, z INTEGER NOT NULL, "
                            + "created INTEGER NOT NULL, visited INTEGER NOT NULL, stay_ms INTEGER NOT NULL, protected INTEGER NOT NULL,"
                            + " PRIMARY KEY (dimension,x,z)) WITHOUT ROWID");
                    s.execute("CREATE INDEX candidates ON chunks(dimension,visited,created,x,z) WHERE protected=0 AND stay_ms<600000");
                }
            }
            if (!existing) {
                try (var insert = db.prepareStatement("INSERT INTO epoch VALUES(1,?,0,0)")) {
                    insert.setString(1, identity);
                    insert.executeUpdate();
                }
            }
            try (var s = db.createStatement(); var row = s.executeQuery("SELECT identity,gap,dirty FROM epoch WHERE id=1")) {
                if (!row.next() || !identity.equals(row.getString(1))) throw new SQLException("地图身份与索引档期不符");
                priorGap = row.getInt(2) != 0 || row.getInt(3) != 0;
            }
            try (var update = db.prepareStatement("UPDATE epoch SET gap=?, dirty=1 WHERE id=1")) {
                update.setInt(1, priorGap ? 1 : 0);
                update.executeUpdate(); // durable before callbacks may record anything
            }
            // Progress is advisory only; the protection tables above must already be valid.
            try (var statement = db.createStatement()) {
                statement.execute("CREATE TABLE IF NOT EXISTS cleanup_cursor "
                        + "(dimension TEXT PRIMARY KEY, visited INTEGER NOT NULL, created INTEGER NOT NULL,"
                        + " x INTEGER NOT NULL, z INTEGER NOT NULL) WITHOUT ROWID");
            }
            TrackingFence.rememberIndex(directory);
        } catch (SQLException | IOException | RuntimeException e) {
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
        return scan(now, dimensions, null);
    }

    Scan scan(long now, Iterable<String> dimensions, ScanProgress progress) throws SQLException, IOException {
        if (priorGap) throw new SQLException("索引存在未验证的记录断档");
        Path report = directory.resolve("preview.tsv");
        Path temporary = directory.resolve("preview.tsv.tmp");
        int count = 0;
        boolean more = false;
        try (var q = db.prepareStatement("SELECT x,z,created,visited,stay_ms FROM chunks"
                + CANDIDATE_PREDICATE + " ORDER BY visited,created,x,z LIMIT ?");
             BufferedWriter out = Files.newBufferedWriter(temporary, StandardCharsets.UTF_8)) {
            out.write("# advisory only, never use as a deletion manifest; " + Instant.ofEpochMilli(now) + "\n");
            out.write("dimension\tx\tz\tcreated_ms\tlast_visit_ms\tstay_ms\n");
            for (String dimension : dimensions) {
                if (progress != null) progress.started(dimension);
                int before = count;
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
                if (progress != null) progress.completed(dimension, count - before, more);
                if (more) break;
            }
            if (more) out.write("# truncated at " + REPORT_LIMIT + "\n");
        }
        Files.move(temporary, report, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        return new Scan(count, more);
    }

    /**
     * The same rows {@link #scan} reports, as keys, capped at {@link #DELETE_PAGE}.
     *
     * <p>Callers must run this again after the dimensions were unloaded; a result taken while the
     * worlds were still loaded is only a preview and must not feed a deletion.</p>
     */
    List<Candidate> candidates(long now, String dimension) throws SQLException {
        return cycle(now, dimension).next();
    }

    Cycle cycle(long now, String dimension) throws SQLException {
        if (priorGap) throw new SQLException("Tracking has an unverified gap");
        Candidate cursor = null;
        try (var q = db.prepareStatement("SELECT visited,created,x,z FROM cleanup_cursor WHERE dimension=?")) {
            q.setString(1, dimension);
            try (var row = q.executeQuery()) {
                if (row.next()) cursor = new Candidate(new Key(dimension, row.getInt(3), row.getInt(4)),
                        row.getLong(1), row.getLong(2));
            }
        }
        return new Cycle(now, dimension, cursor);
    }

    // Single index worker, fixed eligibility time, unloaded worlds. The persisted cursor
    // may advance while scanning; the original split point must never move with it.
    final class Cycle {
        private final long now;
        private final String dimension;
        private final Candidate pivot;
        private Candidate after;
        private boolean wrapped, done;

        Cycle(long now, String dimension, Candidate pivot) {
            this.now = now;
            this.dimension = dimension;
            this.pivot = after = pivot;
        }

        List<Candidate> next() throws SQLException {
            if (done) return List.of();
            var rows = page(now, dimension, after, wrapped ? pivot : null);
            if (rows.isEmpty() && pivot != null && !wrapped) {
                wrapped = true;
                rows = page(now, dimension, null, pivot);
            }
            if (rows.isEmpty()) done = true;
            else after = rows.getLast();
            return rows;
        }
    }

    private List<Candidate> page(long now, String dimension, Candidate cursor, Candidate through) throws SQLException {
        var found = new ArrayList<Candidate>();
        try (var q = db.prepareStatement("SELECT x,z,visited,created FROM chunks" + CANDIDATE_PREDICATE
                + (through == null ? "" : " AND (visited,created,x,z)<=(?,?,?,?)")
                + (cursor == null ? "" : " AND (visited,created,x,z)>(?,?,?,?)")
                + " ORDER BY visited,created,x,z LIMIT ?")) {
            q.setString(1, dimension);
            q.setLong(2, now - QUIET_AGE_MS);
            q.setLong(3, now - QUIET_AGE_MS);
            int param = 4;
            for (Candidate bound : new Candidate[]{through, cursor}) {
                if (bound == null) continue;
                q.setLong(param++, bound.visited());
                q.setLong(param++, bound.created());
                q.setInt(param++, bound.key().x());
                q.setInt(param++, bound.key().z());
            }
            q.setInt(param, DELETE_PAGE);
            try (var row = q.executeQuery()) {
                while (row.next()) found.add(new Candidate(new Key(dimension, row.getInt(1), row.getInt(2)),
                        row.getLong(3), row.getLong(4)));
            }
        }
        return found;
    }

    void advanceCleanupCursor(Candidate candidate) throws SQLException {
        try (var q = db.prepareStatement("INSERT INTO cleanup_cursor VALUES(?,?,?,?,?) "
                + "ON CONFLICT(dimension) DO UPDATE SET visited=excluded.visited,created=excluded.created,"
                + " x=excluded.x,z=excluded.z")) {
            q.setString(1, candidate.key().dimension());
            q.setLong(2, candidate.visited());
            q.setLong(3, candidate.created());
            q.setInt(4, candidate.key().x());
            q.setInt(5, candidate.key().z());
            q.executeUpdate();
        }
    }

    /**
     * Drops rows whose terrain chunk record was deleted, so the next report does not advertise them
     * again. A chunk that is loaded later is re-enrolled by its {@code ChunkLoadEvent} with the new
     * generation timestamp, which is what keeps the seven-day clock honest.
     */
    int forget(Collection<Key> keys) throws SQLException {
        if (keys.isEmpty()) return 0;
        int removed = 0;
        boolean previous = db.getAutoCommit();
        db.setAutoCommit(false);
        try (var q = db.prepareStatement("DELETE FROM chunks WHERE dimension=? AND x=? AND z=?")) {
            for (Key key : keys) {
                bindKey(q, 1, key);
                q.addBatch();
            }
            for (int count : q.executeBatch()) {
                if (count > 0) removed += count;
            }
            db.commit();
        } catch (SQLException e) {
            db.rollback();
            throw e;
        } finally {
            db.setAutoCommit(previous);
        }
        return removed;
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
