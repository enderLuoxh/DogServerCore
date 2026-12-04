import cn.dogserver.stock.Market;
import java.util.*;

/** Mixed trading/deposit/withdrawal stress with a closed external-wallet ledger. */
public final class MarketEconomyTest {
    static int checks,trades,refused;static final long CAP=2000000,RISK=200000;
    static void ok(boolean b,String reason){checks++;if(!b)throw new AssertionError(reason);}
    static Market.Movement move(String p,String type,long value,long now){var m=new Market.Movement();m.id=UUID.randomUUID().toString();m.player=p;m.type=type;m.cents=value;m.created=now;return m;}
    public static void main(String[] args){
        long now=1795996800000L;
        for(int seed=1;seed<=5;seed++){
            Random random=new Random(seed);Market.State s=Market.create(now,seed);long[] wallets=new long[100];String[] users=new String[100];
            for(int i=0;i<users.length;i++){users[i]=new UUID(seed,i+1).toString();wallets[i]=5000000;Market.externalApplied(s,move(users[i],"DEPOSIT",500000,now),CAP);wallets[i]-=500000;}
            String[] companies=s.companies.keySet().toArray(String[]::new);
            for(int bar=1;bar<=90*144;bar++){
                long time=now+bar*600000L;Market.step(s,time);int index=random.nextInt(users.length);String player=users[index];Market.Account a=Market.account(s,player);
                long cash=a.cash,bank=s.bankCash,burn=s.feesBurned,version=s.version;
                try{Market.trade(s,player,Market.quote(s,companies[random.nextInt(4)],random.nextBoolean(),1+random.nextInt(25),50),CAP,RISK);trades++;}
                catch(IllegalArgumentException expected){refused++;ok(a.cash==cash&&s.bankCash==bank&&s.feesBurned==burn&&s.version==version,"rejected trade cannot change money");}
                if(bar%13==0&&a.cash>=1000){Market.externalApplied(s,move(player,"WITHDRAW",1000,time),CAP);wallets[index]+=1000;}
                if(bar%17==0&&wallets[index]>=1000&&a.cash+Market.exposure(a)+1000<=CAP){Market.externalApplied(s,move(player,"DEPOSIT",1000,time),CAP);wallets[index]-=1000;}
                long sum=s.bankCash+s.feesBurned;
                for(int i=0;i<users.length;i++){sum+=wallets[i]+Market.account(s,users[i]).cash;ok(wallets[i]>=0,"external wallet cannot go negative");}
                ok(sum==5000000L*users.length,"all external wallets, market cash and fees conserve original money");Market.validate(s);
            }
            long before=s.bar;Market.step(s,s.lastBar+86400000L*7);ok(s.bar==before+1,"downtime never creates a week of catch-up trading");
        }
        System.out.println("MARKET_ECONOMY_TEST_PASS checks="+checks+" seeds=5 days_per_seed=90 players_per_seed=100 trades="+trades+" refused="+refused);
    }
}
