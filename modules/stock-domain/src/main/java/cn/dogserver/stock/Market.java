package cn.dogserver.stock;

import java.time.*;
import java.util.*;

/** Closed-money, finite-share exchange. Currency is always integer cents. */
public final class Market {
    public static final int FORMAT=1, SUPPLY=10000;
    public static final ZoneId ZONE=ZoneId.of("Asia/Shanghai");
    public static final class Position {public int shares;public long cost;}
    public static final class Account {public long cash;public Map<String,Position> holdings=new LinkedHashMap<>();}
    public static final class Movement {public String id,player,type;public long cents,created;}
    public static final class Company {
        public String id,name,description,news;public int risk,inventoryShares=SUPPLY;
        public long initial,price,dayOpen,volume;public double demand=1,inputs=1,inventory=1000,earnings=1,book=1,previousReturn,flow;
        public List<Long> history=new ArrayList<>();
    }
    public static final class State {
        public int format=FORMAT;public long version,bar,lastBar,random,bankCash,externalIn,externalOut,feesBurned;
        public double demand=1,inputs=1;public String day;
        public Map<String,Company> companies=new LinkedHashMap<>();
        public Map<String,Account> accounts=new LinkedHashMap<>();
        public Map<String,Movement> pending=new LinkedHashMap<>();
    }
    public record Quote(String company,boolean buy,int quantity,long gross,long fee,long total,long version){}
    public static State create(long now,long seed) {
        State s=new State();s.random=seed==0?0x12347abcdL:seed;s.lastBar=now;s.day=day(now);
        add(s,"farm","松田农业","食品需求与原料成本影响盈利，波动较小",0,1000);
        add(s,"logistics","驿站物流","受运输订单、燃料成本和经营周期影响",1,2000);
        add(s,"mining","深岩矿业","矿产库存与采购周期带来较大波动",2,3000);
        add(s,"tech","红石科技","研发投入高，对订单和盈利预期较敏感",3,1500);
        return s;
    }
    /** Independent transaction snapshot without JSON parsing on the server thread. */
    public static State copy(State source){
        State s=new State();s.format=source.format;s.version=source.version;s.bar=source.bar;s.lastBar=source.lastBar;s.random=source.random;
        s.bankCash=source.bankCash;s.externalIn=source.externalIn;s.externalOut=source.externalOut;s.feesBurned=source.feesBurned;
        s.demand=source.demand;s.inputs=source.inputs;s.day=source.day;
        for(var entry:source.companies.entrySet()){
            Company from=entry.getValue(),c=new Company();c.id=from.id;c.name=from.name;c.description=from.description;c.news=from.news;
            c.risk=from.risk;c.inventoryShares=from.inventoryShares;c.initial=from.initial;c.price=from.price;c.dayOpen=from.dayOpen;c.volume=from.volume;
            c.demand=from.demand;c.inputs=from.inputs;c.inventory=from.inventory;c.earnings=from.earnings;c.book=from.book;c.previousReturn=from.previousReturn;c.flow=from.flow;
            c.history=new ArrayList<>(from.history);s.companies.put(entry.getKey(),c);
        }
        for(var entry:source.accounts.entrySet()){
            Account a=new Account();a.cash=entry.getValue().cash;
            for(var holding:entry.getValue().holdings.entrySet()){Position p=new Position();p.shares=holding.getValue().shares;p.cost=holding.getValue().cost;a.holdings.put(holding.getKey(),p);}
            s.accounts.put(entry.getKey(),a);
        }
        for(var entry:source.pending.entrySet()){
            Movement from=entry.getValue(),m=new Movement();m.id=from.id;m.player=from.player;m.type=from.type;m.cents=from.cents;m.created=from.created;s.pending.put(entry.getKey(),m);
        }
        return s;
    }
    private static void add(State s,String id,String name,String description,int risk,long price) {
        Company c=new Company();c.id=id;c.name=name;c.description=description;c.risk=risk;c.price=c.initial=c.dayOpen=price;c.news="公司开始营业，观察经营报表与流动性";c.history.add(price);s.companies.put(id,c);
    }
    public static String day(long now){return Instant.ofEpochMilli(now).atZone(ZONE).toLocalDate().toString();}
    private static double clamp(double v,double lo,double hi){return Math.max(lo,Math.min(hi,v));}
    private static double noise(State s) {long x=s.random;x^=x<<13;x^=x>>>7;x^=x<<17;s.random=x;return ((x>>>11)*0x1.0p-53-.5)*2;}
    /** One observed bar only; downtime is never replayed for free earnings. */
    public static void step(State s,long now) {
        if(now<=s.lastBar)return;
        String day=day(now);if(!day.equals(s.day)){s.day=day;for(Company c:s.companies.values()){c.dayOpen=c.price;c.volume=0;}}
        s.bar++;s.lastBar=now;
        // Persistent macro conditions + bounded innovations, not a random price draw.
        s.demand=clamp(.985*s.demand+.015*(1+.10*Math.sin(s.bar/240.0))+.003*noise(s),.7,1.3);
        s.inputs=clamp(.99*s.inputs+.01*(1+.09*Math.sin(s.bar/190.0+1.7))+.002*noise(s),.7,1.3);
        for(Company c:s.companies.values()){
            double sensitivity=new double[]{.3,.55,.8,1.25}[c.risk];
            c.demand=clamp(.94*c.demand+.06*(s.demand+.10*Math.sin(s.bar/(75.0+c.risk*20)+c.risk))+.009*sensitivity*noise(s),.5,1.6);
            c.inputs=clamp(.96*c.inputs+.04*s.inputs+.006*sensitivity*noise(s),.6,1.5);
            double production=100*(.75+.25*clamp(c.earnings,.2,1.5));
            double orders=100*c.demand,goodsPrice=clamp(1.0+(1000-c.inventory)/5000,.75,1.25);
            double sales=Math.min(c.inventory+production,orders);
            c.inventory=clamp(c.inventory+production-sales,100,2500);
            double profit=sales*goodsPrice-production*.55*c.inputs-20;
            c.earnings=clamp(.96*c.earnings+.04*(profit/25),-.5,2.0);
            c.book=clamp(c.book+profit*.000015-.00025*(c.book-1),.6,1.5);
            double value=c.initial*clamp(.65*c.book+.35*c.earnings,.45,1.9);
            double move=.028*Math.log(value/c.price)+.12*c.previousReturn+.0008*sensitivity*noise(s)+clamp(c.flow/SUPPLY,-.1,.1)*.008;
            double barBand=new double[]{.0025,.004,.007,.015}[c.risk];move=clamp(move,-barBand,barBand);
            double dayBand=new double[]{.04,.06,.10,.20}[c.risk];
            long next=Math.round(c.price*Math.exp(move));
            c.price=Math.max(100,Math.min(c.initial*3,Math.max((long)Math.ceil(c.dayOpen*(1-dayBand)),Math.min((long)Math.floor(c.dayOpen*(1+dayBand)),next))));
            c.previousReturn=Math.log((double)c.price/Math.max(1,c.history.getLast()));c.flow*=.4;
            c.history.add(c.price);if(c.history.size()>96)c.history.removeFirst();
            c.news=c.earnings<.4?"盈利承压，成本或库存偏高":c.demand>1.08?"订单增加，关注产能与原料成本":c.inventory>1400?"库存积压，销售价格承压":c.inputs>1.08?"原料涨价，利润空间收窄":"经营平稳，供需基本均衡";
        }
        s.version++;validate(s);
    }
    public static Account account(State s,String id){return s.accounts.computeIfAbsent(id,k->new Account());}
    public static Company company(State s,String id){Company c=s.companies.get(id);if(c==null)throw new IllegalArgumentException("没有这家公司");return c;}
    public static long exposure(Account a){long v=0;for(Position p:a.holdings.values())v=Math.addExact(v,p.cost);return v;}
    public static boolean frozen(State s,String player){return s.pending.values().stream().anyMatch(m->m.player.equals(player));}
    public static Quote quote(State s,String id,boolean buy,int qty,int feeBps) {
        if(qty<1||qty>1000||feeBps<0||feeBps>500)throw new IllegalArgumentException("数量须为1至1000股");
        Company c=company(s,id);double spread=.0025+qty/(double)SUPPLY*.025;
        long price=buy?(long)Math.ceil(c.price*(1+spread)):(long)Math.floor(c.price*(1-spread));
        long gross=Math.multiplyExact(price,qty),fee=Math.max(1,(Math.multiplyExact(gross,feeBps)+9999)/10000);
        return new Quote(id,buy,qty,gross,fee,buy?Math.addExact(gross,fee):gross-fee,s.version);
    }
    public static void trade(State s,String player,Quote q,long cap,long riskCap) {
        if(q.version!=s.version)throw new IllegalArgumentException("行情已更新，请重新确认");
        if(frozen(s,player))throw new IllegalArgumentException("资金转账待核对，暂不能交易");
        Company c=company(s,q.company);Account a=account(s,player);Position p=a.holdings.get(q.company);
        if(q.total<=0||q.fee<=0||q.gross<=0)throw new IllegalArgumentException("报价无效");
        if(q.buy){
            long cost=p==null?0:p.cost;
            if(a.cash<q.total)throw new IllegalArgumentException("股市钱包余额不足，请先转入资金");
            if(c.inventoryShares<q.quantity)throw new IllegalArgumentException("本轮可售股份不足");
            if(exposure(a)+q.total>cap||c.risk==3&&cost+q.total>riskCap)throw new IllegalArgumentException("超过持仓成本上限，风险股限额更低");
            if(p==null){p=new Position();a.holdings.put(q.company,p);}
            a.cash-=q.total;s.bankCash=Math.addExact(s.bankCash,q.gross);p.shares+=q.quantity;p.cost+=q.total;c.inventoryShares-=q.quantity;c.flow+=q.quantity;
        }else{
            if(p==null||p.shares<q.quantity)throw new IllegalArgumentException("持股数量不足");
            if(s.bankCash<q.gross)throw new IllegalArgumentException("回购资金暂时不足，未扣除股份，请稍后交易");
            long remaining=p.shares-q.quantity;
            p.cost=remaining==0?0:p.cost*remaining/p.shares;p.shares=(int)remaining;
            s.bankCash-=q.gross;a.cash=Math.addExact(a.cash,q.total);c.inventoryShares+=q.quantity;c.flow-=q.quantity;
            if(p.shares==0)a.holdings.remove(q.company);
        }
        s.feesBurned=Math.addExact(s.feesBurned,q.fee);c.volume+=q.quantity;s.version++;validate(s);
    }
    /** Called only after an actual Vault transfer, or explicit administrator reconciliation. */
    public static void externalApplied(State s,Movement m,long cap) {
        Account a=account(s,m.player);if(m.cents<=0)throw new IllegalArgumentException("金额无效");
        switch(m.type){
            case "DEPOSIT" -> {if(a.cash+exposure(a)+m.cents>cap)throw new IllegalArgumentException("超过股市资金上限");a.cash=Math.addExact(a.cash,m.cents);s.externalIn=Math.addExact(s.externalIn,m.cents);}
            case "WITHDRAW" -> {if(a.cash<m.cents)throw new IllegalArgumentException("可转出余额不足");a.cash-=m.cents;s.externalOut=Math.addExact(s.externalOut,m.cents);}
            case "FUND" -> {s.bankCash=Math.addExact(s.bankCash,m.cents);s.externalIn=Math.addExact(s.externalIn,m.cents);}
            default -> throw new IllegalArgumentException("未知转账类型");
        }
        s.pending.remove(m.id);s.version++;validate(s);
    }
    public static void validate(State s){
        if(s.format!=FORMAT||s.random==0||s.bankCash<0||s.feesBurned<0||s.externalIn<0||s.externalOut<0||s.companies.size()!=4)throw new IllegalStateException("股市数据损坏");
        long total=Math.addExact(s.bankCash,s.feesBurned);Map<String,Integer> shares=new HashMap<>();
        for(var entry:s.accounts.entrySet()){
            UUID.fromString(entry.getKey());Account a=entry.getValue();if(a.cash<0)throw new IllegalStateException("股市钱包余额异常");total=Math.addExact(total,a.cash);
            for(var hold:a.holdings.entrySet()){Position p=hold.getValue();if(!s.companies.containsKey(hold.getKey())||p.shares<=0||p.cost<0)throw new IllegalStateException("持仓损坏");shares.merge(hold.getKey(),p.shares,Math::addExact);}
        }
        for(Company c:s.companies.values())if(c.inventoryShares<0||c.price<100||c.history.isEmpty()||c.history.size()>96||shares.getOrDefault(c.id,0)+c.inventoryShares!=SUPPLY||!Double.isFinite(c.earnings)||!Double.isFinite(c.flow))throw new IllegalStateException("股份或经营数据异常");
        if(total!=s.externalIn-s.externalOut)throw new IllegalStateException("股市资金账目不平衡");
        for(Movement m:s.pending.values())if(m.cents<=0||!Set.of("DEPOSIT","WITHDRAW","FUND").contains(m.type))throw new IllegalStateException("转账流水损坏");
    }
}
