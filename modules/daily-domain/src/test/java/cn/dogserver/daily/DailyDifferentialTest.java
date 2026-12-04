package cn.dogserver.daily;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.Set;
import java.util.TreeSet;

/**
 * Loads cn.dogserver.daily.Daily from the untouched rc14 jar and from this module's
 * compiled classes, then compares API shape and state transitions case by case.
 * No credentials, server, network or real player data are touched.
 */
public final class DailyDifferentialTest {
    private static final ZoneId ZONE = ZoneId.of("Asia/Shanghai");
    private static final long NOW = ZonedDateTime.of(2026, 12, 3, 10, 0, 0, 0, ZONE).toInstant().toEpochMilli();
    private static final String UUID_RE = "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}";

    private interface Case {
        String run(Loader loader) throws Throwable;
    }

    private static final class Loader implements AutoCloseable {
        final URLClassLoader loader;
        final Class<?> daily;
        final Class<?> dataClass;
        final Class<?> taskClass;
        final Class<?> pendingClass;
        final Class<?> progressClass;
        final Class<?> definitionClass;

        Loader(Path classesOrJar) throws Exception {
            this.loader = new URLClassLoader(new URL[]{classesOrJar.toUri().toURL()}, ClassLoader.getPlatformClassLoader());
            this.daily = Class.forName("cn.dogserver.daily.Daily", true, this.loader);
            this.dataClass = Class.forName("cn.dogserver.daily.Daily$Data", true, this.loader);
            this.taskClass = Class.forName("cn.dogserver.daily.Daily$Task", true, this.loader);
            this.pendingClass = Class.forName("cn.dogserver.daily.Daily$Pending", true, this.loader);
            this.progressClass = Class.forName("cn.dogserver.daily.Daily$Progress", true, this.loader);
            this.definitionClass = Class.forName("cn.dogserver.daily.Daily$Definition", true, this.loader);
        }

        @Override
        public void close() throws Exception {
            this.loader.close();
        }
    }

    public static void main(String[] args) throws Throwable {
        Path rc14 = Path.of(args[0]);
        Path compiled = Path.of(args[1]);
        List<String> diffs = new ArrayList<>();
        StringBuilder transcript = new StringBuilder();
        int checks = 0;

        try (Loader oldSide = new Loader(rc14); Loader newSide = new Loader(compiled)) {
            for (String name : List.of("Daily", "Daily$Data", "Daily$Task", "Daily$Pending", "Daily$Progress", "Daily$Definition")) {
                checks++;
                compareShape(name,
                        Class.forName("cn.dogserver.daily." + name, true, oldSide.loader),
                        Class.forName("cn.dogserver.daily." + name, true, newSide.loader), diffs);
            }
            checks++;
            compare(diffs, "nested-classes", String.join(",", nested(oldSide.daily)), String.join(",", nested(newSide.daily)));

            List<Case> cases = cases();
            for (Case c : cases) {
                checks++;
                String a;
                String b;
                try {
                    a = c.run(oldSide);
                } catch (Throwable t) {
                    a = "EX:" + describe(t);
                }
                try {
                    b = c.run(newSide);
                } catch (Throwable t) {
                    b = "EX:" + describe(t);
                }
                compare(diffs, "case[" + checks + "]", a, b);
                transcript.append("case[").append(checks).append("]=").append(a).append('\n');
                if (diffs.size() > 6) {
                    break;
                }
            }

            if (!diffs.isEmpty()) {
                System.err.println("DAILY_DIFFERENTIAL_FAIL checks=" + checks + " diffs=" + diffs.size());
                for (String d : diffs.subList(0, Math.min(6, diffs.size()))) {
                    System.err.println(d);
                }
                throw new AssertionError("Daily rc14 differential mismatch: " + diffs.size());
            }
            System.out.println("DAILY_DIFFERENTIAL_PASS checks=" + checks + " digest=" + sha256(transcript.toString()));
        }
    }

    private static List<Case> cases() {
        List<Case> list = new ArrayList<>();
        long dayStart = LocalDate.of(2026, 12, 3).atStartOfDay(ZONE).toInstant().toEpochMilli();

        for (long ts : new long[]{0L, -1L, 1L, dayStart - 1, dayStart, dayStart + 86_399_999L, NOW, NOW - 1,
                1_704_067_200_000L, 4_102_444_800_000L, Long.MAX_VALUE, Long.MIN_VALUE}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    return String.valueOf(call(L, L.daily, "day", new Class<?>[]{long.class}, ts));
                }
            });
        }

        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                return dump(L.daily.getField("POOL").get(null));
            }
        });

        for (long seed : new long[]{0L, 1L, 47L, 12_347L, Long.MIN_VALUE}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    return dump(create(L, NOW, pool(L), seed));
                }
            });
        }
        int[][] pools = {{1, 1, 1, 1, 1, 1, 1, 1}, {1, 1, 1, 1}, {1, 1, 1, 1, 0, 0}, {1, 1, 0, 0, 1, 1}};
        for (int[] p : pools) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    return dump(create(L, NOW, customPool(L, p), 47L));
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                try {
                    return dump(create(L, NOW, customPool(L, new int[]{1, 1, 1}), 47L));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                try {
                    return String.valueOf(call(L, L.daily, "create",
                            new Class<?>[]{long.class, List.class, Random.class}, NOW, null, new Random(47)));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });

        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                Object ev = progress(L, event, "r-basic", 5, NOW, NOW);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                set(t, "event", "K");
                set(t, "goal", 100);
                set(t, "progress", 0);
                Object ev = progress(L, "K", "r-cap", 100, NOW, NOW);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                Object ev = progress(L, event, "", 1, ((Number) get(t, "started")).longValue() - 1L, NOW);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object ev = progress(L, "NOT_AN_EVENT", "r-kind", 3, NOW, NOW);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                Object ev = progress(L, event, "r-day", 3, NOW, NOW + 2L * 86_400_000L);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                return dump(d);
            }
        });
        for (int count : new int[]{0, -1}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = create(L, NOW, pool(L), 47L);
                    Object t = ((List<?>) get(d, "tasks")).get(0);
                    String event = (String) get(t, "event");
                    Object ev = progress(L, event, "r-count", count, NOW, NOW);
                    call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d, ev);
                    return dump(d);
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, event, "r-dup", 2, NOW, NOW));
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, event, "r-dup", 2, NOW, NOW));
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, event, "", 2, NOW, NOW));
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, event, "", 2, NOW, NOW));
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "REWARD");
                set(p, "slot", 0);
                set(p, "cents", 0L);
                set(d, "pending", p);
                try {
                    call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                            progress(L, "E0", "r-pending", 3, NOW, NOW));
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object t0 = ((List<?>) get(d, "tasks")).get(0);
                Object t1 = ((List<?>) get(d, "tasks")).get(1);
                set(t0, "event", "K");
                set(t1, "event", "K");
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, "K", "", 3, NOW, NOW));
                return dump(d);
            }
        });
        for (String status : new String[]{"DUE", "PAID"}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = manualData(L, NOW, 4);
                    Object t = ((List<?>) get(d, "tasks")).get(0);
                    set(t, "status", status);
                    set(t, "progress", 5);
                    call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                            progress(L, "E0", "", 3, NOW, NOW));
                    return dump(d);
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                List<String> receipts = new ArrayList<>();
                for (int i = 0; i < 512; i++) {
                    receipts.add("old-" + i);
                }
                set(d, "receipts", receipts);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, (String) get(t, "event"), "new", 1, NOW, NOW));
                return dump(d);
            }
        });

        for (int refreshes : new int[]{0, 1, 2, 3, 100_000}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = manualData(L, NOW, 4);
                    set(d, "refreshes", refreshes);
                    return String.valueOf(call(L, L.daily, "refreshPrice", new Class<?>[]{L.dataClass}, d));
                }
            });
        }

        for (int refreshes : new int[]{0, 2}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = create(L, NOW, pool(L), 47L);
                    set(d, "refreshes", refreshes);
                    Object p = call(L, L.daily, "prepareRefresh",
                            new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                            d, 0, NOW, pool(L), new Random(47));
                    String id = String.valueOf(get(p, "id"));
                    return dump(p) + "|uuid=" + id.matches(UUID_RE);
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "REWARD");
                set(p, "slot", 0);
                set(p, "cents", 0L);
                set(d, "pending", p);
                try {
                    return dump(call(L, L.daily, "prepareRefresh",
                            new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                            d, 1, NOW, pool(L), new Random(47)));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                set(d, "day", day(L, NOW - 86_400_000L));
                try {
                    return dump(call(L, L.daily, "prepareRefresh",
                            new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                            d, 1, NOW, pool(L), new Random(47)));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        for (int slot : new int[]{-1, 4}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = create(L, NOW, pool(L), 47L);
                    try {
                        return dump(call(L, L.daily, "prepareRefresh",
                                new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                                d, slot, NOW, pool(L), new Random(47)));
                    } catch (Throwable t) {
                        return "EX:" + describe(t);
                    }
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                set(t, "status", "DUE");
                set(t, "progress", ((Number) get(t, "goal")).intValue());
                try {
                    return dump(call(L, L.daily, "prepareRefresh",
                            new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                            d, 0, NOW, pool(L), new Random(47)));
                } catch (Throwable t2) {
                    return "EX:" + describe(t2);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                List<Object> defs = customPool(L, new int[]{1, 1, 1, 1});
                Object d = dataFromDefs(L, NOW, defs);
                try {
                    return dump(call(L, L.daily, "prepareRefresh",
                            new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                            d, 0, NOW, defs, new Random(47)));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                List<Object> defs = customPool(L, new int[]{1, 1, 1, 1, 1, 1});
                Object d = dataFromDefs(L, NOW, defs);
                Object p = call(L, L.daily, "prepareRefresh",
                        new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                        d, 0, NOW, defs, new Random(47));
                return dump(p);
            }
        });

        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                set(t, "status", "DUE");
                set(t, "progress", 5);
                return dump(call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, 0));
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                try {
                    return dump(call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, 0));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "REWARD");
                set(p, "slot", 0);
                set(p, "cents", 0L);
                set(d, "pending", p);
                try {
                    return dump(call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, 0));
                } catch (Throwable t) {
                    return "EX:" + describe(t);
                }
            }
        });
        for (int slot : new int[]{-1, 4}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = manualData(L, NOW, 4);
                    try {
                        return dump(call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, slot));
                    } catch (Throwable t) {
                        return "EX:" + describe(t);
                    }
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                set(t, "status", "DUE");
                set(t, "progress", 5);
                set(t, "reward", 777L);
                return dump(call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, 0));
            }
        });

        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object p = call(L, L.daily, "prepareRefresh",
                        new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                        d, 0, NOW, pool(L), new Random(47));
                set(d, "pending", p);
                call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object t0 = ((List<?>) get(d, "tasks")).get(0);
                set(t0, "status", "DUE");
                set(t0, "progress", 5);
                Object p = call(L, L.daily, "prepareReward", new Class<?>[]{L.dataClass, int.class}, d, 0);
                set(d, "pending", p);
                call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "X");
                set(p, "slot", 0);
                set(p, "cents", 0L);
                set(d, "pending", p);
                try {
                    call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                try {
                    call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object p = call(L, L.daily, "prepareRefresh",
                        new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                        d, 0, NOW, pool(L), new Random(47));
                Object replacement = get(p, "replacement");
                set(replacement, "goal", 0);
                set(d, "pending", p);
                try {
                    call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "REWARD");
                set(p, "slot", 4);
                set(p, "cents", 0L);
                set(d, "pending", p);
                try {
                    call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });

        for (String mutation : new String[]{"valid", "format", "tasks-null", "size-3", "size-5", "refreshes-neg",
                "refreshes-high", "receipts-513", "receipts-null", "day-bad", "day-null", "dup-id", "goal-0",
                "goal-high", "progress-neg", "progress-high", "reward-neg", "reward-high", "status-x", "due-short",
                "paid-short", "task-null", "pending-slot-neg", "pending-slot-4", "pending-kind", "pending-cents-neg",
                "pending-cents-high"}) {
            list.add(new Case() {
                public String run(Loader L) throws Throwable {
                    Object d = manualData(L, NOW, 4);
                    List<?> tasks = (List<?>) get(d, "tasks");
                    Object t0 = tasks.get(0);
                    switch (mutation) {
                        case "format" -> set(d, "format", 2);
                        case "tasks-null" -> set(d, "tasks", null);
                        case "size-3" -> set(d, "tasks", new ArrayList<>(tasks.subList(0, 3)));
                        case "size-5" -> {
                            Object extra = newObj(L.taskClass);
                            set(extra, "id", "x");
                            set(extra, "status", "OPEN");
                            List<Object> more = new ArrayList<>();
                            for (Object o : tasks) {
                                more.add(o);
                            }
                            more.add(extra);
                            set(d, "tasks", more);
                        }
                        case "refreshes-neg" -> set(d, "refreshes", -1);
                        case "refreshes-high" -> set(d, "refreshes", 100_001);
                        case "receipts-513" -> {
                            List<String> r = new ArrayList<>();
                            for (int i = 0; i < 513; i++) {
                                r.add("r" + i);
                            }
                            set(d, "receipts", r);
                        }
                        case "receipts-null" -> set(d, "receipts", null);
                        case "day-bad" -> set(d, "day", "2026-13-40");
                        case "day-null" -> set(d, "day", null);
                        case "dup-id" -> set(tasks.get(1), "id", get(t0, "id"));
                        case "goal-0" -> set(t0, "goal", 0);
                        case "goal-high" -> set(t0, "goal", 100_001);
                        case "progress-neg" -> set(t0, "progress", -1);
                        case "progress-high" -> set(t0, "progress", 6);
                        case "reward-neg" -> set(t0, "reward", -1L);
                        case "reward-high" -> set(t0, "reward", 50_001L);
                        case "status-x" -> set(t0, "status", "X");
                        case "due-short" -> {
                            set(t0, "status", "DUE");
                            set(t0, "progress", 2);
                        }
                        case "paid-short" -> {
                            set(t0, "status", "PAID");
                            set(t0, "progress", 2);
                        }
                        case "task-null" -> {
                            List<Object> more = new ArrayList<>();
                            more.add(null);
                            more.addAll(tasks.subList(1, 4));
                            set(d, "tasks", more);
                        }
                        case "pending-slot-neg" -> set(d, "pending", pending(L, "REFRESH", -1, 0L));
                        case "pending-slot-4" -> set(d, "pending", pending(L, "REFRESH", 4, 0L));
                        case "pending-kind" -> set(d, "pending", pending(L, "X", 0, 0L));
                        case "pending-cents-neg" -> set(d, "pending", pending(L, "REFRESH", 0, -1L));
                        case "pending-cents-high" -> set(d, "pending", pending(L, "REFRESH", 0, 50_001L));
                        default -> {
                        }
                    }
                    try {
                        call(L, L.daily, "validate", new Class<?>[]{L.dataClass}, d);
                        return dump(d);
                    } catch (Throwable t) {
                        return dump(d) + "|ex=" + describe(t);
                    }
                }
            });
        }
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                return dump(create(L, dayStart, pool(L), 47L));
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, dayStart, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                String event = (String) get(t, "event");
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, event, "midnight", 1, dayStart, dayStart));
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                Object t = ((List<?>) get(d, "tasks")).get(0);
                long started = ((Number) get(t, "started")).longValue();
                call(L, L.daily, "progress", new Class<?>[]{L.dataClass, L.progressClass}, d,
                        progress(L, (String) get(t, "event"), "", 1, started, NOW));
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                List<String> receipts = new ArrayList<>();
                for (int i = 0; i < 512; i++) {
                    receipts.add("ok-" + i);
                }
                set(d, "receipts", receipts);
                call(L, L.daily, "validate", new Class<?>[]{L.dataClass}, d);
                return dump(d);
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                Object p = newObj(L.pendingClass);
                set(p, "kind", "REFRESH");
                set(p, "slot", 0);
                set(p, "cents", 0L);
                set(p, "replacement", null);
                set(d, "pending", p);
                try {
                    call(L, L.daily, "applied", new Class<?>[]{L.dataClass}, d);
                    return dump(d);
                } catch (Throwable t) {
                    return dump(d) + "|ex=" + describe(t);
                }
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = manualData(L, NOW, 4);
                set(d, "refreshes", 100_001);
                return String.valueOf(call(L, L.daily, "refreshPrice", new Class<?>[]{L.dataClass}, d));
            }
        });
        list.add(new Case() {
            public String run(Loader L) throws Throwable {
                Object d = create(L, NOW, pool(L), 47L);
                return dump(call(L, L.daily, "prepareRefresh",
                        new Class<?>[]{L.dataClass, int.class, long.class, List.class, Random.class},
                        d, 1, NOW, pool(L), new Random(12_345)));
            }
        });

        return list;
    }

    private static Object create(Loader L, long now, List<Object> pool, long seed) throws Throwable {
        return call(L, L.daily, "create", new Class<?>[]{long.class, List.class, Random.class}, now, pool, new Random(seed));
    }

    private static List<Object> pool(Loader L) throws Throwable {
        return new ArrayList<>((List<?>) L.daily.getField("POOL").get(null));
    }

    private static List<Object> customPool(Loader L, int[] plugins) throws Throwable {
        List<Object> defs = new ArrayList<>();
        for (int i = 0; i < plugins.length; i++) {
            defs.add(def(L, "d" + i, "name" + i, "EV" + i, 3 + i, 1000L + i,
                    "icon" + i, plugins[i] == 1 ? "Plugin" + i : ""));
        }
        return defs;
    }

    private static Object dataFromDefs(Loader L, long now, List<Object> defs) throws Throwable {
        List<Object> tasks = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Object d = defs.get(i);
            tasks.add(task(L, (String) get(d, "id"), (String) get(d, "event"),
                    ((Number) get(d, "target")).intValue(), ((Number) get(d, "reward")).longValue(),
                    now, "OPEN", 0));
        }
        return data(L, day(L, now), tasks, 0, List.of(), null);
    }

    private static Object manualData(Loader L, long now, int count) throws Throwable {
        List<Object> tasks = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            tasks.add(task(L, "t" + i, "E" + i, 5, 100L, now, "OPEN", 0));
        }
        return data(L, day(L, now), tasks, 0, List.of(), null);
    }

    private static Object def(Loader L, String id, String name, String event, int target, long reward,
                              String icon, String plugin) throws Throwable {
        return newRecord(L.definitionClass, id, name, event, target, reward, icon, plugin);
    }

    private static Object task(Loader L, String id, String event, int goal, long reward, long started,
                               String status, int progress) throws Throwable {
        Object t = newObj(L.taskClass);
        set(t, "id", id);
        set(t, "name", id + "-name");
        set(t, "event", event);
        set(t, "icon", "icon");
        set(t, "status", status);
        set(t, "goal", goal);
        set(t, "progress", progress);
        set(t, "reward", reward);
        set(t, "started", started);
        return t;
    }

    private static Object data(Loader L, String day, List<Object> tasks, int refreshes,
                               List<String> receipts, Object pending) throws Throwable {
        Object d = newObj(L.dataClass);
        set(d, "day", day);
        set(d, "refreshes", refreshes);
        set(d, "tasks", new ArrayList<>(tasks));
        set(d, "receipts", new ArrayList<>(receipts));
        set(d, "pending", pending);
        return d;
    }

    private static Object pending(Loader L, String kind, int slot, long cents) throws Throwable {
        Object p = newObj(L.pendingClass);
        set(p, "kind", kind);
        set(p, "slot", slot);
        set(p, "cents", cents);
        return p;
    }

    private static Object progress(Loader L, String kind, String receipt, int count, long started, long at) throws Throwable {
        return newRecord(L.progressClass, kind, receipt, count, started, at);
    }

    private static String day(Loader L, long now) throws Throwable {
        return (String) call(L, L.daily, "day", new Class<?>[]{long.class}, now);
    }

    private static Object call(Loader L, Class<?> c, String name, Class<?>[] types, Object... args) throws Throwable {
        Method m = c.getDeclaredMethod(name, types);
        m.setAccessible(true);
        try {
            return m.invoke(null, args);
        } catch (InvocationTargetException e) {
            throw e.getCause();
        }
    }

    private static Object newObj(Class<?> c) throws Throwable {
        Constructor<?> k = c.getDeclaredConstructor();
        k.setAccessible(true);
        return k.newInstance();
    }

    private static Object newRecord(Class<?> c, Object... args) throws Throwable {
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            if (!k.isSynthetic() && k.getParameterCount() == args.length) {
                k.setAccessible(true);
                return k.newInstance(args);
            }
        }
        throw new IllegalStateException("no constructor for " + c.getName());
    }

    private static void set(Object target, String field, Object value) throws Throwable {
        Field f = field(target.getClass(), field);
        f.setAccessible(true);
        f.set(target, value);
    }

    private static Object get(Object target, String field) throws Throwable {
        Field f = field(target.getClass(), field);
        f.setAccessible(true);
        return f.get(target);
    }

    private static Field field(Class<?> c, String name) throws NoSuchFieldException {
        for (Class<?> k = c; k != null; k = k.getSuperclass()) {
            try {
                return k.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
            }
        }
        throw new NoSuchFieldException(name);
    }

    private static String dump(Object o) throws Throwable {
        StringBuilder sb = new StringBuilder();
        dumpInto(sb, o, "v");
        return sb.toString();
    }

    private static void dumpInto(StringBuilder sb, Object o, String path) throws Throwable {
        if (o == null) {
            sb.append(path).append("=null\n");
            return;
        }
        Class<?> c = o.getClass();
        if (o instanceof String s) {
            sb.append(path).append("=\"").append(s).append("\"\n");
            return;
        }
        if (o instanceof Number || o instanceof Boolean || o instanceof Character || o instanceof Enum<?>) {
            sb.append(path).append("=").append(o).append("\n");
            return;
        }
        if (o instanceof List<?> list) {
            sb.append(path).append(":list(").append(list.size()).append(")\n");
            for (int i = 0; i < list.size(); i++) {
                dumpInto(sb, list.get(i), path + "[" + i + "]");
            }
            return;
        }
        if (o instanceof Set<?> set) {
            sb.append(path).append(":set(").append(set.size()).append(")\n");
            List<String> rendered = new ArrayList<>();
            for (Object e : set) {
                rendered.add(String.valueOf(e));
            }
            rendered.sort(Comparator.naturalOrder());
            for (String s : rendered) {
                sb.append(path).append("{").append(s).append("}\n");
            }
            return;
        }
        if (o instanceof Map<?, ?> map) {
            sb.append(path).append(":map(").append(map.size()).append(")\n");
            for (Map.Entry<?, ?> e : new java.util.TreeMap<>(map).entrySet()) {
                dumpInto(sb, e.getValue(), path + "." + e.getKey());
            }
            return;
        }
        for (Class<?> k = c; k != null && k != Object.class; k = k.getSuperclass()) {
            for (Field f : k.getDeclaredFields()) {
                if (Modifier.isStatic(f.getModifiers()) || f.isSynthetic()) {
                    continue;
                }
                f.setAccessible(true);
                Object v = f.get(o);
                if (f.getName().equals("id") && c.getSimpleName().equals("Pending")
                        && v instanceof String s && s.matches(UUID_RE)) {
                    v = "<uuid>";
                }
                dumpInto(sb, v, path + "." + f.getName());
            }
        }
    }

    private static String describe(Throwable t) {
        Throwable u = t;
        while (u instanceof InvocationTargetException && u.getCause() != null) {
            u = u.getCause();
        }
        if (u instanceof NullPointerException) {
            // JDK helpful-NPE messages embed local variable names that differ between the
            // original build and this source build; the exception type is the behavior.
            return u.getClass().getName();
        }
        return u.getClass().getName() + "(" + u.getMessage() + ")";
    }

    private static List<String> nested(Class<?> c) {
        List<String> names = new ArrayList<>();
        for (Class<?> k : c.getDeclaredClasses()) {
            names.add(k.getName());
        }
        names.sort(Comparator.naturalOrder());
        return names;
    }

    private static void compareShape(String name, Class<?> a, Class<?> b, List<String> diffs) {
        compare(diffs, name + ".modifiers", String.valueOf(a.getModifiers()), String.valueOf(b.getModifiers()));
        compare(diffs, name + ".superclass", name(a.getSuperclass()), name(b.getSuperclass()));
        compare(diffs, name + ".interfaces", interfaces(a), interfaces(b));
        compare(diffs, name + ".fields", fields(a), fields(b));
        compare(diffs, name + ".constructors", constructors(a), constructors(b));
        compare(diffs, name + ".methods", methods(a), methods(b));
        compare(diffs, name + ".nested", String.join(",", nested(a)), String.join(",", nested(b)));
    }

    private static String name(Class<?> c) {
        return c == null ? "-" : c.getTypeName();
    }

    private static String interfaces(Class<?> c) {
        List<String> names = new ArrayList<>();
        for (Class<?> i : c.getInterfaces()) {
            names.add(i.getTypeName());
        }
        names.sort(Comparator.naturalOrder());
        return String.join(",", names);
    }

    private static String fields(Class<?> c) {
        Map<String, String> out = new LinkedHashMap<>();
        for (Field f : c.getDeclaredFields()) {
            if (f.isSynthetic()) {
                continue;
            }
            out.put(f.getName(), f.getType().getTypeName() + "|" + f.getModifiers());
        }
        return out.toString();
    }

    private static String constructors(Class<?> c) {
        List<String> out = new ArrayList<>();
        for (Constructor<?> k : c.getDeclaredConstructors()) {
            if (k.isSynthetic()) {
                continue;
            }
            List<String> types = new ArrayList<>();
            for (Class<?> p : k.getParameterTypes()) {
                types.add(p.getTypeName());
            }
            out.add(String.join(",", types) + "|" + k.getModifiers() + "|" + exceptions(k.getExceptionTypes()));
        }
        out.sort(Comparator.naturalOrder());
        return String.join(";", out);
    }

    private static String methods(Class<?> c) {
        List<String> out = new ArrayList<>();
        for (Method m : c.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge()) {
                continue;
            }
            List<String> types = new ArrayList<>();
            for (Class<?> p : m.getParameterTypes()) {
                types.add(p.getTypeName());
            }
            out.add(m.getName() + "(" + String.join(",", types) + ")" + m.getReturnType().getTypeName()
                    + "|" + m.getModifiers() + "|" + exceptions(m.getExceptionTypes()));
        }
        out.sort(Comparator.naturalOrder());
        return String.join(";", out);
    }

    private static String exceptions(Class<?>[] classes) {
        List<String> names = new ArrayList<>();
        for (Class<?> c : classes) {
            names.add(c.getTypeName());
        }
        names.sort(Comparator.naturalOrder());
        return String.join("|", names);
    }

    private static void compare(List<String> diffs, String label, String a, String b) {
        if (!Objects.equals(a, b)) {
            diffs.add(label + "\n  old=" + a + "\n  new=" + b);
        }
    }

    private static String sha256(String value) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = digest.digest(value.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder();
        for (byte b : bytes) {
            hex.append(String.format("%02x", b & 0xff));
        }
        return hex.toString();
    }
}