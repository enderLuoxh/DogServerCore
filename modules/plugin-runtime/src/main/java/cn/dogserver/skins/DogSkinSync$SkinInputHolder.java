package cn.dogserver.skins;

import java.util.UUID;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;

final class DogSkinSync$SkinInputHolder implements InventoryHolder {
   private final UUID playerId;
   private Inventory inventory;

   private DogSkinSync$SkinInputHolder(UUID var1) {
      this.playerId = var1;
   }

   @Override
   public Inventory getInventory() {
      return this.inventory;
   }
}
