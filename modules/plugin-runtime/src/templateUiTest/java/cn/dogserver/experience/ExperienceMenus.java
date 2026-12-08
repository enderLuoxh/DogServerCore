package cn.dogserver.experience;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
/** UI recording double: never packaged in the plugin JAR. */
public final class ExperienceMenus {
 public static int dispatched;
 public static List<Runnable> actions;
 public static void menu(Player p,String title,String content,List<String> labels,List<Material> icons,List<Runnable> run) {dispatched++;actions=run;}
}