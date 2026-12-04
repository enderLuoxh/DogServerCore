package cn.dogserver.stock;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Golden comparison for the small stock home slice. The legacy methods below
 * are a literal snapshot of the pre-slice loops in StockMarketModule.home():
 * lines 575-599 for Bedrock and lines 622-627 for the Java inventory. They are
 * kept test-side so the old output can be compared before and after the move.
 */
public final class StockHomeViewDifferentialTest {
    private static final StringBuilder TRANSCRIPT = new StringBuilder();
    private static int checks;

    public static void main(String[] args) throws Exception {
        Market.State state = Market.create(1_700_000_000_000L, 47L);
        List<Market.Company> companies = new ArrayList<>(state.companies.values());
        check(companies.size() == 4, "company count");
        long[] prices = {1234L, 5678L, 4321L, 999L};
        long[] opens = {1200L, 5678L, 4400L, 1000L};
        int[] risks = {0, 2, 1, 3};
        for (int i = 0; i < companies.size(); i++) {
            Market.Company c = companies.get(i);
            c.price = prices[i];
            c.dayOpen = opens[i];
            c.risk = risks[i];
        }

        Map<String, Integer> holdings = new LinkedHashMap<>();
        holdings.put(companies.get(0).id, 7);
        holdings.put(companies.get(1).id, 0);
        holdings.put(companies.get(2).id, 13);

        List<StockHomeView.Row> rows = StockHomeView.rows(state, holdings);
        List<LegacyRow> legacy = legacyRows(state, holdings);
        check(rows.size() == legacy.size(), "row count");
        for (int i = 0; i < rows.size(); i++) {
            StockHomeView.Row row = rows.get(i);
            LegacyRow old = legacy.get(i);
            check(row.id().equals(old.id), "id[" + i + "]");
            check(row.name().equals(old.name), "name[" + i + "]");
            check(row.risk() == old.risk, "risk[" + i + "]");
            check(row.price() == old.price, "price[" + i + "]");
            check(row.held() == old.held, "held[" + i + "]");
            check(row.color().equals(old.color), "color[" + i + "]");
            check(row.priceText().equals(old.priceText), "money[" + i + "]");
            check(row.percentText().equals(old.percent), "percent[" + i + "]");
            check(("§f" + row.name() + "，持有" + row.held() + "股\n"
                + row.color() + row.priceText() + "  " + row.percentText())
                .equals(old.bedrockLabel), "bedrock label[" + i + "]");
            check((row.color() + row.name()).equals(old.javaName), "java name[" + i + "]");
            check(old.slot == 10 + i * 2, "slot[" + i + "]");
        }

        List<StockHomeView.Row> again = StockHomeView.rows(state, holdings);
        check(rows.equals(again), "stable order/value on repeat");
        check(rows.get(0).held() == 7 && rows.get(1).held() == 0 && rows.get(2).held() == 13,
            "holdings map");
        check(rows.stream().map(StockHomeView.Row::id).toList()
            .equals(companies.stream().map(c -> c.id).toList()), "company iteration order");

        List<StockHomeView.Row> empty = StockHomeView.rows(state, Map.of());
        check(empty.stream().allMatch(r -> r.held() == 0), "missing holdings default to zero");

        System.out.println("STOCK_HOME_VIEW_PASS checks=" + checks
            + " digest=" + sha256(TRANSCRIPT.toString()));
    }

    private static List<LegacyRow> legacyRows(Market.State state, Map<String, Integer> holdings) {
        List<LegacyRow> rows = new ArrayList<>();
        int slot = 10;
        for (Market.Company c : state.companies.values()) {
            int held = holdings.getOrDefault(c.id, 0);
            String color = Chart.color(c.price - c.dayOpen);
            String priceText = BigDecimal.valueOf(c.price, 2).toPlainString();
            String percent = Chart.percent(c.price, c.dayOpen);
            rows.add(new LegacyRow(
                slot, c.id, c.name, c.risk, c.price, held, color, priceText, percent,
                color + c.name,
                "§f" + c.name + "，持有" + held + "股\n" + color + priceText + "  " + percent
            ));
            slot += 2;
        }
        return rows;
    }

    private record LegacyRow(
        int slot, String id, String name, int risk, long price, int held,
        String color, String priceText, String percent, String javaName, String bedrockLabel
    ) {}

    private static void check(boolean condition, String name) {
        checks++;
        if (!condition) {
            throw new AssertionError("FAILED " + name + "\n" + TRANSCRIPT);
        }
        TRANSCRIPT.append(name).append('\n');
    }

    private static String sha256(String text) throws Exception {
        MessageDigest digest = MessageDigest.getInstance("SHA-256");
        byte[] bytes = digest.digest(text.getBytes(StandardCharsets.UTF_8));
        StringBuilder hex = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) {
            hex.append(String.format("%02x", b));
        }
        return hex.toString();
    }
}