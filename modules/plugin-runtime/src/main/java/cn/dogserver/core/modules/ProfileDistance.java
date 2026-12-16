package cn.dogserver.core.modules;
import java.util.Locale;
import org.bukkit.Statistic;
import org.bukkit.entity.Player;

record ProfileDistance(int walked, int sprinted, int swum, int flown) {
    static final long CM_PER_KM = 100_000L;

    static ProfileDistance read(Player player) {
        return new ProfileDistance(player.getStatistic(Statistic.WALK_ONE_CM),
            player.getStatistic(Statistic.SPRINT_ONE_CM), player.getStatistic(Statistic.SWIM_ONE_CM),
            player.getStatistic(Statistic.FLY_ONE_CM));
    }

    long centimetres() { return (long) walked + sprinted + swum + flown; }
    String kilometres() { return String.format(Locale.ROOT, "%.1f", centimetres() / (double) CM_PER_KM); }
    boolean reaches(int km) { return centimetres() >= km * CM_PER_KM; }
}
