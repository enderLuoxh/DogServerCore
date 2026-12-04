import cn.dogserver.core.*;
import java.nio.file.*;
import org.bukkit.configuration.file.YamlConfiguration;
public class LanguageNativeTest {
 public static void run(DogServerCore core)throws Exception {
  int checks=0;Path path=core.getDataFolder().toPath().resolve("lang/zh_CN.yml");byte[] before=Files.readAllBytes(path);
  try {
   YamlConfiguration yaml=new YamlConfiguration();yaml.load(path.toFile());yaml.set("backup.test-message","&a自定义 {0}，{1}");yaml.set("no-permission","&c自定义无权限");yaml.save(path.toFile());
   core.language().reload();
   if(!EditableMessages.format("backup.test-message","fallback",new Object[]{"$1\\路径{2}",7}).equals("§a自定义 $1\\路径{2}，7"))throw new AssertionError("language custom placeholders");checks++;
   if(!core.language().text("no-permission").equals("§c自定义无权限"))throw new AssertionError("legacy language API uses unified file");checks++;
   if(!EditableMessages.text("默认文案","backup.missing-key").equals("默认文案"))throw new AssertionError("missing key fallback");checks++;
   Files.writeString(path,"bad: [unterminated");core.language().reload();
   if(!EditableMessages.text("默认文案","backup.test-message").equals("默认文案"))throw new AssertionError("invalid file fallback");checks++;
  }finally{Files.write(path,before);core.language().reload();}
  System.out.println("LANGUAGE_ACCEPTANCE_PASS checks="+checks);
 }
}
