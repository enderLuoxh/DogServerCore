package cn.dogserver.stock;
import java.util.List;
import java.util.Map;
import java.util.function.*;
import org.bukkit.Material;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** Java stock-home inventory adapter. No Core, storage, scheduler or Bedrock API. */
public final class JavaStockHomeInventory {
   private JavaStockHomeInventory() {}
   @FunctionalInterface
   public interface ItemFactory { ItemStack create(Material material, String name, String lore); }
   public static void render(Inventory inventory, Map<Integer,Runnable> clicks,
       List<StockHomeView.Row> var7, Function<String,Market.Company> companyLookup,
       Function<Market.Company,Material> icons, Function<Market.Company,String> details,
       Supplier<String> accountText, BiFunction<String,String,String> messages,
       ItemFactory items, Consumer<String> openCompany, LongConsumer deposit,
       LongConsumer withdraw, Runnable withdrawAll) {
            int var3 = 10;

            for (StockHomeView.Row var5 : var7) {
               Market.Company var6 = companyLookup.apply(var5.id());
               button(inventory, clicks, items, var3, icons.apply(var6), var5.color() + var5.name(), details.apply(var6), () -> openCompany.accept(var5.id())
               );
               var3 += 2;
            }

            inventory.setItem(22, items.create(Material.BOOK, messages.apply("§f我的账户", "stock-market.home-583505e5ab6f"), accountText.get()));
            button(inventory, clicks, items, 18,
               Material.GOLD_INGOT,
               messages.apply("§a转入100", "stock-market.home-a581bd1fbc54"),
               messages.apply("从狗头币余额转入股市钱包", "stock-market.home-efba702c5d0a"),
               () -> deposit.accept( 10000L)
            );
            button(inventory, clicks, items, 19,
               Material.GOLD_BLOCK,
               messages.apply("§a转入1000", "stock-market.home-351ea418a1c0"),
               messages.apply("从狗头币余额转入股市钱包", "stock-market.home-efba702c5d0a"),
               () -> deposit.accept( 100000L)
            );
            button(inventory, clicks, items, 25,
               Material.EMERALD,
               messages.apply("§e转出100", "stock-market.home-86275a07e9f7"),
               messages.apply("转出股市钱包中的可用余额", "stock-market.home-59b1ace427de"),
               () -> withdraw.accept( 10000L)
            );
            button(inventory, clicks, items, 26,
               Material.EMERALD_BLOCK,
               messages.apply("§e转出全部可用余额", "stock-market.home-f6ad90be9475"),
               messages.apply("不自动卖出持仓", "stock-market.home-96c0b4458bcf"),
               () -> withdrawAll.run()
            );
   }
   private static void button(Inventory inventory, Map<Integer,Runnable> clicks, ItemFactory items,
       int slot, Material material, String name, String lore, Runnable action) {
      inventory.setItem(slot, items.create(material,name,lore));
      clicks.put(slot,action);
   }
}
