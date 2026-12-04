import cn.dogserver.core.DogServerCore;
import com.fluxcraft.MiaoMenu.MiaoMenu;
import com.fluxcraft.MiaoMenu.bedrockmenu.BedrockMenu;
import com.fluxcraft.MiaoMenu.menu.action.ActionRegistry;
import org.heroluex.qRTP.QRTP;
import org.bukkit.*;
import org.bukkit.block.Biome;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.*;
import org.bukkit.inventory.*;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.scheduler.BukkitTask;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.impl.simple.SimpleFormDefinition;
import org.geysermc.cumulus.response.SimpleFormResponse;
import me.clip.placeholderapi.PlaceholderAPI;
import java.lang.reflect.*;
import java.nio.file.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** B17 fixture only. Real Paper scheduler, world blocks, registered commands and
 * inventory events; synthetic Player endpoint. No account/session/transport is
 * created and no authentication or Floodgate state is replaced. Cumulus input is
 * decoded locally and replays the actual compiled production result callback. */
public final class B17CompatibilityTest {
 final CoreProbe probe;final DogServerCore core;final Player base;
 final CompletableFuture<Void> result=new CompletableFuture<>();
 final List<String> checks=new ArrayList<>();final List<String> actions=new ArrayList<>();
 final UUID id=UUID.fromString("33333333-3333-3333-3333-333333333317");
 Player actor;Location location;Inventory opened;World world;QRTP q;
 Field serverField;Server originalServer;byte[] originalConfig;Path configFile;
 final List<Path> menuFiles=new ArrayList<>();boolean previousRtp;
 BukkitTask timer;int state,tick,due,teleports;Object request;int usageBefore;
 Set<Integer> retryTasks;SimpleForm oldForm;long oldGeneration;
 static final String PAGE="__b17_compat";
 B17CompatibilityTest(CoreProbe p,DogServerCore c,Player b){probe=p;core=c;base=b;}
 public static CompletableFuture<Void> start(CoreProbe p,DogServerCore c,Player b){
  B17CompatibilityTest t=new B17CompatibilityTest(p,c,b);
  t.timer=Bukkit.getScheduler().runTaskTimer(p,()->{try{if(++t.tick>500)throw new AssertionError("B17 timeout state="+t.state);if(t.tick>=t.due)t.step();}catch(Throwable e){t.finish(e);}},1,1);
  return t.result;
 }
 void ok(boolean v,String s){if(!v)throw new AssertionError("B17 "+s);checks.add(s);}
 Object field(Object o,String name)throws Exception{return CoreProbe.field(o,name);}
 void set(Object o,String name,Object value)throws Exception{Field f=o.getClass().getDeclaredField(name);f.setAccessible(true);f.set(o,value);}
 MiaoMenu menu(){return core.menuModule();}
 void waitNext(int ticks){state++;due=tick+ticks;}
 long count(String action){return actions.stream().filter(action::equals).count();}
 Set<Integer> pending(){Set<Integer> ids=new HashSet<>();for(BukkitTask t:Bukkit.getScheduler().getPendingTasks())if(t.getOwner()==core)ids.add(t.getTaskId());return ids;}
 void reload(String module){ok(Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload "+module),"reload command "+module);ok(core.module(module)!=null&&(module.equals("random-teleport")?!previousRtp||core.module(module).isEnabled():core.module(module).isEnabled()),"reload returns for "+module);}
 void command(String command,String...args){ok(Bukkit.getPluginCommand(command).execute(actor,command,args),"registered command "+command+" "+String.join(" ",args));}
 InventoryView view(Inventory top){
  return (InventoryView)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{InventoryView.class},(p,m,a)->switch(m.getName()){
   case "getTopInventory"->top;case "getBottomInventory"->base.getInventory();case "getPlayer"->actor;case "getType"->InventoryType.CHEST;
   case "getItem"->(int)a[0]>=0&&(int)a[0]<top.getSize()?top.getItem((int)a[0]):null;
   case "getTitle","getOriginalTitle"->"B17 synthetic compat";
   default->probe.defaultValue(m.getReturnType());
  });
 }
 void click(int slot,ClickType type){InventoryClickEvent e=new InventoryClickEvent(view(opened),InventoryType.SlotType.CONTAINER,slot,type,InventoryAction.PICKUP_ALL);Bukkit.getPluginManager().callEvent(e);ok(e.isCancelled(),"Java menu click prevents inventory mutation "+type+" slot="+slot);}
 void setup()throws Exception{
  Path runtime=Path.of("").toAbsolutePath().toRealPath();String isolation=System.getProperty("dogcore.b17.isolation.root");Path isolationRoot=isolation==null?null:Path.of(isolation).toAbsolutePath().toRealPath();ok(isolationRoot!=null&&runtime.equals(isolationRoot.resolve("runtime")),"exact synthetic runtime under designated isolation root");
  configFile=core.getDataFolder().toPath().resolve("config.yml");originalConfig=Files.readAllBytes(configFile);previousRtp=core.getConfig().getBoolean("modules.random-teleport");
  world=Bukkit.getWorld("b17_qrtp_fixture");
  if(world==null)world=new WorldCreator("b17_qrtp_fixture").type(WorldType.FLAT).generateStructures(false).createWorld();
  ok(world!=null&&world.getWorldFolder().toPath().toAbsolutePath().normalize().startsWith(runtime),"real Paper synthetic world stays isolated");
  world.getChunkAt(0,0).setForceLoaded(true);world.setSpawnLocation(8,81,8);world.getWorldBorder().setCenter(8,8);world.getWorldBorder().setSize(128);
  for(int x=0;x<16;x++)for(int z=0;z<16;z++){world.getBlockAt(x,80,z).setType(Material.STONE,false);for(int y=81;y<=85;y++)world.getBlockAt(x,y,z).setType(Material.AIR,false);}
  location=new Location(world,8.5,81,8.5,123,20);
  actor=(Player)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Player.class},(p,m,a)->switch(m.getName()){
   case "getUniqueId"->id;case "getPlayer"->p;case "getServer"->core.getServer();case "getName","getDisplayName"->"B17Synthetic";case "getLocation"->location.clone();case "getWorld"->location.getWorld();
   case "isOnline","isValid","hasPlayedBefore"->true;case "isDead","isInsideVehicle","isGliding"->false;
   case "hasPermission"->!String.valueOf(a[0]).startsWith("qrtp.bypass");
   case "teleport"->{ok(a[0] instanceof Location,"RTP supplies a location to synthetic endpoint");location=((Location)a[0]).clone();teleports++;yield true;}
   case "openInventory"->{if(a[0] instanceof Inventory inv){InventoryOpenEvent e=new InventoryOpenEvent(view(inv));Bukkit.getPluginManager().callEvent(e);if(!e.isCancelled())opened=inv;}yield null;}
   case "closeInventory"->{opened=null;yield null;}
   case "getOpenInventory"->opened==null?null:view(opened);
   case "performCommand"->{String cmd=(String)a[0];if(!cmd.startsWith("b17-"))throw new AssertionError("unexpected fixture command "+cmd);actions.add(cmd);yield true;}
   case "hashCode"->id.hashCode();case "equals"->p==a[0];
   default->{try{yield m.invoke(base,a);}catch(InvocationTargetException e){throw e.getCause();}}
  });
  originalServer=core.getServer();serverField=JavaPlugin.class.getDeclaredField("server");serverField.setAccessible(true);
  // Test-only dependency seam: lookup one synthetic UUID. All other Server calls
  // delegate to real Paper; no player is registered or authenticated.
  Server delegate=(Server)Proxy.newProxyInstance(getClass().getClassLoader(),new Class[]{Server.class},(p,m,a)->{
   if(m.getName().equals("getPlayer")&&a.length==1&&(id.equals(a[0])||"B17Synthetic".equals(a[0])))return actor;
   try{return m.invoke(originalServer,a);}catch(InvocationTargetException e){throw e.getCause();}
  });serverField.set(core,delegate);
  core.getConfig().set("modules.random-teleport",true);
  String root="random-teleport.";
  Map<String,Object> cfg=new LinkedHashMap<>();cfg.put("countdown-seconds",0);cfg.put("cooldown-seconds",30);cfg.put("search.max-radius",2);cfg.put("search.min-radius",0);cfg.put("search.max-attempts",5);cfg.put("search.attempts-per-tick",1);cfg.put("search.loaded-chunks-only",true);cfg.put("search.generate-chunks",false);cfg.put("search.generated-chunks-only",false);cfg.put("search.center.mode","CUSTOM");cfg.put("search.center.x",8.0);cfg.put("search.center.z",8.0);cfg.put("world-filter.mode","BLACKLIST");cfg.put("world-filter.worlds",List.of());cfg.put("updates.check-for-updates",false);
  cfg.forEach((k,v)->core.getConfig().set(root+k,v));core.saveConfig();reload("random-teleport");ok(core.module("random-teleport").isEnabled(),"RTP enabled via ordinary module reload");
  q=(QRTP)field(core.module("random-teleport"),"delegate");YamlConfiguration data=(YamlConfiguration)field(q,"playerData");usageBefore=data.getInt(id+".rtp_count");
  command("rtp","world",world.getName());request=((Map<?,?>)field(q,"activeRequests")).get(id);ok(request!=null,"ordinary RTP entry starts bounded search");
 }
 void menuFixtures()throws Exception{
  Path dir=menu().getDataFolder().toPath();
  Path j=dir.resolve("java_menus/"+PAGE+".yml"),b=dir.resolve("bedrock_menus/"+PAGE+".yml");
  ok(!Files.exists(j)&&!Files.exists(b),"synthetic menu files do not overwrite existing files");
  YamlConfiguration java=new YamlConfiguration();java.set("menu_title","B17 synthetic compat");java.set("rows",1);java.set("items.marker.slot",0);java.set("items.marker.material","STONE");java.set("items.marker.display_name","Synthetic marker");java.set("items.marker.left_click_commands",List.of("[player] b17-java-left"));java.set("items.marker.right_click_commands",List.of("[player] b17-java-right"));java.set("items.close.slot",1);java.set("items.close.material","BARRIER");java.set("items.close.left_click_commands",List.of("[close]"));java.set("items.hidden.slot",2);java.set("items.hidden.material","DIAMOND");java.set("items.hidden.hidden",true);java.save(j.toFile());menuFiles.add(j);
  YamlConfiguration bedrock=new YamlConfiguration();bedrock.set("menu.title","B17 synthetic compat");bedrock.set("menu.items",List.of(Map.of("text","Synthetic action","command","[player] b17-bedrock-action","icon","textures/items/stone","icon_type","path")));bedrock.save(b.toFile());menuFiles.add(b);reload("menu");
 }
 SimpleForm form()throws Exception{
  MiaoMenu m=menu();BedrockMenu page=m.getBedrockMenuManager().getMenus().get(PAGE);ok(page!=null,"Bedrock page loaded after ordinary reload");
  ActionRegistry registry=(ActionRegistry)field(m.getBedrockMenuManager(),"actionRegistry");long generation=m.generation();
  Class<?> sender=Class.forName("com.fluxcraft.MiaoMenu.bedrockmenu.BedrockMenuManager$FloodgateSender",true,m.getClass().getClassLoader());
  Method callback=sender.getDeclaredMethod(System.getProperty("dogcore.b17.callback"),MiaoMenu.class,long.class,Player.class,BedrockMenu.class,ActionRegistry.class,SimpleFormResponse.class);callback.setAccessible(true);
  return page.buildForm(actor).validResultHandler(response->{try{callback.invoke(null,m,generation,actor,page,registry,response);}catch(Throwable e){finish(e);}}).build();
 }
 void decode(SimpleForm form,String response)throws Exception{SimpleFormDefinition.instance().handleFormResponse(form,response);}
 void step()throws Exception{
  switch(state){
   case 0->{setup();waitNext(2);}
   case 1->{
    if(teleports==0){if(tick>100)throw new AssertionError("RTP did not reach endpoint; active="+field(q,"activeRequests"));return;}
    ok(teleports==1,"RTP success reaches synthetic endpoint exactly once");ok(location.getWorld()==world&&location.getBlockY()==81&&location.getBlockX()>=4&&location.getBlockX()<=11&&location.getBlockZ()>=4&&location.getBlockZ()<=11,"RTP real Paper landing on synthetic safe platform");ok(location.getYaw()==123&&location.getPitch()==20,"RTP preserves yaw and pitch");ok((int)field(request,"attempts")==1,"one bounded search attempt for safe platform");
    ok(((Map<?,?>)field(q,"activeRequests")).isEmpty()&&(int)field(q,"runningSearches")==0,"successful RTP clears active request lifecycle");
    ok(((YamlConfiguration)field(q,"playerData")).getInt(id+".rtp_count")==usageBefore+1,"successful RTP writes one usage record");
    String papi=PlaceholderAPI.setPlaceholders(actor,"%qrtp_rtp_count%");System.out.println("B17_PAPI_DIAGNOSTIC enabled="+Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")+" value="+papi+" expected="+(usageBefore+1));ok(Bukkit.getPluginManager().isPluginEnabled("PlaceholderAPI")&&papi.equals(String.valueOf(usageBefore+1)),"verified local PlaceholderAPI reports successful RTP usage");
    command("rtp","world",world.getName());ok(((Map<?,?>)field(q,"activeRequests")).isEmpty()&&teleports==1,"cooldown blocks repeat ordinary RTP command");
    command("qrtp","reload");ok(PlaceholderAPI.setPlaceholders(actor,"%qrtp_rtp_count%").equals(String.valueOf(usageBefore+1)),"RTP admin reload retains placeholder data");
    core.getConfig().set("modules.random-teleport",false);core.saveConfig();reload("random-teleport");ok(!core.module("random-teleport").isEnabled(),"RTP module disabled through reload");
    serverField.set(core,originalServer);menuFixtures();command("dgeysermenu","open",PAGE);ok(opened!=null&&opened.getSize()==9&&opened.getItem(0).getType()==Material.STONE&&opened.getItem(2)==null,"Java command opens real Paper inventory and hides configured item");click(0,ClickType.LEFT);waitNext(3);
   }
   case 2->{ok(count("b17-java-left")==1,"Java left click executes one deferred action");click(0,ClickType.RIGHT);waitNext(3);}
   case 3->{ok(count("b17-java-right")==1,"Java right click executes matching deferred action");click(1,ClickType.LEFT);waitNext(3);}
   case 4->{ok(opened==null,"Java close action closes synthetic view");command("dgeysermenu","open",PAGE);actor.closeInventory();ok(count("b17-java-left")==1&&count("b17-java-right")==1,"manual Java close causes no action");command("dgeysermenu","open",PAGE);click(0,ClickType.LEFT);reload("menu");waitNext(3);}
   case 5->{ok(count("b17-java-left")==1,"menu reload cancels queued old Java action");command("dgeysermenu","open",PAGE);ok(opened!=null,"Java command opens normally after reload");actor.closeInventory();Set<Integer> before=pending();menu().getBedrockMenuManager().openMenu(actor,PAGE);retryTasks=pending();retryTasks.removeAll(before);ok(retryTasks.isEmpty(),"local Floodgate unknown recipient returns no-op success without retry");waitNext(1);}
   case 6->{SimpleForm f=form();ok(f.buttons().size()==1&&f.title().equals("B17 synthetic compat"),"Bedrock form has expected title/button");decode(f,"0");decode(f,"0");waitNext(12);}
   case 7->{ok(count("b17-bedrock-action")==1,"duplicate decoded Bedrock response executes one deferred action");SimpleForm f=form();Set<Integer> before=pending();decode(f,"null");decode(f,"99");ok(pending().equals(before),"closed and invalid Bedrock input queue no action");oldForm=form();oldGeneration=menu().generation();reload("menu");ok(menu().generation()!=oldGeneration,"menu reload changes generation");decode(oldForm,"0");waitNext(8);}
   case 8->{ok(count("b17-bedrock-action")==1,"decoded pre-reload Bedrock response is discarded");decode(form(),"0");waitNext(12);}
   case 9->{ok(count("b17-bedrock-action")==2,"fresh Bedrock response works after reload");decode(form(),"0");reload("menu");waitNext(8);}
   case 10->{ok(count("b17-bedrock-action")==2,"reload cancels pending outer Bedrock response callback");String trace=String.join("\n",checks)+"\n"+actions;String digest=HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(trace.getBytes(StandardCharsets.UTF_8)));System.out.println("B17_COMPAT_PASS checks="+checks.size()+" trace_sha256="+digest+" rtp_endpoint=synthetic paper_world=real bedrock_transport=local_decoder_replay");Files.writeString(Path.of("b17-evidence.txt"),String.join("\n",checks)+"\nACTIONS "+actions+"\nSHA256 "+digest+"\n",StandardCharsets.UTF_8);finish(null);}
  }
 }
 void finish(Throwable error){
  if(timer!=null)timer.cancel();
  try{
   if(serverField!=null&&originalServer!=null)serverField.set(core,originalServer);
   if(originalConfig!=null){Files.write(configFile,originalConfig);core.reloadConfig();}
   if(core.module("random-teleport")!=null&&core.module("random-teleport").isEnabled()){core.getConfig().set("modules.random-teleport",false);CoreProbe.call(field(core,"modules"),"reload",new Class[]{String.class},"random-teleport");core.reloadConfig();}
   for(Path p:menuFiles)Files.deleteIfExists(p);
   if(!menuFiles.isEmpty()){Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload menu");Bukkit.dispatchCommand(Bukkit.getConsoleSender(),"dogcore reload menu-clock");}
   if(world!=null)world.getChunkAt(0,0).setForceLoaded(false);
  }catch(Throwable cleanup){if(error==null)error=cleanup;else error.addSuppressed(cleanup);}
  if(error==null)result.complete(null);else result.completeExceptionally(error);
 }
}
