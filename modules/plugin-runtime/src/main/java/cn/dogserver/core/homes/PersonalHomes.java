package cn.dogserver.core.homes;

import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.YamlDataFile;
import com.earth2me.essentials.Essentials;
import com.earth2me.essentials.User;
import com.earth2me.essentials.utils.LocationUtil;
import com.earth2me.essentials.utils.StringUtil;
import fr.xephi.authme.api.v3.AuthMeApi;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import net.essentialsx.api.v2.events.HomeModifyEvent;
import net.essentialsx.api.v2.events.HomeModifyEvent.HomeModifyCause;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.PrepareAnvilEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.MenuType;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.view.AnvilView;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.SimpleForm.Builder;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class PersonalHomes implements Listener {
   private static PersonalHomes instance;
   private final DogServerCore core;
   private final Essentials essentials;
   private final YamlDataFile labelStore;
   private final YamlConfiguration labels;
   private final Map<UUID, PersonalHomes.Input> inputs = new HashMap<>();
   private final Map<UUID, UUID> forms = new HashMap<>();
   private final Map<UUID, PersonalHomes.PendingName> commandNames = new HashMap<>();

   private PersonalHomes(DogServerCore var1, Essentials var2) {
      this.core = var1;
      this.essentials = var2;
      this.labelStore = new YamlDataFile(var1, new File(var1.getDataFolder(), "data/personal-home-names.yml"));
      this.labels = this.labelStore.data();
   }

   public static void enable(DogServerCore var0) {
      if (Bukkit.getPluginManager().getPlugin("Essentials") instanceof Essentials var1) {
         instance = new PersonalHomes(var0, var1);
         Bukkit.getPluginManager().registerEvents(instance, var0);
      }

      HomeCommandBridge.install(var0, instance);
   }

   public static void disable() {
      HomeCommandBridge.uninstall();
      PersonalHomes var0 = instance;
      instance = null;
      if (var0 != null) {
         for (Player var2 : Bukkit.getOnlinePlayers()) {
            Inventory var3 = var2.getOpenInventory().getTopInventory();
            if (var3.getHolder(false) instanceof PersonalHomes.Page || var0.inputs.containsKey(var2.getUniqueId())) {
               var2.closeInventory();
            }
         }

         var0.inputs.values().forEach(var0x -> var0x.inventory.clear());
         var0.inputs.clear();
         var0.forms.clear();
         var0.commandNames.clear();
         HandlerList.unregisterAll(var0);
      }
   }

   public static boolean open(Player var0, String var1) {
      if (instance == null || !"homes".equalsIgnoreCase(var1)) {
         return false;
      }

      if (!instance.ready(var0)) {
         return true;
      }

      instance.list(var0, 0);
      return true;
   }

   public static int unlocked(long var0) {
      return (int)Math.min(50L, 5L + Math.max(0L, var0) / 36000L * 5L);
   }

   private boolean ready(Player var1) {
      if (Bukkit.getPluginManager().isPluginEnabled("AuthMe") && !AuthMeApi.getInstance().isAuthenticated(var1)) {
         var1.sendMessage("§c请先完成登录。");
         return false;
      } else {
         return true;
      }
   }

   private int limit(Player var1) {
      return unlocked(var1.getStatistic(Statistic.PLAY_ONE_MINUTE));
   }

   private User user(Player var1) {
      return this.essentials.getUser(var1);
   }

   private boolean bedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (RuntimeException var3) {
         return false;
      }
   }

   private void sync(Player var1, Runnable var2) {
      if (this.core.isEnabled()) {
         Bukkit.getScheduler().runTask(this.core, () -> {
            if (instance == this && var1.isOnline()) {
               var2.run();
            }
         });
      }
   }

   private String labelKey(Player var1, String var2) {
      return var1.getUniqueId() + "." + Base64.getUrlEncoder().withoutPadding().encodeToString(var2.getBytes(StandardCharsets.UTF_8));
   }

   private String label(Player var1, String var2) {
      return this.labels.getString(this.labelKey(var1, var2), var2);
   }

   private void setLabel(Player var1, String var2, String var3) {
      this.labels.set(this.labelKey(var1, var2), var3);
      this.labelStore.saveAsync("personal home display names");
   }

   private boolean duplicate(Player var1, String var2, String var3) {
      return this.names(var1).stream().anyMatch(var4 -> !var4.equals(var3) && (var4.equalsIgnoreCase(var2) || this.label(var1, var4).equalsIgnoreCase(var2)));
   }

   private List<String> names(Player var1) {
      return new ArrayList<>(this.user(var1).getHomes());
   }

   List<String> homeSuggestions(Player player, String prefix) {
      User user = this.user(player);
      if (!user.isAuthorized("essentials.home")) {
         return List.of();
      }

      List<String> suggestions = new ArrayList<>();
      for (String key : this.names(player)) {
         Location home = user.getHome(key);
         if (home == null || home.getWorld() == null) {
            continue;
         }
         if (player.getWorld() != home.getWorld()
               && this.essentials.getSettings().isWorldHomePermissions()
               && !user.isAuthorized("essentials.worlds." + home.getWorld().getName())) {
            continue;
         }
         String displayName = this.label(player, key);
         if (displayName.regionMatches(true, 0, prefix, 0, prefix.length()) && !suggestions.contains(displayName)) {
            suggestions.add(displayName);
         }
      }

      if (user.isAuthorized("essentials.home.bed")
            && "bed".regionMatches(true, 0, prefix, 0, prefix.length())
            && !suggestions.contains("bed")) {
         suggestions.add("bed");
      }

      suggestions.sort(String.CASE_INSENSITIVE_ORDER);
      return suggestions;
   }

   private String quota(Player var1) {
      long var2 = Math.max(0, var1.getStatistic(Statistic.PLAY_ONE_MINUTE));
      return "已设置 "
         + this.names(var1).size()
         + "/"
         + this.limit(var1)
         + " 个，总上限 50 个"
         + (this.limit(var1) == 50 ? "\n已全部解锁" : "\n再游玩 " + (36000L - var2 % 36000L + 1199L) / 1200L + " 分钟解锁 5 个");
   }

   private ItemStack item(Material var1, String var2, String... var3) {
      ItemStack var4 = new ItemStack(var1);
      ItemMeta var5 = var4.getItemMeta();
      var5.setDisplayName(var2);
      var5.setLore(Arrays.asList(var3));
      var4.setItemMeta(var5);
      return var4;
   }

   private PersonalHomes.Page page(Player var1, int var2, String var3) {
      PersonalHomes.Page var4 = new PersonalHomes.Page(var1.getUniqueId());
      var4.inventory = Bukkit.createInventory(var4, var2, Component.text(var3));
      return var4;
   }

   private void button(PersonalHomes.Page var1, int var2, Material var3, String var4, Runnable var5, String... var6) {
      var1.inventory.setItem(var2, this.item(var3, var4, var6));
      var1.actions.put(var2, var5);
   }

   private void list(Player var1, int var2) {
      List var3 = this.names(var1);
      int var4 = Math.max(1, (var3.size() + 35) / 36);
      int var5 = Math.max(0, Math.min(var2, var4 - 1));
      if (this.bedrock(var1)) {
         ArrayList var9 = new ArrayList();
         this.show(var1, this.bedrockList(var1, var3, var5, var4, var9), var9);
      } else {
         PersonalHomes.Page var6 = this.page(var1, 54, "个人家园 " + (var5 + 1) + "/" + var4);

         for (int var7 = var5 * 36; var7 < Math.min(var3.size(), (var5 + 1) * 36); var7++) {
            String var8 = (String)var3.get(var7);
            this.button(var6, var7 % 36, Material.RED_BED, "§b" + this.label(var1, var8), () -> this.detail(var1, var8, var5), "§7点击查看：传送 / 改名 / 删除");
         }

         this.button(var6, 49, Material.COMPASS, "§a设置脚下坐标为家园", () -> this.createInput(var1), this.quota(var1).split("\n"));
         this.button(var6, 50, Material.BARRIER, "§7返回传送菜单", () -> var1.performCommand("dgeysermenu open teleport"));
         if (var5 > 0) {
            this.button(var6, 45, Material.PAPER, "上一页", () -> this.list(var1, var5 - 1));
         }

         if (var5 + 1 < var4) {
            this.button(var6, 53, Material.PAPER, "下一页", () -> this.list(var1, var5 + 1));
         }

         var1.openInventory(var6.inventory);
      }
   }

   private Builder bedrockList(Player var1, List<String> var2, int var3, int var4, List<Runnable> var5) {
      Builder var6 = SimpleForm.builder().title("§6个人家园 " + (var3 + 1) + "/" + var4).content(this.quota(var1));
      this.add(var6, var5, "§a添加脚下位置\n§7输入名称后保存为家园", "textures/items/compass_item", () -> this.createInput(var1));

      for (String var8 : var2.subList(var3 * 36, Math.min(var2.size(), (var3 + 1) * 36))) {
         this.add(var6, var5, this.label(var1, var8) + "\n§7传送 / 改名 / 删除", "textures/items/bed_red", () -> this.detail(var1, var8, var3));
      }

      if (var3 > 0) {
         this.add(var6, var5, "上一页", "textures/ui/arrow_left", () -> this.list(var1, var3 - 1));
      }

      if (var3 + 1 < var4) {
         this.add(var6, var5, "下一页", "textures/ui/arrow_right", () -> this.list(var1, var3 + 1));
      }

      this.add(var6, var5, "返回传送菜单", "textures/blocks/barrier", () -> var1.performCommand("dgeysermenu open teleport"));
      return var6;
   }

   private void detail(Player var1, String var2, int var3) {
      if (!this.user(var1).hasHome(var2)) {
         this.list(var1, var3);
      } else if (this.bedrock(var1)) {
         Builder var6 = SimpleForm.builder().title("§6" + this.label(var1, var2)).content("请选择操作");
         ArrayList var5 = new ArrayList();
         this.add(var6, var5, "传送过去", "textures/items/ender_pearl", () -> this.teleport(var1, var2));
         this.add(var6, var5, "修改名字", "textures/items/name_tag", () -> this.renameInput(var1, var2));
         this.add(var6, var5, "删除家园点", "textures/items/flint_and_steel", () -> this.confirmDelete(var1, var2, var3));
         this.add(var6, var5, "返回家园列表", "textures/blocks/barrier", () -> this.list(var1, var3));
         this.show(var1, var6, var5);
      } else {
         PersonalHomes.Page var4 = this.page(var1, 27, "家园 " + this.label(var1, var2));
         this.button(var4, 10, Material.ENDER_PEARL, "§a传送过去", () -> this.teleport(var1, var2));
         this.button(var4, 12, Material.NAME_TAG, "§e修改名字", () -> this.renameInput(var1, var2));
         this.button(var4, 14, Material.FLINT_AND_STEEL, "§c删除家园点", () -> this.confirmDelete(var1, var2, var3));
         this.button(var4, 22, Material.BARRIER, "§7返回家园列表", () -> this.list(var1, var3));
         var1.openInventory(var4.inventory);
      }
   }

   private void teleport(Player var1, String var2) {
      if (this.ready(var1)) {
         var1.closeInventory();
         if (this.user(var1).hasHome(var2)) {
            var1.performCommand("essentials:home " + var2);
         }
      }
   }

   private void createInput(Player var1) {
      if (this.names(var1).size() >= this.limit(var1)) {
         var1.sendMessage("§c已达到当前家园上限。" + this.quota(var1));
      } else {
         Location var2 = var1.getLocation().clone();
         this.input(var1, "设置家园名称", "新家园", var3 -> this.save(var1, var3, var2));
      }
   }

   private String clean(String var1) {
      if (var1 == null) {
         return null;
      }

      var1 = var1.trim();
      return var1.matches("[\\p{L}\\p{N}_-]{1,24}") && !var1.matches("[0-9]+") && !var1.equalsIgnoreCase("bed") ? var1 : null;
   }

   private void save(Player var1, String var2, Location var3) {
      if (this.ready(var1)) {
         String var4 = this.clean(var2);
         User var5 = this.user(var1);
         if (var4 == null) {
            var1.sendMessage("§c名称需为1-24个中英文、数字、下划线或短横线，不能是纯数字或bed。");
         } else if (this.duplicate(var1, var4, null)) {
            var1.sendMessage("§c这个家园名称已存在，请改用其他名字。");
         } else if (!var5.isAuthorized("essentials.sethome")) {
            var1.sendMessage("§c你没有设置家园的权限。");
         } else if (var3.getWorld() != null
            && !this.core.warzone().isWarzoneWorld(var3.getWorld())
            && !LocationUtil.isBlockUnsafeForUser(this.essentials, var5, var3.getWorld(), var3.getBlockX(), var3.getBlockY(), var3.getBlockZ())) {
            String var6 = StringUtil.safeString(var4);
            if (!var6.equalsIgnoreCase(var4) || var5.hasHome(var6)) {
               var6 = "home_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
            }

            HomeModifyEvent var7 = new HomeModifyEvent(var5, var5, var6, var3, true);
            Bukkit.getPluginManager().callEvent(var7);
            if (!var7.isCancelled()) {
               var5.setHome(var6, var3);
               this.setLabel(var1, var6, var4);
               var1.sendMessage("§a家园已设置：" + var4);
               this.list(var1, 0);
            }
         } else {
            var1.sendMessage("§c此位置不允许设置家园或落脚点不安全。");
         }
      }
   }

   private void renameInput(Player var1, String var2) {
      this.input(var1, "修改家园名称", this.label(var1, var2), var3 -> {
         if (this.ready(var1)) {
            String var4 = this.clean(var3);
            User var5 = this.user(var1);
            if (var4 == null || !var5.hasHome(var2)) {
               var1.sendMessage("§c名称无效或原家园已不存在。");
            } else if (!var5.isAuthorized("essentials.sethome")) {
               var1.sendMessage("§c你没有修改家园的权限。");
            } else if (this.duplicate(var1, var4, var2)) {
               var1.sendMessage("§c这个名称已存在，不会覆盖原家园。");
            } else {
               this.setLabel(var1, var2, var4);
               this.detail(var1, var2, 0);
            }
         }
      });
   }

   private void confirmDelete(Player var1, String var2, int var3) {
      Runnable var4 = () -> {
         if (this.ready(var1)) {
            User var4x = this.user(var1);
            if (!var4x.isAuthorized("essentials.delhome")) {
               var1.sendMessage("§c你没有删除家园的权限。");
            } else if (!var4x.hasHome(var2)) {
               this.list(var1, var3);
            } else {
               HomeModifyEvent var5x = new HomeModifyEvent(var4x, var4x, var2, var4x.getHome(var2), false);
               Bukkit.getPluginManager().callEvent(var5x);
               if (!var5x.isCancelled()) {
                  try {
                     var4x.delHome(var2);
                     this.setLabel(var1, var2, null);
                     this.list(var1, var3);
                  } catch (Exception var7x) {
                     var1.sendMessage("§c删除失败，请重试。");
                  }
               }
            }
         }
      };
      if (this.bedrock(var1)) {
         Builder var5 = SimpleForm.builder().title("删除家园").content("确定删除「" + this.label(var1, var2) + "」？");
         ArrayList var6 = new ArrayList();
         this.add(var5, var6, "§c确认删除", "textures/items/flint_and_steel", var4);
         this.add(var5, var6, "取消", "textures/blocks/barrier", () -> this.detail(var1, var2, var3));
         this.show(var1, var5, var6);
      } else {
         PersonalHomes.Page var7 = this.page(var1, 27, "确认删除 " + this.label(var1, var2));
         this.button(var7, 11, Material.FLINT_AND_STEEL, "§c确认删除", var4);
         this.button(var7, 15, Material.BARRIER, "§7取消", () -> this.detail(var1, var2, var3));
         var1.openInventory(var7.inventory);
      }
   }

   private void input(Player var1, String var2, String var3, Consumer<String> var4) {
      var1.closeInventory();
      if (this.bedrock(var1)) {
         UUID var7 = UUID.randomUUID();
         this.forms.put(var1.getUniqueId(), var7);
         CustomForm var6 = CustomForm.builder().title(var2).input("家园名称", "1-24字，不可重名", var3).validResultHandler(var4x -> this.sync(var1, () -> {
            if (this.forms.remove(var1.getUniqueId(), var7)) {
               var4.accept(var4x.asInput(0));
            }
         })).build();
         FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var6);
      } else {
         AnvilView var5 = MenuType.ANVIL.create(var1, Component.text(var2));
         var1.openInventory(var5);
         this.inputs.put(var1.getUniqueId(), new PersonalHomes.Input(var5.getTopInventory(), var4));
         var5.getTopInventory().setItem(0, this.item(Material.NAME_TAG, var3, "§7修改名称后点击右侧确认"));
         var5.setRepairCost(0);
      }
   }

   private void add(Builder var1, List<Runnable> var2, String var3, String var4, Runnable var5) {
      var1.button(var3, Type.PATH, var4);
      var2.add(var5);
   }

   private void show(Player var1, Builder var2, List<Runnable> var3) {
      UUID var4 = UUID.randomUUID();
      this.forms.put(var1.getUniqueId(), var4);
      FloodgateApi.getInstance().sendForm(var1.getUniqueId(), var2.validResultHandler(var4x -> this.sync(var1, () -> {
         if (this.forms.remove(var1.getUniqueId(), var4) && var4x.clickedButtonId() >= 0 && var4x.clickedButtonId() < var3.size()) {
            ((Runnable)var3.get(var4x.clickedButtonId())).run();
         }
      })).build());
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void command(PlayerCommandPreprocessEvent var1) {
      String[] var2 = var1.getMessage().substring(1).split("\\s+");
      if (var2.length == 2) {
         String var3 = var2[0].toLowerCase(Locale.ROOT);
         if (var3.startsWith("essentials:")) {
            var3 = var3.substring(11);
         }

         if (var3.startsWith("e") && Set.of("ehome", "esethome", "edelhome").contains(var3)) {
            var3 = var3.substring(1);
         }

         if (Set.of("home", "sethome", "delhome").contains(var3) && !var2[1].contains(":")) {
            Player var4 = var1.getPlayer();
            User var5 = this.user(var4);
            String var6 = var2[1];
            if (!var5.hasHome(var6)) {
               for (String var8 : this.names(var4)) {
                  if (this.label(var4, var8).equalsIgnoreCase(var6)) {
                     var1.setMessage("/essentials:" + var3 + " " + var8);
                     return;
                  }
               }

               if (var3.equals("sethome") && this.clean(var6) != null && !StringUtil.safeString(var6).equalsIgnoreCase(var6)) {
                  String var9 = "home_" + UUID.randomUUID().toString().replace("-", "").substring(0, 12);
                  this.commandNames.put(var4.getUniqueId(), new PersonalHomes.PendingName(var9, var6));
                  var1.setMessage("/essentials:sethome " + var9);
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
   public void guard(HomeModifyEvent var1) {
      HomeMutationGuard.guard(this.core, var1);
   }

   @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
   public void commandLabel(HomeModifyEvent var1) {
      if (var1.getHomeOwner() instanceof User var2) {
         Player var5 = Bukkit.getPlayer(var2.getUUID());
         if (var5 != null) {
            if (var1.getCause() == HomeModifyCause.DELETE) {
               this.setLabel(var5, var1.getOldName(), null);
            } else if (var1.getCause() == HomeModifyCause.RENAME) {
               this.setLabel(var5, var1.getOldName(), null);
               this.setLabel(var5, var1.getNewName(), null);
            } else if (var1.getCause() == HomeModifyCause.CREATE) {
               PersonalHomes.PendingName var4 = this.commandNames.get(var2.getUUID());
               if (var4 != null && var4.key.equals(var1.getNewName()) && this.commandNames.remove(var2.getUUID(), var4)) {
                  this.setLabel(var5, var4.key, var4.label);
               }
            }
         }
      }
   }

   @EventHandler(priority = EventPriority.HIGHEST)
   public void click(InventoryClickEvent var1) {
      if (var1.getWhoClicked() instanceof Player var2) {
         Inventory var7 = var1.getView().getTopInventory();
         PersonalHomes.Input var4 = this.inputs.get(var2.getUniqueId());
         if (var4 != null && var4.inventory == var7) {
            var1.setCancelled(true);
            if (var1.getRawSlot() == 2 && var1.getView() instanceof AnvilView var8) {
               String var11 = var8.getRenameText();
               this.sync(var2, () -> {
                  if (this.inputs.remove(var2.getUniqueId(), var4)) {
                     var7.clear();
                     var2.closeInventory();
                     var4.submit.accept(var11);
                  }
               });
            }
         } else {
            if (var7.getHolder(false) instanceof PersonalHomes.Page var5) {
               var1.setCancelled(true);
               if (var5.owner.equals(var2.getUniqueId())) {
                  Runnable var9 = var5.actions.get(var1.getRawSlot());
                  if (var9 != null) {
                     this.sync(var2, var9);
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void prepare(PrepareAnvilEvent var1) {
      PersonalHomes.Input var2 = this.inputs.get(var1.getView().getPlayer().getUniqueId());
      if (var2 != null && var2.inventory == var1.getInventory()) {
         String var3 = var1.getView().getRenameText();
         var1.getView().setRepairCost(0);
         var1.setResult(var3 != null && !var3.isBlank() ? this.item(Material.NAME_TAG, var3, "§a点击确认名称") : null);
      }
   }

   @EventHandler
   public void drag(InventoryDragEvent var1) {
      if (var1.getView().getTopInventory().getHolder(false) instanceof PersonalHomes.Page || this.inputs.containsKey(var1.getWhoClicked().getUniqueId())) {
         var1.setCancelled(true);
      }
   }

   @EventHandler
   public void close(InventoryCloseEvent var1) {
      PersonalHomes.Input var2 = this.inputs.get(var1.getPlayer().getUniqueId());
      if (var2 != null && var2.inventory == var1.getView().getTopInventory() && this.inputs.remove(var1.getPlayer().getUniqueId(), var2)) {
         var2.inventory.clear();
      }
   }

   @EventHandler
   public void quit(PlayerQuitEvent var1) {
      PersonalHomes.Input var2 = this.inputs.remove(var1.getPlayer().getUniqueId());
      if (var2 != null) {
         var2.inventory.clear();
      }

      this.forms.remove(var1.getPlayer().getUniqueId());
      this.commandNames.remove(var1.getPlayer().getUniqueId());
   }

   private record Input(Inventory inventory, Consumer<String> submit) {
   }

   private static final class Page implements InventoryHolder {
      Inventory inventory;
      final UUID owner;
      final Map<Integer, Runnable> actions = new HashMap<>();

      Page(UUID var1) {
         this.owner = var1;
      }

      @Override
      public Inventory getInventory() {
         return this.inventory;
      }
   }

   private record PendingName(String key, String label) {
   }
}
