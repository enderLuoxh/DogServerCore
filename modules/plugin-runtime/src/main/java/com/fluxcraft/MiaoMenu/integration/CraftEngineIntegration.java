package com.fluxcraft.MiaoMenu.integration;

import com.fluxcraft.MiaoMenu.MiaoMenu;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

public final class CraftEngineIntegration {
   private final MiaoMenu plugin;
   private final boolean enabled;
   private final Material fallbackMaterial;
   private Boolean craftEngineAvailable;

   public CraftEngineIntegration(MiaoMenu var1, boolean var2, Material var3) {
      this.plugin = var1;
      this.enabled = var2;
      this.fallbackMaterial = var3;
      this.craftEngineAvailable = null;
   }

   @NotNull
   public ItemStack getItemStack(@NotNull String var1) {
      if (!this.enabled) {
         return this.getVanillaItemStack(var1);
      }

      ItemStack var2;
      return this.isCraftEngineItem(var1) && (var2 = this.getCraftEngineItem(var1)) != null ? var2 : this.getVanillaItemStack(var1);
   }

   @Nullable
   private ItemStack getCraftEngineItem(@NotNull String var1) {
      if (!this.isCraftEngineAvailable()) {
         return null;
      }

      try {
         ClassLoader var2 = this.plugin.getServer().getPluginManager().getPlugin("CraftEngine").getClass().getClassLoader();
         Class var3 = Class.forName("net.momirealms.craftengine.core.util.Key", true, var2);
         Object var4 = var3.getMethod("of", String.class).invoke(null, var1);
         Class var5 = Class.forName("net.momirealms.craftengine.bukkit.api.CraftEngineItems", true, var2);
         Object var6 = var5.getMethod("byId", var3).invoke(null, var4);
         if (var6 != null) {
            return (ItemStack)var6.getClass().getMethod("buildItemStack").invoke(var6);
         }
      } catch (Exception var7) {
         this.plugin.getLogger().fine("Failed to get CraftEngine item: " + var1);
      }

      return null;
   }

   @NotNull
   private ItemStack getVanillaItemStack(@NotNull String var1) {
      Material var2 = Material.matchMaterial(var1);
      return var2 != null ? new ItemStack(var2) : new ItemStack(this.fallbackMaterial);
   }

   private boolean isCraftEngineItem(@NotNull String var1) {
      return var1.contains(":");
   }

   private boolean isCraftEngineAvailable() {
      if (this.craftEngineAvailable == null) {
         this.craftEngineAvailable = this.plugin.getServer().getPluginManager().isPluginEnabled("CraftEngine");
         if (this.craftEngineAvailable) {
            this.plugin.getLogger().info("CraftEngine integration enabled.");
         } else {
            this.plugin.getLogger().fine("CraftEngine not available, falling back to vanilla materials.");
         }
      }

      return this.craftEngineAvailable;
   }
}
