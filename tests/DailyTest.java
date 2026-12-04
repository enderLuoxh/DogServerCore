import cn.dogserver.daily.Daily;
import java.util.*;
public final class DailyTest {
    static int n;static void ok(boolean b){if(!b)throw new AssertionError("check "+n);n++;}
    static void no(Runnable r){try{r.run();throw new AssertionError("should reject");}catch(IllegalArgumentException ex){n++;}}
    public static void main(String[] args){long now=1795996800000L;Random random=new Random(42);var data=Daily.create(now,Daily.POOL,random);
        ok(data.tasks.size()==4);ok(data.tasks.stream().map(t->t.id).distinct().count()==4);
        var first=data.tasks.getFirst();Daily.progress(data,new Daily.Progress(first.event,"receipt1",first.goal,now,now));ok(first.status.equals("DUE"));
        Daily.progress(data,new Daily.Progress(first.event,"receipt1",first.goal,now,now));ok(first.progress==first.goal);
        data.pending=Daily.prepareReward(data,0);Daily.applied(data);ok(first.status.equals("PAID"));
        no(()->Daily.prepareRefresh(data,0,now,Daily.POOL,random));no(()->Daily.prepareReward(data,0));
        var untouched=data.tasks.get(2);untouched.progress=1;
        for(int i=0;i<10;i++){long cost=Daily.refreshPrice(data);ok(cost==(i<2?0:5000));data.pending=Daily.prepareRefresh(data,1,now+i+1,Daily.POOL,random);Daily.applied(data);ok(data.tasks.get(2)==untouched&&untouched.progress==1);ok(data.tasks.getFirst().status.equals("PAID"));}
        ok(data.refreshes==10);ok(Daily.refreshPrice(data)==5000);
        var task=data.tasks.get(1);int before=task.progress;Daily.progress(data,new Daily.Progress(task.event,"old-match",1,now,now+100));ok(task.progress==before);
        for(int seed=0;seed<10000;seed++){var d=Daily.create(now,Daily.POOL,new Random(seed));Daily.validate(d);ok(d.tasks.stream().map(t->t.id).distinct().count()==4);}
        var tomorrow=Daily.create(now+86400000,Daily.POOL,random);ok(tomorrow.refreshes==0);ok(tomorrow.tasks.stream().allMatch(t->t.progress==0&&t.status.equals("OPEN")));
        System.out.println("DAILY_TEST_PASS checks="+n+" generated_days=10000");
    }
}
