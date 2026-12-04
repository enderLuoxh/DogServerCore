package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class TpaModule extends AbstractModule implements Listener {
   private final Map<UUID, TpaModule.Request> pending = new ConcurrentHashMap<>();
   private final Map<UUID, Inventory> selectors = new HashMap<>();
   private final Map<UUID, List<UUID>> selectorTargets = new HashMap<>();
   private final Map<UUID, Inventory> directions = new HashMap<>();
   private final Map<UUID, UUID> directionTargets = new HashMap<>();
   private final Map<UUID, Long> formCooldowns = new ConcurrentHashMap<>();

   public TpaModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "tpa";
   }

   @Override
   public void enable() {
      if (!this.plugin.getServer().getPluginManager().isPluginEnabled("floodgate")) {
         throw new IllegalStateException("Floodgate 未加载");
      }

      this.register(this);
   }

   @Override
   public void disable() {
      this.unregister(this);
      this.pending.clear();
      this.selectors.clear();
      this.selectorTargets.clear();
      this.directions.clear();
      this.directionTargets.clear();
      this.formCooldowns.clear();
   }

   public boolean execute(CommandSender var1) {
      if (var1 instanceof Player var2) {
         this.openSelector(var2);
         return true;
      } else {
         this.plugin.language().send(var1, "player-only");
         return true;
      }
   }

   private void openSelector(Player var1) {
      if (this.isWarzoneRestricted(var1)) {
         this.plugin.language().send(var1, "tpa.warzone-blocked");
      } else {
         ArrayList<Player> var2 = new ArrayList<>(this.plugin.getServer().getOnlinePlayers());
         var2.removeIf(var2x -> var2x.getUniqueId().equals(var1.getUniqueId()) || this.isWarzoneRestricted(var2x));
         if (var2.isEmpty()) {
            this.plugin.language().send(var1, "tpa.no-online-player");
         } else if (this.isBedrock(var1)) {
            if (this.formAllowed(var1)) {
               List var10 = var2.stream().map(OfflinePlayer::getUniqueId).toList();
               Builder var11 = SimpleForm.builder().title("§b玩家互传").content("§7先选择好友，下一页再选择传送方向：");

               for (Player var13 : (java.lang.Iterable<Player>) var2) {
                  var11.button("§f" + var13.getName(), Type.PATH, "textures/items/name_tag");
               }

               var11.validResultHandler(
                  var3x -> {
                     this.releaseForm(var1);
                     int var4x = var3x.clickedButtonId();
                     if (var4x >= 0 && var4x < var10.size()) {
                        this.plugin
                           .getServer()
                           .getScheduler()
                           .runTask(this.plugin, () -> this.openDirection(var1, this.plugin.getServer().getPlayer((UUID)var10.get(var4x))));
                     }
                  }
               );
               var11.closedResultHandler(() -> this.releaseForm(var1));
               FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var11.build());
            }
         } else {
            int var3 = Math.min(54, Math.max(9, (var2.size() + 8) / 9 * 9));
            Inventory var4 = this.plugin.getServer().createInventory(null, var3, "玩家互传 - 选择好友");
            ArrayList var5 = new ArrayList();

            for (int var6 = 0; var6 < Math.min(var3, var2.size()); var6++) {
               Player var7 = (Player)var2.get(var6);
               var5.add(var7.getUniqueId());
               ItemStack var8 = new ItemStack(Material.PLAYER_HEAD);
               SkullMeta var9 = (SkullMeta)var8.getItemMeta();
               var9.setOwningPlayer(var7);
               var9.setDisplayName("§f" + var7.getName());
               var8.setItemMeta(var9);
               var4.setItem(var6, var8);
            }

            this.selectors.put(var1.getUniqueId(), var4);
            this.selectorTargets.put(var1.getUniqueId(), var5);
            var1.openInventory(var4);
         }
      }
   }

   private void openDirection(Player var1, Player var2) {
      if (var2 == null || !var2.isOnline()) {
         this.plugin.language().send(var1, "tpa.player-offline");
      } else if (!this.isBedrock(var1)) {
         Inventory var4 = this.plugin.getServer().createInventory(null, 9, "选择传送方向");
         var4.setItem(2, this.item(Material.ENDER_PEARL, "§a我传送到 " + var2.getName() + " 身边"));
         var4.setItem(6, this.item(Material.COMPASS, "§b让 " + var2.getName() + " 传送到我身边"));
         this.directions.put(var1.getUniqueId(), var4);
         this.directionTargets.put(var1.getUniqueId(), var2.getUniqueId());
         var1.openInventory(var4);
      } else if (this.formAllowed(var1)) {
         Builder var3 = SimpleForm.builder()
            .title("§6选择传送方向")
            .content("§f好友：§e" + var2.getName() + "\n§7请看清楚谁传送到谁：")
            .button("§a我传送到 " + var2.getName() + " 身边", Type.PATH, "textures/items/ender_pearl")
            .button("§b让 " + var2.getName() + " 传送到我身边", Type.PATH, "textures/items/compass_item")
            .button("§7返回上一页", Type.PATH, "textures/blocks/barrier");
         var3.validResultHandler(var3x -> {
            this.releaseForm(var1);
            this.plugin.getServer().getScheduler().runTask(this.plugin, () -> {
               if (var3x.clickedButtonId() == 2) {
                  Bukkit.dispatchCommand(var1, "dgeysermenu open teleport");
               } else {
                  this.createRequest(var1, var2, var3x.clickedButtonId() == 1);
               }
            });
         });
         var3.closedResultHandler(() -> this.releaseForm(var1));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var3.build());
      }
   }

   @EventHandler
   public void onClick(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         UUID var8 = var2.getUniqueId();
         Inventory var4 = this.selectors.get(var8);
         if (var4 != null && var1.getView().getTopInventory() == var4) {
            var1.setCancelled(true);
            int var9 = var1.getRawSlot();
            List var10 = this.selectorTargets.get(var8);
            if (var10 != null && var9 >= 0 && var9 < var10.size()) {
               var2.closeInventory();
               this.openDirection(var2, this.plugin.getServer().getPlayer((UUID)var10.get(var9)));
            }
         } else {
            Inventory var5 = this.directions.get(var8);
            if (var5 != null && var1.getView().getTopInventory() == var5) {
               var1.setCancelled(true);
               int var6 = var1.getRawSlot();
               if (var6 == 2 || var6 == 6) {
                  Player var7 = this.plugin.getServer().getPlayer(this.directionTargets.get(var8));
                  var2.closeInventory();
                  this.createRequest(var2, var7, var6 == 6);
               }
            }
         }
      }
   }

   @EventHandler
   public void onClose(InventoryCloseEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      if (this.selectors.get(var2) == var1.getInventory()) {
         this.selectors.remove(var2);
         this.selectorTargets.remove(var2);
      }

      if (this.directions.get(var2) == var1.getInventory()) {
         this.directions.remove(var2);
         this.directionTargets.remove(var2);
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      UUID var2 = var1.getPlayer().getUniqueId();
      this.pending.remove(var2);
      this.pending.entrySet().removeIf(var1x -> var1x.getValue().sender().equals(var2));
      this.selectors.remove(var2);
      this.selectorTargets.remove(var2);
      this.directions.remove(var2);
      this.directionTargets.remove(var2);
      this.formCooldowns.remove(var2);
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void onPlayerCommand(PlayerCommandPreprocessEvent var1) {
      String var2 = var1.getMessage().substring(1).trim();
      int var3 = var2.indexOf(32);
      String var4 = (var3 < 0 ? var2 : var2.substring(0, var3)).toLowerCase(Locale.ROOT);
      int var5 = var4.lastIndexOf(58);
      if (var5 >= 0) {
         var4 = var4.substring(var5 + 1);
      }

      String var6 = var3 < 0 ? "" : this.unquote(var2.substring(var3 + 1).trim());
      if (var4.equals("tpa") || var4.equals("tpahere")) {
         if (!var1.getPlayer().hasPermission("essentials.tpa")) {
            return;
         }

         var1.setCancelled(true);
         if (this.isWarzoneRestricted(var1.getPlayer())) {
            this.plugin.language().send(var1.getPlayer(), "tpa.warzone-blocked");
            return;
         }

         Player var7 = this.find(var6);
         if (var7 == null) {
            var1.getPlayer().sendMessage(this.plugin.language().text("tpa.not-found", Map.of("player", var6)));
         } else {
            this.createRequest(var1.getPlayer(), var7, var4.equals("tpahere"));
         }
      } else if (var4.equals("tpaccept")) {
         if (!var1.getPlayer().hasPermission("essentials.tpa")) {
            return;
         }

         var1.setCancelled(true);
         if (this.isWarzoneRestricted(var1.getPlayer())) {
            this.pending.remove(var1.getPlayer().getUniqueId());
            this.plugin.language().send(var1.getPlayer(), "tpa.warzone-blocked");
            return;
         }

         this.accept(var1.getPlayer());
      } else if (var4.equals("tpdeny")) {
         if (!var1.getPlayer().hasPermission("essentials.tpa")) {
            return;
         }

         var1.setCancelled(true);
         this.deny(var1.getPlayer());
      }
   }

   private void createRequest(Player var1, Player var2, boolean var3) {
      if (var1 != null && var2 != null && !var1.getUniqueId().equals(var2.getUniqueId())) {
         if (!this.isWarzoneRestricted(var1) && !this.isWarzoneRestricted(var2)) {
            this.pending.put(var2.getUniqueId(), new TpaModule.Request(var1.getUniqueId(), var3, System.currentTimeMillis() + 120000L));
            var1.sendMessage(this.plugin.language().text(var3 ? "tpa.sent-here" : "tpa.sent-to", Map.of("player", var2.getName())));
            this.showRequest(var2, var1, var3);
         } else {
            this.plugin.language().send(var1, "tpa.warzone-blocked");
         }
      } else {
         if (var1 != null) {
            this.plugin.language().send(var1, "tpa.self");
         }
      }
   }

   private void showRequest(Player var1, Player var2, boolean var3) {
      String var4 = this.plugin.language().text(var3 ? "tpa.request-here" : "tpa.request-to", Map.of("player", var2.getName()));
      if (this.isBedrock(var1) && this.formAllowed(var1)) {
         Builder var5 = SimpleForm.builder()
            .title("§6玩家传送申请")
            .content(var4 + "\n§7申请两分钟内有效。")
            .button("§a接受传送", Type.PATH, "textures/ui/confirm")
            .button("§c拒绝传送", Type.PATH, "textures/ui/cancel");
         var5.validResultHandler(var2x -> {
            this.releaseForm(var1);
            this.plugin.getServer().getScheduler().runTask(this.plugin, () -> {
               if (var2x.clickedButtonId() == 0) {
                  this.accept(var1);
               } else {
                  this.deny(var1);
               }
            });
         });
         var5.closedResultHandler(() -> this.releaseForm(var1));
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var5.build());
      } else {
         var1.sendMessage(var4);
         this.plugin.language().send(var1, "tpa.java-actions");
      }
   }

   private void accept(Player var1) {
      TpaModule.Request var2 = this.pending.remove(var1.getUniqueId());
      if (var2 != null && var2.expiresAt >= System.currentTimeMillis()) {
         Player var3 = this.plugin.getServer().getPlayer(var2.sender);
         if (var3 == null) {
            this.plugin.language().send(var1, "tpa.sender-offline");
         } else {
            Player var4 = var2.here ? var1 : var3;
            Player var5 = var2.here ? var3 : var1;
            if (!this.isWarzoneRestricted(var4) && !this.isWarzoneRestricted(var5)) {
               var4.sendMessage(this.plugin.language().text("tpa.countdown", Map.of("player", var5.getName())));
               var5.sendMessage(this.plugin.language().text("tpa.accepted", Map.of("player", var4.getName())));
               this.plugin.getServer().getScheduler().runTaskLater(this.plugin, () -> {
                  if (var4.isOnline() && var5.isOnline() && !this.isWarzoneRestricted(var4) && !this.isWarzoneRestricted(var5)) {
                     Location var3x = var5.getLocation().clone();
                     var4.teleportAsync(var3x).thenAccept(var3xx -> this.plugin.getServer().getScheduler().runTask(this.plugin, () -> {
                        if (var4.isOnline()) {
                           this.plugin.language().send(var4, var3xx ? "tpa.success" : "tpa.failed");
                           if (var3xx && var5.isOnline()) {
                              this.plugin.language().send(var5, "tpa.arrived");
                           }
                        }
                     }));
                  } else {
                     if (var4.isOnline()) {
                        this.plugin.language().send(var4, "tpa.warzone-blocked");
                     }
                  }
               }, 60L);
            } else {
               this.plugin.language().send(var1, "tpa.warzone-blocked");
            }
         }
      } else {
         this.plugin.language().send(var1, "tpa.none");
      }
   }

   private void deny(Player var1) {
      TpaModule.Request var2 = this.pending.remove(var1.getUniqueId());
      this.plugin.language().send(var1, "tpa.denied");
      if (var2 != null) {
         Player var3 = this.plugin.getServer().getPlayer(var2.sender);
         if (var3 != null) {
            var3.sendMessage(this.plugin.language().text("tpa.denied-notify", Map.of("player", var1.getName())));
         }
      }
   }

   private Player find(String var1) {
      for (Player var3 : this.plugin.getServer().getOnlinePlayers()) {
         if (var3.getName().equalsIgnoreCase(var1)) {
            return var3;
         }
      }

      return null;
   }

   private boolean isWarzoneRestricted(Player var1) {
      return var1 != null && (this.plugin.warzone().isActive(var1) || this.plugin.warzone().isWarzoneWorld(var1.getWorld()));
   }

   private boolean isBedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (Throwable var3) {
         return false;
      }
   }

   private boolean formAllowed(Player var1) {
      long var2 = System.currentTimeMillis();
      long var4 = this.formCooldowns.getOrDefault(var1.getUniqueId(), 0L);
      if (var2 - var4 < 750L) {
         return false;
      }

      this.formCooldowns.put(var1.getUniqueId(), var2);
      return true;
   }

   private void releaseForm(Player var1) {
      this.formCooldowns.remove(var1.getUniqueId());
   }

   private String unquote(String var1) {
      return var1.length() >= 2 && var1.startsWith("\"") && var1.endsWith("\"") ? var1.substring(1, var1.length() - 1) : var1;
   }

   private ItemStack item(Material var1, String var2) {
      ItemStack var3 = new ItemStack(var1);
      ItemMeta var4 = var3.getItemMeta();
      var4.setDisplayName(var2);
      var3.setItemMeta(var4);
      return var3;
   }

   private record Request(UUID sender, boolean here, long expiresAt) {
   }
}
