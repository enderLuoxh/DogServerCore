import cn.dogserver.stock.MenuLinks;
import java.nio.file.*;
import java.util.*;
import java.util.logging.Logger;
import org.bukkit.configuration.file.YamlConfiguration;

public final class MenuLinksTest {
    static int checks;static void ok(boolean value){checks++;if(!value)throw new AssertionError("menu check "+checks);}
    public static void main(String[] args)throws Exception{
        Path root=Files.createTempDirectory(Path.of("build"),"menu-fixture-");Path java=root.resolve("data/menu/java_menus/main.yml"),bedrock=root.resolve("data/menu/bedrock_menus/personal.yml");Files.createDirectories(java.getParent());Files.createDirectories(bedrock.getParent());
        String original="menu_title: unchanged\nrows: 6\nitems:\n  custom:\n    slot: 25\n    material: DIAMOND\n    display_name: CUSTOM\n    permission: custom.permission\n    left_click_commands: ['[player] abc']\n  old:\n    slot: 29\n    material: PAPER\n    display_name: SEASON\n    left_click_commands: ['[player] dogmission']\n";
        Files.writeString(java,original);Files.writeString(bedrock,"menu:\n  title: ORIGINAL\n  items:\n  - text: CUSTOM\n    icon: textures/items/diamond\n    icon_type: path\n    command: mycommand\n  - text: BACK\n    command: dgeysermenu open main\n");
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==2);YamlConfiguration y=YamlConfiguration.loadConfiguration(java.toFile());
        ok(y.getString("menu_title").equals("unchanged"));ok(y.getString("items.custom.display_name").equals("CUSTOM"));ok(y.getInt("items.custom.slot")==25);ok(y.getString("items.custom.permission").equals("custom.permission"));ok(y.getStringList("items.custom.left_click_commands").equals(List.of("[player] abc")));
        ok(!y.contains("items.old"));ok(y.getInt("items.dog_daily_v2.slot")==29);ok(y.getStringList("items.dog_daily_v2.left_click_commands").equals(List.of("[player] daily")));ok(y.getStringList("items.dog_daily_v2.lore").equals(List.of("&7快来完成每日任务吧")));
        var items=YamlConfiguration.loadConfiguration(bedrock.toFile()).getMapList("menu.items");ok(items.getFirst().get("command").equals("mycommand"));ok(items.getLast().get("command").equals("dgeysermenu open main"));
        ok(items.stream().noneMatch(i->"stock".equals(i.get("command"))));ok(items.stream().anyMatch(i->"daily".equals(i.get("command"))&&i.get("icon")!=null));
        long backups;try(var paths=Files.walk(root.resolve("data/migration/menu-stock-v2-backup"))){backups=paths.filter(Files::isRegularFile).count();}ok(backups==2);
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==0);ok(YamlConfiguration.loadConfiguration(java.toFile()).getInt("items.dog_daily_v2.slot")==29);
        try(var paths=Files.walk(root.resolve("data/migration/menu-stock-v2-backup"))){ok(paths.anyMatch(p->{try{return Files.isRegularFile(p)&&Files.readString(p).equals(original);}catch(Exception e){return false;}}));}
        Path javaEconomy=java.resolveSibling("economy.yml"),javaPersonal=java.resolveSibling("personal.yml"),bedrockEconomy=bedrock.resolveSibling("economy.yml");
        Files.writeString(javaEconomy,"rows: 6\nitems:\n  shop:\n    slot: 10\n    material: EMERALD\n    left_click_commands: ['[player] shop']\n  task:\n    slot: 30\n    left_click_commands: ['[player] daily']\n  market:\n    slot: 31\n    left_click_commands: ['[player] stock']\n  occupied:\n    slot: 19\n    display_name: KEEP\n    material: PAPER\n    permission: keep.permission\n    left_click_commands: ['[player] pay']\n");
        Files.writeString(javaPersonal,"rows: 6\nitems:\n  market:\n    slot: 31\n    left_click_commands: ['[player] stock']\n  task:\n    slot: 20\n    display_name: 每日任务，完成自动发奖\n    left_click_commands: ['[player] daily']\n");
        Files.writeString(bedrockEconomy,"menu:\n  title: Economy\n  items:\n  - text: SHOP\n    icon: textures/items/emerald\n    command: bedrockshop\n  - text: PLAYER\n    command: playershop\n  - text: TASK\n    command: daily\n  - text: MARKET\n    command: stock\n");
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==3);
        var economy=YamlConfiguration.loadConfiguration(javaEconomy.toFile());ok(economy.getInt("items.market.slot")==19);ok(economy.getString("items.market.display_name").equals("&6&l股市"));ok(!economy.contains("items.task"));
        ok(economy.getInt("items.occupied.slot")==31&&economy.getString("items.occupied.permission").equals("keep.permission"));ok(economy.getStringList("items.occupied.left_click_commands").equals(List.of("[player] pay")));
        var personal=YamlConfiguration.loadConfiguration(javaPersonal.toFile());ok(!personal.contains("items.market"));ok(personal.getString("items.task.display_name").equals("&b&l每日任务"));ok(personal.getStringList("items.task.lore").stream().noneMatch(line->line.contains("自动")));
        var economicItems=YamlConfiguration.loadConfiguration(bedrockEconomy.toFile()).getMapList("menu.items");ok(economicItems.size()==3);ok(economicItems.get(0).get("command").equals("bedrockshop"));ok(economicItems.get(1).get("command").equals("stock"));ok(economicItems.get(1).get("text").equals("§6§l股市"));ok(economicItems.get(2).get("command").equals("playershop"));
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==0);ok(!YamlConfiguration.loadConfiguration(javaPersonal.toFile()).contains("items.market"));
        Path bedrockMain=bedrock.resolveSibling("main.yml");
        Files.writeString(bedrockMain,"menu:\n  title: Main\n  items:\n  - text: BEFORE\n    command: custom_before\n  - text: 股市\n    command: stock\n  - text: AFTER\n    command: custom_after\n  - text: 职业中心\n    command: daily\n    execute_as: player\n");
        // Existing daily button must move into the former stock position without losing its action.
        y.set("items.existing_task.slot",30);y.set("items.existing_task.left_click_commands",List.of("[player] daily"));y.set("items.dog_daily_v2",null);y.set("items.old.slot",29);y.set("items.old.left_click_commands",List.of("[player] stock"));y.save(java.toFile());
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==2);
        y=YamlConfiguration.loadConfiguration(java.toFile());ok(y.getInt("items.existing_task.slot")==29&&!y.contains("items.old"));ok(y.getStringList("items.existing_task.lore").equals(List.of("&7快来完成每日任务吧")));
        var mainItems=YamlConfiguration.loadConfiguration(bedrockMain.toFile()).getMapList("menu.items");ok(mainItems.size()==3);ok(mainItems.get(1).get("command").equals("daily"));ok(mainItems.get(1).get("text").equals("§b§l每日任务"));ok(mainItems.get(1).get("icon").equals("textures/items/book_writable"));ok(mainItems.get(1).get("execute_as").equals("player"));ok(mainItems.get(0).get("command").equals("custom_before")&&mainItems.get(2).get("command").equals("custom_after"));
        ok(MenuLinks.upgrade(root,Logger.getAnonymousLogger())==0);ok(Files.readString(bedrockMain).indexOf("职业中心")==-1);
        Path invalid=java.resolveSibling("broken.yml");Files.writeString(invalid,"items: [ broken");MenuLinks.upgrade(root,Logger.getAnonymousLogger());ok(Files.readString(invalid).equals("items: [ broken"));
        System.out.println("MENU_LINKS_TEST_PASS checks="+checks);
    }
}
