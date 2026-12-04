package cn.dogserver.daily;

import java.time.*;
import java.util.*;

/** Four independent daily slots. Completed slots never become new reward slots. */
public final class Daily {
    public record Definition(String id,String name,String event,int target,long reward,String icon,String plugin){}
    public static final List<Definition> POOL=List.of(
        new Definition("harvest","收获32株成熟作物","CROP",32,8000,"textures/items/wheat",""),
        new Definition("fish","完成6次有效垂钓","FISH",6,8000,"textures/items/fishing_rod_uncast",""),
        new Definition("hunt","击败12只自然生成的敌对生物","HUNT",12,10000,"textures/items/bow_standby",""),
        new Definition("breed","繁殖4只动物","BREED",4,8000,"textures/items/wheat",""),
        new Definition("smelt","从熔炉取出32件烧炼成品","SMELT",32,8000,"textures/blocks/furnace_front_off",""),
        new Definition("pvp_play","完成1场真人PVP，不要求获胜","PVP_FINISH",1,12000,"textures/items/iron_sword","DogArena"),
        new Definition("pvp_win","赢得1场真人PVP","PVP_WIN",1,15000,"textures/items/diamond_sword","DogArena"),
        new Definition("bot_win","战胜2场训练人机，简单及以上","BOT_WIN",2,12000,"textures/items/iron_helmet","DogArena"),
        new Definition("raid_loot","搜打撤攻下3处物资点","RAID_LOOT",3,12000,"textures/blocks/chest_front","DogWarzone"),
        new Definition("raid_guard","搜打撤击败5名守卫","RAID_GUARD",5,12000,"textures/items/iron_sword","DogWarzone"),
        new Definition("raid_extract","搜打撤成功撤离1次","RAID_EXTRACT",1,15000,"textures/items/ender_pearl","DogWarzone"),
        new Definition("bed_finish","有效完成1场起床战争","BED_FINISH",1,15000,"textures/items/bed_red","DogBedwars")
    );
    public static final class Task {public String id,name,event,icon,status="OPEN";public int goal,progress;public long reward,started;}
    public static final class Pending {public String id,kind;public int slot;public long cents;public Task replacement;}
    public static final class Data {public int format=1,refreshes;public String day;public List<Task> tasks=new ArrayList<>();public List<String> receipts=new ArrayList<>();public Pending pending;}
    public record Progress(String kind,String receipt,int count,long started,long at){}
    public static String day(long now){return Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate().toString();}
    public static Data create(long now,List<Definition> pool,Random random){
        if(pool.size()<4)throw new IllegalArgumentException("每日任务池至少需要4种任务");
        Data data=new Data();data.day=day(now);List<Definition> candidates=new ArrayList<>(pool);Collections.shuffle(candidates,random);
        // Two survival slots plus two varied battle slots when battle modes exist.
        for(boolean battle:new boolean[]{false,false,true,true}){
            Definition choice=candidates.stream().filter(d->d.plugin.isEmpty()!=battle).findFirst().orElse(candidates.getFirst());
            data.tasks.add(task(choice,now));candidates.remove(choice);
        }
        validate(data);return data;
    }
    private static Task task(Definition d,long now){Task t=new Task();t.id=d.id;t.name=d.name;t.event=d.event;t.goal=d.target;t.reward=d.reward;t.icon=d.icon;t.started=now;return t;}
    public static void progress(Data data,Progress event){
        if(data.pending!=null)throw new IllegalStateException("经济操作中应先缓存任务进度");
        if(!data.day.equals(day(event.at))||event.count<=0)return;
        String key=event.receipt.isEmpty()?"":event.kind+":"+event.receipt;
        if(!key.isEmpty()&&data.receipts.contains(key))return;
        boolean changed=false;
        for(Task t:data.tasks){
            if(!t.status.equals("OPEN")||!t.event.equals(event.kind)||event.started<t.started)continue;
            t.progress=Math.min(t.goal,t.progress+Math.min(event.count,64));changed=true;if(t.progress==t.goal)t.status="DUE";
        }
        if(changed&&!key.isEmpty()){data.receipts.add(key);if(data.receipts.size()>512)data.receipts.removeFirst();}
        validate(data);
    }
    public static long refreshPrice(Data data){return data.refreshes<2?0:5000;}
    public static Pending prepareRefresh(Data data,int slot,long now,List<Definition> pool,Random random){
        if(data.pending!=null||!data.day.equals(day(now)))throw new IllegalArgumentException("日期已切换或有转账待处理，请重新打开任务");
        if(slot<0||slot>=4||!data.tasks.get(slot).status.equals("OPEN"))throw new IllegalArgumentException("只能刷新未完成的任务");
        Set<String> used=new HashSet<>();for(Task task:data.tasks)used.add(task.id);
        List<Definition> choices=pool.stream().filter(d->!used.contains(d.id)).toList();if(choices.isEmpty())throw new IllegalArgumentException("当前没有其他可替换任务，未扣费");
        Pending p=new Pending();p.id=UUID.randomUUID().toString();p.kind="REFRESH";p.slot=slot;p.cents=refreshPrice(data);p.replacement=task(choices.get(random.nextInt(choices.size())),now);return p;
    }
    public static Pending prepareReward(Data data,int slot){
        if(data.pending!=null||!data.tasks.get(slot).status.equals("DUE"))throw new IllegalArgumentException("没有待发放奖励");
        Pending p=new Pending();p.id=UUID.randomUUID().toString();p.kind="REWARD";p.slot=slot;p.cents=data.tasks.get(slot).reward;return p;
    }
    public static void applied(Data data){
        Pending p=Objects.requireNonNull(data.pending);
        if(p.kind.equals("REFRESH")){data.tasks.set(p.slot,p.replacement);data.refreshes++;}
        else if(p.kind.equals("REWARD"))data.tasks.get(p.slot).status="PAID";
        else throw new IllegalArgumentException("未知日常转账");
        data.pending=null;validate(data);
    }
    public static void validate(Data data){
        if(data.format!=1||data.tasks==null||data.tasks.size()!=4||data.refreshes<0||data.refreshes>100000||data.receipts.size()>512)throw new IllegalStateException("每日任务存档无效");
        LocalDate.parse(data.day);Set<String> ids=new HashSet<>();
        for(Task t:data.tasks)if(!ids.add(t.id)||t.goal<1||t.goal>100000||t.progress<0||t.progress>t.goal||t.reward<0||t.reward>50000||!Set.of("OPEN","DUE","PAID").contains(t.status)||!t.status.equals("OPEN")&&t.progress<t.goal)throw new IllegalStateException("每日任务槽位异常");
        if(data.pending!=null){Pending p=data.pending;if(p.slot<0||p.slot>=4||!Set.of("REFRESH","REWARD").contains(p.kind)||p.cents<0||p.cents>50000)throw new IllegalStateException("每日任务经济流水异常");}
    }
}
