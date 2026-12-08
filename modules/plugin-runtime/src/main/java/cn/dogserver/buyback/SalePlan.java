package cn.dogserver.buyback;

import com.economyshop.model.ShopItem;
import java.util.*;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;

/** Exact slot plan for a single configured product; rollback does not need identity API availability. */
public final class SalePlan {
    private final Map<Integer, ItemStack> before = new LinkedHashMap<>(), after = new LinkedHashMap<>();
    private SalePlan() {}
    public static int count(Player player, ShopItem product) {
        int total = 0;
        for (ItemStack actual : player.getInventory().getStorageContents())
            if (SaleIdentity.matches(actual, product)) total = Math.addExact(total, actual.getAmount());
        return total;
    }
    public static SalePlan take(Player player, ShopItem product, int quantity) {
        if (quantity <= 0) return null;
        SalePlan plan = new SalePlan();
        ItemStack[] actual = player.getInventory().getStorageContents();
        for (int i=0; i<actual.length && quantity>0; i++) {
            ItemStack stack = actual[i];
            if (!SaleIdentity.matches(stack, product)) continue;
            int take = Math.min(quantity, stack.getAmount());
            plan.before.put(i, stack.clone());
            ItemStack rest = stack.clone(); rest.setAmount(rest.getAmount()-take);
            plan.after.put(i, rest.getAmount()==0 ? null : rest);
            quantity -= take;
        }
        if (quantity != 0) return null;
        for (var e : plan.before.entrySet())
            if (!Objects.equals(e.getValue(), player.getInventory().getItem(e.getKey()))
                || !SaleIdentity.matches(player.getInventory().getItem(e.getKey()), product)) return null;
        for (var e : plan.after.entrySet()) player.getInventory().setItem(e.getKey(), copy(e.getValue()));
        return plan;
    }
    public void restore(Player player) {
        for (var e : after.entrySet())
            if (!Objects.equals(e.getValue(), player.getInventory().getItem(e.getKey())))
                throw new IllegalStateException("Sale rollback inventory changed");
        for (var e : before.entrySet()) player.getInventory().setItem(e.getKey(), copy(e.getValue()));
    }
    private static ItemStack copy(ItemStack stack) { return stack==null ? null : stack.clone(); }
}