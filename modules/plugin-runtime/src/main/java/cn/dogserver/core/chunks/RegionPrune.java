package cn.dogserver.core.chunks;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Raw-record Anvil compaction; called only after all target worlds have unloaded. */
final class RegionPrune {
    private static final int SECTOR = 4096, HEADER = 8192;
    static final long MAX_REGION_BYTES = 32L * 1024 * 1024;

    private RegionPrune() {}

    /** Separate quota per dimension so neither files nor bytes can crowd out the other worlds. */
    static final class Budget {
        private int files;
        private long bytes;

        Budget(int files, long bytes) { this.files = files; this.bytes = bytes; }
        boolean nextFile() {
            if (files <= 0 || bytes == 0) return false;
            files--;
            return true;
        }
        void charge(long amount) throws BudgetExhausted {
            if (amount > bytes) throw new BudgetExhausted();
            bytes -= amount;
        }
    }

    private static final class BudgetExhausted extends IOException {}

    private static final class ProtectedRecord extends IOException {
        ProtectedRecord(String message) { super(message); }
    }

    record Result(int missingRegion, int alreadyEmpty, List<ChunkIndex.Key> cleared,
                  List<ChunkIndex.Key> absent, List<String> regions, List<String> failures,
                  long beforeBytes, long afterBytes, List<ChunkIndex.Key> attempted, boolean deferred, int failed) {
        boolean clean() { return failures.isEmpty(); }
    }

    static Result delete(Path regionDirectory, Collection<ChunkIndex.Key> keys, Budget budget)
            throws IOException {
        return delete(regionDirectory, keys, budget, () -> false);
    }

    static Result delete(Path regionDirectory, Collection<ChunkIndex.Key> keys, Budget budget,
                         java.util.function.BooleanSupplier stop) throws IOException {
        Map<String, List<ChunkIndex.Key>> regions = new LinkedHashMap<>();
        for (ChunkIndex.Key key : keys) {
            regions.computeIfAbsent((key.x() >> 5) + "." + (key.z() >> 5), n -> new ArrayList<>()).add(key);
        }
        int missing = 0, empty = 0, failed = 0;
        long before = 0, after = 0;
        List<ChunkIndex.Key> cleared = new ArrayList<>(), absent = new ArrayList<>();
        List<String> touched = new ArrayList<>(), failures = new ArrayList<>();
        List<ChunkIndex.Key> attempted = new ArrayList<>();
        boolean deferred = false;
        for (var entry : regions.entrySet()) {
            if (stop.getAsBoolean() || !budget.nextFile()) { deferred = true; break; }
            Path file = regionDirectory.resolve("r." + entry.getKey() + ".mca");
            if (Files.notExists(file, LinkOption.NOFOLLOW_LINKS)) {
                missing += entry.getValue().size(); attempted.addAll(entry.getValue());
                continue;
            }
            Path staged = null;
            try {
                byte[] original = read(file, budget);
                boolean[] remove = new boolean[1024];
                List<ChunkIndex.Key> now = new ArrayList<>(), vacant = new ArrayList<>();
                // Check every shared file before staging; protect only the candidate's own slot.
                String[] protectedSlots = relatedSlots(regionDirectory, file.getFileName(), entry.getValue(), budget);
                ByteBuffer terrain = ByteBuffer.wrap(original);
                String example = null;
                for (var key : entry.getValue()) {
                    int slot = slot(key);
                    int location = terrain.getInt(slot * 4);
                    String why = protectedSlots[slot];
                    if (location != 0 && (original[(location >>> 8) * SECTOR + 4] & 0x80) != 0)
                        why = "external terrain record";
                    if (why != null) {
                        if (example == null) example = file.getFileName() + ": " + key.x() + "," + key.z() + " " + why + "; skipped";
                        continue; // retain terrain and index entry, even if the terrain is already vacant
                    }
                    if (location == 0) vacant.add(key);
                    else { remove[slot] = true; now.add(key); }
                }
                if (example != null) failures.add(example);
                if (now.isEmpty()) {
                    absent.addAll(vacant); empty += vacant.size(); attempted.addAll(entry.getValue()); continue;
                }
                byte[] compacted = compact(original, remove);
                if (compacted.length >= original.length) throw new ProtectedRecord("no disk space reclaimed; skipped");
                budget.charge(compacted.length); // staged write; reads are charged separately
                staged = Files.createTempFile(regionDirectory, ".dogcore-", ".tmp");
                try (FileChannel out = FileChannel.open(staged, StandardOpenOption.WRITE)) {
                    write(out, compacted);
                }
                if (!Arrays.equals(read(staged, budget), compacted)) throw new IOException("staged region verification failed");
                if (!Arrays.equals(read(file, budget), original)) throw new IOException("source changed after unload");
                // No non-atomic fallback: a failed rename leaves the original intact.
                if (stop.getAsBoolean()) { deferred = true; break; }
                Files.move(staged, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
                staged = null;
                cleared.addAll(now); absent.addAll(vacant); empty += vacant.size();
                before += original.length; after += compacted.length;
                touched.add(file.getFileName() + " removed=" + now.size() + " bytes="
                        + original.length + "->" + compacted.length);
                attempted.addAll(entry.getValue());
            } catch (BudgetExhausted e) {
                deferred = true;
                break;
            } catch (ProtectedRecord e) {
                attempted.addAll(entry.getValue());
                failures.add(file.getFileName() + ": " + e.getMessage());
            } catch (IOException | RuntimeException e) {
                failed = entry.getValue().size();
                attempted.addAll(entry.getValue());
                failures.add(file.getFileName() + ": " + e.getMessage());
                break;
            } finally {
                if (staged != null) {
                    try { Files.deleteIfExists(staged); }
                    catch (IOException e) { throw new IOException("Staging file retained: " + staged.getFileName(), e); }
                }
            }
        }
        return new Result(missing, empty, List.copyOf(cleared), List.copyOf(absent),
                List.copyOf(touched), List.copyOf(failures), before, after, List.copyOf(attempted), deferred, failed);
    }

    private static int slot(ChunkIndex.Key key) { return (key.x() & 31) + (key.z() & 31) * 32; }

    private static String[] relatedSlots(Path region, Path fileName, List<ChunkIndex.Key> keys, Budget budget) throws IOException {
        String[] reasons = new String[1024];
        Path parent = region.getParent();
        for (Path directory : List.of(region, parent.resolve("entities"), parent.resolve("poi"))) {
            if (Files.notExists(directory, LinkOption.NOFOLLOW_LINKS)) continue;
            if (!Files.isDirectory(directory, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(directory))
                throw new IOException("not a private region directory: " + directory.getFileName());
            for (var key : keys) {
                Path external = directory.resolve("c." + key.x() + "." + key.z() + ".mcc");
                if (Files.notExists(external, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(external, LinkOption.NOFOLLOW_LINKS) || !Files.isReadable(external))
                    throw new IOException("unsafe external record: " + external.getFileName());
                reasons[slot(key)] = "external chunk record";
            }
            if (directory.equals(region)) continue;
            Path related = directory.resolve(fileName);
            if (Files.notExists(related, LinkOption.NOFOLLOW_LINKS)) continue;
            ByteBuffer data = ByteBuffer.wrap(read(related, budget));
            for (var key : keys) {
                int slot = slot(key);
                if (data.getInt(slot * 4) != 0) reasons[slot] = "candidate has " + directory.getFileName() + " record";
            }
        }
        return reasons;
    }

    /** Validate every allocation before changing any bytes, including unrelated chunks. */
    private static byte[] read(Path file, Budget budget) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.isSymbolicLink(file)
                || Files.isSymbolicLink(file.getParent())) throw new IOException("not a private regular region file");
        long size = Files.size(file);
        if (size < HEADER || size > MAX_REGION_BYTES || size % SECTOR != 0)
            throw new IOException("unsupported region size " + size);
        budget.charge(size + 1);
        byte[] bytes;
        try (var input = Files.newInputStream(file)) {
            bytes = input.readNBytes((int) size);
            if (input.read() != -1) throw new IOException("region grew while reading");
        }
        if (bytes.length != size) throw new IOException("region changed while reading");
        ByteBuffer in = ByteBuffer.wrap(bytes);
        boolean[] used = new boolean[bytes.length / SECTOR]; used[0] = used[1] = true;
        for (int slot = 0; slot < 1024; slot++) {
            int location = in.getInt(slot * 4);
            if (location == 0) continue;
            int start = location >>> 8, sectors = location & 255;
            if (start < 2 || sectors == 0 || start + sectors > used.length)
                throw new IOException("invalid sector bounds at slot " + slot);
            for (int n = start; n < start + sectors; n++) {
                if (used[n]) throw new IOException("overlapping sectors at slot " + slot);
                used[n] = true;
            }
            int length = in.getInt(start * SECTOR);
            if (length < 1 || (long) length + 4 > sectors * SECTOR)
                throw new IOException("invalid record length at slot " + slot);
            int mode = bytes[start * SECTOR + 4] & 255;
            int codec = mode & 0x7f;
            if (codec < 1 || codec > 4 || ((mode & 0x80) != 0 && (length != 1 || sectors != 1)))
                throw new IOException("invalid external stub/unknown compression at slot " + slot);
        }
        return bytes;
    }

    private static byte[] compact(byte[] original, boolean[] remove) {
        ByteBuffer source = ByteBuffer.wrap(original);
        byte[] output = new byte[original.length];
        ByteBuffer target = ByteBuffer.wrap(output);
        int next = 2;
        for (int slot = 0; slot < 1024; slot++) {
            int location = source.getInt(slot * 4);
            if (location == 0 || remove[slot]) continue;
            int offset = (location >>> 8) * SECTOR;
            int bytes = 4 + source.getInt(offset);
            int sectors = (bytes + SECTOR - 1) / SECTOR;
            target.putInt(slot * 4, (next << 8) | sectors);
            target.putInt(SECTOR + slot * 4, source.getInt(SECTOR + slot * 4));
            System.arraycopy(original, offset, output, next * SECTOR, bytes);
            next += sectors;
        }
        return Arrays.copyOf(output, next * SECTOR);
    }

    private static void write(FileChannel out, byte[] bytes) throws IOException {
        ByteBuffer buffer = ByteBuffer.wrap(bytes);
        while (buffer.hasRemaining()) out.write(buffer);
        out.force(true);
    }
}
