package cn.dogserver.core.chunks;

import java.io.IOException;
import java.nio.file.Path;
import java.util.*;
import java.util.function.BooleanSupplier;

/** One worker owns all pages until exhaustion, cancellation, deadline or failure. */
final class ChunkCycle {
    static final int FILES_PER_DIMENSION = 8;
    static final long IO_BYTES_PER_DIMENSION = 6 * RegionPrune.MAX_REGION_BYTES + 8;
    private final BooleanSupplier cancel, expired;
    private final long bytes;
    long listed, deleted, skipped, missing, empty, failed, forgotten, before, after;
    int rounds;
    String sample;
    String reason = "异常中止";
    boolean complete;

    ChunkCycle(BooleanSupplier cancel, BooleanSupplier expired, long bytes) {
        this.cancel = cancel;
        this.expired = expired;
        this.bytes = bytes;
    }

    private boolean stop() {
        if (cancel.getAsBoolean()) reason = "用户取消";
        else if (expired.getAsBoolean()) reason = "窗口时间用尽";
        else return false;
        return true;
    }

    private static final class Dimension {
        final Path directory;
        final ChunkIndex.Cycle scan;
        final ArrayDeque<ChunkIndex.Candidate> prefix = new ArrayDeque<>();
        final Set<ChunkIndex.Key> attempted = new HashSet<>();
        final Map<Long, List<ChunkIndex.Key>> groups = new LinkedHashMap<>();

        Dimension(Path directory, ChunkIndex.Cycle scan) {
            this.directory = directory;
            this.scan = scan;
        }

        void add(ChunkIndex.Candidate candidate) {
            prefix.add(candidate);
            var key = candidate.key();
            long id = ((long)(key.x() >> 5) << 32) | ((key.z() >> 5) & 0xffffffffL);
            groups.computeIfAbsent(id, ignored -> new ArrayList<>()).add(key);
        }
    }

    void run(ChunkIndex index, long now, Map<String, Path> paths) throws Exception {
        List<Dimension> active = new ArrayList<>();
        for (var entry : paths.entrySet())
            active.add(new Dimension(entry.getValue(), index.cycle(now, entry.getKey())));
        while (!active.isEmpty()) {
            if (stop()) return;
            rounds++;
            for (var it = active.iterator(); it.hasNext();) {
                if (stop()) return;
                Dimension dim = it.next();
                if (dim.groups.isEmpty()) {
                    var page = dim.scan.next();
                    if (page.isEmpty()) {
                        it.remove();
                        continue;
                    }
                    listed += page.size();
                    page.forEach(dim::add);
                }
                batch(index, dim);
            }
        }
        complete = true;
        reason = "候选周期扫描结束";
    }

    private void batch(ChunkIndex index, Dimension dim) throws Exception {
        var budget = new RegionPrune.Budget(FILES_PER_DIMENSION, bytes);
        var forget = new ArrayList<ChunkIndex.Key>();
        boolean progressed = false;
        for (var groups = dim.groups.values().iterator(); groups.hasNext();) {
            if (stop()) break;
            var keys = groups.next();
            var r = RegionPrune.delete(dim.directory, keys, budget, this::stop);
            if (r.deferred()) {
                if (!progressed && !stop()) throw new IOException("Single region exceeds fresh I/O budget");
                break;
            }
            deleted += r.cleared().size();
            missing += r.missingRegion();
            empty += r.alreadyEmpty();
            before += r.beforeBytes();
            after += r.afterBytes();
            failed += r.failed();
            skipped += keys.size() - r.cleared().size() - r.failed();
            if (r.failed() != 0) throw new IOException(dim.directory + ": " + r.failures());
            if (!r.clean() && sample == null) sample = r.failures().getFirst();
            forget.addAll(r.cleared());
            forget.addAll(r.absent());
            dim.attempted.addAll(r.attempted());
            groups.remove();
            progressed = true;
        }
        if (!forget.isEmpty()) {
            int removed = index.forget(forget);
            forgotten += removed;
            if (removed != forget.size()) throw new IOException("Unexpected index row count");
        }
        // File groups can interleave in key order. Commit only a contiguous prefix.
        ChunkIndex.Candidate last = null;
        while (!dim.prefix.isEmpty() && dim.attempted.remove(dim.prefix.getFirst().key()))
            last = dim.prefix.removeFirst();
        if (last != null) index.advanceCleanupCursor(last);
    }

    String summary() {
        return reason + "，轮次 " + rounds + "，已列 " + listed + "，已删 " + deleted
                + "，跳过 " + skipped + "（缺文件 " + missing + "，空槽 " + empty
                + "，保护等 " + (skipped - missing - empty) + "），失败 " + failed
                + "，已列未处理 " + (listed - deleted - skipped - failed)
                + "，未扫描候选 " + (complete ? "0" : "未统计") + "，索引清除 " + forgotten
                + "，回收字节 " + (before - after) + (sample == null ? "" : "，跳过示例 " + sample);
    }
}
