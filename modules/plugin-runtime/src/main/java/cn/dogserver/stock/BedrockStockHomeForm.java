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
 * Compatibility entry preserving the public stock-home API and nested types.
 * Layout and form callbacks live in stock-bedrock-view; messages resolve per call.
 * StockMarketModule continues to own the guarded business callbacks.
 */
public final class BedrockStockHomeForm {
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

   private BedrockStockHomeForm() {}

   private static String message(String fallback, String key, Object[] arguments) {
      return arguments == null ? EditableMessages.text(fallback, key) : EditableMessages.format(key, fallback, arguments);
   }

   public static Snapshot snapshot(String content, List<StockHomeView.Row> rows) {
      var rendered = cn.dogserver.stock.bedrock.StockHomeFormView.snapshot(content, rows, BedrockStockHomeForm::message);
      List<Button> buttons = new ArrayList<>(rendered.buttons().size());
      for (var button : rendered.buttons()) buttons.add(new Button(button.text(), button.imagePath()));
      return new Snapshot(rendered.title(), rendered.content(), buttons);
   }

   public static Route route(int clickedButtonId, int rowCount) {
      return Route.valueOf(cn.dogserver.stock.bedrock.StockHomeFormView.route(clickedButtonId, rowCount).name());
   }

   public static void send(Player player, UUID token, String content, List<StockHomeView.Row> rows,
      Consumer<Runnable> guardedAction, Consumer<String> openCompany, Runnable deposit, Runnable withdraw, Runnable withdrawAll) {
      cn.dogserver.stock.bedrock.StockHomeFormView.send(player, token, content, rows, guardedAction, openCompany,
         deposit, withdraw, withdrawAll, BedrockStockHomeForm::message);
   }
}
