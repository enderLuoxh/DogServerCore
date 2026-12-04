import cn.dogserver.stock.Market;
import java.util.*;

public final class MarketTest {
    static int checks;
    static void ok(boolean value,String label){if(!value)throw new AssertionError(label);checks++;}
    static void denied(Runnable action,String label){try{action.run();throw new AssertionError(label);}catch(IllegalArgumentException expected){checks++;}}
    static Market.Movement move(String id,String kind,long cents){var m=new Market.Movement();m.id=UUID.randomUUID().toString();m.player=id;m.type=kind;m.cents=cents;return m;}
    public static void main(String[] args){
        long now=1795996800000L;String user=UUID.randomUUID().toString();var state=Market.create(now,12345);Market.validate(state);
        ok(state.bankCash==0,"No automatic subsidy or minted starting money");
        Market.externalApplied(state,move(user,"DEPOSIT",1000000),2000000);
        long before=Market.account(state,user).cash;var buy=Market.quote(state,"farm",true,100,50);Market.trade(state,user,buy,2000000,200000);
        ok(Market.account(state,user).holdings.get("farm").shares==100,"Purchase shares");
        Market.trade(state,user,Market.quote(state,"farm",false,100,50),2000000,200000);
        ok(Market.account(state,user).cash<before,"Wash round-trip always loses spread and fees");
        ok(state.bankCash+Market.account(state,user).cash+state.feesBurned==state.externalIn-state.externalOut,"Money conservation");
        denied(()->Market.trade(state,user,Market.quote(state,"farm",false,1,50),2000000,200000),"Cannot short sell");
        denied(()->Market.trade(state,user,Market.quote(state,"tech",true,200,50),2000000,200000),"Risk position cap");
        denied(()->Market.externalApplied(state,move(user,"DEPOSIT",3000000),2000000),"Deposit cap");
        denied(()->Market.quote(state,"farm",true,0,50),"Reject zero quantity");
        denied(()->Market.quote(state,"farm",true,Integer.MAX_VALUE,50),"Reject overflow quantity");
        Market.Movement pending=move(user,"DEPOSIT",10000);state.pending.put(pending.id,pending);
        denied(()->Market.trade(state,user,Market.quote(state,"farm",true,1,50),2000000,200000),"Uncertain external movement freezes account");state.pending.clear();
        var stale=Market.quote(state,"farm",true,1,50);Market.step(state,now+600000);
        denied(()->Market.trade(state,user,stale,2000000,200000),"Reject stale price confirmation");
        Market.trade(state,user,Market.quote(state,"farm",true,1,50),2000000,200000);
        long shares=Market.account(state,user).holdings.get("farm").shares,cash=state.bankCash;
        state.bankCash=0;state.externalIn-=cash;Market.validate(state);
        denied(()->Market.trade(state,user,Market.quote(state,"farm",false,1,50),2000000,200000),"Illiquid market refuses sale");
        ok(Market.account(state,user).holdings.get("farm").shares==shares,"Refused sale does not confiscate shares");
        Market.externalApplied(state,move(user,"FUND",cash),Long.MAX_VALUE);
        long totalBefore=state.externalIn-state.externalOut;
        Market.externalApplied(state,move(user,"WITHDRAW",10000),2000000);
        ok(state.externalIn-state.externalOut==totalBefore-10000,"Wallet withdrawal accounted exactly");
        // Many independent seeds and a full simulated year, including zero-activity markets.
        double maxFarm=0,maxRisk=0;long begin=System.nanoTime();
        for(int seed=1;seed<=20;seed++){
            var s=Market.create(now,seed);long previousTime=now;
            for(int bar=1;bar<=365*144;bar++){
                previousTime+=600000;Market.step(s,previousTime);
                for(var c:s.companies.values()){
                    double daily=(double)c.price/c.dayOpen-1;ok(Math.abs(daily)<=new double[]{.04,.06,.10,.20}[c.risk]+.000001,"Daily circuit breaker");
                    ok(c.price>=100&&c.price<=c.initial*3,"Bounded prices");
                    ok(c.inventoryShares==10000,"No share issuance during simulation");
                    if(c.risk==0)maxFarm=Math.max(maxFarm,Math.abs(daily));if(c.risk==3)maxRisk=Math.max(maxRisk,Math.abs(daily));
                }
                ok(s.bankCash==0&&s.externalIn==0&&s.feesBurned==0,"Price appreciation never mints currency");
            }
        }
        ok(maxRisk>maxFarm,"Risk shares have visibly wider movement");
        System.out.println("MARKET_TEST_PASS checks="+checks+" seeds=20 years=20 seconds="+(System.nanoTime()-begin)/1e9+" farm_max_daily="+maxFarm+" risk_max_daily="+maxRisk);
    }
}
