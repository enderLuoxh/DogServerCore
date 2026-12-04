package cn.dogserver.core.chunks;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Keep an external dirty latch even when SQLite never opens. */
final class TrackingFence {
    static final String INITIALIZED = "index.initialized";
    private final Path directory;
    private final Path flag;
    private boolean armedHere;

    TrackingFence(Path directory) {
        this.directory = directory;
        this.flag = directory.resolve("gap.flag");
    }

    void begin() throws IOException {
        boolean existingDirectory = Files.exists(directory);
        Files.createDirectories(directory);
        // CREATE_NEW refuses a crash, disabled run, or concurrent owner. Keep the
        // marker even if removing a stale preview fails.
        try (var channel = FileChannel.open(flag, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
            armedHere = true;
        }
        Files.deleteIfExists(directory.resolve("preview.tsv"));
        if (existingDirectory && !Files.isRegularFile(directory.resolve("chunks.sqlite"))) {
            throw new IOException("Existing tracking directory has no chunk database; refusing an empty replacement");
        }
        requireIndexIfInitialized(directory);
    }

    void recordDisabledRun() throws IOException {
        if (Files.notExists(directory.resolve("chunks.sqlite")) && !hasIndexEvidence(directory)) return;
        try (var channel = FileChannel.open(flag, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (FileAlreadyExistsException ignored) {
            // A previous gap must stay latched.
        }
        Files.deleteIfExists(directory.resolve("preview.tsv"));
    }

    private static boolean hasIndexEvidence(Path directory) {
        return Files.exists(directory.resolve(INITIALIZED))
                || Files.exists(directory.resolve("chunks.sqlite-wal"))
                || Files.exists(directory.resolve("chunks.sqlite-shm"));
    }

    static void requireIndexIfInitialized(Path directory) throws IOException {
        if (hasIndexEvidence(directory) && !Files.isRegularFile(directory.resolve("chunks.sqlite"))) {
            throw new IOException("Previously initialized chunk database is missing; refusing an empty replacement");
        }
    }

    static void rememberIndex(Path directory) throws IOException {
        Path marker = directory.resolve(INITIALIZED);
        try (var channel = FileChannel.open(marker, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (FileAlreadyExistsException e) {
            if (!Files.isRegularFile(marker)) throw e;
        }
    }

    void finish() throws IOException {
        if (!armedHere) throw new IllegalStateException("Tracking fence was not acquired");
        Files.deleteIfExists(directory.resolve("preview.tsv"));
        Files.delete(flag);
        armedHere = false;
    }
}
