import java.nio.file.Path;
import java.nio.file.Files;
import java.lang.reflect.Proxy;
import java.util.*;
import com.google.gson.JsonParser;
import com.mojang.serialization.JsonOps;
import net.minecraft.SharedConstants;
import net.minecraft.core.RegistryAccess;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.alchemy.Potions;
import net.minecraft.world.item.alchemy.PotionContents;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.momirealms.craftengine.bukkit.item.recipe.predicate.ExactDataComponentPredicate;
import net.momirealms.craftengine.core.item.Item;
import net.momirealms.craftengine.core.item.ItemType;
import net.momirealms.craftengine.core.plugin.config.ConfigValue;
import net.momirealms.craftengine.core.util.Key;
import net.momirealms.craftengine.libraries.nbt.codec.NBTOps;
import org.snakeyaml.engine.v2.api.Load;
import org.snakeyaml.engine.v2.api.LoadSettings;
public class VinegarRegression {
  static int passed;
  static void pass(boolean v,String message){if(!v)throw new AssertionError(message);passed++;}
  @SuppressWarnings("unchecked")
  static Map<String,Object> m(Object o){return (Map<String,Object>)o;}
  static Map<String,Object> load(Path p) throws Exception {
    try(var r=Files.newBufferedReader(p)){
      return m(new Load(LoadSettings.builder().setAllowDuplicateKeys(false).build()).loadFromReader(r));
    }
  }
  static Item wrap(ItemStack s){
    ItemType type=(ItemType)Proxy.newProxyInstance(ItemType.class.getClassLoader(),new Class[]{ItemType.class},(ob,me,a)->{
      if(me.getName().equals("getExactComponent"))return null;
      throw new UnsupportedOperationException(me.getName());
    });
    return (Item)Proxy.newProxyInstance(Item.class.getClassLoader(),new Class[]{Item.class},(ob,me,a)->switch(me.getName()){
      case "getExactComponent" -> s.get(DataComponents.POTION_CONTENTS);
      case "setExactComponent" -> {s.set(DataComponents.POTION_CONTENTS,(PotionContents)a[1]);yield null;}
      case "type" -> type;
      default -> throw new UnsupportedOperationException(me.getName());
    });
  }
  public static void main(String[] argv) throws Exception {
    var doc=load(Path.of(argv[0]));
    var recipes=m(doc.get("recipes"));
    pass(recipes.size()==1 && recipes.containsKey("$$>=1.20.5"),"only modern component-capable versions, no permissive fallback");
    recipes=m(recipes.get("$$>=1.20.5"));
    pass(recipes.size()==1 && recipes.containsKey("dumplings_delight:vinegar"),"only vinegar recipe");
    var recipe=m(recipes.get("dumplings_delight:vinegar"));
    pass("shapeless".equals(recipe.get("type")) && Boolean.TRUE.equals(recipe.get("unlock_on_join")),"ordinary 2x2 recipe visible upon joining");
    var inputs=(List<?>)recipe.get("ingredients");
    pass(inputs.size()==2 && "farmersdelight:rice".equals(inputs.getFirst()),"one existing rice");
    var liquid=m(inputs.getLast());
    pass("minecraft:potion".equals(liquid.get("items")),"only drinkable bottle: no splash, lingering or empty glass");
    var checks=(List<?>)liquid.get("predicate");
    pass(checks.size()==1,"single exact ingredient test");
    var pred=m(checks.getFirst());
    pass("exact".equals(pred.get("type")) && "minecraft:potion_contents".equals(pred.get("component")),"exact potion content");
    var out=m(recipe.get("result"));
    pass("dumplings_delight:vinegar".equals(out.get("id")) && Objects.equals(out.get("count"),1),"one original vinegar");
    var rd=Path.of(argv[1]);
    pass(m(load(rd.resolve("farmersdelight/configuration/crop_seeds.yml")).get("items")).containsKey(inputs.getFirst()),"rice exists in active CE pack");
    pass(m(load(rd.resolve("dumplings_delight/configuration/ingredients.yml")).get("items")).containsKey(out.get("id")),"vinegar exists in active CE pack");
    var existing=m(load(rd.resolve("dumplings_delight/configuration/recipes.yml")).get("recipes"));
    pass(!existing.containsKey(out.get("id")),"no current recipe override");
    pass(((List<?>)m(existing.get("dumplings_delight:dumpling_medley")).get("ingredients")).contains(out.get("id")),"old medley still accepts same ID");
    try(var z=new java.util.zip.ZipFile(argv[2]);var in=z.getInputStream(z.getEntry("craftengine/items.json"));var reader=new java.io.InputStreamReader(in,java.nio.charset.StandardCharsets.UTF_8)){
      var names=new HashSet<String>();
      for(var e:JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("entries")){
        var k=e.getAsJsonObject().get("bedrock_identifier");
        if(k!=null)names.add(k.getAsString());
      }
      pass(names.contains("ce:dumplings_delight/vinegar"),"existing Bedrock output mapping");
      pass(names.contains("ce:farmersdelight/rice"),"existing Bedrock rice mapping");
    }
    SharedConstants.tryDetectVersion();
    Bootstrap.bootStrap();
    var data=ConfigValue.of("value",pred.get("value")).getAsTag();
    var ops=RegistryOps.create(NBTOps.INSTANCE,RegistryAccess.fromRegistryOfRegistries(BuiltInRegistries.REGISTRY));
    var parsed=DataComponents.POTION_CONTENTS.codecOrThrow().parse(ops,data).getOrThrow();
    var check=new ExactDataComponentPredicate(Key.of(pred.get("component").toString()),parsed);
    // The local fixture boots registries but not static datapack component initializers.
    // Bind the prototype for these two stack types; tests set the real potion component.
    for(var item:List.of(Items.POTION,Items.GLASS_BOTTLE)) {
      var holder=(net.minecraft.core.Holder.Reference<net.minecraft.world.item.Item>)BuiltInRegistries.ITEM.wrapAsHolder(item);
      holder.bindComponents(net.minecraft.core.component.DataComponentMap.EMPTY);
    }
    var plain=PotionContents.createItemStack(Items.POTION,Potions.WATER);
    pass(check.test(wrap(plain)),"real Paper water bottle accepted by actual CE predicate");
    pass(!check.test(wrap(PotionContents.createItemStack(Items.POTION,Potions.HEALING))),"healing rejected");
    pass(!check.test(wrap(PotionContents.createItemStack(Items.POTION,Potions.AWKWARD))),"awkward rejected");
    pass(!check.test(wrap(PotionContents.createItemStack(Items.POTION,Potions.WATER_BREATHING))),"water breathing rejected");
    pass(!check.test(wrap(new ItemStack(Items.GLASS_BOTTLE))),"empty bottle rejected");
    var modified=plain.copy();
    modified.set(DataComponents.POTION_CONTENTS,new PotionContents(Optional.of(Potions.WATER),Optional.empty(),List.of(new MobEffectInstance(MobEffects.SPEED,160)),Optional.empty()));
    pass(!check.test(wrap(modified)),"water mixed with effect rejected");
    var preview=new ItemStack(Items.POTION);
    check.apply(wrap(preview));
    pass(Objects.equals(preview.get(DataComponents.POTION_CONTENTS),plain.get(DataComponents.POTION_CONTENTS)),"CE ingredient preview uses actual water component");
    System.out.println("PASS "+passed+" vinegar assertions; actual installed CE SNBT and exact predicate plus native Paper data-component codec.");
  }
}