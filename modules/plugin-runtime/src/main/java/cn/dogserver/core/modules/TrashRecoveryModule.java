package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.io.BatchedYamlIO;
import cn.dogserver.experience.ExperienceMenus;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

public final class TrashRecoveryModule extends AbstractModule implements Listener {
   private static final String PULSE_JOB_ID = "trash-recovery-purge";
   private final Map<UUID, List<TrashRecoveryModule.Entry>> entries = new HashMap<>();
   private final AtomicLong saveGeneration = new AtomicLong();
   private final Object saveLock = new Object();
   private File dataFile;

   public TrashRecoveryModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "trash-recovery";
   }

   @Override
   public void enable() {
      this.plugin.migration().importLegacyConfig("DogTrashRecovery", "maintenance", "trash-recovery", "trash-recovery-config-v1");
      this.dataFile = this.plugin.migration().importLegacyData("DogTrashRecovery", "trash.yml", "trash-recovery.yml");
      this.load();
      this.register(this);
      long var1 = Math.max(5L, this.config().getLong("trash-recovery.purge-interval-minutes", 10L));
      this.plugin.kernel().onSecondGrid(this.id(), "trash-recovery-purge", var1 * 1200L, this::purgeAndSave);
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.plugin.kernel().cancel(this.id(), "trash-recovery-purge");
      this.saveSynchronously();
      this.entries.clear();
   }

   private YamlConfiguration config() {
      return this.plugin.configFiles().module("maintenance");
   }

   public void storeRecovered(UUID owner, ItemStack item) {
      if (this.stageRecovered(owner, item)) this.queueSave();
   }

   boolean stageRecovered(UUID var1, ItemStack var2) {
      if (var1 != null && var2 != null && !var2.getType().isAir() && var2.getAmount() >= 1) {
         this.purgeOwner(var1);
         List var3 = this.entries.computeIfAbsent(var1, var0 -> new ArrayList<>());
         var3.add(new TrashRecoveryModule.Entry(System.currentTimeMillis(), var2.clone()));
         int var4 = Math.max(1, this.config().getInt("trash-recovery.max-stacks-per-player", 54));

         while (var3.size() > var4) {
            var3.remove(0);
         }

         return true;
      }
      return false;
   }

   void flushRecovered() {
      this.queueSave();
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (var1 instanceof Player var3) {
         this.open(var3, 0);
         return true;
      } else {
         this.plugin.language().send(var1, "player-only");
         return true;
      }
   }

   private void open(Player var1, int var2) {
      this.purgeOwner(var1.getUniqueId());
      List var3 = this.entries.getOrDefault(var1.getUniqueId(), List.of());
      int var4 = Math.max(1, (var3.size() + 44) / 45);
      int var5 = Math.max(0, Math.min(var2, var4 - 1));
      Inventory var6 = Bukkit.createInventory(
         new TrashRecoveryModule.TrashHolder(var1.getUniqueId(), var5),
         54,
         this.plugin.language().text("trash.title", Map.of("page", Integer.toString(var5 + 1), "pages", Integer.toString(var4)))
      );

      for (int var7 = 0; var7 < 45; var7++) {
         int var8 = var5 * 45 + var7;
         if (var8 >= var3.size()) {
            break;
         }

         var6.setItem(var7, ((TrashRecoveryModule.Entry)var3.get(var8)).item().clone());
      }

      for (int var9 = 45; var9 < 54; var9++) {
         var6.setItem(var9, this.menuItem(Material.LIGHT_GRAY_STAINED_GLASS_PANE, " "));
      }

      if (var5 > 0) {
         var6.setItem(45, this.menuItem(Material.ARROW, this.plugin.language().text("trash.previous")));
      }

      var6.setItem(49, this.menuItem(Material.BARRIER, this.plugin.language().text("trash.close")));
      if (var5 + 1 < var4) {
         var6.setItem(53, this.menuItem(Material.ARROW, this.plugin.language().text("trash.next")));
      }

      var1.openInventory(var6);
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void onClick(InventoryClickEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof TrashRecoveryModule.TrashHolder var2 && var1.getWhoClicked() instanceof Player var3) {
         var1.setCancelled(true);
         if (var2.owner().equals(var3.getUniqueId()) && var1.getClickedInventory() == var1.getView().getTopInventory()) {
            int var11 = var1.getRawSlot();
            if (var11 == 45) {
               this.open(var3, var2.page() - 1);
            } else if (var11 == 49) {
               ExperienceMenus.trashBack(var3);
            } else if (var11 == 53) {
               this.open(var3, var2.page() + 1);
            } else if (var11 >= 0 && var11 < 45) {
               List var5 = this.entries.get(var3.getUniqueId());
               int var6 = var2.page() * 45 + var11;
               if (var5 != null && var6 < var5.size()) {
                  TrashRecoveryModule.Entry var7 = (TrashRecoveryModule.Entry)var5.get(var6);
                  HashMap var8 = var3.getInventory().addItem(var7.item().clone());
                  if (var8.isEmpty()) {
                     var5.remove(var6);
                     this.plugin.language().send(var3, "trash.recovered");
                  } else {
                     ItemStack var9 = ((ItemStack)var8.values().iterator().next()).clone();
                     var5.set(var6, new TrashRecoveryModule.Entry(var7.time(), var9));
                     this.plugin.language().send(var3, "trash.partial");
                  }

                  if (var5.isEmpty()) {
                     this.entries.remove(var3.getUniqueId());
                  }

                  this.queueSave();
                  var3.updateInventory();
                  this.plugin.getServer().getScheduler().runTask(this.plugin, () -> this.open(var3, var2.page()));
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = false)
   public void onDrag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder() instanceof TrashRecoveryModule.TrashHolder) {
         var1.setCancelled(true);
      }
   }

   private void purgeAndSave() {
      boolean var1 = false;

      for (UUID var3 : new ArrayList<>(this.entries.keySet())) {
         var1 |= this.purgeOwner(var3);
      }

      if (var1) {
         this.queueSave();
      }
   }

   private boolean purgeOwner(UUID var1) {
      var var2 = this.entries.get(var1);
      if (var2 == null) {
         return false;
      }

      int var3 = var2.size();
      long var4 = System.currentTimeMillis() - Math.max(1L, this.config().getLong("trash-recovery.retention-hours", 1L)) * 3600000L;
      var2.removeIf(var2x -> var2x.time() < var4);
      if (var2.isEmpty()) {
         this.entries.remove(var1);
      }

      return var3 != var2.size();
   }

   private void load() {
      this.entries.clear();
      if (this.dataFile.isFile()) {
         YamlConfiguration var1 = YamlConfiguration.loadConfiguration(this.dataFile);

         for (String var3 : var1.getKeys(false)) {
            try {
               UUID var4 = UUID.fromString(var3);
               ArrayList var5 = new ArrayList();

               for (Map var7 : var1.getMapList(var3)) {
                  Object var8 = var7.get("time");
                  Object var9 = var7.get("item");
                  if (var8 instanceof Number var10 && var9 instanceof ItemStack var11) {
                     var5.add(new TrashRecoveryModule.Entry(var10.longValue(), var11.clone()));
                  }
               }

               if (!var5.isEmpty()) {
                  this.entries.put(var4, var5);
               }
            } catch (RuntimeException var12) {
               this.plugin.getLogger().warning("忽略损坏的掉落物找回记录: " + var3);
            }
         }

         this.purgeAndSave();
         this.plugin.getLogger().info("已加载掉落物找回数据：玩家 " + this.entries.size() + " 名。");
      }
   }

   private void queueSave() {
      if (this.dataFile != null) {
         BatchedYamlIO.save(this.plugin, this.dataFile, this.snapshotYaml());
      }
   }

   private void saveSynchronously() {
      if (this.dataFile != null) {
         try {
            BatchedYamlIO.saveNow(this.plugin, this.dataFile, this.snapshotYaml());
         } catch (IOException var2) {
            throw new IllegalStateException("掉落物找回保存失败，原文件保留", var2);
         }
      }
   }

   private YamlConfiguration snapshotYaml() {
      YamlConfiguration var1 = new YamlConfiguration();

      for (Map.Entry var3 : this.entries.entrySet()) {
         ArrayList var4 = new ArrayList();

         for (TrashRecoveryModule.Entry var6 : (java.lang.Iterable<TrashRecoveryModule.Entry>) (List)var3.getValue()) {
            LinkedHashMap var7 = new LinkedHashMap();
            var7.put("time", var6.time());
            var7.put("item", var6.item().clone());
            var4.add(var7);
         }

         var1.set(((UUID)var3.getKey()).toString(), var4);
      }

      return var1;
   }

   private void writeAtomically(File var1, String var2) {
      if (var1 != null) {
         try {
            Files.createDirectories(var1.toPath().getParent());
            File var3 = new File(var1.getParentFile(), var1.getName() + ".tmp");
            Files.writeString(var3.toPath(), var2, StandardCharsets.UTF_8);

            try {
               Files.move(var3.toPath(), var1.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (IOException var5) {
               Files.move(var3.toPath(), var1.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
         } catch (IOException var6) {
            this.plugin.getLogger().severe("保存掉落物找回数据失败: " + var6.getMessage());
         }
      }
   }

   private ItemStack menuItem(Material var1, String var2) {
      ItemStack var3 = new ItemStack(var1);
      ItemMeta var4 = var3.getItemMeta();
      var4.setDisplayName(var2);
      var3.setItemMeta(var4);
      return var3;
   }

   private record Entry(long time, ItemStack item) {
   }

   private record TrashHolder(UUID owner, int page) implements InventoryHolder {
      @Override
      public Inventory getInventory() {
         return null;
      }
   }
}
