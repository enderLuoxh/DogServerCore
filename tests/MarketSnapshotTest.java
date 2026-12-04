import cn.dogserver.stock.Market;
import com.google.gson.Gson;
import java.util.*;

public final class MarketSnapshotTest {
    static int checks;static final Gson JSON=new Gson();
    static void ok(boolean b){if(!b)throw new AssertionError("snapshot check "+checks);checks++;}
    public static void main(String[] args){
        String player=new UUID(0,1).toString();long now=1795996800000L;
        for(int seed=1;seed<=50;seed++){
            Market.State s=Market.create(now,seed);Market.Movement m=new Market.Movement();m.id=UUID.randomUUID().toString();m.player=player;m.type="DEPOSIT";m.cents=1000000;m.created=now;
            Market.externalApplied(s,m,2000000);Market.trade(s,player,Market.quote(s,"farm",true,25,50),2000000,200000);Market.step(s,now+600000);
            m=new Market.Movement();m.id=UUID.randomUUID().toString();m.player=player;m.type="WITHDRAW";m.cents=100;m.created=now;s.pending.put(m.id,m);Market.validate(s);
            Market.State copy=Market.copy(s);String original=JSON.toJson(s);ok(original.equals(JSON.toJson(copy)));Market.validate(copy);
            copy.companies.get("farm").history.add(999L);copy.companies.get("farm").demand+=.1;copy.accounts.get(player).cash++;copy.accounts.get(player).holdings.get("farm").cost++;copy.pending.get(m.id).cents++;
            ok(original.equals(JSON.toJson(s)));ok(copy!=s&&copy.accounts!=s.accounts&&copy.companies!=s.companies&&copy.pending!=s.pending);
            ok(copy.accounts.get(player).holdings!=s.accounts.get(player).holdings);ok(copy.companies.get("farm").history!=s.companies.get("farm").history);
        }
        System.out.println("MARKET_SNAPSHOT_TEST_PASS checks="+checks+" seeds=50");
    }
}
