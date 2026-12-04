package cn.dogserver.stock;

import java.util.ArrayList;
import java.util.List;

/**
 * Contract test for the thin Bedrock home renderer. The expected snapshot is
 * copied from the previous inline SimpleForm builder in StockMarketModule so a
 * layout or button-route change fails here before it reaches a client.
 */
public final class BedrockStockHomeFormTest {
    private static int checks;

    public static void main(String[] args) {
        List<StockHomeView.Row> rows = List.of(
            new StockHomeView.Row("alpha", "阿尔法", 0, 150, 100, 12, "§a", "1.50", "+5.00%"),
            new StockHomeView.Row("beta", "贝塔", 1, 99, 110, 0, "§c", "0.99", "-10.00%"),
            new StockHomeView.Row("gamma", "伽马", 2, 250, 250, 3, "§7", "2.50", "0.00%"),
            new StockHomeView.Row("delta", "德尔塔", 3, 1000, 500, 1, "§a", "10.00", "+100.00%")
        );

        BedrockStockHomeForm.Snapshot actual = BedrockStockHomeForm.snapshot("余额 100.00", rows);
        check("title", "股市", actual.title());
        check("content", "余额 100.00", actual.content());
        check("buttons", 7, actual.buttons().size());

        check("row0.text", "§f阿尔法，持有12股\n§a1.50  +5.00%", actual.buttons().get(0).text());
        check("row0.image", "textures/items/wheat", actual.buttons().get(0).imagePath());
        check("row1.text", "§f贝塔，持有0股\n§c0.99  -10.00%", actual.buttons().get(1).text());
        check("row1.image", "textures/items/minecart_normal", actual.buttons().get(1).imagePath());
        check("row2.image", "textures/items/iron_ingot", actual.buttons().get(2).imagePath());
        check("row3.image", "textures/items/redstone_dust", actual.buttons().get(3).imagePath());
        check("deposit.text", "转入狗头币", actual.buttons().get(4).text());
        check("deposit.image", "textures/items/gold_ingot", actual.buttons().get(4).imagePath());
        check("withdraw.text", "转出狗头币", actual.buttons().get(5).text());
        check("withdraw.image", "textures/items/emerald", actual.buttons().get(5).imagePath());
        check("withdrawAll.text", "转出全部可用余额", actual.buttons().get(6).text());
        check("withdrawAll.image", "textures/blocks/emerald_block", actual.buttons().get(6).imagePath());

        check("route.company0", BedrockStockHomeForm.Route.COMPANY, BedrockStockHomeForm.route(0, 4));
        check("route.company3", BedrockStockHomeForm.Route.COMPANY, BedrockStockHomeForm.route(3, 4));
        check("route.deposit", BedrockStockHomeForm.Route.DEPOSIT, BedrockStockHomeForm.route(4, 4));
        check("route.withdraw", BedrockStockHomeForm.Route.WITHDRAW, BedrockStockHomeForm.route(5, 4));
        check("route.withdrawAll", BedrockStockHomeForm.Route.WITHDRAW_ALL, BedrockStockHomeForm.route(6, 4));
        check("route.negative", BedrockStockHomeForm.Route.NONE, BedrockStockHomeForm.route(-1, 4));
        check("route.tooHigh", BedrockStockHomeForm.Route.NONE, BedrockStockHomeForm.route(7, 4));
        check("route.companyOutOfRows", BedrockStockHomeForm.Route.NONE, BedrockStockHomeForm.route(2, 2));

        List<BedrockStockHomeForm.Route> routes = new ArrayList<>();
        for (int i = 0; i < 7; i++) routes.add(BedrockStockHomeForm.route(i, 4));
        check("routes", List.of(
            BedrockStockHomeForm.Route.COMPANY,
            BedrockStockHomeForm.Route.COMPANY,
            BedrockStockHomeForm.Route.COMPANY,
            BedrockStockHomeForm.Route.COMPANY,
            BedrockStockHomeForm.Route.DEPOSIT,
            BedrockStockHomeForm.Route.WITHDRAW,
            BedrockStockHomeForm.Route.WITHDRAW_ALL
        ), routes);

        System.out.println("STOCK_HOME_FORM_PASS checks=" + checks);
    }

    private static void check(String name, Object expected, Object actual) {
        if (!expected.equals(actual)) {
            throw new AssertionError(name + ": expected=" + expected + " actual=" + actual);
        }
        checks++;
    }
}