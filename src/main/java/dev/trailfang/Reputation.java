package dev.trailfang;

import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.player.*;
import org.bukkit.persistence.PersistentDataType;
import static dev.trailfang.HouseRules.*;

/** Player relationships belong to TrailFang. Never put a world name, a lab
 * command, a fixed region or a test owner's identity in the decision path. */
final class Reputation implements Listener {
    private static Reputation live;
    final TrailFang app;
    private final NamespacedKey key,guestBed;
    private final Map<UUID,Standing> books=new HashMap<>();
    private record Pair(UUID owner,UUID visitor,UUID world){}
    private static final class Visit {
        long since=-1,last=-1000,incident=-1000,shown=-1000;
        boolean warned,acted;
        int cost,initial;
        Location seat,site;
        Act allowed;
        UUID allowedGuard;
        long objectUntil,allowedAt,near=-1000,shoved=-9999;
        int timeTogether,rate;
        String phase="CALM";
        Rebuke nudge;
    }
    private final Map<Pair,Visit> visits=new HashMap<>();
    static boolean intervening(Companion c){
        if(live==null || live.app!=c.app || c.sitHome==null)return false;
        for(Visit v:live.visits.values())
            if(v.nudge!=null && v.nudge.guard==c && v.nudge.post==c.sitHome && c.app.time-v.nudge.start<=60)return true;
        return false;
    }
    private final PropertyWatch watch;
    private final LaunchedTnt launched=new LaunchedTnt(this);
    final BlastEvidence blast=new BlastEvidence(this);
    private final ButtonTnt buttons=new ButtonTnt(this);
    private final FootingWatch footing=new FootingWatch(this);
    private final Cage cage=new Cage(this);
    private final Rebuke.Limit limit=new Rebuke.Limit();

    private Reputation(TrailFang a){
        app=a;key=new NamespacedKey(a,"standing_v1");guestBed=new NamespacedKey(a,"guest_bed");watch=new PropertyWatch(this);
    }

    static boolean activeIn(TrailFang a, World world) {
        if (a == null || a.cfg == null || !a.cfg.initialized) return true;
        if (!a.cfg.reputationEnabled) return false;
        if (world == null) return true;
        String name = world.getName();
        return name == null || !a.cfg.reputationIgnoredWorlds.contains(name.toLowerCase(Locale.ROOT));
    }

    private boolean activeIn(World world) {
        return activeIn(app, world);
    }

    static int clearAllStanding(TrailFang a) {
        if (live == null || live.app != a) return 0;
        int cleared = 0;
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.getPersistentDataContainer().has(live.key, PersistentDataType.STRING)) {
                p.getPersistentDataContainer().remove(live.key);
                cleared++;
            }
            p.getPersistentDataContainer().remove(live.guestBed);
            live.books.remove(p.getUniqueId());
            live.clear(p);
        }
        return cleared;
    }

    static void onSettingsReload(TrailFang a) {
        if (live == null || live.app != a || a.cfg == null) return;
        if (!a.cfg.reputationEnabled) {
            for (Visit v : live.visits.values()) {
                if (v.nudge != null) v.nudge.finish();
            }
            live.visits.clear();
        }
    }
    static void install(TrailFang app){
        Reputation r=live=new Reputation(app);
        AiTimer.listen(app, r);
        AiTimer.listen(app, r.footing);
        AiTimer.listen(app, r.cage);
        AiTimer.listen(app, r.watch);
        AiTimer.listen(app, r.launched);
        AiTimer.listen(app, r.blast);
        AiTimer.listen(app, r.buttons);
        AiTimer.listen(app, r.limit);
        AiTimer.every(app,1,1,r::tick);
    }
    static long now(){return System.currentTimeMillis()/1000;}
    private Standing book(Player p){
        return books.computeIfAbsent(p.getUniqueId(),id->
                Standing.read(p.getPersistentDataContainer().get(key,PersistentDataType.STRING),now()));
    }
    static int score(Player p,UUID owner){return live==null?0:live.book(p).score(owner,now());}
    private static Pair pair(Player p,UUID owner){return new Pair(owner,p.getUniqueId(),p.getWorld().getUID());}
    static String phase(Player p,UUID owner){
        if(live==null)return "CALM";
        Visit v=live.visits.get(pair(p,owner));
        return v==null || live.app.time-v.shown>100?"CALM":v.phase;
    }
    /** Returns true when the visitor just became closer to this household. */
    private boolean save(Player p,UUID owner,int delta,boolean incident){
        Standing b=book(p);
        int before=b.score(owner,now());
        if(incident?b.incident(owner,delta,now()):b.change(owner,delta,now()))
            p.getPersistentDataContainer().set(key,PersistentDataType.STRING,b.save());
        int after=b.score(owner,now());
        return after>before && Standing.band(after)!=Standing.band(before);
    }
    static void harm(TrailFang a,Player p,UUID owner){
        if(live==null || live.app!=a || !activeIn(a,p.getWorld()))return;
        live.save(p,owner,Standing.HARM,false);
        Visit v=live.visits.computeIfAbsent(pair(p,owner),key->new Visit());
        v.phase="DEFEND_HARM";v.shown=a.time;
    }
    static void aid(TrailFang a,Player p,UUID owner,Mob mob){
        if(live==null || live.app!=a || !activeIn(a,p.getWorld()) || !(mob instanceof Enemy))return;
        for(var c:a.pets.values())if(c.ownerId.equals(owner) && witness(c,p) &&
                !c.grudge.foes.contains(p.getUniqueId()) && c.wolf.hasLineOfSight(mob)){
            live.save(p,owner,Standing.DEFENCE,false);break;
        }
    }
    void feed(Companion c,Player p){
        if(activeIn(p.getWorld()) && witness(c,p) && !c.grudge.foes.contains(p.getUniqueId()) &&
                save(p,c.ownerId,Standing.CARE,false))Cue.hearts(c.wolf,3);
    }

    // One calm second contributes one unit. A guard seeing its owner and
    // the visitor together contributes three instead. Never count heads.
    private boolean nearby(Player owner,Player p){
        double radius=(app.cfg==null || !app.cfg.initialized)?10.0:app.cfg.ownerPermitRadius;
        return owner!=null && owner.isOnline() && owner.isValid() && !owner.isDead() &&
                owner.getGameMode()!=GameMode.SPECTATOR && !owner.isSleeping() &&
                owner.getWorld()==p.getWorld() && owner.canSee(p) &&
                owner.getLocation().distanceSquared(p.getLocation())<=radius*radius && owner.hasLineOfSight(p);
    }
    /** Whether the owner stands by, or this is a visitor's own home. */
    boolean welcome(Player p,Companion c){
        Visit v=visits.computeIfAbsent(pair(p,c.ownerId),k->new Visit());
        return permitted(p,c,v) || resident(p,station(c),v);
    }
    private boolean permitted(Player p,Companion c,Visit v){
        return app.time>=v.objectUntil && nearby(c.owner(),p);
    }
    // Someone who sleeps here is at home, whoever seated the wolf. A bed first
    // used while a wolf was already on guard proves nothing, so it is marked.
    private static boolean near(Location bed,Location seat){
        return bed!=null && seat!=null && bed.getWorld()==seat.getWorld() &&
                Math.abs(bed.getY()-seat.getY())<=6 && bed.distanceSquared(seat)<=100;
    }
    private boolean resident(Player p,Location seat,Visit v){
        return app.time>=v.objectUntil && near(p.getRespawnLocation(false),seat) &&
                !p.getPersistentDataContainer().has(guestBed,PersistentDataType.BYTE);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void bed(com.destroystokyo.paper.event.player.PlayerSetSpawnEvent e){
        Player p=e.getPlayer();
        Location bed=e.getLocation(),old=p.getRespawnLocation(false);
        if(bed!=null && old!=null && bed.getWorld()==old.getWorld() && bed.distanceSquared(old)<=9)return;
        boolean guest=false;
        for(Companion c:app.pets.values())if(guard(c,p) && near(bed,station(c))){guest=true;break;}
        if(guest)p.getPersistentDataContainer().set(guestBed,PersistentDataType.BYTE,(byte)1);
        else p.getPersistentDataContainer().remove(guestBed);
    }
    private void company(long t){
        Map<Pair,Integer> rates=new HashMap<>();
        Map<Pair,Player> visitors=new HashMap<>();
        Map<Pair,Wolf> hosts=new HashMap<>();
        for(var c:app.pets.values()){
            Wolf w=c.wolf;
            if(!w.isValid() || !w.isAdult() || !w.isTamed())continue;
            for(Player p:w.getWorld().getNearbyPlayers(w.getLocation(),10)){
                if(!witness(c,p))continue;
                Pair key=pair(p,c.ownerId);
                int rate=1;
                if(c.grudge.foes.contains(key.visitor) || w.getTarget()!=null || c.retreating ||
                        c.escape!=null || c.emergencyRescue || c.intercept!=null || w.getFireTicks()>0)rate=0;
                else{
                    var owner=c.owner();
                    if(nearby(owner,p) && !owner.isInvisible() && w.hasLineOfSight(owner) &&
                            w.getLocation().distanceSquared(owner.getLocation())<=144)rate=3;
                }
                rates.merge(key,rate,(a,b)->a==0 || b==0?0:Math.max(a,b));
                visitors.put(key,p);hosts.putIfAbsent(key,w);
            }
        }
        for(var item:rates.entrySet()){
            Pair key=item.getKey();
            Visit v=visits.computeIfAbsent(key,k->new Visit());
            int rate=item.getValue();
            if(t-v.near>20)v.timeTogether=0;
            if(rate==0 || v.nudge!=null || t<v.objectUntil || t-v.incident<600 ||
                    v.last>=t-8 && rate==1 && v.warned){
                v.timeTogether=0;continue;
            }
            if(v.near==t-20)v.timeTogether+=Math.min(v.rate,rate);
            v.near=t;v.rate=rate;
            if(v.timeTogether>=60){
                v.timeTogether-=60;
                Player p=visitors.get(key);
                int before=score(p,key.owner);
                if(save(p,key.owner,Standing.COMPANY,false))Cue.hearts(hosts.get(key),3);
                if(before!=score(p,key.owner)){
                    v.phase=rate==3?"WITH_OWNER":"NEARBY";v.shown=t;
                }
            }
        }
    }
    private void oppose(Player owner,Player p){
        if(owner==p || !nearby(owner,p) || !actor(p))return;
        Pair key=pair(p,owner.getUniqueId());
        Visit v=visits.get(key);
        if(v==null){
            boolean seen=false;
            for(Companion c:app.pets.values())if(c.ownerId.equals(key.owner) && witness(c,p)){seen=true;break;}
            if(!seen)return;
            v=new Visit();visits.put(key,v);
        }
        v.objectUntil=app.time+200;v.timeTogether=0;v.warned=false;v.acted=false;
        v.shown=app.time;v.phase="OBJECT";
        Act previous=v.allowed;v.allowed=null;
        UUID id=v.allowedGuard;v.allowedGuard=null;
        if(previous==null || app.time-v.allowedAt>60 || v.site==null)return;
        if(previous.explosion()){
            // Reconsider only the objecting owner's confirmed incident.
            // The impact may already have removed the wall or unseated a guard.
            Companion c=id==null?null:app.pets.get(id);
            if(c!=null && key.owner.equals(c.ownerId) && guard(c,p)){
                struck(new BlastEvidence.Cause(p,previous),v.site,c);return;
            }
            for(var wolf:p.getWorld().getNearbyLivingEntities(v.site,18,e->e instanceof Wolf)){
                var other=app.pets.get(wolf.getUniqueId());
                if(other!=null && other.wolf==wolf && key.owner.equals(other.ownerId) &&
                        guard(other,p) && station(other)!=null &&
                        wolf.getLocation().distanceSquared(v.site)<=app.cfg.guardRadius*app.cfg.guardRadius){
                    struck(new BlastEvidence.Cause(p,previous),v.site,other);return;
                }
            }
            return;
        }
        notice(p,v.site,previous);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void gesture(PlayerInteractEntityEvent e){
        Player owner=e.getPlayer();
        if(e.getRightClicked() instanceof Player p && e.getHand()==org.bukkit.inventory.EquipmentSlot.HAND &&
                owner.isSneaking() && owner.getInventory().getItemInMainHand().isEmpty())oppose(owner,p);
    }
    @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
    public void objection(org.bukkit.event.entity.EntityDamageByEntityEvent e){
        if(e.getEntity() instanceof Player p && e.getFinalDamage()>0 && e.getDamager() instanceof Player owner &&
                e.getCause()==org.bukkit.event.entity.EntityDamageEvent.DamageCause.ENTITY_ATTACK)oppose(owner,p);
    }

    private void clear(Player p){
        UUID id=p.getUniqueId();
        visits.entrySet().removeIf(e->{
            if(!e.getKey().visitor.equals(id))return false;
            if(e.getValue().nudge!=null)e.getValue().nudge.finish();
            return true;
        });
        watch.forget(id);launched.forget(id);blast.forget(id);buttons.forget(id);footing.forget(id);cage.forget(id);
    }
    @EventHandler(priority=EventPriority.MONITOR)
    public void leave(PlayerQuitEvent e){clear(e.getPlayer());books.remove(e.getPlayer().getUniqueId());}
    @EventHandler(priority=EventPriority.MONITOR)
    public void world(PlayerChangedWorldEvent e){clear(e.getPlayer());}

    static boolean actor(Player p){
        return p.isOnline() && p.isValid() && !p.isDead() && !p.isMarkedInvulnerable() && !p.isInvisible() &&
                (p.getGameMode()==GameMode.SURVIVAL || p.getGameMode()==GameMode.ADVENTURE) &&
                CombatRules.pvpAllowed(p.getWorld());
    }
    static boolean guard(Companion c,Player p){
        Wolf w=c.wolf;
        // One in hiding keeps still, whoever comes by.
        if(c.exile!=null || !w.isValid() || w.isDead() || w.getWorld()!=p.getWorld() || !w.isTamed() || !w.isAdult() ||
                !c.ownerId.equals(w.getOwnerUniqueId()) || c.ownerId.equals(p.getUniqueId()) ||
                !w.hasAI() || !w.isAware() || !actor(p) || w.isAlliedTo(p) ||
                TrustList.trusted(c.app,c.ownerId,p.getUniqueId()))return false;
        Player owner=c.owner();
        if(owner==null ? PackRelations.onTeam(c.ownerId,p) : owner.isAlliedTo(p) || !owner.canSee(p))return false;
        return true;
    }
    static boolean witness(Companion c,Player p){
        if(!guard(c,p))return false;
        Wolf w=c.wolf;
        double r=Math.min(12,c.app.cfg.guardRadius);
        return w.getLocation().distanceSquared(p.getLocation())<=r*r && w.hasLineOfSight(p);
    }
    static boolean ready(Companion c){
        Wolf w=c.wolf;
        return w.getTarget()==null && !c.returningToOwner && !c.onUrgentMission() && w.isOnGround() &&
                !w.isInWater() && !w.isInLava() && w.getFireTicks()<=0 && !w.isLeashed() && !w.isInsideVehicle() &&
                w.getPassengers().isEmpty() && !c.restricted && !c.transferring && !c.retreating &&
                !c.returningHome && !c.emergencyRescue && !c.motion.airborne() && !c.diving.active &&
                c.escape==null && c.kite==null && c.intercept==null && c.fetch==null &&
                c.app.time>=c.recallUntil && !Truce.active(c) && !c.rest.deepOwner && !c.app.syncingPack;
    }
    static Location station(Companion c){
        Wolf w=c.wolf;
        if(c.sitHome!=null && c.sitHome.getWorld()==w.getWorld())return c.sitHome;
        return w.isSitting()?w.getLocation():null;
    }
    static GuardRoom room(List<GuardRoom> rooms,Location seat){
        for(var r:rooms)if(r.seat(seat))return r;
        var r=new GuardRoom(seat);
        rooms.add(r);return r;
    }

    // An actual TNT prime or a verified incoming shove identifies the
    // responsible player. Proximity is measured from the protected room,
    // not from the attacker. Existing movement and bite checks still apply.
    boolean arrival(Player p,Location from,Location site,Act act,List<GuardRoom> rooms,BlastEvidence.Cause cause){
        if(!activeIn(site.getWorld()) || app.pets.isEmpty() || !actor(p) || p.getWorld()!=site.getWorld())return false;
        Map<UUID,List<Companion>> groups=new LinkedHashMap<>();
        for(var entity:site.getWorld().getNearbyLivingEntities(site,18,e->e instanceof Wolf)){
            Companion c=app.pets.get(entity.getUniqueId());
            if(c==null || entity!=c.wolf || !guard(c,p))continue;
            Location seat=station(c);
            if(seat==null || seat.distanceSquared(site)>324 ||
                    c.wolf.getLocation().distanceSquared(site)>c.app.cfg.guardRadius*c.app.cfg.guardRadius)continue;
            if(from!=null && !LaunchedTnt.toward(from.getX(),from.getZ(),site.getX(),site.getZ(),seat.getX(),seat.getZ()))continue;
            if(cause!=null && cause.decided.contains(c.ownerId))continue;
            GuardRoom r=blast.area(c,seat,room(rooms,seat));
            if(from!=null && r.property(from))continue;
            if(!r.property(site) && !r.contact(site,from))continue;
            groups.computeIfAbsent(c.ownerId,k->new ArrayList<>()).add(c);
        }
        if(cause!=null)cause.decided.addAll(groups.keySet());
        respond(p,site,act,groups);
        return !groups.isEmpty();
    }

    // A direct hit can release the sit order before the damage callback.
    // Only the proven victim can qualify without a post. Other members
    // must guard the same owner and be close to the explosion.
    void struck(BlastEvidence.Cause cause,Location site,Companion victim){
        if(!activeIn(site.getWorld()))return;
        Player p=cause.actor;
        if(!guard(victim,p))return;
        var nearby=new ArrayList<Companion>();
        nearby.add(victim);
        double radius=Math.min(18,app.cfg.guardRadius);
        for(var wolf:site.getWorld().getNearbyLivingEntities(site,radius,e->e instanceof Wolf)){
            Companion c=app.pets.get(wolf.getUniqueId());
            if(c==null || c==victim || c.wolf!=wolf || !c.ownerId.equals(victim.ownerId) ||
                    !guard(c,p) || station(c)==null || wolf.getLocation().distanceSquared(site)>radius*radius)continue;
            nearby.add(c);
        }
        settle(cause,site,Map.of(victim.ownerId,nearby));
    }
    void settle(BlastEvidence.Cause cause,Location site,Map<UUID,List<Companion>> groups){
        cause.decided.addAll(groups.keySet());
        respond(cause.actor,site,cause.act,groups);
    }

    // Called on accepted evidence. The block being removed is still present
    // during BlockBreakEvent, so the first attack on a wall also counts.
    void notice(Player p,Location site,Act act){
        if(!activeIn(site.getWorld()) || app.pets.isEmpty() || !actor(p) || site.getWorld()!=p.getWorld())return;
        if(act.explosion()){arrival(p,null,site,act,new ArrayList<>(),null);return;}
        var groups=new LinkedHashMap<UUID,List<Companion>>();
        var rooms=new ArrayList<GuardRoom>();
        for(var entity:p.getWorld().getNearbyLivingEntities(p.getLocation(),12,e->e instanceof Wolf)){
            Companion c=app.pets.get(entity.getUniqueId());
            if(c==null || c.wolf!=entity || !witness(c,p))continue;
            Location seat=station(c);
            if(seat==null || seat.distanceSquared(site)>324)continue;
            GuardRoom r=room(rooms,seat);
            if(act.destructive())r=blast.area(c,seat,r);
            if(!r.property(site) && !(act.destructive() && r.againstWall(site)))continue;
            if(!r.inside(p.getLocation()) && (!act.destructive() || !c.wolf.hasLineOfSight(site)))continue;
            groups.computeIfAbsent(c.ownerId,k->new ArrayList<>()).add(c);
        }
        respond(p,site,act,groups);
    }
    void respond(Player p,Location site,Act act,Map<UUID,List<Companion>> groups){
        for(var group:groups.values()){
            Companion c=group.getFirst();
            Visit v=visits.computeIfAbsent(pair(p,c.ownerId),k->new Visit());
            if(permitted(p,c,v) || act.routine() && resident(p,station(c),v)){
                v.phase="ALLOW_"+act;v.shown=app.time;
                if(v.allowed==null || app.time-v.allowedAt>60 || v.allowed.cost<=act.cost){
                    v.allowed=act;v.allowedAt=app.time;v.site=site.clone();
                    v.allowedGuard=act.explosion()?c.wolf.getUniqueId():null;
                }
                continue;
            }
            act(p,group,act);
        }
    }
    private static final int FORGIVEN=1200;
    /** A visitor pushed this guard off its place. Once may happen to anyone. The next time within a minute costs standing. */
    static void shoved(Companion c,Player p){
        if(live==null || live.app!=c.app || !activeIn(live.app,p.getWorld()) || !guard(c,p) || c.grudge.foes.contains(p.getUniqueId()))return;
        long t=live.app.time;
        Visit v=live.visits.computeIfAbsent(pair(p,c.ownerId),k->new Visit());
        if(live.welcome(p,c))return;
        boolean again=t-v.shoved<FORGIVEN;
        v.shoved=t;v.shown=t;
        warn(c,p,t);
        if(!again){v.phase="WARN_"+Act.SHOVE;return;}
        live.act(p,new ArrayList<>(List.of(c)),Act.SHOVE);
    }
    static void warn(Companion c,Player p,long t){
        if(!ready(c))return;
        c.wolf.lookAt(p,35,25);c.cueGrowl(t);Cue.warn(c.wolf);
        GuardLog.met(c,p,GuardLog.Kind.WARNED);
    }
    private void act(Player p,List<Companion> group,Act act){
        UUID owner=group.getFirst().ownerId;
        Pair k=pair(p,owner);
        Visit v=visits.computeIfAbsent(k,id->new Visit());
        long t=app.time;
        boolean same=t-v.incident<100, repeated=!same && t-v.incident<600;
        if(same && act.cost<=v.cost)return;
        if(!same)v.initial=score(p,owner);
        var choice=decide(act,v.initial,repeated);
        if(choice.response()==Response.PASS){
            v.phase="TRUST_"+act;v.shown=t;
            return;
        }
        if(choice.response()==Response.WARN){
            // Not an incident: it costs no standing and cannot escalate.
            group.stream().filter(Reputation::ready)
                    .min(Comparator.comparingDouble(c->c.wolf.getLocation().distanceSquared(p.getLocation())))
                    .ifPresent(c->warn(c,p,t));
            v.phase="WARN_"+act;v.shown=t;v.acted=true;
            return;
        }
        boolean already=same && v.cost>0;
        if(!same)v.incident=t;
        v.cost=act.cost;v.shown=t;v.acted=true;
        save(p,owner,choice.cost(),true);
        group.sort(Comparator.comparingDouble(c->c.wolf.getLocation().distanceSquared(p.getLocation())));
        if(choice.response()==Response.DEFEND){
            if(v.nudge!=null){v.nudge.finish();v.nudge=null;}
            int count=0;
            for(var c:group){
                boolean free=ready(c);
                if((!free && !act.explosion() && act!=Act.TORMENT) || c.grudge.foes.contains(k.visitor))continue;
                c.makeHostile(k.visitor);
                Squad.enlist(c,p);
                if(free)c.wakeFromSit(t);
                if(++count>=choice.count())break;
            }
            if(count>0){
                app.combat.request(owner);
                GuardLog.met(group.getFirst(),p,GuardLog.Kind.WARNED);
            }
            v.phase="DEFEND_"+act;return;
        }
        // A floor intervention is a step to safety. Do not send the wolf
        // back over the new hole for a corrective nip.
        if(act==Act.UNDERMINE){v.phase="WARN_"+act;return;}
        if(already || group.stream().anyMatch(c->c.grudge.foes.contains(k.visitor)))return;
        for(Companion c:group){
            if(!ready(c) || !c.wolf.isSitting() || c.sitHome!=null)continue;
            warn(c,p,t);v.phase="WARN_"+act;
            boolean allowRebuke=app.cfg==null || !app.cfg.initialized || (app.cfg.rebukeEnabled && app.cfg.rebukeMaxDamage>0);
            if(allowRebuke && choice.response()==Response.NUDGE && v.nudge==null && p.getHealth()>2 && !p.isBlocking()){
                v.nudge=new Rebuke(c,p,limit,act);
                v.phase="APPROACH_"+act;
            }
            break;
        }
    }

    private void observe(Player p,List<Companion> group){
        Companion first=group.getFirst();
        long t=app.time;
        Pair id=pair(p,first.ownerId);
        Visit v=visits.computeIfAbsent(id,k->new Visit());
        Location seat=station(first);
        if(t-v.last>8 || v.seat==null || v.seat.distanceSquared(seat)>256){
            v.since=t;v.warned=false;v.acted=t-v.incident<100;v.seat=seat;
        }
        v.last=t;
        if(permitted(p,first,v) || resident(p,seat,v)){
            v.since=t;v.warned=false;
            if(v.nudge!=null){v.nudge.finish();v.nudge=null;}
            if(t-v.shown>100 || v.phase.equals("WELCOME")){v.phase="WELCOME";v.shown=t;}
            return;
        }
        var b=Standing.band(score(p,id.owner));
        if(v.acted || b.delay()<0)return;
        if(!v.warned && t-v.since>=b.warning() && Temperament.now.greets(b)){
            warn(first,p,t);v.warned=true;v.phase="WARN_ENTRY";v.shown=t;
        }
        if(t-v.since>=Temperament.now.delay(b))act(p,group,Act.LINGER);
    }
    private void tick(){
        if(app.cfg!=null && app.cfg.initialized && !app.cfg.reputationEnabled)return;
        long t=app.time;
        launched.tick(t);blast.tick(t);buttons.tick(t);footing.tick(t);cage.tick(t);
        // Damage callbacks may synchronously clear a visit.
        if(!visits.isEmpty())for(Visit v:List.copyOf(visits.values())){
            Rebuke n=v.nudge;
            if(n!=null && !n.step()){
                n.finish();v.nudge=null;
                if(!v.phase.equals("DEFEND_HARM")){v.phase=(n.tapped?"NUDGE_":"RETURN_")+n.act;v.shown=t;}
            }
        }
        if(t%4!=0)return;
        if(t%100==0)visits.values().removeIf(v->v.nudge==null && t-Math.max(Math.max(v.near,v.shown),Math.max(Math.max(v.last,v.incident),v.shoved+FORGIVEN-620))>620 && t>=v.objectUntil);
        watch.expire(t);
        if(app.pets.isEmpty())return;
        var rooms=new ArrayList<GuardRoom>();
        boolean guardRooms=app.cfg==null || !app.cfg.initialized || app.cfg.guardRoomEnabled;
        if(guardRooms){
            var guests=new LinkedHashMap<Player,Map<UUID,List<Companion>>>();
            for(var c:app.pets.values()){
                var w=c.wolf;
                if(!w.isValid() || !w.isSitting() || c.sitHome!=null || !ready(c) || !activeIn(w.getWorld()))continue;
                Location seat=w.getLocation();
                for(Player p:w.getWorld().getNearbyPlayers(seat,12)){
                    if(!witness(c,p) || c.grudge.foes.contains(p.getUniqueId()))continue;
                    GuardRoom r=room(rooms,seat);
                    if(r.inside(p.getLocation()))guests.computeIfAbsent(p,k->new LinkedHashMap<>())
                        .computeIfAbsent(c.ownerId,k->new ArrayList<>()).add(c);
                }
            }
            for(var g:guests.entrySet())for(var pack:g.getValue().values())observe(g.getKey(),pack);
        }
        watch.pursuit(t,rooms);
        if(t%20==0)company(t);
    }
}
