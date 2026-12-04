import java.lang.reflect.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;

/** Exercise both module write entry points against synthetic files, also on rc14. */
public final class SnapshotFileTest {
    static int checks;
    static void ok(boolean condition){checks++;if(!condition)throw new AssertionError("snapshot "+checks);}
    public static void main(String[] args)throws Exception {
        Path root=Files.createTempDirectory(Path.of("build"),"snapshot-fixture-");
        try {
            for(String name:List.of("StockMarketModule","DailyQuestsModule")) {
                Method write=Class.forName("cn.dogserver.core.modules."+name).getDeclaredMethod("write",Path.class,String.class);write.setAccessible(true);
                Path file=root.resolve(name+"/state.json");
                for(String text:List.of("{\"value\":1}","中文狗头币\n🔑","x".repeat(131072),"bad-surrogate-\ud800","")) {
                    write.invoke(null,file,text);
                    ok(Arrays.equals(Files.readAllBytes(file),text.getBytes(StandardCharsets.UTF_8)));
                    ok(!Files.exists(file.resolveSibling("state.json.tmp")));
                }
                byte[] original=Files.readAllBytes(file);
                Path temporary=Files.createDirectory(file.resolveSibling("state.json.tmp"));
                try {write.invoke(null,file,"must not replace original");throw new AssertionError("write failure swallowed");}
                catch(InvocationTargetException expected){ok(expected.getCause() instanceof IllegalStateException);}
                ok(Arrays.equals(original,Files.readAllBytes(file)));
                Files.delete(temporary);
            }
        } finally {
            try(var paths=Files.walk(root)){for(Path p:paths.sorted(Comparator.reverseOrder()).toList())Files.delete(p);}
        }
        System.out.println("SNAPSHOT_FILE_PASS checks="+checks);
    }
}
