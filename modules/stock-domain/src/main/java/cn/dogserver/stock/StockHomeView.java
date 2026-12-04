package cn.dogserver.stock;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;

/**
 * JDK-only display rows for the stock home view. Both the Java inventory and
 * the Bedrock simple form consume this model, so ordering and formatting stay
 * identical while each renderer keeps its own controls and click routing.
 */
public final class StockHomeView {
    public record Row(
        String id,
        String name,
        int risk,
        long price,
        long dayOpen,
        int held,
        String color,
        String priceText,
        String percentText
    ) {}

    private StockHomeView() {}

    public static List<Row> rows(Market.State state, Map<String, Integer> holdings) {
        Objects.requireNonNull(state, "state");
        List<Row> rows = new ArrayList<>();
        for (Market.Company company : state.companies.values()) {
            int held = holdings == null ? 0 : holdings.getOrDefault(company.id, 0);
            rows.add(new Row(
                company.id,
                company.name,
                company.risk,
                company.price,
                company.dayOpen,
                held,
                Chart.color(company.price - company.dayOpen),
                money(company.price),
                Chart.percent(company.price, company.dayOpen)
            ));
        }
        return List.copyOf(rows);
    }

    static String money(long cents) {
        return BigDecimal.valueOf(cents, 2).toPlainString();
    }
}