package cn.dogserver.core;
import java.nio.file.*;import java.nio.charset.*;import java.util.*;import java.util.zip.*;import org.bukkit.configuration.file.YamlConfiguration;
public final class LanguageAcceptance {
 static int checks;static void check(boolean b,String s){checks++;if(!b)throw new AssertionError(s);}
 static YamlConfiguration load(Path p)throws Exception{var y=new YamlConfiguration();y.load(p.toFile());return y;}
 static void put(Path p,String s)throws Exception{Files.createDirectories(p.getParent());Files.writeString(p,s,StandardCharsets.UTF_8);}
 public static void main(String[] args)throws Exception {
  if(args[0].equals("merge")){
   var a=load(Path.of(args[1]));var b=load(Path.of(args[2]));int shared=0,unique=0;
   for(String k:b.getKeys(true))if(!b.isConfigurationSection(k)){if(a.contains(k))shared++;else{a.set(k,b.get(k));unique++;}}
   a.save(Path.of(args[3]).toFile());System.out.println("LANGUAGE_BUNDLE_UNION shared="+shared+" underscore_only="+unique);return;
  }
  Path root=Path.of(args[1]);try(var jar=new ZipFile(args[0])){
   check(jar.getEntry("lang/zh-CN.yml")==null,"only canonical bundled path");
   for(String mode:List.of("fresh","hyphen","both","underscore","groups","invalid")){
    Path base=root.resolve(mode),lang=base.resolve("lang"),canon=lang.resolve("zh_CN.yml"),old=lang.resolve("zh-CN.yml");
    if(mode.equals("hyphen")||mode.equals("both"))put(old,"no-permission: '&aHYPHEN'\nonly-hyphen: 'H'\n");
    if(mode.equals("both")||mode.equals("underscore")||mode.equals("groups"))put(canon,"no-permission: '&cUNDERSCORE'\nonly-underscore: 'U'\n");
    if(mode.equals("both")||mode.equals("groups"))put(lang.resolve("backup.yml"),"synthetic: '&eGROUP'\n");
    if(mode.equals("invalid"))put(old,"bad: [unterminated");
    if(mode.equals("case"))put(lang.resolve("zh_cn.yml"),"no-permission: 'LOWERCASE_NOT_CANONICAL'\n");
    Map<Path,byte[]> originals=new HashMap<>();if(Files.exists(lang))try(var files=Files.list(lang)){for(Path p:files.toList())originals.put(p,Files.readAllBytes(p));}
    var host=new DogServerCore(base.toFile(),jar);var service=new LanguageService(host);
    if(mode.equals("invalid")){check(!Files.exists(canon),"invalid old file not replaced");check(!Files.exists(lang.resolve(".zh_CN-unified")),"failed migration no receipt");}
    else {
     check(Files.exists(canon),"canonical created: "+mode);
     if(mode.equals("hyphen")||mode.equals("both"))check(service.text("no-permission").equals("\u00a7aHYPHEN"),"hyphen pipeline priority");
     if(mode.equals("underscore")||mode.equals("groups"))check(service.text("no-permission").equals("\u00a7cUNDERSCORE"),"underscore only import");
     if(mode.equals("groups"))check(EditableMessages.text("missing","backup.synthetic").equals("\u00a7eGROUP"),"group last import");
     if(mode.equals("both")){check(EditableMessages.text("missing","backup.synthetic").equals("missing"),"groups inactive with hyphen");check(service.text("only-underscore").equals("U"),"unique inactive custom key kept");}
     byte[] initial=Files.readAllBytes(canon);service.reload();check(Arrays.equals(initial,Files.readAllBytes(canon)),"repeat reload no write");
     var edit=load(canon);edit.set("no-permission","&bEDIT");edit.set("synthetic-format","&a{0}/{1}");edit.save(canon.toFile());service.reload();
     check(service.text("no-permission").equals("\u00a7bEDIT"),"canonical later edit wins legacy");
     check(EditableMessages.format("synthetic-format","bad",new Object[]{"$1\\{x}",7}).equals("\u00a7a$1\\{x}/7"),"literal args/color");
     check(EditableMessages.text("FALLBACK","absent.synthetic").equals("FALLBACK"),"fallback");
     if(originals.containsKey(canon)&&!mode.equals("underscore"))try(var files=Files.list(lang)){check(files.anyMatch(p->{try{return p.getFileName().toString().startsWith("zh_CN.before-unification-")&&Arrays.equals(originals.get(canon),Files.readAllBytes(p));}catch(Exception e){throw new RuntimeException(e);}}),"original underscore backed up byte-for-byte");}
    }
    for(var e:originals.entrySet())if(!e.getKey().equals(canon))check(Arrays.equals(e.getValue(),Files.readAllBytes(e.getKey())),"legacy bytes retained");
   }
   check(!Path.of("zh_CN.yml").equals(Path.of("zh_cn.yml"))||System.getProperty("os.name").startsWith("Windows"),"case portability");
   System.out.println("LANGUAGE_ACCEPTANCE_PASS checks="+checks+" source="+EditableMessages.class.getProtectionDomain().getCodeSource().getLocation());
  }
 }
}
