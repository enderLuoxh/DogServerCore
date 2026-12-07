package cn.dogserver.fixes;

import java.lang.reflect.Proxy;
import java.util.List;
import java.util.UUID;
import org.bukkit.World;
import org.bukkit.block.Block;

public final class VeinDropBatchTest {
   private record Kind(String id, int max) {}
   private static int checks;

   public static void main(String[] args) {
      Kind iron = new Kind("iron", 64), seed = new Kind("seed", 64);
      Kind silkStack = new Kind("iron/custom-meta", 64), small = new Kind("special", 16);
      Kind single = new Kind("unstackable", 1);
      List<VeinDropBatch.StackCount<Kind>> mixed = VeinDropBatch.pack(
         List.of(drop(iron, 25), drop(seed, 4), drop(iron, 50), drop(silkStack, 9), drop(seed, 7)),
         Kind::equals, Kind::max);
      check(mixed.equals(List.of(drop(iron, 64), drop(seed, 11), drop(iron, 11), drop(silkStack, 9))),
         "matching loot packs, different seeds and attributes stay separate");
      check(amount(VeinDropBatch.pack(List.of(drop(iron, 130)), Kind::equals, Kind::max)).equals(List.of(64, 64, 2)),
         "full plus remainder preserves amount");
      check(amount(VeinDropBatch.pack(List.of(drop(small, 13), drop(small, 9)), Kind::equals, Kind::max)).equals(List.of(16, 6)),
         "custom max stack size");
      check(amount(VeinDropBatch.pack(List.of(drop(single, 3)), Kind::equals, Kind::max)).equals(List.of(1, 1, 1)),
         "unstackable parts");
      check(VeinDropBatch.pack(List.of(drop(iron, 0)), Kind::equals, Kind::max).isEmpty(), "ignore empty input");
      check(mixed.stream().mapToInt(VeinDropBatch.StackCount::amount).sum() == 95, "mixed sum conserved");

      UUID p = UUID.randomUUID(), w = UUID.randomUUID();
      Block a = block(w, 17), b = block(w, 18);
      VeinDropBatch batch = new VeinDropBatch(p, a);
      check(batch.accepts(p, a), "trigger accepted");
      check(!batch.accepts(UUID.randomUUID(), a), "other player rejected");
      check(!batch.accepts(p, b), "nearby ground not captured");
      check(!batch.accepts(p, block(UUID.randomUUID(), 17)), "other world rejected");
      batch.expect(b);
      check(!batch.accepts(p, a) && batch.accepts(p, b), "only current chained block");
      batch.expect(null);
      check(!batch.accepts(p, b), "between breaks disarmed");
      System.out.println("VEIN_DROP_BATCH_PASS checks=" + checks);
   }

   private static VeinDropBatch.StackCount<Kind> drop(Kind k, int n) {
      return new VeinDropBatch.StackCount<>(k, n);
   }

   private static List<Integer> amount(List<VeinDropBatch.StackCount<Kind>> parts) {
      return parts.stream().map(VeinDropBatch.StackCount::amount).toList();
   }

   private static Block block(UUID id, int x) {
      World world = (World) Proxy.newProxyInstance(World.class.getClassLoader(), new Class<?>[]{World.class},
         (self, m, a) -> switch (m.getName()) {
            case "getUID" -> id;
            default -> throw new AssertionError(m);
         });
      return (Block) Proxy.newProxyInstance(Block.class.getClassLoader(), new Class<?>[]{Block.class},
         (self, m, a) -> switch (m.getName()) {
            case "getWorld" -> world;
            case "getX" -> x;
            case "getY", "getZ" -> 2;
            default -> throw new AssertionError(m);
         });
   }
   private static void check(boolean test, String name) {
      if (!test) throw new AssertionError(name);
      checks++;
   }
}