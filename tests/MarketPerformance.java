import cn.dogserver.stock.Market;
import com.google.gson.Gson;
import java.util.*;
import java.lang.management.ManagementFactory;

/** Local CPU/allocation benchmark. No server state or real wallets are touched. */
public final class MarketPerformance {
    static final Gson JSON=new Gson();
    static final String PLAYER=new UUID(0,1).toString();
    static volatile long sink;
    static Market.State fixture(int count){
        Market.State s=Market.create(1795996800000L,42);
        for(int i=1;i<=count;i++){
            Market.Account a=Market.account(s,new UUID(0,i).toString());a.cash=100000;s.externalIn+=a.cash;
            for(Market.Company c:s.companies.values()){
                Market.Position p=new Market.Position();p.shares=1;p.cost=c.price;a.holdings.put(c.id,p);
                c.inventoryShares--;s.bankCash+=c.price;s.externalIn+=c.price;
            }
        }
        Market.validate(s);return s;
    }
    static void cycle(Market.State s){
        Market.State next=Market.copy(s);
        Market.trade(next,PLAYER,Market.quote(next,"farm",true,1,50),2000000,200000);
        Market.validate(next);sink=next.version;
    }
    static double ms(long n){return n/1e6;}
    public static void main(String[] args){
        var bean=(com.sun.management.ThreadMXBean)ManagementFactory.getThreadMXBean();bean.setThreadAllocatedMemoryEnabled(true);
        for(int count:new int[]{40,250,1000,5000}){
            Market.State s=fixture(count);for(int i=0;i<12;i++)cycle(s);
            long[] ns=new long[40];long tid=Thread.currentThread().threadId(),allocated=bean.getThreadAllocatedBytes(tid);
            for(int i=0;i<ns.length;i++){long t=System.nanoTime();cycle(s);ns[i]=System.nanoTime()-t;}
            allocated=bean.getThreadAllocatedBytes(tid)-allocated;Arrays.sort(ns);
            System.out.printf(Locale.ROOT,"MARKET_PERF accounts=%d json_bytes=%d main_p50_ms=%.3f main_p95_ms=%.3f allocated_kib_per_op=%.1f%n",count,JSON.toJson(s).getBytes(java.nio.charset.StandardCharsets.UTF_8).length,ms(ns[20]),ms(ns[37]),allocated/40.0/1024);
        }
    }
}
