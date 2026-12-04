package cn.dogserver.statistics;

import java.util.function.IntSupplier;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** Pure aggregation; callers retain platform reads, rendering and their original sequence. */
public record StatisticsTotals(long blocks, long placed, long used, long days, long hours, long minutes, long distanceCentimetres) {
   public static <T> StatisticsTotals collect(
      T[] blocks, T[] items, ToIntFunction<T> mined, Predicate<T> isItem, ToIntFunction<T> used,
      LongSupplier played, IntSupplier walked, IntSupplier sprinted, IntSupplier swum, IntSupplier flown
   ) {
      long blockCount = 0L;
      long placedCount = 0L;
      long usedCount = 0L;
      for (T block : blocks) {
         blockCount += mined.applyAsInt(block);
         if (isItem.test(block)) placedCount += used.applyAsInt(block);
      }
      for (T item : items) usedCount += used.applyAsInt(item);
      long ticks = played.getAsLong();
      long days = ticks / 20L / 86400L;
      long hours = ticks / 20L / 3600L % 24L;
      long minutes = ticks / 20L / 60L % 60L;
      long distance = (long)walked.getAsInt() + sprinted.getAsInt() + swum.getAsInt() + flown.getAsInt();
      return new StatisticsTotals(blockCount, placedCount, usedCount, days, hours, minutes, distance);
   }
}
