package cn.dogserver.core;
import java.util.Map;
import org.bukkit.ChatColor;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;

/** Original language API, now backed by the single canonical zh_CN file. */
public final class LanguageService {
 private final DogServerCore plugin;
 private volatile YamlConfiguration language;
 LanguageService(DogServerCore plugin){this.plugin=plugin;reload();}
 public void reload(){EditableMessages.reload(plugin);language=EditableMessages.configuration();}
 public String text(String key){return ChatColor.translateAlternateColorCodes('&',language.getString(key,"&c缺少语言项: "+key));}
 public String text(String key,Map<String,String> args){String text=text(key);for(var entry:args.entrySet())text=text.replace("{"+entry.getKey()+"}",entry.getValue());return text;}
 public void send(CommandSender sender,String key){sender.sendMessage(text(key));}
}
