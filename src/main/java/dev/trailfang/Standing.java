package dev.trailfang;

import java.util.*;

/** Player data is already per visitor. Each row names one owner, never a
 * particular wolf or location. Elapsed wall time survives world restarts. */
final class Standing {
    static final int LIMIT=96;
    static final long DAY=86_400;
    record Band(String name,int warning,int delay,int guards){}
    static final Band TRUSTED=new Band("TRUSTED",-1,-1,0);
    static final Band FAMILIAR=new Band("FAMILIAR",60,160,1);
    static final Band NEWCOMER=new Band("NEWCOMER",12,80,2);
    static final Band WARY=new Band("WARY",0,40,3);
    static final Band DANGER=new Band("DANGER",0,0,4);

    static volatile int trustThreshold = 24;
    static volatile int dailyDecay = 2;

    static void applySettings(Settings cfg) {
        if (cfg == null) return;
        trustThreshold = cfg.reputationTrustThreshold;
        dailyDecay = cfg.reputationDailyDecay;
    }

    static void resetDefaults() {
        trustThreshold = 24;
        dailyDecay = 2;
    }

    static Band band(int score){
        return score>=trustThreshold?TRUSTED:score>=8?FAMILIAR:score> -10?NEWCOMER:score> -30?WARY:DANGER;
    }
    static final int COMPANY=1,DEFENCE=8,CARE=4,HARM=-24;
    record Entry(int points,long changed,long gift,long injury,long breach,int last){
        int score(long now){
            long elapsed=Math.max(0,now-changed)/DAY;
            int loss=(int)Math.min(Math.abs(points),elapsed*dailyDecay);
            return points>0?points-loss:points+loss;
        }
        private static boolean recent(long last,long now,long seconds){
            return last>0 && now-last<seconds;
        }
        Entry change(int amount,long now){
            if(amount==COMPANY){
                if(recent(injury,now,300) || recent(breach,now,120) || score(now)>=60)return this;
                return new Entry(score(now)+1,now,gift,injury,breach,last);
            }
            if(amount!=DEFENCE && amount!=CARE && amount!=HARM)return this;
            if(amount>0 && (recent(gift,now,120) || recent(injury,now,300) || recent(breach,now,120)) ||
                    amount==HARM && recent(injury,now,5))return this;
            return new Entry(Math.clamp(score(now)+amount,-60,60),now,
                    amount>0?now:gift,amount==HARM?now:injury,breach,last);
        }
        Entry incident(int cost,long now){
            if(cost<=0 || cost>36)return this;
            // Opening, taking an item, placing TNT, then lighting it can be
            // one sequence. Charge only the highest cost in that interval.
            boolean same=recent(breach,now,5);
            int extra=cost-(same?last:0);
            if(extra<=0)return this;
            return new Entry(Math.max(-60,score(now)-extra),now,gift,injury,same?breach:now,cost);
        }
        boolean dormant(long now){
            return score(now)==0 && !recent(changed,now,300);
        }
    }
    static final Entry EMPTY=new Entry(0,0,0,0,0,0);
    private final Map<UUID,Entry> entries=new LinkedHashMap<>();
    int score(UUID owner,long now){return entries.getOrDefault(owner,EMPTY).score(now);}
    boolean change(UUID owner,int amount,long now){return write(owner,amount,now,false);}
    boolean incident(UUID owner,int cost,long now){return write(owner,cost,now,true);}
    private boolean write(UUID owner,int amount,long now,boolean incident){
        if(owner==null || now<=0)return false;
        Entry previous=entries.getOrDefault(owner,EMPTY),next=incident?previous.incident(amount,now):previous.change(amount,now);
        if(next==previous)return false;
        entries.values().removeIf(e->e.dormant(now));
        entries.remove(owner);
        while(entries.size()>=LIMIT)entries.remove(entries.keySet().iterator().next());
        entries.put(owner,next);
        return true;
    }
    static Standing read(String text,long now){
        Standing book=new Standing();
        if(text==null || text.isEmpty() || text.length()>16384)return book;
        for(String line:text.split(";")){
            if(book.entries.size()>=LIMIT)break;
            String[] p=line.split(",");
            if(p.length!=7 || p[0].length()!=36)continue;
            try{
                UUID owner=UUID.fromString(p[0]);
                int value=Integer.parseInt(p[1]);
                long changed=Long.parseLong(p[2]),gift=Long.parseLong(p[3]),injury=Long.parseLong(p[4]),breach=Long.parseLong(p[5]);
                int last=Integer.parseInt(p[6]);
                if(last<0 || last>36 || value< -60 || value>60 || changed<=0 || changed>now+300 || Math.min(gift,Math.min(injury,breach))<0 ||
                        Math.max(gift,Math.max(injury,breach))>changed)continue;
                Entry e=new Entry(value,changed,gift,injury,breach,last);
                if(!e.dormant(now))book.entries.put(owner,e);
            }catch(IllegalArgumentException malformed){/* Keep all other relationships. */}
        }
        return book;
    }
    String save(){
        StringJoiner out=new StringJoiner(";");
        entries.forEach((id,e)->out.add(id+","+e.points+","+e.changed+","+e.gift+","+e.injury+","+e.breach+","+e.last));
        return out.toString();
    }
}
