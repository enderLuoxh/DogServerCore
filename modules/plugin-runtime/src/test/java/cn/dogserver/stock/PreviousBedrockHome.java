package cn.dogserver.stock;

import cn.dogserver.core.EditableMessages;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage;
import org.geysermc.floodgate.api.FloodgateApi;

/**
 * Thin Bedrock renderer for the stock home page. It owns only the SimpleForm
 * layout and button-index routing; rows, text and business callbacks come from
 * StockMarketModule.
 */
final class PreviousBedrockHome {
   public record Button(String text, String imagePath) {}

   public record Snapshot(String title, String content, List<Button> buttons) {
      public Snapshot {
         buttons = List.copyOf(buttons);
      }
   }

   public enum Route {
      COMPANY,
      DEPOSIT,
      WITHDRAW,
      WITHDRAW_ALL,
      NONE
   }

   private static final String TITLE = "股市";
   private static final String TITLE_KEY = "stock-market.lambda_home_0-b6f19996399c";
   private static final String ROW_KEY = "stock-market.lambda_home_0-fd6982b94597";
   private static final String DEPOSIT_KEY = "stock-market.lambda_home_0-8d4682a5cf94";
   private static final String WITHDRAW_KEY = "stock-market.lambda_home_0-0f6172ec57ef";
   private static final String WITHDRAW_ALL_KEY = "stock-market.lambda_home_0-3db8f0394b93";

   private PreviousBedrockHome() {}

   public static Snapshot snapshot(String content, List<StockHomeView.Row> rows) {
      List<Button> buttons = new ArrayList<>(rows.size() + 3);
      for (StockHomeView.Row row : rows) {
         buttons.add(new Button(
            BedrockHomeDifferential.format(
               ROW_KEY,
               "§f{0}，持有{1}股\n{2}{3}  {4}",
               new Object[]{row.name(), row.held(), row.color(), row.priceText(), row.percentText()}
            ),
            "textures/items/" + switch (row.risk()) {
               case 0 -> "wheat";
               case 1 -> "minecart_normal";
               case 2 -> "iron_ingot";
               default -> "redstone_dust";
            }
         ));
      }
      buttons.add(new Button(BedrockHomeDifferential.text("转入狗头币", DEPOSIT_KEY), "textures/items/gold_ingot"));
      buttons.add(new Button(BedrockHomeDifferential.text("转出狗头币", WITHDRAW_KEY), "textures/items/emerald"));
      buttons.add(new Button(BedrockHomeDifferential.text("转出全部可用余额", WITHDRAW_ALL_KEY), "textures/blocks/emerald_block"));
      return new Snapshot(BedrockHomeDifferential.text(TITLE, TITLE_KEY), content, buttons);
   }

   public static Route route(int clickedButtonId, int rowCount) {
      if (clickedButtonId >= 0 && clickedButtonId < rowCount) return Route.COMPANY;
      if (clickedButtonId == 4) return Route.DEPOSIT;
      if (clickedButtonId == 5) return Route.WITHDRAW;
      if (clickedButtonId == 6) return Route.WITHDRAW_ALL;
      return Route.NONE;
   }

   public static void send(
      Player player,
      UUID token,
      String content,
      List<StockHomeView.Row> rows,
      Consumer<Runnable> guardedAction,
      Consumer<String> openCompany,
      Runnable deposit,
      Runnable withdraw,
      Runnable withdrawAll
   ) {
      Snapshot snapshot = snapshot(content, rows);
      SimpleForm.Builder builder = SimpleForm.builder().title(snapshot.title()).content(snapshot.content());
      for (Button button : snapshot.buttons()) {
         builder.button(button.text(), FormImage.Type.PATH, button.imagePath());
      }
      builder.validResultHandler(result -> guardedAction.accept(() -> {
         Route route = route(result.clickedButtonId(), rows.size());
         switch (route) {
            case COMPANY -> openCompany.accept(rows.get(result.clickedButtonId()).id());
            case DEPOSIT -> deposit.run();
            case WITHDRAW -> withdraw.run();
            case WITHDRAW_ALL -> withdrawAll.run();
            default -> {
            }
         }
      }));
      BedrockHomeDifferential.capture(builder);
   }
}