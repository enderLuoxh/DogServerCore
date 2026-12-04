import cn.dogserver.stock.Market;
import java.util.*;
public class MarketLimitsTest {
 static int checks;
 static void ok(boolean value,String why){checks++;if(!value)throw new AssertionError(why);}
 public static void main(String[] args) {
  long cap=50_000_000L,risk=10_000_000L;String id=new UUID(0,1).toString();
  Market.State s=Market.create(1795996800000L,42);Market.Account a=Market.account(s,id);a.cash=cap;s.externalIn=cap;Market.validate(s);
  Market.trade(s,id,Market.quote(s,"mining",true,1000,50),cap,risk);
  ok(a.holdings.get("mining").cost>2_000_000L,"ordinary holding exceeds old 20k cap");
  Market.trade(s,id,Market.quote(s,"tech",true,1000,50),cap,risk);
  ok(a.holdings.get("tech").cost>200_000L,"risk holding exceeds old 2k cap");
  boolean refused=false;for(int i=0;i<10;i++) {
   long cash=a.cash,shares=a.holdings.get("tech").shares;
   try{Market.trade(s,id,Market.quote(s,"tech",true,1000,50),cap,risk);}catch(IllegalArgumentException e){refused=true;ok(a.cash==cash&&a.holdings.get("tech").shares==shares,"risk refusal does not mutate balance or holdings");break;}
  }
  ok(refused,"new 100k risk cap remains enforced");ok(a.holdings.get("tech").cost<=risk,"risk exposure bounded");
  Market.State copy=Market.copy(s);long in=s.externalIn,out=s.externalOut;
  Market.validate(s);ok(in==cap&&out==0,"raising cap creates no currency");
  Market.Movement deposit=new Market.Movement();deposit.id=UUID.randomUUID().toString();deposit.player=id;deposit.type="DEPOSIT";deposit.cents=cap;
  long balance=copy.accounts.get(id).cash;
  try{Market.externalApplied(copy,deposit,cap);throw new AssertionError("capital cap bypassed");}catch(IllegalArgumentException expected){ok(copy.accounts.get(id).cash==balance,"capital cap refusal leaves balance unchanged");}
  Market.validate(s);System.out.println("MARKET_LIMITS_PASS checks="+checks+" capital_coins=500000 risk_coins=100000");
 }
}
