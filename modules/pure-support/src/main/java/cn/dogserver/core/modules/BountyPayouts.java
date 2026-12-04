package cn.dogserver.core.modules;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;

final class BountyPayouts {
    private BountyPayouts() {
    }

    static Settlement allocate(long l, int n, Map<String, Integer> map) {
        if (l < 0L || n <= 0) {
            throw new IllegalArgumentException("Invalid bounty budget or target");
        }
        long l2 = 0L;
        for (int n2 : map.values()) {
            if (n2 <= 0) {
                throw new IllegalArgumentException("Contribution must be positive");
            }
            l2 += (long)n2;
        }
        if (l2 > (long)n) {
            throw new IllegalArgumentException("Contributions exceed target");
        }
        long l3 = l * l2 / (long)n;
        HashMap<String, Long> hashMap = new HashMap<String, Long>();
        long l4 = 0L;
        for (Map.Entry<String, Integer> entry : map.entrySet()) {
            long l5 = l2 == 0L ? 0L : l3 * (long)entry.getValue().intValue() / l2;
            hashMap.put(entry.getKey(), l5);
            l4 += l5;
        }
        if (l2 > 0L) {
            ArrayList<String> arrayList = new ArrayList<String>(map.keySet());
            long l6 = l2;
            arrayList.sort(Comparator.comparingLong((String string) -> l3 * (long)((Integer)map.get(string)).intValue() % l6).reversed().thenComparing(Comparator.naturalOrder()));
            for (long i = 0L; i < l3 - l4; ++i) {
                String string2 = (String)arrayList.get((int)i);
                hashMap.put(string2, (Long)hashMap.get(string2) + 1L);
            }
        }
        return new Settlement(Map.copyOf(hashMap), l - l3);
    }

    record Settlement(Map<String, Long> shares, long refundCents) {
    }
}