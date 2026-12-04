package cn.dogserver.core;

import org.bukkit.ChatColor;
import org.bukkit.configuration.file.YamlConfiguration;
import java.nio.file.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;

/** Reload-only disk reads; message rendering uses an immutable memory snapshot. */
public final class EditableMessages {
 private static volatile Map<String,String> values=Map.of();
 private static volatile YamlConfiguration configuration=new YamlConfiguration();
 private static final Pattern ARG=Pattern.compile("\\{(\\d+)\\}");
 public static void reload(DogServerCore plugin) {
  Map<String,String> next=new HashMap<>();YamlConfiguration merged=new YamlConfiguration();
  Path folder=plugin.getDataFolder().toPath().resolve("lang"),path=folder.resolve("zh_CN.yml");
  try {
   try(InputStream resource=plugin.getResource("lang/zh_CN.yml")) {
    if(resource==null)throw new IOException("Missing bundled language");
    merged.load(new InputStreamReader(resource,StandardCharsets.UTF_8));
   }
   Path legacy=folder.resolve("zh-CN.yml"),receipt=folder.resolve(".zh_CN-unified");
   boolean first=!Files.exists(receipt);
   boolean grouped=false;
   if(first && Files.exists(legacy)) {
    // The previous active hyphenated pipeline wins, including its bundled defaults.
    // Preserve underscore-only custom keys; colliding inactive values remain in the backup.
    if(Files.exists(path)) {
     YamlConfiguration inactive=new YamlConfiguration();inactive.load(path.toFile());
     for(String key:inactive.getKeys(true))if(!inactive.isConfigurationSection(key)&&!merged.contains(key))merged.set(key,inactive.get(key));
    }
    overlay(merged,legacy,"");
   } else {
    if(Files.exists(path))overlay(merged,path,"");
    if(first)for(String group:List.of("backup","daily-tasks","stock-market","buyback","shop")) {
     Path old=folder.resolve(group+".yml");if(Files.exists(old)){overlay(merged,old,group+".");grouped=true;}
    }
   }
   if(!Files.exists(path)||(first&&(Files.exists(legacy)||grouped))) {
    Files.createDirectories(folder);
    // Parse all inputs before changing anything; never delete or overwrite a legacy file.
    if(Files.exists(path))Files.copy(path,folder.resolve("zh_CN.before-unification-"+UUID.randomUUID()+".yml"));
    Path tmp=Files.createTempFile(folder,".lang-merge-",".tmp");
    try {
     merged.save(tmp.toFile());
     try{Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);}
     catch(AtomicMoveNotSupportedException e){Files.move(tmp,path,StandardCopyOption.REPLACE_EXISTING);}
    }finally{Files.deleteIfExists(tmp);}
   }
   if(first){Files.createDirectories(folder);Files.writeString(receipt,"zh_CN.yml is canonical; legacy inputs retained\n",StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);}
  } catch(Exception e) {plugin.getLogger().warning("中文语言文件无法读取，使用默认文案；原文件保留：lang/zh_CN.yml");}
  for(String key:merged.getKeys(true))if(merged.isString(key))next.put(key,merged.getString(key));
  configuration=merged;
  values=Map.copyOf(next);
 }
 private static void overlay(YamlConfiguration target,Path path,String prefix)throws Exception {
  YamlConfiguration input=new YamlConfiguration();input.load(path.toFile());
  for(String key:input.getKeys(true))if(!input.isConfigurationSection(key))target.set(prefix+key,input.get(key));
 }
 public static YamlConfiguration configuration(){return configuration;}
 public static String text(String fallback,String key) {
  return ChatColor.translateAlternateColorCodes('&',values.getOrDefault(key,fallback));
 }
 public static String format(String key,String fallback,Object[] args) {
  String template=text(fallback,key);Matcher m=ARG.matcher(template);StringBuilder out=new StringBuilder();
  while(m.find()) {int n;try{n=Integer.parseInt(m.group(1));}catch(NumberFormatException e){continue;}
   m.appendReplacement(out,Matcher.quoteReplacement(n<args.length?String.valueOf(args[n]):m.group()));
  }
  m.appendTail(out);return out.toString();
 }
}
