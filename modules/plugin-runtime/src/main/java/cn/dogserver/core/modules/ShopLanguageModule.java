package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.ChatColor;
import org.bukkit.entity.HumanEntity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.plugin.Plugin;

/** Localizes ordinary EconomyShop products, without renaming other plugins' menus. */
public final class ShopLanguageModule extends AbstractModule implements Listener {
    private final Set<Inventory> queued=new HashSet<>();
    private boolean closed;
    public ShopLanguageModule(DogServerCore plugin){super(plugin);}
    public String id(){return "shop-language";}
    public void enable(){closed=false;register(this);}
    public void disable(){closed=true;queued.clear();unregister(this);}

    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void onOpen(InventoryOpenEvent event){schedule(event.getPlayer(),event.getInventory());}
    // GUI plugins cancel their clicks even when updating the displayed products.
    @EventHandler(priority=EventPriority.MONITOR)
    public void onClick(InventoryClickEvent event){schedule(event.getWhoClicked(),event.getInventory());}

    private boolean shopInventory(Inventory inventory) {
        if(inventory==null)return false;
        InventoryHolder holder=inventory.getHolder(false);
        if(holder==null||!holder.getClass().getName().startsWith("com.economyshop.gui."))return false;
        Plugin shop=Bukkit.getPluginManager().getPlugin("EconomyShop");
        return shop!=null&&shop.isEnabled()&&holder.getClass().getClassLoader()==shop.getClass().getClassLoader();
    }
    private void schedule(HumanEntity player,Inventory inventory) {
        // Reject stock/task/storage/player inventories before scheduling or scanning.
        if(closed||!shopInventory(inventory)||!queued.add(inventory))return;
        tasks().next(()->{
            queued.remove(inventory);
            if(closed||!player.isValid()||!player.getOpenInventory().getTopInventory().equals(inventory))return;
            translateInventory(inventory);
        });
    }
    private void translateInventory(Inventory inventory) {
        if(!shopInventory(inventory))return;
        for(int slot=0;slot<inventory.getSize();slot++) {
            ItemStack item=inventory.getItem(slot);
            if(translateProduct(item))inventory.setItem(slot,item);
        }
    }
    private static String plain(Component component) {
        return ChatColor.stripColor(PlainTextComponentSerializer.plainText().serialize(component));
    }
    private static boolean defaultName(Component component,String material) {
        if(component==null)return true;
        if(component instanceof TranslatableComponent)return false;
        return plain(component).replace("_","").replace(" ","").toLowerCase(Locale.ROOT).equals(material);
    }
    private boolean translateProduct(ItemStack item) {
        if(item==null||item.getType().isAir()||!item.hasItemMeta())return false;
        ItemMeta meta=item.getItemMeta();
        // Keep configured product names, company labels, CE names and action buttons.
        String material=item.getType().name().replace("_","").toLowerCase(Locale.ROOT);
        if(meta.hasDisplayName()&&!defaultName(meta.displayName(),material))return false;
        if(meta.hasItemName()&&!defaultName(meta.itemName(),material))return false;
        if(!meta.getPersistentDataContainer().isEmpty())return false;
        List<String> lore=meta.getLore();
        if(lore==null||lore.stream().noneMatch(line->{
            String text=ChatColor.stripColor(line);
            return text!=null&&(text.contains("买入")||text.contains("卖出")||text.contains("Buy")||text.contains("Sell")||text.contains("库存"));
        }))return false;
        meta.displayName(Component.translatable(item.translationKey()).color(NamedTextColor.WHITE).decoration(TextDecoration.ITALIC,false));
        return item.setItemMeta(meta);
    }
}
