package cn.dogserver.stock;

import cn.dogserver.core.DogServerCore;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Update known feature buttons before MiaoMenu loads pages; keep other menu data. */
public final class MenuLinks {
    private MenuLinks(){}
    public static void upgrade(DogServerCore core){upgrade(core.getDataFolder().toPath(),core.getLogger());}
    public static int upgrade(Path core,Logger logger){
        int changed=0;Path menu=core.resolve("data/menu");
        for(String dir:List.of("java_menus","bedrock_menus")){
            Path folder=menu.resolve(dir);if(!Files.isDirectory(folder))continue;
            try(var files=Files.list(folder)){
                for(Path file:files.filter(p->p.getFileName().toString().matches("[A-Za-z0-9_-]+\\.yml")&&!Files.isSymbolicLink(p)).sorted().toList())try{
                    String original=Files.readString(file,StandardCharsets.UTF_8);YamlConfiguration data=new YamlConfiguration();data.loadFromString(original);
                    String before=data.saveToString();if(dir.equals("java_menus"))javaMenu(data,file.getFileName().toString());else bedrockMenu(data,file.getFileName().toString());
                    String updated=data.saveToString();if(before.equals(updated))continue;
                    String hash=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(original.getBytes(StandardCharsets.UTF_8))).substring(0,16);
                    Path backup=core.resolve("data/migration/menu-stock-v2-backup").resolve(dir).resolve(file.getFileName()+"."+hash+".bak");Files.createDirectories(backup.getParent());
                    if(!Files.exists(backup))Files.writeString(backup,original,StandardCharsets.UTF_8,StandardOpenOption.CREATE_NEW);
                    Path temp=file.resolveSibling(file.getFileName()+".core-stock.tmp");Files.writeString(temp,updated,StandardCharsets.UTF_8);Files.move(temp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);changed++;
                }catch(Exception ex){logger.warning("[菜单] 无法更新 "+file.getFileName()+"，原配置已保留："+ex.getClass().getSimpleName());}
            }catch(Exception ex){logger.warning("[菜单] 无法读取 "+dir+"："+ex.getClass().getSimpleName());}
        }
        if(changed>0)logger.info("[菜单] 已更新 "+changed+" 份股市及每日任务入口，原菜单已备份");return changed;
    }
    private static String command(String raw){return raw.trim().replaceFirst("(?i)^(?:\\[(?:player|console)\\]\\s*)?(?:dogservercore:)?","").trim();}
    private static boolean matches(String raw,String name){String c=command(raw);return c.equalsIgnoreCase(name)||c.toLowerCase(Locale.ROOT).startsWith(name.toLowerCase(Locale.ROOT)+" ");}
    private static boolean feature(ConfigurationSection item,String command){return item!=null&&item.getStringList("left_click_commands").stream().anyMatch(c->matches(c,command));}
    private static void javaMenu(YamlConfiguration data,String name){
        ConfigurationSection items=data.getConfigurationSection("items");if(items==null)return;
        int mainTaskSlot=-1;
        if(name.equals("main.yml"))for(String key:items.getKeys(false)){ConfigurationSection item=items.getConfigurationSection(key);if(feature(item,"stock")||feature(item,"dogmission")){mainTaskSlot=item.getInt("slot",-1);break;}}
        for(String key:new ArrayList<>(items.getKeys(false))){ConfigurationSection item=items.getConfigurationSection(key);if(item==null)continue;
            List<String> commands=item.getStringList("left_click_commands");boolean season=feature(item,"dogmission"),daily=feature(item,"daily"),stock=feature(item,"stock")||season;
            if(Set.of("main.yml","personal.yml").contains(name)&&stock||name.equals("economy.yml")&&daily){items.set(key,null);continue;}
            if(season)item.set("left_click_commands",commands.stream().map(c->matches(c,"dogmission")?c.replaceAll("(?i)dogmission(?:\\s+.*)?$","stock"):c).toList());
            if(stock){item.set("display_name","&6&l股市");item.set("material","GOLD_INGOT");item.set("lore",List.of("&7持仓、买卖、走势"));}
            if(daily){item.set("display_name","&b&l每日任务");item.set("material","WRITABLE_BOOK");item.set("lore",List.of("&7快来完成每日任务吧"));}
        }
        if(Set.of("main.yml","activities.yml","personal.yml").contains(name))addJava(items,"daily","dog_daily_v2",name.equals("main.yml")?(mainTaskSlot>=0?mainTaskSlot:29):30,"WRITABLE_BOOK","&b&l每日任务",List.of("&7快来完成每日任务吧"));
        if(name.equals("main.yml")&&mainTaskSlot>=0)for(String key:items.getKeys(false))if(feature(items.getConfigurationSection(key),"daily")){moveJava(items,key,mainTaskSlot);break;}
        if(Set.of("activities.yml","economy.yml").contains(name))addJava(items,"stock","dog_stock_v2",31,"GOLD_INGOT","&6&l股市",List.of("&7持仓、买卖、走势"));
        if(name.equals("economy.yml"))belowEmerald(items);
    }
    private static void belowEmerald(ConfigurationSection items){
        String stock=null,anchor=null;for(String key:items.getKeys(false)){ConfigurationSection item=items.getConfigurationSection(key);if(feature(item,"stock")&&stock==null)stock=key;if(item!=null&&"EMERALD".equalsIgnoreCase(item.getString("material",""))&&(anchor==null||feature(item,"shop")||feature(item,"bedrockshop")))anchor=key;}
        if(stock==null||anchor==null)return;moveJava(items,stock,items.getInt(anchor+".slot",-99)+9);
    }
    private static void moveJava(ConfigurationSection items,String stock,int target){
        int size=items.getParent().getInt("rows",6)*9,old=items.getInt(stock+".slot",-1);if(target<0||target>=size||target==old)return;
        for(String key:new ArrayList<>(items.getKeys(false))){if(key.equals(stock)||items.getInt(key+".slot",-1)!=target)continue;ConfigurationSection occupant=items.getConfigurationSection(key);if(occupant==null)continue;
            boolean decoration=occupant.getStringList("left_click_commands").isEmpty()&&occupant.getStringList("right_click_commands").isEmpty()&&occupant.getString("display_name","").replaceAll("[&§][0-9a-fk-orA-FK-OR]","").isBlank()&&occupant.getString("material","").toUpperCase(Locale.ROOT).endsWith("GLASS_PANE");
            if(decoration){items.set(key,null);continue;}
            Set<Integer> used=new HashSet<>();for(String k:items.getKeys(false))if(!k.equals(stock)&&!k.equals(key))used.add(items.getInt(k+".slot",-1));int replacement=old>=0&&!used.contains(old)?old:-1;
            if(replacement<0)for(int i=0;i<size;i++)if(i!=target&&!used.contains(i)){replacement=i;break;}
            if(replacement<0)return;occupant.set("slot",replacement);
        }
        items.set(stock+".slot",target);
    }
    private static void addJava(ConfigurationSection items,String command,String key,int preferred,String material,String label,List<String> lore){
        if(items.getKeys(false).stream().anyMatch(k->items.getStringList(k+".left_click_commands").stream().anyMatch(c->matches(c,command))))return;
        int size=items.getParent().getInt("rows",6)*9;Set<Integer> used=new HashSet<>();for(String k:items.getKeys(false)){ConfigurationSection it=items.getConfigurationSection(k);if(it!=null)used.add(it.getInt("slot",-1));}
        int slot=-1;List<Integer> options=new ArrayList<>();for(int x:new int[]{preferred,29,30,31,32,33,39,40,41,48,50})options.add(x);for(int i=0;i<size;i++)options.add(i);
        for(int candidate:options)if(candidate>=0&&candidate<size&&!used.contains(candidate)){slot=candidate;break;}
        if(slot<0)return;ConfigurationSection added=items.createSection(key);added.set("slot",slot);added.set("material",material);added.set("display_name",label);added.set("lore",lore);added.set("left_click_commands",List.of("[player] "+command));
    }
    private static void bedrockMenu(YamlConfiguration data,String name){
        if(!data.isList("menu.items"))return;List<Map<String,Object>> items=new ArrayList<>();int mainTaskAt=-1;
        for(Map<?,?> raw:data.getMapList("menu.items")){Map<String,Object> item=new LinkedHashMap<>();raw.forEach((k,v)->item.put(k.toString(),v));String c=Objects.toString(item.get("command"),"");
            if(matches(c,"dogmission")){item.put("command",c.replaceAll("(?i)dogmission(?:\\s+.*)?$","stock"));c="stock";}
            if(name.equals("main.yml")&&matches(c,"stock")){if(mainTaskAt<0)mainTaskAt=items.size();continue;}
            if(name.equals("personal.yml")&&matches(c,"stock")||name.equals("economy.yml")&&matches(c,"daily"))continue;
            if(matches(c,"stock")){item.put("text","§6§l股市");item.put("icon","textures/items/gold_ingot");item.put("icon_type","path");}
            if(matches(c,"daily")){item.put("text","§b§l每日任务");item.put("icon","textures/items/book_writable");item.put("icon_type","path");}
            items.add(item);
        }
        for(String c:List.of("daily","stock")){
            boolean desired=c.equals("daily")?Set.of("main.yml","activities.yml","personal.yml").contains(name):Set.of("activities.yml","economy.yml").contains(name);
            if(desired&&items.stream().noneMatch(item->matches(Objects.toString(item.get("command"),""),c))){Map<String,Object> added=new LinkedHashMap<>();added.put("text",c.equals("daily")?"§b§l每日任务":"§6§l股市");added.put("icon",c.equals("daily")?"textures/items/book_writable":"textures/items/gold_ingot");added.put("icon_type","path");added.put("command",c);added.put("execute_as","player");
                int back=-1;for(int i=0;i<items.size();i++)if(Objects.toString(items.get(i).get("command"),"").contains("dgeysermenu open main")){back=i;break;}if(back>=0)items.add(back,added);else items.add(added);
            }
        }
        if(mainTaskAt>=0){Map<String,Object> task=items.stream().filter(item->matches(Objects.toString(item.get("command"),""),"daily")).findFirst().orElse(null);if(task!=null){if(items.indexOf(task)<mainTaskAt)mainTaskAt--;items.remove(task);items.add(Math.min(mainTaskAt,items.size()),task);}}
        if(name.equals("economy.yml")){Map<String,Object> market=items.stream().filter(item->matches(Objects.toString(item.get("command"),""),"stock")).findFirst().orElse(null);if(market!=null){int anchor=-1;for(int i=0;i<items.size();i++)if("textures/items/emerald".equals(items.get(i).get("icon"))){anchor=i;break;}if(anchor>=0){items.remove(market);int at=0;for(;at<items.size();at++)if("textures/items/emerald".equals(items.get(at).get("icon")))break;items.add(Math.min(items.size(),at+1),market);}}}
        data.set("menu.items",items);
    }
    public static void main(String[] args){int result=upgrade(Path.of(args[0]),Logger.getLogger("CoreMenuUpdate"));System.out.println("MENU_FILES_UPDATED="+result);}
}
