package cn.dogserver.daily;
import cn.dogserver.core.*;
import cn.dogserver.core.modules.DailyQuestsModule;
import cn.dogserver.core.EditableMessages;
import org.bukkit.command.CommandSender;

public final class Integration {
    private Integration() {}

    public static void register(ModuleRegistry registry, DogServerCore core) {
        registry.registerOptionalCumulus("daily-tasks", () -> new DailyQuestsModule(core));
    }

    public static boolean route(DogServerCore core, CommandSender sender, String[] args) {
        if (core.module("daily-tasks") != null) return DailyQuestsModule.route(core, sender, args);
        sender.sendMessage(EditableMessages.text("每日任务暂不可用，其他功能不受影响", "daily-tasks.route-e602c1d6df54"));
        return true;
    }
}
