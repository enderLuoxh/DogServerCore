package cn.dogserver.stock;
import cn.dogserver.core.EditableMessages;
import cn.dogserver.stock.bedrock.StockHomeFormView;
import java.util.*;
import java.util.function.*;
import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.cumulus.form.impl.FormImpl;
import org.geysermc.cumulus.response.SimpleFormResponse;
import org.geysermc.cumulus.response.result.FormResponseResult;

/** Offline layout/message/callback differential. Transport alone is captured in the old-source reference. */
public final class BedrockHomeDifferential {
 static List<String> trace;static int step,fail,change;static SimpleForm.Builder captured;static Field values;static int checks;static StringBuilder digest=new StringBuilder();
 static Map<String,String> custom(String marker) {
  return Map.of("stock-market.lambda_home_0-b6f19996399c",marker+"&aTITLE","stock-market.lambda_home_0-fd6982b94597",marker+"{4}:{1}:{0}:{2}:{3}","stock-market.lambda_home_0-8d4682a5cf94",marker+"D","stock-market.lambda_home_0-0f6172ec57ef",marker+"W","stock-market.lambda_home_0-3db8f0394b93",marker+"A");
 }
 static void reset(int failure,int mutate)throws Exception {trace=new ArrayList<>();step=0;fail=failure;change=mutate;captured=null;values.set(null,Map.of());}
 static String resolve(String fallback,String key,Object[] args) {
  trace.add((args==null?"text:":"format:")+key+":"+fallback+":"+Arrays.toString(args));
  if(++step==fail)throw new IllegalArgumentException("message-step-"+step);
  String result=args==null?EditableMessages.text(fallback,key):EditableMessages.format(key,fallback,args);
  if(step==change)try { values.set(null,custom("MID")); }catch(Exception e){throw new AssertionError(e);}
  return result;
 }
 public static String text(String fallback,String key){return resolve(fallback,key,null);}
 public static String format(String key,String fallback,Object[] args){return resolve(fallback,key,args);}
 public static void capture(SimpleForm.Builder builder){captured=builder;}
 static List<StockHomeView.Row> rows(int count){List<StockHomeView.Row> out=new ArrayList<>();for(int i=0;i<count;i++)out.add(new StockHomeView.Row("id"+i,"Name"+i,i%6-1,100,90,i,"C"+i,"1.00","+1%"));return out;}
 static void equal(Object a,Object b,String context){checks++;if(!Objects.equals(a,b))throw new AssertionError(context+"\n"+a+"\n"+b);digest.append(context).append(a).append('\n');}
 static List<String> run(boolean previous,int count,int failure,int mutate,int click,int guardMode,int messageMode)throws Exception {
  reset(failure,mutate);if(messageMode>0)values.set(null,custom("M"+messageMode));
  var rows=rows(count);List<Runnable> queued=new ArrayList<>();Consumer<Runnable> guard=action->{trace.add("guard");if(guardMode==0)action.run();else if(guardMode==2)queued.add(action);else if(guardMode==3)throw new IllegalStateException("guard-failure");};
  Consumer<String> company=id->trace.add("company:"+id);Runnable deposit=()->trace.add("deposit"),withdraw=()->trace.add("withdraw"),all=()->trace.add("all");
  try {
   SimpleForm.Builder builder;
   if(previous){PreviousBedrockHome.send(null,null,"CONTENT",rows,guard,company,deposit,withdraw,all);builder=captured;}
   else builder=StockHomeFormView.form("CONTENT",rows,guard,company,deposit,withdraw,all,BedrockHomeDifferential::resolve);
   SimpleForm form=builder.build();trace.add("title:"+form.title());trace.add("content:"+form.content());
   for(var b:form.buttons())trace.add("button:"+b.text()+":"+b.image().type()+":"+b.image().data());
   FormImpl<?> impl=(FormImpl<?>)form;
   if(click==-100)impl.callResultHandler(FormResponseResult.closed());
   else if(click==-101)impl.callResultHandler(FormResponseResult.invalid(1,"synthetic"));
   else {
    SimpleFormResponse response=(SimpleFormResponse)Proxy.newProxyInstance(BedrockHomeDifferential.class.getClassLoader(),new Class[]{SimpleFormResponse.class},(p,m,a)->m.getName().contains("ButtonId")?click:null);
    ((FormImpl)impl).callResultHandler(FormResponseResult.valid(response));
   }
   trace.add("handler-return");for(Runnable q:queued){trace.add("deferred");q.run();}
  }catch(Throwable e){trace.add("throws:"+e.getClass().getName()+":"+e.getMessage());}
  return List.copyOf(trace);
 }
 public static void main(String[] args)throws Exception {
  values=EditableMessages.class.getDeclaredField("values");values.setAccessible(true);Object saved=values.get(null);
  try {
   for(int n:new int[]{0,1,2,4,7,8,12})for(int m=0;m<3;m++) {
    for(int f=0;f<=n+5;f++)for(int changeAt:new int[]{0,1,3})equal(run(true,n,f,changeAt,-100,0,m),run(false,n,f,changeAt,-100,0,m),"layout:"+n+":"+f+":"+changeAt+":"+m);
    for(int click=-1;click<n+5;click++)for(int guard=0;guard<4;guard++)equal(run(true,n,0,0,click,guard,m),run(false,n,0,0,click,guard,m),"callback:"+n+":"+click+":"+guard+":"+m);
    equal(run(true,n,0,0,-101,0,m),run(false,n,0,0,-101,0,m),"invalid:"+n+":"+m);
    for(int click=-2;click<=n+8;click++)equal(PreviousBedrockHome.route(click,n).name(),BedrockStockHomeForm.route(click,n).name(),"route:"+n+":"+click);
    // Real compatibility entry reads the live EditableMessages map on every call; two message changes then defaults.
    for(Map<String,String> messages:List.of(custom("ONE"),custom("TWO"),Map.<String,String>of())) {
     values.set(null,messages);trace=new ArrayList<>();step=0;fail=0;change=0;
     equal(PreviousBedrockHome.snapshot("C",rows(n)).toString(),BedrockStockHomeForm.snapshot("C",rows(n)).toString(),"facade-live:"+n+":"+messages);
    }
   }
   List<String> normal=run(false,4,0,0,4,0,0);
   for(String required:List.of("guard","deposit","handler-return","title:股市","content:CONTENT","button:转入狗头币:PATH:textures/items/gold_ingot")) {
    checks++;if(!normal.contains(required))throw new AssertionError("missing positive evidence "+required+normal);
   }
   checks++;if(!run(false,4,0,0,0,0,0).contains("company:id0"))throw new AssertionError("company callback absent");
   checks++;if(run(false,4,0,0,-100,0,0).contains("guard"))throw new AssertionError("closed form reached guard");
   checks++;if(!run(false,4,1,0,0,0,0).getLast().equals("throws:java.lang.IllegalArgumentException:message-step-1"))throw new AssertionError("message exception not observed");
   values.set(null,Map.of());trace=new ArrayList<>();step=0;fail=0;change=0;
   // Structural wiring proves the old public entry actually delegates; runtime transport remains unexecuted.
   System.out.println("BEDROCK_HOME_DIFFERENTIAL_PASS checks="+checks+" digest="+HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(digest.toString().getBytes(StandardCharsets.UTF_8))));
  } finally {values.set(null,saved);}
 }
}
