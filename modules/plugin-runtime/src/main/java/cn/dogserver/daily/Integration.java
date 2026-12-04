package cn.dogserver.daily;
import cn.dogserver.core.*;
import cn.dogserver.core.modules.DailyQuestsModule;
public final class Integration {
    private Integration(){}
    public static void register(ModuleRegistry registry,DogServerCore core){
        try{registry.register(new DailyQuestsModule(core));}
        catch(LinkageError|RuntimeException ex){core.getLogger().warning("[依赖隔离] 每日任务暂不可用，其他模块继续运行："+ex);}
    }
}
