package com.economyshop.gui;

import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

/** Deliberately uses the expected package but is loaded by the test plugin, not EconomyShop. */
public final class ForeignShopHolder implements InventoryHolder {
    public Inventory getInventory(){return null;}
}
