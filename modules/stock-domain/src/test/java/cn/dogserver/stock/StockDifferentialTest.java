package cn.dogserver.stock;

import java.io.File;
import java.io.InputStream;
import java.lang.reflect.Array;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Comparator;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Random;
import java.util.UUID;

/**
 * Differential regression for the pure-JDK stock model (Chart and Market).
 *
 * <p>The rc14 baseline classes are loaded from the untouched baseline JAR via
 * an isolated URLClassLoader whose parent is the platform loader; the recovered
 * classes are the ones compiled from this Gradle module. Every call is executed
 * on both sides and the complete result/state is compared, including exception
 * type and message. The class API shape (fields, constructors, methods,
 * modifiers) is compared before any behavior is exercised.
 */
public final class StockDifferentialTest {

    private static final long EPOCH_2026_01_01_08_00_CST = 1_767_225_600_000L;

    private static ClassLoader oldLoader;
    private static Class<?> oldChartClass;
    private static Class<?> oldMarketClass;
    private static Class<?> oldStateClass;
    private static Class<?> oldMovementClass;

    private static Method oldColor;
    private static Method oldPercent;
    private static Method oldTail;
    private static Method oldPoints;
    private static Method oldDraw;
    private static Method oldMoney;

    private static Method oldCreate;
    private static Method oldCopy;
    private static Method oldStep;
    private static Method oldQuote;
    private static Method oldTrade;
    private static Method oldExternal;
    private static Method oldValidate;

    private static Constructor<?> oldMovementCtor;

    private static MessageDigest digest;
    private static int checks;
    private static int chartChecks;
    private static int marketChecks;
    private static final Random RANDOM = new Random(2_026_120_3L);

    public interface ThrowingRunnable {
        void run() throws Exception;
    }

    public static void main(String[] args) throws Exception {
        if (args.length != 1) {
            throw new IllegalArgumentException("usage: <rc14.jar>");
        }
        File oldJar = new File(args[0]);
        if (!oldJar.isFile()) {
            throw new AssertionError("missing rc14 baseline jar: " + oldJar);
        }
        oldLoader = new URLClassLoader(new URL[]{oldJar.toURI().toURL()},
                ClassLoader.getPlatformClassLoader());

        String chartSha = classSha256("cn.dogserver.stock.Chart");
        String marketSha = classSha256("cn.dogserver.stock.Market");
        oldChartClass = Class.forName("cn.dogserver.stock.Chart", false, oldLoader);
        oldMarketClass = Class.forName("cn.dogserver.stock.Market", false, oldLoader);
        oldStateClass = Class.forName("cn.dogserver.stock.Market$State", false, oldLoader);
        oldMovementClass = Class.forName("cn.dogserver.stock.Market$Movement", false, oldLoader);

        bind();
        assertClassShape(oldChartClass, Chart.class, "Chart");
        assertClassShape(oldMarketClass, Market.class, "Market");
        assertClassShape(oldMovementClass, Market.Movement.class, "Market$Movement");

        digest = MessageDigest.getInstance("SHA-256");
        chartChecks();
        marketChecks();

        int expected = chartChecks + marketChecks;
        if (checks != expected) {
            throw new AssertionError("check accounting drift: " + checks + " != " + expected);
        }
        System.out.println("STOCK_DIFFERENTIAL_PASS"
                + " checks=" + checks
                + " chart_checks=" + chartChecks
                + " market_checks=" + marketChecks
                + " old_chart_sha256=" + chartSha
                + " old_market_sha256=" + marketSha
                + " digest=" + HexFormat.of().formatHex(digest.digest()));
    }

    private static void bind() throws Exception {
        oldColor = oldChartClass.getMethod("color", long.class);
        oldPercent = oldChartClass.getMethod("percent", long.class, long.class);
        oldTail = oldChartClass.getMethod("tail", List.class, int.class);
        oldPoints = oldChartClass.getMethod("points", List.class, int.class, int.class,
                int.class, int.class, int.class);
        oldDraw = oldChartClass.getMethod("draw", String.class, List.class, long.class,
                long.class, long.class, int.class);
        oldMoney = oldChartClass.getMethod("money", long.class);

        oldCreate = oldMarketClass.getMethod("create", long.class, long.class);
        oldCopy = oldMarketClass.getMethod("copy", oldStateClass);
        oldStep = oldMarketClass.getMethod("step", oldStateClass, long.class);
        oldQuote = oldMarketClass.getMethod("quote", oldStateClass, String.class,
                boolean.class, int.class, int.class);
        oldTrade = oldMarketClass.getMethod("trade", oldStateClass, String.class,
                Class.forName("cn.dogserver.stock.Market$Quote", false, oldLoader), long.class, long.class);
        oldExternal = oldMarketClass.getMethod("externalApplied", oldStateClass,
                oldMovementClass, long.class);
        oldValidate = oldMarketClass.getMethod("validate", oldStateClass);
        oldMovementCtor = oldMovementClass.getConstructor();
    }

    // ------------------------------------------------------------------ Chart

    private static void chartChecks() throws Exception {
        int start = checks;

        for (long value : new long[]{0, 1, -1, 100, -100, Long.MAX_VALUE, Long.MIN_VALUE,
                0x7fffffffL, -0x80000000L}) {
            eq("Chart.color(" + value + ")", Chart.color(value), oldColor.invoke(null, value));
        }

        long[][] percentPairs = {
                {100, 100}, {101, 100}, {99, 100}, {0, 100}, {100, 0}, {-100, 100},
                {Long.MAX_VALUE, 1}, {Long.MIN_VALUE, 1}, {1, Long.MAX_VALUE},
                {-1, Long.MAX_VALUE}, {Long.MAX_VALUE, Long.MAX_VALUE}, {0, -1}
        };
        for (long[] pair : percentPairs) {
            eq("Chart.percent(" + pair[0] + "," + pair[1] + ")",
                    Chart.percent(pair[0], pair[1]), oldPercent.invoke(null, pair[0], pair[1]));
        }
        for (int i = 0; i < 300; i++) {
            long value = RANDOM.nextLong();
            long base = RANDOM.nextBoolean() ? RANDOM.nextLong()
                    : -Math.abs(RANDOM.nextLong());
            eq("Chart.percent#" + i, Chart.percent(value, base),
                    oldPercent.invoke(null, value, base));
        }

        for (long value : new long[]{0, 1, -1, 99, 100, 101, 12345, -12345,
                Long.MAX_VALUE, Long.MIN_VALUE, 2_000_000_000L}) {
            eq("Chart.money(" + value + ")", Chart.money(value), oldMoney.invoke(null, value));
        }
        for (int i = 0; i < 100; i++) {
            long value = RANDOM.nextLong();
            eq("Chart.money#" + i, Chart.money(value), oldMoney.invoke(null, value));
        }

        List<List<Long>> histories = new ArrayList<>(Arrays.asList(null, List.of(),
                List.of(5L), List.of(1L, 2L), List.of(3L, 2L, 1L)));
        for (int i = 0; i < 20; i++) {
            int size = RANDOM.nextInt(30);
            List<Long> h = new ArrayList<>();
            long price = 1000;
            for (int j = 0; j < size; j++) {
                price += RANDOM.nextInt(201) - 100;
                h.add(Math.max(1, price));
            }
            histories.add(h);
        }
        for (List<Long> history : histories) {
            for (int limit : new int[]{-7, 0, 1, 2, 3, 5, 100, Integer.MAX_VALUE}) {
                eq("Chart.tail(size=" + (history == null ? "null" : history.size())
                                + ",limit=" + limit + ")",
                        Chart.tail(history, limit), oldTail.invoke(null, history, limit));
            }
        }

        for (int i = 0; i < 250; i++) {
            int size = 1 + RANDOM.nextInt(200);
            List<Long> prices = new ArrayList<>();
            long price = 100 + RANDOM.nextInt(100_000);
            for (int j = 0; j < size; j++) {
                price = Math.max(1, price + RANDOM.nextInt(2001) - 1000);
                prices.add(price);
            }
            int left = RANDOM.nextInt(40) - 10;
            int top = RANDOM.nextInt(40) - 10;
            int width = RANDOM.nextInt(160) - 20;
            int height = RANDOM.nextInt(160) - 20;
            int max = RANDOM.nextInt(250) - 10;
            String label = "Chart.points#" + i + "(size=" + size + ",max=" + max + ")";
            List<Chart.Point> actual = Chart.points(prices, left, top, width, height, max);
            Object expected = oldPoints.invoke(null, prices, left, top, width, height, max);
            eq(label, actual, expected);
        }

        String[] tickers = {"FARM", "farm", "\u0130STANBUL", "\u0131i", "A/B+C-1%: 2",
                "TEST.123", "", "\u4e2d\u6587", "MIXED_\u0130\u0131"};
        long[][] values = {{1000, 1000}, {1001, 1000}, {999, 1000}, {0, 1000},
                {1000, 0}, {Long.MAX_VALUE, Long.MAX_VALUE}};
        for (int i = 0; i < 90; i++) {
            String ticker = tickers[i % tickers.length];
            int size = new int[]{0, 1, 2, 5, 30, 96, 150}[i % 7];
            List<Long> history = new ArrayList<>();
            long price = 500 + RANDOM.nextInt(5000);
            for (int j = 0; j < size; j++) {
                price = Math.max(1, price + RANDOM.nextInt(401) - 200);
                history.add(price);
            }
            long current = values[i % values.length][0];
            long dayOpen = values[i % values.length][1];
            long period = new long[]{60_000L, 3_600_000L, 86_400_000L, 1}[i % 4];
            int limit = new int[]{1, 2, 5, 60, 120, 500}[i % 6];
            String label = "Chart.draw#" + i + "(ticker=" + ticker + ",size=" + size + ")";
            eq(label, Chart.draw(ticker, history, current, dayOpen, period, limit),
                    oldDraw.invoke(null, ticker, history, current, dayOpen, period, limit));
        }

        chartChecks = checks - start;
    }

    // ----------------------------------------------------------------- Market

    private static void marketChecks() throws Exception {
        int start = checks;
        String player = "00000000-0000-0000-0000-000000000047";

        long[] seeds = {0L, 1L, 47L, 0x12347abcdL, Long.MIN_VALUE};
        for (long seed : seeds) {
            Market.State actual = Market.create(EPOCH_2026_01_01_08_00_CST, seed);
            Object expected = oldCreate.invoke(null, EPOCH_2026_01_01_08_00_CST, seed);
            eq("Market.create(seed=" + seed + ")", actual, expected);

            for (int i = 1; i <= 300; i++) {
                long now = EPOCH_2026_01_01_08_00_CST + i * 60_000L;
                Market.step(actual, now);
                oldStep.invoke(null, expected, now);
                eq("Market.step(seed=" + seed + ",bar=" + i + ")", actual, expected);
            }

            Market.State copied = Market.copy(actual);
            Object oldCopied = oldCopy.invoke(null, expected);
            eq("Market.copy(seed=" + seed + ")", copied, oldCopied);
            if (seed == 47L) {
                Object oldCopyState = oldCopy.invoke(null, expected);
                mutate(actual, "bankCash", -1L);
                mutate(oldCopyState, "bankCash", -1L);
                expectSame("Market.validate(corrupt bankCash)", () -> Market.validate(actual),
                        () -> oldValidate.invoke(null, oldCopyState));
            }
        }

        // Day-boundary scenario: 40 hourly bars crossing two Asia/Shanghai dates.
        long startOfDay = 1_767_196_800_000L; // 2026-01-01T00:00+08:00
        Market.State dayState = Market.create(startOfDay - 3_600_000L, 7);
        Object oldDayState = oldCreate.invoke(null, startOfDay - 3_600_000L, 7);
        for (int i = 0; i < 40; i++) {
            long now = startOfDay + i * 3_600_000L;
            Market.step(dayState, now);
            oldStep.invoke(null, oldDayState, now);
            eq("Market.step(dayCross=" + i + ")", dayState, oldDayState);
        }
        eq("Market.day(rolling)", Market.day(dayState.lastBar), oldMarketClass.getMethod("day", long.class)
                .invoke(null, dayState.lastBar));

        // Trading script against a warmed market.
        Market.State ns = Market.create(EPOCH_2026_01_01_08_00_CST, 47);
        Object os = oldCreate.invoke(null, EPOCH_2026_01_01_08_00_CST, 47);
        for (int i = 1; i <= 60; i++) {
            long now = EPOCH_2026_01_01_08_00_CST + i * 60_000L;
            Market.step(ns, now);
            oldStep.invoke(null, os, now);
        }
        Market.Movement deposit = movement("dep-1", player, "DEPOSIT", 2_000_000L);
        Object oldDeposit = movementOld("dep-1", player, "DEPOSIT", 2_000_000L);
        Market.externalApplied(ns, deposit, 5_000_000L);
        oldExternal.invoke(null, os, oldDeposit, 5_000_000L);
        eq("Market.externalApplied(DEPOSIT)", ns, os);

        Market.Movement fund = movement("fund-1", player, "FUND", 1_000_000L);
        Object oldFund = movementOld("fund-1", player, "FUND", 1_000_000L);
        Market.externalApplied(ns, fund, 5_000_000L);
        oldExternal.invoke(null, os, oldFund, 5_000_000L);
        eq("Market.externalApplied(FUND)", ns, os);

        Market.Quote buy = Market.quote(ns, "farm", true, 10, 50);
        Object oldBuy = oldQuote.invoke(null, os, "farm", true, 10, 50);
        eq("Market.quote(buy)", buy, oldBuy);
        Market.trade(ns, player, buy, 5_000_000L, 2_000_000L);
        oldTrade.invoke(null, os, player, oldBuy, 5_000_000L, 2_000_000L);
        eq("Market.trade(buy)", ns, os);

        Market.Quote sell = Market.quote(ns, "farm", false, 4, 30);
        Object oldSell = oldQuote.invoke(null, os, "farm", false, 4, 30);
        eq("Market.quote(sell)", sell, oldSell);
        Market.trade(ns, player, sell, 5_000_000L, 2_000_000L);
        oldTrade.invoke(null, os, player, oldSell, 5_000_000L, 2_000_000L);
        eq("Market.trade(sell)", ns, os);

        expectSame("Market.quote(qty=0)",
                () -> Market.quote(ns, "farm", true, 0, 10),
                () -> oldQuote.invoke(null, os, "farm", true, 0, 10));
        expectSame("Market.quote(feeBps=501)",
                () -> Market.quote(ns, "farm", true, 1, 501),
                () -> oldQuote.invoke(null, os, "farm", true, 1, 501));
        expectSame("Market.company(unknown)",
                () -> Market.company(ns, "nope"),
                () -> oldMarketClass.getMethod("company", oldStateClass, String.class)
                        .invoke(null, os, "nope"));

        Market.Quote stale = Market.quote(ns, "tech", true, 1, 10);
        Object oldStale = oldQuote.invoke(null, os, "tech", true, 1, 10);
        long next = ns.lastBar + 60_000L;
        Market.step(ns, next);
        oldStep.invoke(null, os, next);
        expectSame("Market.trade(stale quote)",
                () -> Market.trade(ns, player, stale, 5_000_000L, 2_000_000L),
                () -> oldTrade.invoke(null, os, player, oldStale, 5_000_000L, 2_000_000L));

        String poor = "00000000-0000-0000-0000-000000000048";
        Market.Quote tooBig = Market.quote(ns, "mining", true, 100, 10);
        Object oldTooBig = oldQuote.invoke(null, os, "mining", true, 100, 10);
        expectSame("Market.trade(insufficient cash)",
                () -> Market.trade(ns, poor, tooBig, 5_000_000L, 2_000_000L),
                () -> oldTrade.invoke(null, os, poor, oldTooBig, 5_000_000L, 2_000_000L));

        Market.Quote sellNothing = Market.quote(ns, "logistics", false, 1, 10);
        Object oldSellNothing = oldQuote.invoke(null, os, "logistics", false, 1, 10);
        expectSame("Market.trade(no shares)",
                () -> Market.trade(ns, poor, sellNothing, 5_000_000L, 2_000_000L),
                () -> oldTrade.invoke(null, os, poor, oldSellNothing, 5_000_000L, 2_000_000L));

        Market.Movement pending = movement("pending-1", player, "DEPOSIT", 1L);
        Object oldPendingMv = movementOld("pending-1", player, "DEPOSIT", 1L);
        ns.pending.put("pending-1", pending);
        ((Map<String, Object>) os.getClass().getField("pending").get(os)).put("pending-1", oldPendingMv);
        Market.Quote frozenQuote = Market.quote(ns, "farm", true, 1, 10);
        Object oldFrozenQuote = oldQuote.invoke(null, os, "farm", true, 1, 10);
        expectSame("Market.trade(frozen)",
                () -> Market.trade(ns, player, frozenQuote, 5_000_000L, 2_000_000L),
                () -> oldTrade.invoke(null, os, player, oldFrozenQuote, 5_000_000L, 2_000_000L));
        ns.pending.remove("pending-1");
        ((Map<String, Object>) os.getClass().getField("pending").get(os)).remove("pending-1");

        Market.Movement huge = movement("dep-huge", player, "DEPOSIT", 4_000_000L);
        Object oldHuge = movementOld("dep-huge", player, "DEPOSIT", 4_000_000L);
        expectSame("Market.externalApplied(cap)",
                () -> Market.externalApplied(ns, huge, 5_000_000L),
                () -> oldExternal.invoke(null, os, oldHuge, 5_000_000L));

        Market.Movement badType = movement("mv-bad", player, "BOGUS", 10L);
        Object oldBadType = movementOld("mv-bad", player, "BOGUS", 10L);
        expectSame("Market.externalApplied(bad type)",
                () -> Market.externalApplied(ns, badType, 5_000_000L),
                () -> oldExternal.invoke(null, os, oldBadType, 5_000_000L));

        Market.Movement withdraw = movement("wd-1", player, "WITHDRAW", Long.MAX_VALUE);
        Object oldWithdraw = movementOld("wd-1", player, "WITHDRAW", Long.MAX_VALUE);
        expectSame("Market.externalApplied(withdraw too large)",
                () -> Market.externalApplied(ns, withdraw, 5_000_000L),
                () -> oldExternal.invoke(null, os, oldWithdraw, 5_000_000L));

        Market.Movement zero = movement("dep-zero", player, "DEPOSIT", 0L);
        Object oldZero = movementOld("dep-zero", player, "DEPOSIT", 0L);
        expectSame("Market.externalApplied(zero)",
                () -> Market.externalApplied(ns, zero, 5_000_000L),
                () -> oldExternal.invoke(null, os, oldZero, 5_000_000L));

        eq("Market.exposure(account)", Market.exposure(Market.account(ns, player)),
                oldMarketClass.getMethod("exposure",
                                Class.forName("cn.dogserver.stock.Market$Account", false, oldLoader))
                        .invoke(null, oldMarketClass.getMethod("account", oldStateClass, String.class)
                                .invoke(null, os, player)));
        eq("Market.frozen(no pending)", Market.frozen(ns, player),
                oldMarketClass.getMethod("frozen", oldStateClass, String.class)
                        .invoke(null, os, player));

        marketChecks = checks - start;
    }

    private static Market.Movement movement(String id, String player, String type, long cents) {
        Market.Movement m = new Market.Movement();
        m.id = id;
        m.player = player;
        m.type = type;
        m.cents = cents;
        m.created = EPOCH_2026_01_01_08_00_CST;
        return m;
    }

    private static Object movementOld(String id, String player, String type, long cents) throws Exception {
        Object m = oldMovementCtor.newInstance();
        setField(m, "id", id);
        setField(m, "player", player);
        setField(m, "type", type);
        setField(m, "cents", cents);
        setField(m, "created", EPOCH_2026_01_01_08_00_CST);
        return m;
    }

    private static void mutate(Object target, String field, Object value) throws Exception {
        setField(target, field, value);
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field f = target.getClass().getField(name);
        f.set(target, value);
    }

    // -------------------------------------------------------------- utilities

    private static void eq(String label, Object actual, Object expected) {
        String a = dump(actual);
        String e = dump(expected);
        if (!a.equals(e)) {
            throw new AssertionError(label + " drift\n  new=" + abbreviate(a) + "\n  old=" + abbreviate(e));
        }
        digest.update(label.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(a.getBytes(StandardCharsets.UTF_8));
        checks++;
    }

    private static String abbreviate(String value) {
        return value.length() <= 600 ? value : value.substring(0, 600) + "...(" + value.length() + " chars)";
    }

    private static void expectSame(String label, ThrowingRunnable actual, ThrowingRunnable expected)
            throws Exception {
        String a = outcome(actual);
        String e = outcome(expected);
        if (!a.equals(e)) {
            throw new AssertionError(label + " exception drift\n  new=" + a + "\n  old=" + e);
        }
        digest.update(label.getBytes(StandardCharsets.UTF_8));
        digest.update((byte) 0);
        digest.update(a.getBytes(StandardCharsets.UTF_8));
        checks++;
    }

    private static String outcome(ThrowingRunnable call) {
        try {
            call.run();
            return "OK";
        } catch (InvocationTargetException e) {
            Throwable cause = e.getCause();
            return cause.getClass().getName() + ":" + cause.getMessage();
        } catch (Exception e) {
            return e.getClass().getName() + ":" + e.getMessage();
        }
    }

    /** Canonical, loader-independent rendering of values/state for comparison. */
    private static String dump(Object value) {
        if (value == null) {
            return "null";
        }
        Class<?> type = value.getClass();
        if (type.isArray()) {
            StringBuilder out = new StringBuilder("[");
            int length = Array.getLength(value);
            for (int i = 0; i < length; i++) {
                if (i > 0) {
                    out.append(',');
                }
                out.append(dump(Array.get(value, i)));
            }
            return out.append(']').toString();
        }
        if (value instanceof CharSequence || value instanceof Number
                || value instanceof Boolean || value instanceof Character
                || value instanceof Enum<?> || value instanceof java.time.ZoneId) {
            return type.getName() + ":" + value;
        }
        if (value instanceof Map<?, ?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(dump(entry.getKey())).append('=').append(dump(entry.getValue()));
            }
            return out.append('}').toString();
        }
        if (value instanceof Collection<?> collection) {
            StringBuilder out = new StringBuilder("[");
            boolean first = true;
            for (Object item : collection) {
                if (!first) {
                    out.append(',');
                }
                first = false;
                out.append(dump(item));
            }
            return out.append(']').toString();
        }
        Field[] fields = type.getDeclaredFields();
        Arrays.sort(fields, Comparator.comparing(Field::getName));
        StringBuilder out = new StringBuilder(type.getSimpleName()).append('{');
        for (int i = 0; i < fields.length; i++) {
            Field field = fields[i];
            if (field.isSynthetic()) {
                continue;
            }
            field.setAccessible(true);
            try {
                out.append(field.getName()).append('=').append(dump(field.get(value))).append(';');
            } catch (IllegalAccessException e) {
                throw new AssertionError("cannot read " + field, e);
            }
        }
        return out.append('}').toString();
    }

    private static void assertClassShape(Class<?> oldType, Class<?> newType, String label) {
        if (!oldType.getName().equals(newType.getName())) {
            throw new AssertionError(label + " name drift: " + oldType.getName() + " vs " + newType.getName());
        }
        if (!Modifier.toString(oldType.getModifiers()).equals(Modifier.toString(newType.getModifiers()))) {
            throw new AssertionError(label + " modifier drift");
        }
        if (!Objects.equals(oldType.getSuperclass(), newType.getSuperclass())) {
            throw new AssertionError(label + " superclass drift");
        }
        List<String> oldFields = fields(oldType);
        List<String> newFields = fields(newType);
        if (!oldFields.equals(newFields)) {
            throw new AssertionError(label + " field drift\n  old=" + oldFields + "\n  new=" + newFields);
        }
        List<String> oldCtors = constructors(oldType);
        List<String> newCtors = constructors(newType);
        if (!oldCtors.equals(newCtors)) {
            throw new AssertionError(label + " constructor drift\n  old=" + oldCtors + "\n  new=" + newCtors);
        }
        List<String> oldMethods = methods(oldType);
        List<String> newMethods = methods(newType);
        if (!oldMethods.equals(newMethods)) {
            throw new AssertionError(label + " method drift\n  old=" + oldMethods + "\n  new=" + newMethods);
        }
    }

    private static List<String> fields(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Field f : type.getDeclaredFields()) {
            if (f.isSynthetic()) {
                continue;
            }
            out.add(Modifier.toString(f.getModifiers()) + " " + f.getType().getName() + " " + f.getName());
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> constructors(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Constructor<?> c : type.getDeclaredConstructors()) {
            if (c.isSynthetic()) {
                continue;
            }
            out.add(Modifier.toString(c.getModifiers()) + " " + Arrays.toString(c.getParameterTypes()));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static List<String> methods(Class<?> type) {
        List<String> out = new ArrayList<>();
        for (Method m : type.getDeclaredMethods()) {
            if (m.isSynthetic() || m.isBridge()) {
                continue;
            }
            out.add(Modifier.toString(m.getModifiers()) + " " + m.getReturnType().getName()
                    + " " + m.getName() + Arrays.toString(m.getParameterTypes())
                    + " throws " + Arrays.toString(m.getExceptionTypes()));
        }
        out.sort(String::compareTo);
        return out;
    }

    private static String classSha256(String className) throws Exception {
        String resource = className.replace('.', '/') + ".class";
        try (InputStream in = oldLoader.getResourceAsStream(resource)) {
            if (in == null) {
                throw new AssertionError("missing rc14 class: " + resource);
            }
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
        }
    }
}
