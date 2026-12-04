import cn.dogserver.core.*;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import java.util.*;

/** Test-fixture only: reload scheduling and a real dependency-disable event. */
public class AuditLifecycleTest {
 public static void run(DogServerCore core)throws Exception {
  int checks=0;
  for(int i=0;i<3;i++) {
   if(!Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload backup"))throw new AssertionError("backup reload dispatch");
   if(!core.module("backup").isEnabled())throw new AssertionError("backup reload failed");checks++;
   Object scope=CoreProbe.field(core.module("backup"),"taskScope");
   Set<?> tasks=(Set<?>)CoreProbe.field(scope,"tasks");
   if(tasks.size()!=1)throw new AssertionError("duplicate backup cleanup timers: "+tasks.size());checks++;
  }
  Plugin vault=Bukkit.getPluginManager().getPlugin("Vault");if(vault==null)throw new AssertionError("fixture Vault missing");
  Bukkit.getPluginManager().disablePlugin(vault);
  if(!core.isEnabled())throw new AssertionError("Core disabled by dependency failure");checks++;
  if(core.module("stock-market").isEnabled()||core.module("daily-tasks").isEnabled())throw new AssertionError("economy dependents remained active");checks++;
  if(!core.module("backup").isEnabled()||!core.module("menu").isEnabled())throw new AssertionError("unrelated module affected");checks++;
  System.out.println("AUDIT_LIFECYCLE_PASS checks="+checks+" backup_reloads=3 dependency=Vault");
 }
}
