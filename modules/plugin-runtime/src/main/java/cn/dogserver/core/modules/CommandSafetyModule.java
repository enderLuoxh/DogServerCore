package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerCommon;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType.Play.Server;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerActionBar;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerSystemChatMessage;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TranslatableComponent;
import org.bukkit.Bukkit;
import org.bukkit.GameRule;
import org.bukkit.World;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.event.world.WorldLoadEvent;

public final class CommandSafetyModule extends AbstractModule implements Listener {
   private static final Pattern LEGACY_COLOR = Pattern.compile("(?i)(?:Â?§|搂)([0-9a-fk-orx])");
   private final Map<UUID, CommandSafetyModule.PlayerHeight> playerHeights = new ConcurrentHashMap<>();
   private final Map<String, Long> lastLog = new ConcurrentHashMap<>();
   private PacketListenerCommon packetListener;
   private boolean blockLegacyBedrockCommands;
   private boolean sanitizeLegacyColorCodes;
   private boolean suppressFalseHeightWarning;
   private boolean logSuppressedHeightWarnings;
   private int maxCommandBlockExecutionsPerTick;
   private int maxCommandChainLength;
   private int buildHeightSafeMargin;
   private long logCooldownMillis;
   private Set<String> protectedWorlds = Set.of();
   private int executionTick = Integer.MIN_VALUE;
   private int executionsThisTick;

   public CommandSafetyModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "command-safety";
   }

   @Override
   public void enable() {
      this.loadSettings();
      this.register(this);
      Bukkit.getWorlds().forEach(this::applyCommandChainLimit);
      Bukkit.getOnlinePlayers().forEach(this::rememberHeight);
      this.registerPacketListener();
   }

   @Override
   public void disable() {
      this.unregister(this);
      if (this.packetListener != null) {
         PacketEvents.getAPI().getEventManager().unregisterListener(this.packetListener);
         this.packetListener = null;
      }

      this.playerHeights.clear();
      this.lastLog.clear();
   }

   private void loadSettings() {
      String var1 = "command-safety.";
      this.blockLegacyBedrockCommands = this.plugin.getConfig().getBoolean(var1 + "block-legacy-bedrock-commands", true);
      this.sanitizeLegacyColorCodes = this.plugin.getConfig().getBoolean(var1 + "sanitize-legacy-color-codes", true);
      this.suppressFalseHeightWarning = this.plugin.getConfig().getBoolean(var1 + "suppress-false-build-height-warning", true);
      this.logSuppressedHeightWarnings = this.plugin.getConfig().getBoolean(var1 + "log-suppressed-height-warnings", false);
      this.maxCommandChainLength = clamp(this.plugin.getConfig().getInt(var1 + "max-command-chain-length", 2048), 64, 65536);
      this.maxCommandBlockExecutionsPerTick = clamp(this.plugin.getConfig().getInt(var1 + "max-command-block-executions-per-tick", 2048), 64, 65536);
      this.buildHeightSafeMargin = clamp(this.plugin.getConfig().getInt(var1 + "build-height-safe-margin", 5), 1, 32);
      this.logCooldownMillis = Math.max(1L, this.plugin.getConfig().getLong(var1 + "log-cooldown-seconds", 300L)) * 1000L;
      this.protectedWorlds = this.plugin
         .getConfig()
         .getStringList(var1 + "protected-worlds")
         .stream()
         .map(var0 -> var0.toLowerCase(Locale.ROOT))
         .collect(Collectors.toUnmodifiableSet());
   }

   @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
   public void onCommandBlock(ServerCommandEvent var1) {
      if (var1.getSender() instanceof BlockCommandSender var2 && this.isProtectedWorld(var2.getBlock().getWorld())) {
         int var7 = Bukkit.getCurrentTick();
         if (var7 != this.executionTick) {
            this.executionTick = var7;
            this.executionsThisTick = 0;
         }

         if (++this.executionsThisTick > this.maxCommandBlockExecutionsPerTick) {
            var1.setCancelled(true);
            this.logLimited("command-rate", "[命令安全] 已截断单 tick 过量命令方块执行，避免命令链拖垮服务器。");
         } else {
            String var4 = var1.getCommand();
            String var5 = var4.toLowerCase(Locale.ROOT);
            if (this.blockLegacyBedrockCommands && isBedrockOnlyCommand(var5)) {
               var1.setCancelled(true);
               this.logLimited("bedrock-command", "[命令安全] 已停用含 hasitem/titleraw/rawtext 的基岩版命令方块；该语法不能由 Java 服务端执行。");
            } else {
               if (this.sanitizeLegacyColorCodes) {
                  String var6 = LEGACY_COLOR.matcher(var4).replaceAll("&$1");
                  if (!var6.equals(var4)) {
                     var1.setCommand(var6);
                     this.logLimited("legacy-color", "[命令安全] 已清理命令方块中的非法颜色字符，避免组件编码导致崩服。");
                  }
               }
            }
         }
      }
   }

   @EventHandler
   public void onWorldLoad(WorldLoadEvent var1) {
      this.applyCommandChainLimit(var1.getWorld());
   }

   @EventHandler
   public void onJoin(PlayerJoinEvent var1) {
      this.rememberHeight(var1.getPlayer());
   }

   @EventHandler(ignoreCancelled = true)
   public void onMove(PlayerMoveEvent var1) {
      if (var1.getTo() != null && (var1.getFrom().getBlockY() != var1.getTo().getBlockY() || var1.getFrom().getWorld() != var1.getTo().getWorld())) {
         this.rememberHeight(var1.getPlayer());
      }
   }

   @EventHandler(ignoreCancelled = true)
   public void onTeleport(PlayerTeleportEvent var1) {
      if (var1.getTo() != null) {
         Bukkit.getScheduler().runTask(this.plugin, () -> this.rememberHeight(var1.getPlayer()));
      }
   }

   @EventHandler
   public void onQuit(PlayerQuitEvent var1) {
      this.playerHeights.remove(var1.getPlayer().getUniqueId());
   }

   private void registerPacketListener() {
      if (this.suppressFalseHeightWarning && Bukkit.getPluginManager().isPluginEnabled("packetevents")) {
         this.packetListener = new PacketListenerAbstract() {
            @Override
            public void onPacketSend(PacketSendEvent var1) {
               UUID var2 = var1.getUser().getUUID();
               if (var2 != null && CommandSafetyModule.this.isSafelyBelowBuildLimit(var2)) {
                  Component var3 = null;
                  if (var1.getPacketType() == Server.SYSTEM_CHAT_MESSAGE) {
                     WrapperPlayServerSystemChatMessage var4 = new WrapperPlayServerSystemChatMessage(var1);
                     if (var4.isOverlay()) {
                        var3 = var4.getMessage();
                     }
                  } else if (var1.getPacketType() == Server.ACTION_BAR) {
                     var3 = new WrapperPlayServerActionBar(var1).getActionBarText();
                  }

                  if (CommandSafetyModule.containsBuildTooHigh(var3)) {
                     var1.setCancelled(true);
                     if (CommandSafetyModule.this.logSuppressedHeightWarnings) {
                        CommandSafetyModule.this.logLimited("height-warning-" + var2, "[高度提示] 已过滤一条玩家实际未到建筑上限的错误提示。");
                     }
                  }
               }
            }
         };
         PacketEvents.getAPI().getEventManager().registerListener(this.packetListener);
      } else {
         if (this.suppressFalseHeightWarning) {
            this.plugin.getLogger().warning("[命令安全] PacketEvents 未启用，无法过滤错误的建筑高度提示。");
         }
      }
   }

   private void applyCommandChainLimit(World var1) {
      if (this.isProtectedWorld(var1)) {
         Integer var2 = var1.getGameRuleValue(GameRule.MAX_COMMAND_CHAIN_LENGTH);
         if (var2 == null || var2 > this.maxCommandChainLength) {
            var1.setGameRule(GameRule.MAX_COMMAND_CHAIN_LENGTH, this.maxCommandChainLength);
         }
      }
   }

   private boolean isProtectedWorld(World var1) {
      return this.protectedWorlds.isEmpty() || this.protectedWorlds.contains(var1.getName().toLowerCase(Locale.ROOT));
   }

   private static boolean isBedrockOnlyCommand(String var0) {
      return var0.startsWith("titleraw ")
         || var0.contains(" run titleraw ")
         || var0.contains("[hasitem=")
         || var0.contains(",hasitem=")
         || var0.contains("\"rawtext\"");
   }

   private void rememberHeight(Player var1) {
      World var2 = var1.getWorld();
      this.playerHeights
         .put(var1.getUniqueId(), new CommandSafetyModule.PlayerHeight(var1.getLocation().getY(), var2.getMaxHeight(), this.isProtectedWorld(var2)));
   }

   private boolean isSafelyBelowBuildLimit(UUID var1) {
      CommandSafetyModule.PlayerHeight var2 = this.playerHeights.get(var1);
      return var2 != null && var2.protectedWorld() && var2.y() < var2.maxHeight() - this.buildHeightSafeMargin;
   }

   private static boolean containsBuildTooHigh(Component var0) {
      if (var0 == null) {
         return false;
      } else if (var0 instanceof TranslatableComponent var1 && "build.tooHigh".equals(var1.key())) {
         return true;
      } else {
         for (Component var2 : var0.children()) {
            if (containsBuildTooHigh(var2)) {
               return true;
            }
         }

         return false;
      }
   }

   private void logLimited(String var1, String var2) {
      long var3 = System.currentTimeMillis();
      if (var3 - this.lastLog.getOrDefault(var1, 0L) >= this.logCooldownMillis) {
         this.lastLog.put(var1, var3);
         this.plugin.getLogger().warning(var2);
      }
   }

   private static int clamp(int var0, int var1, int var2) {
      return Math.max(var1, Math.min(var2, var0));
   }

   private record PlayerHeight(double y, int maxHeight, boolean protectedWorld) {
   }
}
