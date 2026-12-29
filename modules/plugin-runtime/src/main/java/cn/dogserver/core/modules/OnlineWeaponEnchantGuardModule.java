package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.CoreKernel.Slot;
import cn.dogserver.core.performance.EnchantAuditBuffer;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Map;
import java.util.Map.Entry;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.ItemMeta;

public final class OnlineWeaponEnchantGuardModule extends AbstractModule {
   private static final String JOB = "online-weapon-enchant-guard:audit";
   private static final Map<String, Integer> VANILLA_LIMITS = Map.ofEntries(
      Map.entry("protection", 4),
      Map.entry("fire_protection", 4),
      Map.entry("feather_falling", 4),
      Map.entry("blast_protection", 4),
      Map.entry("projectile_protection", 4),
      Map.entry("respiration", 3),
      Map.entry("aqua_affinity", 1),
      Map.entry("thorns", 3),
      Map.entry("depth_strider", 3),
      Map.entry("frost_walker", 2),
      Map.entry("soul_speed", 3),
      Map.entry("swift_sneak", 3),
      Map.entry("sharpness", 5),
      Map.entry("smite", 5),
      Map.entry("bane_of_arthropods", 5),
      Map.entry("knockback", 2),
      Map.entry("fire_aspect", 2),
      Map.entry("looting", 3),
      Map.entry("sweeping_edge", 3),
      Map.entry("efficiency", 5),
      Map.entry("silk_touch", 1),
      Map.entry("unbreaking", 3),
      Map.entry("fortune", 3),
      Map.entry("power", 5),
      Map.entry("punch", 2),
      Map.entry("flame", 1),
      Map.entry("infinity", 1),
      Map.entry("luck_of_the_sea", 3),
      Map.entry("lure", 3),
      Map.entry("loyalty", 3),
      Map.entry("impaling", 5),
      Map.entry("riptide", 3),
      Map.entry("channeling", 1),
      Map.entry("multishot", 1),
      Map.entry("quick_charge", 3),
      Map.entry("piercing", 4),
      Map.entry("mending", 1),
      Map.entry("binding_curse", 1),
      Map.entry("vanishing_curse", 1),
      Map.entry("density", 5),
      Map.entry("breach", 4),
      Map.entry("wind_burst", 3),
      Map.entry("lunge", 3)
   );
   private int nextPlayer;
   private int playersPerSecond;
   private Path auditFile;

   public OnlineWeaponEnchantGuardModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "online-weapon-enchant-guard";
   }

   @Override
   public void enable() {
      this.playersPerSecond = Math.max(
         1, Math.min(32, this.plugin.configFiles().module("protection").getInt("online-weapon-enchant-guard.players-per-second", 8))
      );
      this.auditFile = this.plugin.getDataFolder().toPath().resolve("audit/online-weapon-enchants.jsonl");
      this.nextPlayer = 0;
      this.plugin.kernel().onSecondGrid(this.id(), "online-weapon-enchant-guard:audit", Slot.T10, 20L, this::pulse);
   }

   @Override
   public void disable() {
      this.plugin.kernel().cancel(this.id(), "online-weapon-enchant-guard:audit");
      this.nextPlayer = 0;
   }

   private void pulse() {
      ArrayList var1 = new ArrayList<>(this.plugin.getServer().getOnlinePlayers());
      if (var1.isEmpty()) {
         this.nextPlayer = 0;
      } else {
         int var2 = Math.min(this.playersPerSecond, var1.size());

         for (int var3 = 0; var3 < var2; var3++) {
            if (this.nextPlayer >= var1.size()) {
               this.nextPlayer = 0;
            }

            Player var4 = (Player)var1.get(this.nextPlayer++);
            if (var4.isOnline()) {
               PlayerInventory var5 = var4.getInventory();

               for (int var6 = 0; var6 < var5.getSize(); var6++) {
                  ItemStack var7 = var5.getItem(var6);
                  ItemStack var8 = this.sanitize(var4, var7, "inventory/" + var6);
                  if (var8 != var7) {
                     var5.setItem(var6, var8);
                  }
               }

               ItemStack var9 = var4.getItemOnCursor();
               ItemStack var10 = this.sanitize(var4, var9, "cursor");
               if (var10 != var9) {
                  var4.setItemOnCursor(var10);
               }
            }
         }
      }
   }

   private ItemStack sanitize(Player var1, ItemStack var2, String var3) {
      if (var2 != null && !var2.getEnchantments().isEmpty() && isNormalWeapon(var2)) {
         ItemStack var4 = null;
         ArrayList var5 = new ArrayList();

         for (Entry var7 : var2.getEnchantments().entrySet()) {
            Enchantment var8 = (Enchantment)var7.getKey();
            if ("minecraft".equals(var8.getKey().getNamespace())) {
               Integer var9 = VANILLA_LIMITS.get(var8.getKey().getKey());
               if (var9 != null && (Integer)var7.getValue() > var9) {
                  if (var4 == null) {
                     var4 = var2.clone();
                  }

                  var4.removeEnchantment(var8);
                  var5.add(
                     "{\"time\":\""
                        + Instant.now()
                        + "\",\"player\":\""
                        + var1.getUniqueId()
                        + "\",\"name\":\""
                        + var1.getName()
                        + "\",\"location\":\""
                        + var3
                        + "\",\"item\":\""
                        + var2.getType().getKey()
                        + "\",\"enchantment\":\""
                        + var8.getKey()
                        + "\",\"level\":"
                        + var7.getValue()
                        + ",\"allowed\":"
                        + var9
                        + "}\n"
                  );
               }
            }
         }

         if (var4 != null) {
            try {
               EnchantAuditBuffer.deferredDirectories(this.auditFile.getParent());
               EnchantAuditBuffer.writeString(
                  this.auditFile, String.join("", var5), StandardCharsets.UTF_8, StandardOpenOption.CREATE, StandardOpenOption.APPEND
               );
            } catch (IOException var10) {
               this.plugin.getLogger().warning("在线武器异常附魔已清理，但独立审计写入失败：" + var10);
            }
         }

         return var4 == null ? var2 : var4;
      } else {
         return var2;
      }
   }

   private static boolean isNormalWeapon(ItemStack var0) {
      String var1 = var0.getType().name();
      boolean var2 = var1.endsWith("_SWORD")
         || var1.endsWith("_AXE")
         || var1.endsWith("_SPEAR")
         || var1.equals("BOW")
         || var1.equals("CROSSBOW")
         || var1.equals("TRIDENT")
         || var1.equals("MACE");
      if (!var2) {
         return false;
      }

      ItemMeta var3 = var0.getItemMeta();
      return var3 == null || !var3.hasCustomModelData() && !var3.hasItemModel() && var3.getPersistentDataContainer().getKeys().isEmpty();
   }
}
