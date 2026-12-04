package cn.dogserver.core.chunks;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;

/** Keep an external dirty latch even when SQLite never opens. */
final class TrackingFence {
    private final Path directory;
    private final Path flag;
    private boolean armedHere;

    TrackingFence(Path directory) {
        this.directory = directory;
        this.flag = directory.resolve("gap.flag");
    }

    void begin() throws IOException {
        Files.createDirectories(directory);
        // CREATE_NEW refuses a crash, disabled run, or concurrent owner. Keep the
        // marker even if removing a stale preview fails.
        try (var channel = FileChannel.open(flag, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
            armedHere = true;
        }
        Files.deleteIfExists(directory.resolve("preview.tsv"));
    }

    void recordDisabledRun() throws IOException {
        if (Files.notExists(directory.resolve("chunks.sqlite"))) return;
        try (var channel = FileChannel.open(flag, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE)) {
            channel.force(true);
        } catch (FileAlreadyExistsException ignored) {
            // A previous gap must stay latched.
        }
        Files.deleteIfExists(directory.resolve("preview.tsv"));
    }

    void finish() throws IOException {
        if (!armedHere) throw new IllegalStateException("Tracking fence was not acquired");
        Files.deleteIfExists(directory.resolve("preview.tsv"));
        Files.delete(flag);
        armedHere = false;
    }
}
