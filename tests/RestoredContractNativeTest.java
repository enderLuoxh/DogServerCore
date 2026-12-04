import cn.dogserver.core.DogServerCore;
import cn.dogserver.core.features.FeatureModule;
import cn.dogserver.core.legacy.LegacyDelegateModule;
import cn.dogserver.core.modules.WorldTravelModule;
import cn.dogserver.core.modules.PermanentBlockExploitGuardModule;
import org.bukkit.entity.Player;
import java.util.List;
/** Narrow rc14 recovery contracts; no module enables or menu opens here. */
public final class RestoredContractNativeTest {
 public static void run(DogServerCore core,Player player)throws Exception{
  int checks=0;
  FeatureModule feature=new FeatureModule(core,"synthetic-unused",()->null);
  LegacyDelegateModule legacy=new LegacyDelegateModule(core,"synthetic-unused",()->null);
  if(!((List<?>)CoreProbe.field(feature,"requiredPlugins")).isEmpty())throw new AssertionError("empty feature varargs");checks++;
  if(!((List<?>)CoreProbe.field(legacy,"requiredPlugins")).isEmpty())throw new AssertionError("empty legacy varargs");checks++;
  WorldTravelModule travel=(WorldTravelModule)core.module("world-travel");
  if(!travel.complete(new String[]{"WO"}).equals(List.of("world")))throw new AssertionError("world tab captured prefix");checks++;
  PermanentBlockExploitGuardModule guard=(PermanentBlockExploitGuardModule)core.module("permanent-block-exploit-guard");
  if(!guard.complete(new String[]{"RE"}).equals(List.of("reload")))throw new AssertionError("guard tab captured prefix");checks++;
  try{core.tryOpenModernMenu(player,"main");throw new AssertionError("rc14 missing menu symbol unexpectedly succeeded");}
  catch(NoSuchMethodError expected){
   if(!expected.getMessage().contains("com.fluxcraft.MiaoMenu.MiaoMenu.tryOpenModernMenu"))throw expected;checks++;
  }
  System.out.println("RESTORED_CONTRACT_NATIVE_PASS checks="+checks+" missing_menu_symbol=preserved");
 }
}
