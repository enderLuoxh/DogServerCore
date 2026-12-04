package cn.dogserver.stock;
import cn.dogserver.core.*;
import cn.dogserver.core.modules.DogAchievementModule;
import cn.dogserver.core.modules.DailyQuestsModule;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

/** Preserve the published cross-plugin progress API after careers are removed. */
public final class ProgressBridge {
    private ProgressBridge(){}
    public static void report(DogServerCore core,Plugin origin,Player player,String kind,String key,int count,long at){
        AbstractModule module=core.module("dog-achievements");
        if(module instanceof DogAchievementModule achievements&&achievements.isEnabled())achievements.report(origin,player,kind,key,count,at);
        if(core.module("daily-tasks") instanceof DailyQuestsModule daily&&daily.isEnabled())daily.report(origin,player,kind,key,count,at);
    }
}
