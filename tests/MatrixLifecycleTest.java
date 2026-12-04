import cn.dogserver.core.compat.*;
import cn.dogserver.core.DogServerCore;
import org.bukkit.entity.Player;
import org.bukkit.permissions.PermissionAttachment;
import java.util.*;
import java.util.concurrent.atomic.AtomicInteger;

public final class MatrixLifecycleTest {
    static int checks;
    static void ok(boolean value,String message){if(!value)throw new AssertionError(message);checks++;}
    record Login(UUID id,int generation){}
    static final class Clock implements MatrixSessionQueue.Scheduler {
        long now;
        final PriorityQueue<Job> queue=new PriorityQueue<>(Comparator.comparingLong(j->j.at));
        final class Job implements MatrixSessionQueue.Ticket {
            final long at;final Runnable run;boolean cancelled;
            Job(long at,Runnable run){this.at=at;this.run=run;}
            public void cancel(){cancelled=true;}
        }
        public MatrixSessionQueue.Ticket later(Runnable run,long ticks){Job j=new Job(now+ticks,run);queue.add(j);return j;}
        void drain(){int guard=0;while(!queue.isEmpty()){if(++guard>1000)throw new AssertionError("unbounded retry");Job j=queue.poll();now=j.at;if(!j.cancelled)j.run.run();}}
    }
    public static void main(String[] args){pure();System.out.println("MATRIX_LIFECYCLE_PASS checks="+checks);}
    public static void pure() {
        UUID id=UUID.randomUUID();Login one=new Login(id,1),two=new Login(id,2);
        Map<UUID,Login> online=new HashMap<>();online.put(id,one);
        Clock clock=new Clock();AtomicInteger calls=new AtomicInteger(),errors=new AtomicInteger();
        MatrixSessionQueue<Login> queue=new MatrixSessionQueue<>(clock,Login::id,p->online.get(p.id())==p,
            p->{if(calls.incrementAndGet()<3)throw new java.lang.reflect.InvocationTargetException(new NullPointerException("player data not ready"));},
            MatrixSessionQueue::playerNotReady,e->errors.incrementAndGet());
        queue.request(one,20);ok(calls.get()==0,"join does not call Matrix immediately");
        clock.drain();ok(calls.get()==3&&errors.get()==0&&queue.size()==0,"late initialization retries then succeeds");
        queue.request(one,20);queue.cancel(id);clock.drain();ok(calls.get()==3&&queue.size()==0,"quit cancels pending synchronization");
        queue.request(one,20);online.put(id,two);clock.drain();ok(calls.get()==3,"reconnect never executes the previous login");
        queue.request(two,20);queue.request(two,20);ok(queue.size()==1,"rapid world changes coalesce");clock.drain();ok(calls.get()==4,"only one synchronization after coalescing");
        queue.request(two,20);online.clear();clock.drain();ok(calls.get()==4,"rejected/disconnected login not touched");
        online.put(id,two);queue.request(two,20);queue.close();clock.drain();ok(calls.get()==4&&queue.size()==0,"module close cancels work");
        queue.request(two,20);clock.drain();ok(calls.get()==4,"closed module cannot schedule");
        AtomicInteger failed=new AtomicInteger();
        MatrixSessionQueue<Login> broken=new MatrixSessionQueue<>(clock,Login::id,p->true,p->{failed.incrementAndGet();throw new NullPointerException();},MatrixSessionQueue::playerNotReady,e->errors.incrementAndGet());
        broken.request(one,20);clock.drain();ok(failed.get()==5&&errors.get()==1&&broken.size()==0,"missing data has five total attempts and one final diagnostic");
        AtomicInteger permanent=new AtomicInteger();
        MatrixSessionQueue<Login> unsupported=new MatrixSessionQueue<>(clock,Login::id,p->true,p->{permanent.incrementAndGet();throw new NoSuchMethodError();},MatrixSessionQueue::playerNotReady,e->errors.incrementAndGet());
        unsupported.request(one,20);clock.drain();ok(permanent.get()==1&&errors.get()==2,"API mismatch is never retried as player readiness");
        TransactionWindow window=new TransactionWindow();
        window.record(10,false,false);window.record(11,true,false);window.record(12,true,true);window.record(13,false,true);
        long[] n=window.snapshot(14);ok(Arrays.equals(n,new long[]{2,2,1,1,3}),"acknowledgements and observed cancellations counted separately");
        n=window.snapshot(80);ok(n[0]==0&&n[1]==0&&n[4]==69,"old activity expires without a timer");
        for(int i=0;i<200000;i++)window.record(100+i/100,false,false);
        n=window.snapshot(2099);ok(n[0]<=6000&&n[0]>0,"rolling counters stay fixed size under load");
    }
    public static void run(DogServerCore core,Player player)throws Exception {
        pure();
        Object module=core.module("matrix-compatibility");
        Map<UUID,PermissionAttachment> attachments=(Map<UUID,PermissionAttachment>)CoreProbe.field(module,"attachments");
        PermissionAttachment attachment=new PermissionAttachment(core,player);attachments.put(player.getUniqueId(),attachment);
        FakeApi api=new FakeApi();
        var apiField=module.getClass().getDeclaredField("matrixApi");apiField.setAccessible(true);Object savedApi=apiField.get(module);apiField.set(module,api);
        var methodField=module.getClass().getDeclaredField("reloadPermissionCache");methodField.setAccessible(true);Object savedMethod=methodField.get(module);methodField.set(module,FakeApi.class.getMethod("refresh",Player.class));
        try {
            CoreProbe.call(module,"remove",new Class[]{Player.class},player);
            ok(api.calls==0&&!attachments.containsKey(player.getUniqueId()),"quit removes our permissions without accessing Matrix data");
            CoreProbe.call(module,"sync",new Class[]{Player.class},player);
            ok(api.calls==0,"unregistered login cannot call Matrix");
        } finally {apiField.set(module,savedApi);methodField.set(module,savedMethod);}
        System.out.println("MATRIX_NATIVE_PASS checks="+checks);
    }
    public static final class FakeApi {int calls;public void refresh(Player player){calls++;throw new NullPointerException("removed player");}}
}
