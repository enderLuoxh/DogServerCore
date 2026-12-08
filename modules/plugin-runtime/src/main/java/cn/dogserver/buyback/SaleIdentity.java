package cn.dogserver.buyback;

import com.economyshop.model.ShopItem;
import org.bukkit.inventory.ItemStack;

/** Explicit templates never share material-only prices with other identities. */
public final class SaleIdentity {
    private SaleIdentity() {}
    public static boolean matches(ItemStack actual, ShopItem product) {
        if (actual == null || product == null || actual.getAmount() <= 0
                || actual.getAmount() > actual.getMaxStackSize() || actual.getType() != product.getMaterial()) return false;
        if (product.getItemData() == null || product.getItemData().isBlank()) return ShulkerBuyback.plain(actual);
        try {
            ItemStack template = product.getDisplayItem();
            return template != null && template.getType() == actual.getType()
                    && actual.isSimilar(template) && CraftEngineItemIdentity.sameIdentity(actual, template);
        } catch (RuntimeException | LinkageError unavailable) { return false; }
    }
}