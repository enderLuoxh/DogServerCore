package review;
import static review.SaleFixture.*;
import cn.dogserver.buyback.*;
import cn.dogserver.shopform.BedrockEconomyShopForm;
import com.economyshop.model.*;
import org.bukkit.*;
import org.bukkit.inventory.*;
import org.bukkit.entity.Player;
import java.util.*;
import java.math.BigDecimal;
import net.momirealms.craftengine.bukkit.api.CraftEngineItems;
public final class TemplateSalesTest {
 static final class Stack extends ItemStack {
  int n;String signature;
  Stack(int n,String sig){this.n=n;signature=sig;CraftEngineItems.CUSTOM.add(this);}
  public Material getType(){return Material.GOLDEN_CARROT;}
  public int getAmount(){return n;}public void setAmount(int x){n=x;}
  public int getMaxStackSize(){return 64;}
  public boolean hasItemMeta(){return true;}
  public org.bukkit.inventory.meta.ItemMeta getItemMeta(){return proxy(org.bukkit.inventory.meta.ItemMeta.class,(p,m,a)->def(m.getReturnType()));}
  public boolean isSimilar(ItemStack x){return x instanceof Stack s&&s.signature.equals(signature);}
  public boolean equals(Object x){return x instanceof Stack s&&n==s.n&&isSimilar(s);}
  public int hashCode(){return Objects.hash(n,signature);}
  public ItemStack clone(){Stack copy=new Stack(n,signature);if(CraftEngineItems.IDS.containsKey(this))CraftEngineItems.IDS.put(copy,CraftEngineItems.IDS.get(this));return copy;}
 }
 static ShopItem configure(F f,int id,String sig,String price)throws Exception{
  ShopItem item=new ShopItem(){public ItemStack getDisplayItem(){return new Stack(1,sig);}};
  item.setId(id);item.setCategoryId(1);item.setEnabled(true);item.setMaterial(Material.GOLDEN_CARROT);
  item.setSellPrice(new BigDecimal(price));item.setStockMode(StockMode.INFINITE);item.setItemData("synthetic-explicit-"+sig);
  ((Map<Integer,ShopItem>)get(f.shop.getShopItemManager(),"itemCache")).put(id,item);return item;
 }
 static void confirm(F f,ShopItem item,int count)throws Exception{
  invoke(BedrockEconomyShopForm.class,f.form,"confirmSell",new Class[]{Player.class,ShopCategory.class,ShopItem.class,int.class,int.class},f.player,null,item,0,count);
 }
 static void answerBedrock()throws Exception{
  int q=queued.size();
  ((org.geysermc.cumulus.form.impl.FormImpl)capturedForm).callResultHandler(org.geysermc.cumulus.response.result.FormResponseResult.valid(org.geysermc.cumulus.response.impl.ModalFormResponseImpl.of(0,"confirm")));
  queued.get(q).run();
 }
 public static void main(String[] args)throws Exception{
  setup();
  for(boolean br:new boolean[]{false,true})for(boolean pay:new boolean[]{false,true}){
   F f=new F();f.pay=pay;f.slots[0]=stack(Material.GOLDEN_CARROT,5);bedrockTarget=br;
   int ui=cn.dogserver.experience.ExperienceMenus.dispatched,forms=sentForms;
   confirm(f,f.shop.getShopItemManager().getItem(101),3);
   check("ui.dispatch."+br,br?sentForms==forms+1:cn.dogserver.experience.ExperienceMenus.dispatched==ui+1);
   check("ui.no-early-payment",f.attempts==0);
   if(br)answerBedrock();else cn.dogserver.experience.ExperienceMenus.actions.get(0).run();
   check("ui.shared-submit."+br+"."+pay,f.attempts==1&&f.paid==(pay?1:0)&&f.amount(0)==(pay?2:5));
  }
  for(boolean boxed:new boolean[]{false,true})for(boolean pay:new boolean[]{false,true}){
   F f=new F();f.pay=pay;configure(f,201,"meal-a","10.00");configure(f,202,"meal-b","20.00");
   ItemStack a=new Stack(2,"meal-a"),b=new Stack(3,"meal-b"),other=new Stack(4,"unconfigured");
   if(boxed)f.slots[0]=box(a,b,other);else{f.slots[0]=a;f.slots[1]=b;f.slots[2]=other;}
   ItemStack before=f.slots[0].clone();Object quote=f.quote(boxed);
   check("quote.separate-templates."+boxed,((List<?>)invoke(quote.getClass(),quote,"lines",new Class[]{})).size()==2);
   check("quote.id-specific-net",new BigDecimal("76.00").compareTo((BigDecimal)invoke(quote.getClass(),quote,"net",new Class[]{}))==0);
   f.commit(quote);
   check("commit.template-payment."+boxed+"."+pay,f.attempts==1&&f.credit.compareTo(pay?new BigDecimal("76.00"):BigDecimal.ZERO)==0);
   if(!pay)check("commit.exact-restore",before.equals(f.slots[0]));
   if(boxed){var state=(org.bukkit.block.ShulkerBox)((org.bukkit.inventory.meta.BlockStateMeta)f.slots[0].getItemMeta()).getBlockState();check("box.unconfigured-retained",state.getInventory().getItem(2).getAmount()==4);}
   else check("loose.unconfigured-retained",f.amount(2)==4);
  }
  for(boolean pay:new boolean[]{false,true}){
   F f=new F();f.pay=pay;ShopItem product=configure(f,101,"meal-a","10.00");f.slots[0]=new Stack(5,"meal-a");f.slots[1]=new Stack(6,"other");
   f.sellForm(3);check("single.custom.pay-or-exact-refund."+pay,f.amount(0)==(pay?2:5)&&f.amount(1)==6&&f.credit.compareTo(pay?new BigDecimal("30.00"):BigDecimal.ZERO)==0);
  }
  F f=new F();ShopItem product=configure(f,101,"meal-a","10.00");f.slots[0]=new Stack(5,"other");f.sellForm(3);check("single.mismatch-zero",f.writes==0&&f.attempts==0);
  f=new F();f.slots[0]=new Stack(5,"unconfigured");f.sellForm(3);check("single.no-explicit-template-zero",f.writes==0&&f.attempts==0);
  f=new F();product=configure(f,101,"meal-a","10.00");f.slots[0]=new Stack(5,"meal-a");bedrockTarget=false;confirm(f,product,3);f.slots[0]=new Stack(5,"other");cn.dogserver.experience.ExperienceMenus.actions.get(0).run();check("java.confirm-mismatch-recheck",f.writes==0&&f.attempts==0);
  for(boolean boxed:new boolean[]{false,true}){
   f=new F();configure(f,201,"meal-a","10.00");f.slots[0]=boxed?box(new Stack(5,"meal-a")):new Stack(5,"meal-a");Object q=f.quote(boxed);F changed=f;
   eventAction=()->{try{changed.slots[0]=boxed?box(new Stack(5,"other")):new Stack(5,"other");}catch(Exception ex){throw new RuntimeException(ex);}};
   f.commit(q);check("commit.identity-recheck."+boxed,f.attempts==0&&f.writes==0);
  }
  f=new F();configure(f,201,"meal-a","10.00");configure(f,202,"meal-b","20.00");f.slots[0]=stack(Material.GOLDEN_CARROT,1);f.slots[1]=new Stack(2,"meal-a");f.slots[2]=new Stack(3,"meal-b");
  Object mixed=f.quote(false);check("quote.vanilla-and-two-templates-separated",((List<?>)invoke(mixed.getClass(),mixed,"lines",new Class[]{})).size()==3);
  check("quote.mixed-own-prices",new BigDecimal("78.85").compareTo((BigDecimal)invoke(mixed.getClass(),mixed,"net",new Class[]{}))==0);
  for(boolean br:new boolean[]{false,true}){
   f=new F();product=configure(f,101,"meal-a","10.00");f.slots[0]=new Stack(5,"meal-a");bedrockTarget=br;confirm(f,product,3);
   product.setSellPrice(new BigDecimal("11.00"));if(br)answerBedrock();else cn.dogserver.experience.ExperienceMenus.actions.get(0).run();
   check("confirm.price-change-no-payment."+br,f.writes==0&&f.attempts==0);
  }
  f=new F();product=configure(f,101,"meal-a","10.00");f.slots[0]=new Stack(5,"meal-a");F refund=f;
  set(f.shop,"economyProvider",new com.economyshop.economy.EconomyProvider(){
    public String getName(){return "fake-failure";}public boolean has(org.bukkit.OfflinePlayer p,double n){return false;}
    public boolean withdraw(org.bukkit.OfflinePlayer p,double n){return false;}
    public boolean deposit(org.bukkit.OfflinePlayer p,double n){refund.attempts++;CraftEngineItems.mode=CraftEngineItems.Mode.FAIL;return false;}
    public String format(double n){return "fake";}
  });
  try{f.sellForm(3);}finally{CraftEngineItems.mode=CraftEngineItems.Mode.OK;}
  check("single.rollback-preserves-template-with-api-down",f.amount(0)==5&&f.slots[0].equals(new Stack(5,"meal-a"))&&f.paid==0&&f.attempts==1);  f=new F();product=configure(f,101,"meal-a","10.00");Stack wrongId=new Stack(5,"meal-a");CraftEngineItems.IDS.put(wrongId,"synthetic:different-id");f.slots[0]=wrongId;
  f.sellForm(3);check("same-metadata-different-custom-id-rejected",f.writes==0&&f.attempts==0);
  f=new F();f.slots[0]=stack(Material.GOLDEN_CARROT,5);Object api=field(Class.forName("org.geysermc.floodgate.api.InstanceHolder"),"api").get(null);
  set(null,Class.forName("org.geysermc.floodgate.api.InstanceHolder"),"api",null);
  try{int before=cn.dogserver.experience.ExperienceMenus.dispatched;confirm(f,f.shop.getShopItemManager().getItem(101),3);check("java.no-floodgate-instance-dispatch",cn.dogserver.experience.ExperienceMenus.dispatched==before+1);cn.dogserver.experience.ExperienceMenus.actions.get(0).run();check("java.no-floodgate-instance-submit",f.paid==1&&f.amount(0)==2);}
  finally{set(null,Class.forName("org.geysermc.floodgate.api.InstanceHolder"),"api",api);}
  for(Class<?> c:List.of(ShulkerBuyback.class,BedrockEconomyShopForm.class,SalePlan.class)){
   String source=c.getProtectionDomain().getCodeSource().getLocation().toString();System.out.println("CODE_SOURCE "+c.getSimpleName()+"="+source);
   if(Boolean.getBoolean("verifyArtifact"))check("artifact."+c.getSimpleName(),source.endsWith("/build-gradle/libs/DogServerCore-2.0.1.jar"));
  }  System.out.println("TEMPLATE_SALES_PASS assertions="+checks+" events="+eventCount+" queued="+queued.size());
 }
}