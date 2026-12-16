package cn.dogserver.core.modules;

import java.util.*;
import java.sql.DriverManager;
import java.nio.file.*;
import java.lang.reflect.Method;
import java.time.LocalDate;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.*;
import org.bukkit.plugin.Plugin;

// Main thread owns the cache. Workers read committed History using their own read-only connection.
final class SignDays implements Listener {
    private static final String NS="studio.trc.bukkit.litesignin.";
    private final Plugin core;
    private final java.util.function.Consumer<Player> ready;
    private final Map<UUID,Integer> values=new HashMap<>();
    private final Map<UUID,Long> refreshed=new HashMap<>();
    private final Map<UUID,Object> tickets=new HashMap<>();
    private Plugin source;
    private boolean closed, warned;
    SignDays(Plugin core, java.util.function.Consumer<Player> ready){this.core=core; this.ready=ready;}

    int get(UUID id) {return source!=null && source.isEnabled() ? values.getOrDefault(id,-1) : -1;}
    void forget(UUID id){ values.remove(id);refreshed.remove(id);tickets.remove(id); }
    void close(){closed=true; HandlerList.unregisterAll(this); reset();}
    private void reset(){source=null;values.clear();tickets.clear();refreshed.clear();}
    void disabled(Plugin p){if(p==source){HandlerList.unregisterAll(this);reset();}}
    private void problem(){
        if(!warned){core.getLogger().warning("LiteSignIn 签到记录暂不可用，暂停未确认的签到奖励。"); warned=true;}
    }
    void bind(){
        if(closed || source!=null && source.isEnabled()) return;
        Plugin p=Bukkit.getPluginManager().getPlugin("LiteSignIn");
        if(p==null || !p.isEnabled()) return;
        try {
            var loader=p.getClass().getClassLoader();
            var event=loader.loadClass(NS+"event.custom.PlayerSignInEvent").asSubclass(Event.class);
            Method uuid=event.getMethod("getUUID");
            Bukkit.getPluginManager().registerEvent(event,this,EventPriority.MONITOR,(listener,e)->{
                if(!event.isInstance(e) || ((Cancellable)e).isCancelled()) return;
                try{
                    UUID id=(UUID)uuid.invoke(e);
                    // Event precedes persistence, including retroactive sign-ins. Never increment on receipt.
                    for(long delay:new long[]{2,40,160}) Bukkit.getScheduler().runTaskLater(core,()->{
                        if(closed || source!=p || ((Cancellable)e).isCancelled())return;
                        Player current=Bukkit.getPlayer(id);
                        if(current!=null && current.isOnline()) request(current,true);
                    },delay);
                }catch(ReflectiveOperationException | RuntimeException ignored){}
            },core,true);
            source=p;
        }catch(Exception | LinkageError ex){problem();}
    }

    void request(Player player,boolean force){
        if(closed)return;
        bind();
        UUID id=player.getUniqueId();
        Plugin p=source;
        if(p==null || !p.isEnabled()){forget(id);return;}
        if(!force && (tickets.containsKey(id) || (get(id)>=0 && System.nanoTime()-refreshed.getOrDefault(id,0L)<300_000_000_000L)))return;
        Object token=new Object();
        tickets.put(id,token);
        try {
            Source s=Source.resolve(p.getClass().getClassLoader());
            Bukkit.getScheduler().runTaskAsynchronously(core,()->{
                int n=read(s,id);
                if(!core.isEnabled())return;
                Bukkit.getScheduler().runTask(core,()->{
                    if(closed || p!=source || !tickets.remove(id,token))return;
                    if(!p.isEnabled() || !player.isOnline() || Bukkit.getPlayer(id)!=player){forget(id);return;}
                    if(n<0){forget(id);problem();return;}
                    values.put(id,n); refreshed.put(id,System.nanoTime());warned=false;
                    ready.accept(player);
                });
            });
        }catch(Exception | LinkageError ex){forget(id);problem();}
    }
    record Source(Path db,String table,Method parse,Method year,Method month,Method day){
        static Source resolve(ClassLoader cl)throws Exception{
            var control=cl.loadClass(NS+"util.PluginControl");
            if((boolean)control.getMethod("useMySQLStorage").invoke(null)
                || !(boolean)control.getMethod("useSQLiteStorage").invoke(null))throw new IllegalStateException();
            var type=cl.loadClass(NS+"database.engine.SQLiteEngine");
            Object engine=type.getMethod("getInstance").invoke(null);
            var tables=cl.loadClass(NS+"database.DatabaseTable");
            String table=(String)type.getMethod("getTableSyntax",tables).invoke(engine,tables.getField("PLAYER_DATA").get(null));
            String dir=(String)type.getMethod("getFolderPath").invoke(engine);
            String file=(String)type.getMethod("getFileName").invoke(engine);
            return of(Path.of(dir+"/"+file),table,cl);
        }
        static Source of(Path db,String table,ClassLoader cl)throws Exception{
            if(!table.matches("[A-Za-z0-9_]+"))throw new IllegalArgumentException();
            cl.loadClass(NS+"api.Statistics").getMethod("getCumulativeNumber");
            var date=cl.loadClass(NS+"util.SignInDate");
            return new Source(db,table,date.getMethod("getInstance",String.class),date.getMethod("getYear"),date.getMethod("getMonth"),date.getMethod("getDay"));
        }
    }
    static int read(Source s,UUID id){
        try{
            if(!Files.isRegularFile(s.db))return -1;
            try(var con=DriverManager.getConnection("jdbc:sqlite:"+s.db.toAbsolutePath().toUri().toASCIIString()+"?mode=ro&busy_timeout=1500");
                var query=con.prepareStatement("SELECT History FROM \""+s.table+"\" WHERE UUID=? LIMIT 2")){
                query.setString(1,id.toString());
                try(var rs=query.executeQuery()){
                    if(!rs.next())return 0;
                    String history=rs.getString(1);
                    if(rs.next())return -1;
                    if(history==null || history.isEmpty())return 0;
                    var days=new HashSet<LocalDate>();
                    for(String text:history.split(",")){
                        Object date=s.parse.invoke(null,text.strip());
                        if(date==null)return -1;
                        days.add(LocalDate.of((int)s.year.invoke(date),(int)s.month.invoke(date),(int)s.day.invoke(date)));
                    }
                    return days.size();
                }
            }
        }catch(Exception | LinkageError failure){return -1;}
    }
}
