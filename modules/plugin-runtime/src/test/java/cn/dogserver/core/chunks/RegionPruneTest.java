package cn.dogserver.core.chunks;

import java.nio.ByteBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;

public final class RegionPruneTest {
    private static int checks;
    private static final ChunkIndex.Key REMOVE = new ChunkIndex.Key("survival_world", -32, -32);
    private static final ChunkIndex.Key KEEP = new ChunkIndex.Key("survival_world", -31, -32);
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("dogcore-region-prune-");
        ChunkCycleTest.run(root.resolve("cycle"));
        Path region = root.resolve("world/region"); Files.createDirectories(region);
        Path file = region.resolve("r.-1.-1.mca");
        byte[] original = fixture(); Files.write(file, original);
        var result = RegionPrune.delete(region, List.of(REMOVE), budget());
        byte[] compacted = Files.readAllBytes(file);
        check(result.clean() && result.cleared().equals(List.of(REMOVE)), "negative chunk candidate removed");
        check(result.beforeBytes() == 40960 && result.afterBytes() == 12288, "actual file shrinks 40960 -> 12288");
        check(ByteBuffer.wrap(compacted).getInt(0) == 0, "candidate slot empty");
        check(ByteBuffer.wrap(compacted).getInt(4) == ((2 << 8) | 1), "survivor moved to sector 2");
        check(ByteBuffer.wrap(compacted).getInt(4100) == 123456, "survivor timestamp retained");
        check(Arrays.equals(Arrays.copyOfRange(original, 7*4096, 7*4096+21),
                Arrays.copyOfRange(compacted, 2*4096, 2*4096+21)), "compressed survivor bytes unchanged");
        try (var files = Files.list(region)) { check(files.toList().equals(List.of(file)), "no backup or staging copy remains"); }
        var vacant = RegionPrune.delete(region, List.of(REMOVE), budget());
        check(vacant.clean() && vacant.absent().size() == 1 && Arrays.equals(compacted, Files.readAllBytes(file)), "empty slot leaves file unchanged");

        Path entities = root.resolve("world/entities"); Files.createDirectories(entities);
        Files.write(file, original); Files.write(entities.resolve(file.getFileName()), original);
        refused(region, file, "entity candidate remains intact", original);
        Files.delete(entities.resolve(file.getFileName()));
        Path poi = root.resolve("world/poi"); Files.createDirectories(poi);
        Files.write(poi.resolve(file.getFileName()), original);
        refused(region, file, "POI candidate remains intact", original);
        Files.delete(poi.resolve(file.getFileName()));
        Path external = region.resolve("c.-32.-32.mcc"); Files.write(external, new byte[]{1});
        refused(region, file, "external candidate remains intact", original); Files.delete(external);
        // Two candidates in one file: the protected sibling used to veto the removable one.
        byte[] oneEntity = original.clone();
        ByteBuffer.wrap(oneEntity).putInt(0,0);
        Files.write(entities.resolve(file.getFileName()), oneEntity);
        var mixed = RegionPrune.delete(region,List.of(REMOVE,KEEP),budget());
        check(mixed.failed()==0 && mixed.cleared().equals(List.of(REMOVE)) && mixed.absent().isEmpty()
              && mixed.attempted().equals(List.of(REMOVE,KEEP)), "mixed batch only removes the unprotected slot");
        byte[] first = Files.readAllBytes(file);
        check(ByteBuffer.wrap(first).getInt(4)!=0 && Arrays.equals(oneEntity, Files.readAllBytes(entities.resolve(file.getFileName()))),
              "protected terrain survives and entities bytes unchanged");
        var repeat = RegionPrune.delete(region,List.of(KEEP),budget());
        check(repeat.failed()==0 && repeat.cleared().isEmpty() && Arrays.equals(first,Files.readAllBytes(file)),
              "second pass has nothing new to delete");
        Files.write(file,original);
        Files.write(entities.resolve(file.getFileName()), new byte[]{0,1});
        var corruptRelated = RegionPrune.delete(region,List.of(REMOVE,KEEP),budget());
        check(corruptRelated.failed()==2 && corruptRelated.cleared().isEmpty() && Arrays.equals(original,Files.readAllBytes(file)),
              "malformed entity header fails closed for the affected region");
        Files.delete(entities.resolve(file.getFileName()));
        byte[] malformed = original.clone(); ByteBuffer.wrap(malformed).putInt(4, (2<<8)|1);
        Files.write(file, malformed); refused(region, file, "overlap refuses whole file", malformed);
        malformed = original.clone(); malformed[7*4096+4] = (byte)130;
        Files.write(file, malformed); refused(region, file, "external compression even in survivor refuses", malformed);
        malformed = original.clone(); ByteBuffer.wrap(malformed).putInt(4, (99<<8)|1);
        Files.write(file, malformed); refused(region, file, "out of bounds survivor refuses", malformed);

        Files.write(file, original);
        Path legacy = root.resolve("tracker/backup-legacy/old.mca");
        Files.createDirectories(legacy.getParent());
        Files.write(legacy, original);
        var again = RegionPrune.delete(region, List.of(REMOVE), budget());
        check(again.clean() && again.cleared().equals(List.of(REMOVE)), "existing backups do not block cleanup");
        check(Arrays.equals(original, Files.readAllBytes(legacy)), "existing backup stays untouched");
        Files.write(file, original);
        var tooSmall = RegionPrune.delete(region, List.of(REMOVE), new RegionPrune.Budget(1, original.length + 1));
        check(tooSmall.deferred() && tooSmall.attempted().isEmpty()
                && Arrays.equals(original, Files.readAllBytes(file)), "byte limit defers without editing the file");
        var noFiles = RegionPrune.delete(region, List.of(REMOVE), new RegionPrune.Budget(0, Long.MAX_VALUE));
        check(noFiles.deferred() && noFiles.attempted().isEmpty(), "file limit defers with zero file attempts");
        var next = RegionPrune.delete(region, List.of(REMOVE), budget());
        check(next.clean() && next.attempted().equals(List.of(REMOVE)), "deferred entry succeeds with a fresh budget");
        System.out.println("RegionPrune checks passed: " + checks + "; fixture=" + root);
    }
    private static RegionPrune.Budget budget() { return new RegionPrune.Budget(8, 64L * 1024 * 1024); }
    static byte[] fixture() {
        byte[] bytes = new byte[10*4096]; ByteBuffer b = ByteBuffer.wrap(bytes);
        b.putInt(0,(2<<8)|2); b.putInt(4,(7<<8)|2);
        b.putInt(4096,123); b.putInt(4100,123456);
        b.putInt(2*4096,17); bytes[2*4096+4] = 2;
        b.putInt(7*4096,17); bytes[7*4096+4] = 2;
        for(int i=5;i<21;i++) bytes[7*4096+i]=(byte)(i*3);
        return bytes;
    }
    private static void refused(Path region, Path file, String message, byte[] bytes) throws Exception {
        var result = RegionPrune.delete(region,List.of(REMOVE), budget());
        check(!result.clean() && result.cleared().isEmpty() && Arrays.equals(bytes,Files.readAllBytes(file)),message);
    }
    private static void check(boolean good, String message) {
        if(!good) throw new AssertionError(message); checks++;
    }
}
