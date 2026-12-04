package cn.dogserver.core.modules;

import cn.dogserver.core.AbstractModule;
import cn.dogserver.core.DogServerCore;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Statistic;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.util.FormImage.Type;
import org.geysermc.floodgate.api.FloodgateApi;

public final class StatsModule extends AbstractModule {
   private static final Material[] BLOCKS = Arrays.stream(Material.values()).filter(Material::isBlock).toArray(Material[]::new);
   private static final Material[] ITEMS = Arrays.stream(Material.values()).filter(Material::isItem).toArray(Material[]::new);

   public StatsModule(DogServerCore var1) {
      super(var1);
   }

   @Override
   public String id() {
      return "stats";
   }

   @Override
   public void enable() {
   }

   @Override
   public void disable() {
   }

   public boolean execute(CommandSender var1, String[] var2) {
      if (!(var1 instanceof Player var3)) {
         this.plugin.language().send(var1, "player-only");
         return true;
      } else {
         cn.dogserver.statistics.StatisticsTotals totals = cn.dogserver.statistics.StatisticsTotals.collect(
            BLOCKS, ITEMS,
            material -> var3.getStatistic(Statistic.MINE_BLOCK, material), Material::isItem,
            material -> var3.getStatistic(Statistic.USE_ITEM, material),
            () -> var3.getStatistic(Statistic.PLAY_ONE_MINUTE),
            () -> var3.getStatistic(Statistic.WALK_ONE_CM),
            () -> var3.getStatistic(Statistic.SPRINT_ONE_CM),
            () -> var3.getStatistic(Statistic.SWIM_ONE_CM),
            () -> var3.getStatistic(Statistic.FLY_ONE_CM)
         );
         List<String> var20 = List.of(
            this.plugin.language().text("stats.header"),
            this.plugin
               .language()
               .text("stats.play-time", Map.of("days", Long.toString(totals.days()), "hours", Long.toString(totals.hours()), "minutes", Long.toString(totals.minutes()))),
            this.plugin.language().text("stats.blocks", Map.of("value", Long.toString(totals.blocks()))),
            this.plugin.language().text("stats.placed", Map.of("value", Long.toString(totals.placed()))),
            this.plugin.language().text("stats.used", Map.of("value", Long.toString(totals.used()))),
            this.plugin.language().text("stats.kills", Map.of("value", Integer.toString(var3.getStatistic(Statistic.MOB_KILLS)))),
            this.plugin.language().text("stats.player-kills", Map.of("value", Integer.toString(var3.getStatistic(Statistic.PLAYER_KILLS)))),
            this.plugin.language().text("stats.deaths", Map.of("value", Integer.toString(var3.getStatistic(Statistic.DEATHS)))),
            this.plugin.language().text("stats.distance", Map.of("value", String.format(Locale.ROOT, "%.1f", totals.distanceCentimetres() / 100000.0)))
         );
         if (this.bedrock(var3)) {
            SimpleForm var21 = SimpleForm.builder()
               .title("§6个人游戏统计")
               .content(String.join("\n", var20.subList(1, var20.size())))
               .button("§7返回上一页", Type.PATH, "textures/blocks/barrier")
               .validResultHandler(var2x -> Bukkit.getScheduler().runTask(this.plugin, () -> {
                  if (var3.isOnline()) {
                     Bukkit.dispatchCommand(var3, "dgeysermenu open personal_records");
                  }
               }))
               .build();
            FloodgateApi.getInstance().sendForm(var3.getUniqueId(), var21);
         } else {
            var20.forEach(var3::sendMessage);
         }

         return true;
      }
   }

   private boolean bedrock(Player var1) {
      try {
         return FloodgateApi.getInstance().isFloodgatePlayer(var1.getUniqueId());
      } catch (RuntimeException var3) {
         return false;
      }
   }
}
