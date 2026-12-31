package dev.trailfang;
import java.util.*;
import org.bukkit.*;
import org.bukkit.entity.*;
import org.bukkit.event.*;
import org.bukkit.event.entity.*;
import org.bukkit.util.Vector;

import com.destroystokyo.paper.entity.Pathfinder;

final class Pack implements Listener {
 static void install(TrailFang app){
  AiTimer.listen(app, new Pack());
  AiTimer.listen(app, new GuardDuty(app));
  AiTimer.listen(app, new WolfForge(app));
  AiTimer.listen(app, new Unbreaking(app));
  AiTimer.listen(app, new Pincer.Events(app));
  AiTimer.listen(app, new WolfGear.Changes(app));
  PvpIntent.install(app);
  AiTimer.listen(app,new Comeback(app));
  AiTimer.listen(app,new Snares(app));
  AiTimer.listen(app, new Trail(app));
  AiTimer.listen(app, new Habits.Events(app));
 }
 @EventHandler(ignoreCancelled=true,priority=EventPriority.HIGHEST)
 public void mount(EntityMountEvent e){if(e.getEntity() instanceof Wolf w && w.isSitting() && !ownerBeside(w))e.setCancelled(true);}
 // A passing cart must not carry a guard away, but its owner may load it on board.
 static boolean ownerBeside(Wolf w){
  Player p=w.getOwnerUniqueId()==null?null:Bukkit.getPlayer(w.getOwnerUniqueId());
  return p!=null && !p.isDead() && p.getGameMode()!=GameMode.SPECTATOR && p.getWorld()==w.getWorld()
    && p.getLocation().distanceSquared(w.getLocation())<=64;
 }
 record Hit(long time,double value){}
 static class History {
  final BattleMemory incoming=new BattleMemory(),outgoing=new BattleMemory();
  final Counterplay tactics=new Counterplay();
  final Disengage disengage=new Disengage();
  boolean watched;
  long ownerHit=-9999,packHit=-9999,allyHit=-9999,order=-9999,observed=-9999;
  void resetIntent(){
   pushed=previousPush=braced=airborne=-9999;resistance=0;turn=chain=0;lateLanding=false;
   disengage.clear();tactics.reset();watched=false;incoming.clear();outgoing.clear();ownerHit=packHit=allyHit=order=observed=-9999;
  }
  void threat(long t,boolean owner,BattleMemory.Blow blow){
   if(owner)ownerHit=t;else packHit=t;
   if(t-last>BattleMemory.GROUP)add(t,blow.damage());
  }
  Deque<Hit> hits=new ArrayDeque<>();
  long last=-9999,blockedUntil,check,success=-9999,rushUntil;
  int fails;
  long hurtAt=-9999,ownBite=-9999,direct=-9999; double hurt;
  long pushed=-9999,previousPush=-9999,braced=-9999,airborne=-9999;
  double resistance;
  int turn,chain;
  // The server already reduced the impulse. Only trim the extra walking
  // distance after this blow. Changing armour later must not affect it.
  void recordResistance(long t,double value){
   if(braced==t)return;
   braced=t;resistance=Double.isFinite(value)?Math.clamp(value,0,1):0;
  }
  double brace(long t){
   if(braced!=direct || ownBite>=braced || t<braced || t-braced>=17)return 0;
   return resistance*Math.min(1,(17-(t-braced))/6.);
  }
  void impulse(long t){
   if(t==previousPush)return;
   chain=t>previousPush && t-previousPush<=22 && ownBite<previousPush?Math.min(4,chain+1):1;
   pushed=previousPush=t;turn=0;
  }
  boolean lateLanding;
  double caution(long t){
   return Math.min(1,hurt/6)*Math.clamp((180.0-(t-hurtAt))/120,0,1);
  }
  boolean add(long t,double v){
   while(!hits.isEmpty()&&t-hits.peek().time>1200)hits.remove();
   last=t;hits.add(new Hit(t,v));double sum=0;for(Hit h:hits)sum+=h.value;
   return sum>=8;
  }
  int recent(long t){int n=0;for(Hit h:hits)if(t-h.time<=120)n++;return n;}
 }
 static class State {
  Map<UUID,History> enemies=new HashMap<>();
  Location bankOrigin;long bankSince,bankLast;
  long seatBlocked=-100;
  Location rosePost;
  Location anchor,home,idle; long moved,next,started,last=-9999,checkHome,fire=-1,failed;
  UUID foe; boolean controlling,flank;
  long approachUntil,arcUntil;
  final Evasion evasion=new Evasion();
  Campaign.Move intent=Campaign.Move.NEUTRAL;
  int side; double arcDistance;
  Location goal,chased;
  /** Where this wolf goes to get out of the way of lava. */
  Location refuge;long refugeUntil;
  boolean avoiding;
  final Random random=new Random();
  final Duel duel=new Duel();
  final Vitals vitals=new Vitals();
  final WolfGear gear=new WolfGear();
  final Precision precision=new Precision();
  final Survey survey=new Survey();
  final LowStep footstep=new LowStep();
  final Passage passage=new Passage();
  long doorUntil;
  final Watch watch=new Watch();
  final Stride stride=new Stride();
  final Surf surf=new Surf();
  final WallExit wallExit=new WallExit();
  final WayDown wayDown=new WayDown();
  final Vault vault=new Vault();
  final RushTrial rushTrial=new RushTrial();
  final Cling cling=new Cling();
  final Ward ward=new Ward();
  final Relief relief=new Relief();
  final Juke juke=new Juke();
  final Verge.Way verge=new Verge.Way();
  final Shortcut shortcut=new Shortcut();
  final Rotation.Step turns=new Rotation.Step();
  final Handoff handoff=new Handoff();
  final LowerBank lower=new LowerBank();
  final Spill spill=new Spill();
  final Puddle puddle=new Puddle();
  final Plunge plunge=new Plunge();
  final Stalemate stalemate=new Stalemate();
  final Motive motive=new Motive();
  // The last step taken on purpose over ground that hurts a little.
  long daring=-100;
  Rally rally;
  final MoveProgress progress=new MoveProgress();
  FallingAnvil falling;
  final SwimChase swimmer=new SwimChase();
  final Brink brink=new Brink();
  final Waypoint waypoint=new Waypoint();
  final AfterRetreat support=new AfterRetreat();
  final Footwork footwork=new Footwork();
  final RestingPost seat=new RestingPost();
  final CrackingFloor crack=new CrackingFloor();
  final Bank.Archer bankArcher=new Bank.Archer();
  final Bank.Drying drying=new Bank.Drying();
  final Mechanisms.Passage crossing=new Mechanisms.Passage();
  final BlastRisk blast=new BlastRisk();
  final Perch perch=new Perch();
  long checkRoute,departure,followAt,validateAt,retryJoin,bankProbe,wetSince=-1,wetLast=-100;
  void reset(UUID id,long t,int seed){
   duel.reset();perch.reset();surf.reset();brink.reset();waypoint.reset();support.reset();footwork.reset();footstep.crossing.clear();evasion.reset();stride.reset();intent=Campaign.Move.NEUTRAL;
   crossing.reset();
   bankArcher.reset();drying.reset();
   wallExit.reset();wayDown.reset();vault.reset();rushTrial.reset();cling.reset();ward.reset();relief.reset();juke.reset();verge.reset();shortcut.reset();puddle.reset();spill.clear();lower.reset();handoff.reset();stalemate.reset();refuge=null;rally=null;
   foe=id;started=t;next=failed=approachUntil=arcUntil=retryJoin=0;
   controlling=flank=avoiding=false;goal=null;
   random.setSeed(31L*seed+t);side=random.nextBoolean()?1:-1;
  }
  History enemy(UUID id){return enemies.computeIfAbsent(id,k->new History());}
  /** Whether the wolf keeps its distance on purpose, after hits it had no answer to. */
  boolean standsBack(long t){History h=foe==null?null:enemies.get(foe);return h!=null&&h.disengage.standing(t);}
 }
 static final Map<Companion,State> data=new WeakHashMap<>();
 static State state(Companion c){return data.computeIfAbsent(c,k->new State());}
 static int suspect(Companion c,UUID id,double v){
  if(id==null||v<=0||!Double.isFinite(v)||TrustList.trusted(c.app,c.ownerId,id)||Exile.hides(c,id))return 0;
  long t=c.app.time;History h=state(c).enemy(id);
  boolean trigger=h.add(t,v);
  int result=c.grudge.suspect(id,t,v);
  if(trigger&&!c.grudge.foes.contains(id)){c.makeHostile(id);result=2;}
  if(result>0)c.saveGrudge();
  return result;
 }
 static void seated(Companion c){data.remove(c);}
 static boolean safe(Companion c,Location l){
  return ShoreApproach.loaded(l)&&Landing.platform(l)&&!ShoreApproach.water(l)&&!c.hazardAt(l)||c.wades()&&Puddle.at(c,l);
 }
 static Location replacement(Companion c,Location home){
  Location best=null;double min=999;
  for(int i=-5;i<=5;i++)for(int j=-5;j<=5;j++)for(int y:new int[]{0,1,-1,2,-2}){
   double cost=i*i+j*j+4*y*y;if(cost>=min||i*i+j*j>25)continue;
   Location a=home.clone().toCenterLocation().add(i,y-.5,j);
   if(!safe(c,a))continue;
   int open=0;for(int k=0;k<4;k++)if(safe(c,a.clone().add(k==0?1:k==1?-1:0,0,k==2?1:k==3?-1:0)))open++;
   if(open<2)continue;
   cost+=4-open;if(cost<min){min=cost;best=a;}
  }return best;
 }
 static void prevent(TrailFang app,EntityTeleportEvent e){
  Companion c=app.pets.get(e.getEntity().getUniqueId());
  if(c!=null&&c.transferring&&c.sitHome!=null&&c.sitHome.equals(e.getTo()))return;
  Step.prevent(app,e);
 }
 static void sit(Companion c){
  Location h=c.sitHome;
  if(h!=null&&h.getWorld()==c.wolf.getWorld()&&c.wolf.getLocation().distanceSquared(h)<=.7225&&safe(c,h))c.reSitAtHome();
 }
 static void tick(Companion c){
  Wolf w=c.wolf;long t=c.app.time;
  if(!w.isValid()||w.isDead())return;
  State s=state(c);
  if(w.getTarget() instanceof Player || c.escape!=null)s.progress.sample(w.getLocation(),t,w.isOnGround() && !w.isInWater());
  else s.progress.reset();
  if(s.falling!=null && s.falling.expired(w,t))s.falling=null;
  s.gear.sync(c,false);
  s.footstep.tick(c,t);
  s.vitals.track(c);
  s.watch.remember(c,t);
  Enclosure.tick(c);
  s.seat.tick(c,t);
  s.plunge.tick(c,t);
  c.hop.tick(c,s,t);
  s.crack.carry(c,s,t);
  if(w.getTarget() instanceof Player opponent && !s.avoiding){
   History recent=s.enemies.get(opponent.getUniqueId());
   if(recent!=null)recent.disengage.carryContact(c,s,opponent,t);
   s.rushTrial.carry(c,s,opponent,t);
   if(c.app.cfg.siege)role(opponent,c.ownerId).siege.carry(c,s,opponent,t);
   if(c.app.cfg.concert)role(opponent,c.ownerId).concert.carry(c,s,opponent,t);
   s.cling.carry(c,s,opponent,t);
   s.ward.carry(c,s,opponent,t);
   s.juke.carry(c,s,opponent,t);
   s.verge.carry(c,s,opponent,t);
   s.relief.carry(c,s,opponent,t);
   s.shortcut.carry(c,s,opponent,t);
   s.lower.carry(c,s,opponent,t);
   s.spill.carry(c,s,opponent,t);
   s.turns.carry(c,s,opponent,t);
  }
  if(w.getTarget() instanceof Player opponent && s.avoiding){
   History recent=s.enemies.get(opponent.getUniqueId());
   if(recent!=null)recent.disengage.carry(c,s,opponent,t);
   s.support.carry(c,s,opponent,t);
   s.footwork.carry(c,s,opponent,t);
   s.wallExit.carry(c,s,opponent,t);
   s.wayDown.carry(c,s,opponent,t);
   if(s.rally!=null)s.rally.carry(c,s,opponent,t);
  }
  s.precision.mesh.carry(c,t);
  s.vault.carry(c,t);
  s.precision.fine.carry(c,s,t);
  if(w.isUnderWater() && !c.restricted && !c.onUrgentMission() &&
      (w.getTarget()==null || s.surf.air.continuing(t) && s.controlling && s.goal==null &&
       w.getTarget() instanceof Player p && PursuitPolicy.chasing(c,p)))
   s.surf.air.swim(c,w.getLocation(),null);
  s.surf.swim(c,s,t);
  s.swimmer.tick(c,s,t);
  PvpIntent.expire(t);
  if(t%200==0)s.enemies.values().removeIf(h->t-h.observed>1200&&t-h.last>1200&&h.blockedUntil<t&&t-h.success>200&&t-h.hurtAt>200&&t-h.check>60);
  if(w.getFireTicks()<=0||w.isInWater())s.fire=-1;else if(s.fire<0)s.fire=t;
  // While diving, the air and recovery controller already owns vertical movement.
  boolean followBuoy=c.app!=null&&c.app.cfg!=null&&c.app.cfg.initialized&&c.app.cfg.enhancedFollowPathfinding&&!c.rest.deepOwner&&c.owner()!=null;
  if(!c.diving.active&&!c.hop.leaping()&&w.isInWater()&&!w.isSitting()&&!w.isInsideVehicle()&&(c.sitHome!=null||w.getTarget() instanceof Player||t-s.last<60||followBuoy)){
   Vector v=w.getVelocity();if(v.getY()<.03&&(w.isUnderWater()||v.getY()<-.03))w.setVelocity(v.setY(.09));
  }
  // A passive bump may request a walk home. Keep the generic recovery
  // teleport out of this temporary seat order, even if the path stalls.
  if(RestingPost.walking(c)){s.anchor=null;return;}
  Location h=c.sitHome;
  if(h==null||w.getWorld()!=h.getWorld()||!c.free()||w.getTarget()!=null||c.escape!=null||c.kite!=null||w.getFireTicks()>0||t<c.sitAlertUntil){
   s.anchor=null;return;
  }
  Location here=w.getLocation();
  if(!h.equals(s.home)||s.anchor==null||here.distanceSquared(s.anchor)>.5625){s.home=h.clone();s.anchor=here;s.moved=t;}
  if(t<s.checkHome||!ShoreApproach.loaded(h))return;
  s.checkHome=t+10;
  if(!safe(c,h)){
   // Keep the order through a short-lived contact hazard. If the rose
   // remains, let the normal adjacent-post selection take over.
   if(t<c.postRepairUntil || t-s.moved<60 || h==s.rosePost && t-s.moved<240 &&
           GuardDuty.touching(h,w.getWidth()*.5,org.bukkit.Material.WITHER_ROSE))return;
   Location alt=replacement(c,h);
   if(alt==null){s.checkHome=t+40;return;}
   c.setSitHome(alt);
   if(h==s.rosePost)s.rosePost=c.sitHome;
   h=alt;s.home=h.clone();
  }
  Player p=c.owner();
  if(t-s.moved>=60&&p!=null&&p.getWorld()==h.getWorld()&&p.getLocation().distanceSquared(h)<=144&&here.distanceSquared(h)>.7225){
   c.transferring=true;
   try{if(Landing.transfer(w,h,false))sit(c);}finally{c.transferring=false;}
  }
 }
 static double waterCost(Location a,Location here,Fire f){
  Player p=nearest(f.c,here);
  double d=a.distanceSquared(here);
  if(p==null)return d;
  double delta=a.distance(p.getLocation())-here.distance(p.getLocation());
  return Math.max(0,d-6*delta+(delta<0?18:0));
 }
 static Player nearest(Companion c,Location here){
  Player best=null;double min=1024;
  for(UUID id:c.grudge.foes){Player p=Bukkit.getPlayer(id);if(p==null||p.getWorld()!=here.getWorld()||p.isDead())continue;
   double d=here.distanceSquared(p.getLocation());if(d<min){best=p;min=d;}}
  return best;
 }
 static boolean burning(Fire f){
  State s=state(f.c);return f.w.getFireTicks()>=90||(s.fire>=0&&f.c.app.time-s.fire>=90);
 }
 static int bonus(int base,Companion c,LivingEntity e){
  return e instanceof Player p?base+(int)Math.round(score(c,p,c.wolf.getLocation().distance(p.getLocation()))):base;
 }
 static double score(Companion c,Player p,double gap){
  History h=state(c).enemy(p.getUniqueId());long t=c.app.time;
  return Math.max(0,24-gap)+Math.min(20,Math.max(0,20-p.getHealth()))+
   (t-h.last<=100?25:0)+Math.min(18,h.recent(t)*6)+(c.wolf.getTarget()==p?8:0)
   +(PursuitPolicy.ranged(p,c)?10:0)-10*h.caution(t)-(t<h.blockedUntil?90:0);
 }
 // One short-lived choice per owner and opponent. No strong references to living entities.
 static final Map<Player,Map<UUID,Role>> roles=new WeakHashMap<>();
 static Role role(Player p,UUID owner){
  return roles.computeIfAbsent(p,k->new HashMap<>()).computeIfAbsent(owner,k->new Role());
 }
 static void clearPredictions(long now){
  for(var byOwner:roles.values())for(var role:byOwner.values()){
   role.foresight.loseSight();
   role.ambush.end(now,0);
  }
 }
 static void clearWardTurns(){
  for(var byOwner:roles.values())for(var role:byOwner.values())role.wardTurn.reset();
 }
 static void clearConcerts(){
  for(var byOwner:roles.values())for(var role:byOwner.values())role.concert.end(0);
 }
 static class Role {
  // Shield pressure uses individual bite timers.
  final Rotation rotation=new Rotation();
  final Spill.Exchange exchange=new Spill.Exchange();
  final HotLine line=new HotLine();
  final Habits habits=new Habits();
  final Foresight foresight=new Foresight();
  final Ambush ambush=new Ambush();
  final Drift drift=new Drift();
  final OwnerLead ownerLead=new OwnerLead();
  final WardTurn wardTurn=new WardTurn();
  /** When one of this pack last bit this opponent, and when a bite was last seen to throw it off the owner. */
  long bitten=-100,flung=-100;
  /** The last blow either way, and when the pack last ended a stand-off. */
  long clash=-100,sally=-100;
  final Puddle.Price wading=new Puddle.Price();
  void bite(long t){bitten=t;wading.bitten();}
  final Verge verge=new Verge();
  final Berth berth=new Berth();
  final Concert concert=new Concert(drift,verge,berth);
  final Siege siege=new Siege(drift,concert);
  final Tower tower=new Tower();
  final Doorway door=new Doorway();
  // Wolves that have a hold on the opponent, and the last tick at which one of them was being beaten.
  int holds,count;
  UUID victim;
  long beaten=-9999;
  final Perch.Watch watch=new Perch.Watch();
  final Relay relay=new Relay();
  final Pincer pincer=new Pincer();
  final LaneWatch lane=new LaneWatch();
  final ShoreKite shore=new ShoreKite();
  final Shoal shoal=new Shoal();
  final CrackingFloor.Split split=new CrackingFloor.Split();
  UUID chosen,helper,wader;
  long wadeUntil,wetFocusUntil;
  long lipAimUntil=-1;
  long lipThreatUntil=-1;
  Location lipThreat,scorched;
  long scorchedUntil=-1;
  CartWatch.Rail rail;
  long railUntil;
  UUID lipWitness;
  long assistUntil;
  long until, checked=-1;
  int side;
  // A wolf waiting for a defended lane does not request a new formation.
  // Do not erase the observed danger just because that census went idle.
  boolean expired(long t){return t-checked>100 && t>scorchedUntil;}
  static void expire(long t){
   for(var owners:roles.values())owners.values().removeIf(role->role.expired(t));
   roles.values().removeIf(Map::isEmpty);
  }
  record Member(UUID id,Location at){}
  final List<Member> positions=new ArrayList<>();
  // Everyone with a hold gets a place round the back of the opponent, in the order in which they stand.
  private void spread(List<Companion> group,Location center,Vector front,long t){
   List<double[]> order=new ArrayList<>();
   for(int i=0;i<group.size();i++){
    if(!state(group.get(i)).cling.had())continue;
    Location at=group.get(i).wolf.getLocation();
    order.add(new double[]{Cling.round(at.getX()-center.getX(),at.getZ()-center.getZ(),front.getX(),front.getZ()),i});
   }
   order.sort(Comparator.comparingDouble(o->o[0]));
   double[] places=Cling.places(order.size(),Math.atan2(-front.getZ(),-front.getX()),verge,berth.on(t));
   for(int i=0;i<order.size();i++)state(group.get((int)order.get(i)[1])).cling.stand(places[i],berth.on(t)&&order.size()>1);
  }
  /** Enough wolves are close to the opponent. More would only be cut by the same swings. */
  boolean full(long t){return holds>=Berth.MOST && berth.on(t);}
  void plan(Companion c,Player p,Location center,Vector front,long t){
   if(checked==t)return;
   drift.follow(center,t-checked);
   if(c.app.cfg.edgeKnockback)verge.look(p,center,t);else verge.clear();
   // Reuse the census for every movement decision in this server tick.
   // Cache only IDs and positions, never the living entities or their plugin.
   List<Companion> group=new ArrayList<>();
   positions.clear();
   for(Companion m:c.app.pets.values()){
    if(!c.ownerId.equals(m.ownerId)||!PursuitPolicy.chasing(m,p)||!m.canFight()||Puddle.deep(m.wolf))continue;
    Location at=m.wolf.getLocation();
    if(at.distanceSquared(center)>196)continue;
    group.add(m);positions.add(new Member(m.wolf.getUniqueId(),at));
   }
   lane.plan(group,this,p,center,front,t);
   rotation.plan(group,this,p,center,front,t);
   Hunt.order(this,center,front);
   if(c.app.cfg.foresight){
    // A single witness suffices for this pack. A wall must not feed either
    // the habit tracker or the flanking wolf the opponent's new coordinates.
    boolean seen=false;
    for(Companion m:group)if(m.wolf.hasLineOfSight(p)){
     Player owner=m.owner();
     if(owner==null || owner.canSee(p) && !owner.isAlliedTo(p)){seen=true;break;}
    }
    if(seen){
     foresight.observe(positions,center,front,t);
     ambush.plan(group,p,center,front,foresight,t);
    }else{
     foresight.loseSight();
     ambush.end(t,5);
    }
   }
   holds=0;count=group.size();
   if(c.app.cfg.cling){
    int before=0;
    for(Companion m:group)if(state(m).cling.had())before++;
    for(Companion m:group){
     State s=state(m);
     boolean had=s.cling.had();
     s.cling.observe(s.enemy(p.getUniqueId()),m.wolf.getLocation(),center,m.wolf.getTarget()==p&&!Puddle.deep(p),before-(had?1:0),concert.ready(p,t),m.nextAttack,t);
     if(s.cling.had())holds++;
     var h=s.enemy(p.getUniqueId());
     if(Relief.beaten(h,t) && h.direct>beaten){beaten=h.direct;victim=m.wolf.getUniqueId();}
    }
    if(holds>Berth.MOST && berth.on(t))holds=Berth.clear(group,t);
    if(holds>0)spread(group,center,front,t);
   }
   if(c.app.cfg.siege)siege.plan(group,p,center,front,t);
   if(siege.on(t))concert.end(t+10);
   if(c.app.cfg.concert)concert.plan(group,p,center,front,t);
   relay.select(group,p,center,front,habits,t);
   pincer.plan(group,c,p,center,front,habits,t);
   choose(group,p,center,front,t);
   pincer.coordinate(this,p,t);
  }
  void choose(List<Companion> group,Player p,Location center,Vector front,long t){
   if(checked==t)return;
   checked=t;
   if(t>=assistUntil) {
    helper=Counterplay.helper(group,p,center,t);
    assistUntil=t+(helper==null?3:9);
   }
   if(group.size()<4){chosen=null;until=0;return;}
   if(t<until){
    if(chosen==null)return;
    for(var m:group)if(chosen.equals(m.wolf.getUniqueId()))return;
   }
   chosen=null;until=t+12;
   double best=-1e9;
   for(var m:group){
    Location a=m.wolf.getLocation();
    State s=state(m);
    if(s.avoiding||m.wolf.isInWater()||!m.canFight()||s.enemy(p.getUniqueId()).rushUntil>t)continue;
    Vector v=a.toVector().subtract(center.toVector()).setY(0);
    double gap=v.length();
    if(gap<3||gap>12)continue;
    v.normalize();
    double dot=v.dot(front);
    // A wolf already behind the target should take the opening.
    if(dot<-.35)continue;
    double cross=front.clone().crossProduct(v).getY();
    double value=3*Math.abs(cross)-Math.abs(gap-6)*.45+m.wolf.getHealth()/m.maxHP()+KitTactics.flank(m,t);
    if(value>best){
     best=value;chosen=m.wolf.getUniqueId();side=cross>=0?1:-1;until=t+42;
    }
   }
  }
 }
 static boolean path(Companion c,State s,Pathfinder pf,Location goal,Location hazard,Location enemy,double spacing){
  if(!c.app.reservePath())return false;
  var r=hazard==null?NavRange.find(c,pf,goal):pf.findPath(goal);
  if(!Routes.usable(c,r,goal,true))return false;
  for(Location a:PathNodes.steps(c,r)){
   if(hazard!=null&&PvpTactics.nearAvoid(a,hazard))return false;
   if(c.wolf.getTarget() instanceof Player target && !Stride.inside(c,target,a))return false;
   if(spacing>0&&a.distanceSquared(enemy)<spacing*spacing)return false;
  }
  if(!pf.moveTo(r,Pace.WALK))return false;
  s.goal=goal;s.failed=0;s.controlling=true;s.validateAt=c.app.time+3;return true;
 }
 static void hold(State s,Pathfinder pf){
  if(pf.hasPath())pf.stopPathfinding();
  s.goal=null;s.controlling=true;
 }
 static boolean combat(Companion c,Player p,Location here,Pathfinder pf,long t,Location hazard){
  if(!c.canFight()||c.kite!=null)return false;
  State s=state(c);
  Player previous=s.blast.routing;
  s.blast.routing=c.sitHome==null?null:p;
  try{return planCombat(c,s,p,here,pf,t,hazard);}
  finally{s.blast.routing=previous;}
 }
 static boolean protectOwner(Companion c,History h,Player owner,Location center,Campaign.Move move,long t){
  return owner!=null&&c.sitHome==null&&owner.getWorld()==center.getWorld()
    &&owner.getLocation().distanceSquared(center)<(move==Campaign.Move.SCREEN?25:12.25)
    &&(owner.getHealth()<=8||t-h.ownerHit<=30||move==Campaign.Move.SCREEN);
 }
 /** The owner is being hit, or swims with the enemy next to them. There nobody gets away, and the bank is no place to wait. */
 private static boolean beset(Companion c,History h,Player owner,Location center,long t){
  if(owner==null || c.sitHome!=null || owner.isDead() || owner.getWorld()!=center.getWorld())return false;
  double gap=owner.getLocation().distanceSquared(center);
  return t-h.ownerHit<=100 && gap<=36 || Puddle.deep(owner) && gap<=64;
 }
 private static boolean planCombat(Companion c,State s,Player p,Location here,Pathfinder pf,long t,Location hazard){
  Wolf w=c.wolf;UUID id=p.getUniqueId();History h=s.enemy(id);
  if(!id.equals(s.foe)||t-s.last>20)s.reset(id,t,w.getEntityId());
  s.last=t;
  Location center=p.getLocation();
  double d=here.distance(center),reach=PvpManeuvers.reach(p);
  boolean wet=p.isInWater()||ShoreApproach.water(center);
  // A puddle is ground: the rules for banks and swimmers do not hold there, those for land do. Only the joint
  // rush of Shoal stays, because it also works for wolves that are slow.
  boolean ford=d<=16 && Puddle.ground(c,p,here,center);
  if(ford){
   if(wet || w.isInWater() || t>=c.wadeUntil)c.wadeUntil=t+40;
   wet=false;
  }else c.wadeUntil=-1;
  boolean bow=PursuitPolicy.ranged(p,c);
  double bite=Tactics.meleeReach(w,p);
  Vector front=center.getDirection().setY(0);
  if(front.lengthSquared()<1e-6)front.setX(1);
  front.normalize();
  Vector radial=here.toVector().subtract(center.toVector()).setY(0);
  if(radial.lengthSquared()<1e-6)radial=front.clone();
  radial.normalize();
  double dot=front.dot(radial);
  boolean visible=d<=14&&w.hasLineOfSight(p);
  s.duel.observe(center,t,visible);
  Role role=role(p,c.ownerId);
  if((visible || wet && d<=24 && w.hasLineOfSight(p)) && c.grudge.foes.contains(id) &&
      !w.isAlliedTo(p)){
   Player witness=c.owner();
   if(witness==null || witness.canSee(p) && !witness.isAlliedTo(p))
    role.habits.observe(p,center,front,wet,t);
  }
  if(d<=14 || wet && d<=24)role.plan(c,p,center,front,t);
  if(d<=24 && !wet && c.app.cfg.doorway)role.door.plan(c,p,center,role.drift,role.clash,t);
  Player owner=c.owner();
  Campaign.Move move=owner==null||c.sitHome!=null?Campaign.Move.NEUTRAL:Campaign.move(owner,t);
  if(move!=s.intent){s.intent=move;s.next=0;}
  boolean urgent=protectOwner(c,h,owner,center,move,t);
  // Record immersion before an exit can consume the entire decision.
  if(w.isInWater()) {
   if(t-s.wetLast>5)s.wetSince=t;
   s.wetLast=t;
  }
  if(hazard==null && !urgent && DropRim.guard(c,s,p,here,center,pf,t))return true;
  if(!urgent && hazard==null && s.falling!=null && s.falling.move(c,s,p,here,pf,t))return s.motive.set(Motive.Why.DODGE,t);
  if(!urgent && hazard==null && s.crack.move(c,s,p,here,t))return s.motive.set(Motive.Why.STEP,t);
  if(!urgent && hazard==null && s.wayDown.proceed(c,s,p,here,pf,t))return s.motive.set(Motive.Why.WAY_DOWN,t);
  if(hazard==null && visible && !bow && DropRim.shift(c,s,p,here,center,pf,t))return true;
  boolean atOwner=c.sitHome!=null && owner!=null && !owner.isDead() && owner.getWorld()==center.getWorld()
    && owner.getLocation().distanceSquared(center)<16 && (t-h.ownerHit<40 || owner.getHealth()<=8);
  if(hazard==null && PackCover.screen(c,s,p,owner,here,pf,t))return true;
  if(!urgent && !atOwner && hazard==null && !bow && visible && d>bite && role.line.waitForReturn(c,s,role,p,here,center,pf,t,d,bite))
   return s.motive.set(Motive.Why.HOT_LINE,t);
  boolean stand=Spill.standFast(c,role,p,owner,center,t);
  if(!urgent && hazard==null && bow && role.tower.hide(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.COVER,t);
  if(!urgent && !stand && hazard==null && !bow && visible && s.handoff.leave(c,s,role,p,here,center,pf,t,d,bite))return true;
  if(!urgent && hazard==null && !bow && visible && d>bite && s.lower.advance(c,s,role,p,here,center,pf,t,d,bite))return true;
  if(!urgent && hazard==null && !bow && visible && d>bite && !stand && s.spill.move(c,s,role,p,here,center,pf,t,d,bite))
   return s.motive.set(s.spill.motive(),t);
  if(!urgent && hazard==null && !bow && d<14 && Rally.trained(c)){
   if(s.rally==null)s.rally=new Rally();
   if(s.rally.move(c,s,p,here,center,pf,t,bite,dot))return s.motive.set(Motive.Why.JOIN,t);
  }
  if(!urgent && hazard==null && !bow && c.app.cfg.siege && !w.getScoreboardTags().contains(RushTrial.TAG)
      && role.siege.move(c,s,p,here,center,pf,t))return s.motive.set(role.siege.motive(w.getUniqueId()),t);
  if(!urgent && hazard==null && !wet && !bow && c.app.cfg.doorway && role.door.move(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.DOOR,t);
  if(hazard==null && !wet && !bow && s.vault.move(c,s,p,here,center,pf,t,d,bite,dot,visible,WayDown.beaten(s,h,t)))return s.motive.set(Motive.Why.VAULT,t);
  if(!urgent && hazard==null && !wet && d<9 && NarrowLane.guardBar(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.STEP,t);
  if(!urgent && hazard==null && visible && !wet && d<=9 && RushTrial.active(c) &&
      s.rushTrial.move(c,s,p,here,center,pf,t,bite))return s.motive.set(Motive.Why.RUSH,t);
  if(!urgent && hazard==null && d>bite && role.split.leave(c,s,p,here,t))return s.motive.set(Motive.Why.STEP,t);
  if(!urgent && hazard==null && d>bite && s.crossing.avoid(c,s,p,here,center,t))return s.motive.set(Motive.Why.HAZARD,t);
  if(wet && hazard==null && d>bite && (beset(c,h,owner,center,t) ? d<=SwimChase.RANGE : LastStand.finish(c,p) && d<=Shoal.RANGE) && w.hasLineOfSight(p)) {
   s.swimmer.dare(t);
   if(s.swimmer.pursue(c,s,p,here,center,front,pf,t,bite,true))return s.motive.set(Motive.Why.SWIM,t);
  }
  boolean spares=!urgent && !bow && c.app.cfg.siege && role.siege.spares(t);
  if(spares && hazard==null && d>bite && Puddle.deep(w) && s.surf.leave(c,s,p,here,pf,null,bite))return s.motive.set(Motive.Why.SIEGE,t);
  if(!urgent && !bow && !spares && hazard==null && visible && (wet || ford && ShoreApproach.water(center)) &&
      role.shoal.close(c,s,h,p,here,center,front,pf,t,d,bite,dot))return s.motive.set(Motive.Why.SHOAL,t);
  if(!urgent && !bow && hazard==null && !wet && c.app.cfg.cornerLeap && Breakout.leap(c,s,h,p,here,center,t)){hold(s,pf);return s.motive.set(Motive.Why.LEAP,t);}
  if(!urgent && !bow && hazard==null && !wet && c.app.cfg.breakStalemate && !RushTrial.active(c) &&
      s.stalemate.move(c,s,h,role,p,here,center,pf,bite,d,t))return s.motive.set(Motive.Why.STALEMATE,t);
  // Reserves must not lock a door, cut across a retreat or hold a quiet
  // formation forever. Keep Doorway, Siege and Stalemate ahead of them.
  if(!urgent && hazard==null && !bow && !wet && c.app.cfg.concert && role.rotation.move(c,s,role,p,here,center,pf,t,d,bite))return true;
  if(!urgent && !bow && hazard==null && (visible || WallExit.recent(h,t)) &&
      s.wallExit.move(c,s,h,p,here,center,pf,t,visible && dot>.62 && d>bite+.22 && (!wet || w.isInWater())))return s.motive.set(Motive.Why.WALL_EXIT,t);
  if(!urgent && hazard==null && d<=24 && (visible || WallExit.recent(h,t) || w.hasLineOfSight(p)) &&
      s.wayDown.move(c,s,h,p,here,center,pf,t,visible || w.hasLineOfSight(p),bow))return s.motive.set(Motive.Why.WAY_DOWN,t);
  if(!urgent && !bow && hazard==null && visible && !ford &&
      role.shore.hold(c,s,h,p,here,center,radial,pf,t,d,bite))return s.motive.set(Motive.Why.SHORE_WAIT,t);
  if(!urgent && hazard==null && (d>bite || c.nextAttack>t) && c.app.hazards.carts.circle(c,s,p,here,center,t))return s.motive.set(Motive.Why.HAZARD,t);
  if(!urgent && !wet && visible && hazard==null && role.split.rejoined(c,s,p,here,center,d,bite,t))return s.motive.set(Motive.Why.JOIN,t);
  if(!urgent && !wet && bow && visible && hazard==null && d>bite+.35 && d<=12 &&
      s.bankArcher.move(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.BANK,t);
  if(!urgent && !wet && hazard==null && bow && role.lane.seekCover(here,center,t)
      && PvpTactics.holdingRanged(p) && w.isOnGround() && !w.isInWater() && !w.isInLava()
      && !c.motion.airborne() && !c.diving.active && !c.emergencyRescue && !c.ownerSneaking()
      && !c.restricted && !c.transferring && !w.isLeashed() && !w.isSitting() && !w.isInsideVehicle()
      && w.getPassengers().isEmpty() && w.getFireTicks()<=0 && w.isAware() && w.hasAI()
      && c.intercept==null && c.app.time>=c.recallUntil && PursuitPolicy.chasing(c,p)
      && RangedThreat.cover(c,p,here,pf,t,null,true)){
   s.controlling=s.avoiding=true;s.flank=false;s.next=0;s.goal=null;
   return s.motive.set(Motive.Why.COVER,t);
  }
  if(!wet && !bow && hazard==null && c.app.cfg.ward && !RushTrial.active(c) && s.ward.move(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.WARD,t);
  if(!wet && !urgent && hazard==null && c.app.cfg.cling && !RushTrial.active(c) &&
      (s.cling.move(c,s,p,here,center,pf,t) && s.motive.set(Motive.Why.CLING,t) ||
       c.app.cfg.juke && s.juke.move(c,s,p,here,center,pf,t) && s.motive.set(Motive.Why.JUKE,t) ||
       s.relief.move(c,s,role,p,here,center,pf,bite,t) && s.motive.set(Motive.Why.RELIEF,t)))return true;
  if(!wet && !urgent && !bow && hazard==null && c.app.cfg.shortcuts && s.shortcut.move(c,s,p,here,center,pf,bite,d,t))return s.motive.set(Motive.Why.SHORTCUT,t);
  if(!wet && !urgent && !bow && hazard==null && c.app.cfg.edgeKnockback && !RushTrial.active(c) &&
      s.verge.move(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.VERGE,t);
  if(!wet && WeakGround.leave(c,here)){hold(s,pf);s.next=0;s.daring=t;return s.motive.set(Motive.Why.STEP,t);}
  if(!wet && !urgent && hazard==null && c.app.cfg.concert && !w.getScoreboardTags().contains(RushTrial.TAG)
      && role.concert.move(c,s,p,here,center,pf,t))return s.motive.set(role.concert.motive(w.getUniqueId(),t),t);
  if(!wet && !urgent && !bow && hazard==null && c.app.cfg.cling && !RushTrial.active(c) &&
      s.cling.join(c,s,p,here,center,pf,role.holds,t))return s.motive.set(Motive.Why.JOIN,t);
  if(!wet && !urgent && hazard==null && !w.isInWater() && c.app.cfg.foresight && role.ambush.active()
      && role.ambush.move(c,s,p,here,center,front,role.foresight,pf,t))return s.motive.set(role.ambush.hunts(w.getUniqueId())?Motive.Why.STALK:Motive.Why.DECOY,t);
  if(hazard==null && s.puddle.move(c,s,p,here,center,pf,bite,d,t<h.blockedUntil,t))return s.motive.set(Motive.Why.PUDDLE,t);
  if(!wet && !bow && !urgent && hazard==null && d>7 && d<=22 && !s.evasion.pressured(t) &&
          Bank.skirt(c,s,p,here,center,role,pf,t,d))return s.motive.set(Motive.Why.BANK,t);
  s.stride.cancelShore(c,s,pf);
  if(ford?Puddle.deep(w):w.isInWater()) {
   if(s.evasion.swim(c,s,p,here,pf,t,hazard))return s.motive.set(Motive.Why.DODGE,t);
   if(!urgent && hazard==null && h.disengage.move(c,s,p,here,pf,t,visible))return s.motive.set(Motive.Why.WITHDRAW,t);
  }else if(s.evasion.react(c,s,p,here,pf,t,hazard,visible&&!wet&&!urgent&&hazard==null?role.pincer:null,
          urgent ? null : h.disengage,visible))return s.motive.set(s.evasion.why,t);
  if(!wet && !urgent && hazard==null && d>bite && d<=14 && NarrowLane.backFromPost(c,s,p,here,pf,t))return s.motive.set(Motive.Why.NARROW,t);
  // Do not replace a checked upward step with a lateral goal in mid-jump.
  if(!wet && !urgent && hazard==null && d>bite && Routes.landing(c,s,pf,t))return s.motive.set(Motive.Why.STEP,t);
  // A short escape or lateral split must not run through a new opening.
  s.stride.cancelExchange(c,s,pf);
  if(!wet && (ford || !w.isInWater()))s.stride.cancelWade(c,s,pf);
  if(hazard==null && GuardDuty.untangle(c,p,here,center,d,bite)){
   s.stride.reset();s.goal=null;s.next=0;s.controlling=false;return s.motive.set(Motive.Why.FREE,t);
  }
  if(visible && !wet && !urgent && hazard==null && GuardDuty.loose(c,s,p,here,center,t,bite))return s.motive.set(Motive.Why.FREE,t);
  if(!urgent && hazard==null && (d>bite || !visible) && Enclosure.step(c)){
   s.stride.reset();s.goal=null;s.next=0;s.controlling=true;return s.motive.set(Motive.Why.FREE,t);
  }
  if(!urgent && hazard==null && d>bite &&
      s.brink.step(c,p,here,t,visible && !wet && !p.isBlocking() && Math.abs(center.getY()-here.getY())<1.1)){
   s.stride.reset();s.goal=null;s.next=0;s.controlling=true;s.avoiding=false;s.flank=false;return s.motive.set(Motive.Why.STEP,t);
  }
  if(wet && !urgent && visible && hazard==null && d<=10 &&
      (s.drying.move(c,s,p,here,center,radial,d,dot,pf,t) ||
       Bank.defended(c,s,p,here,center,radial,dot,role,pf,t,bite)))return s.motive.set(Motive.Why.BANK,t);
  if(!urgent && hazard==null && wet && visible && d>reach+.5 && dot>.75 && w.isInWater() &&
      s.gear.depth==0 && h.direct>=s.wetSince && h.ownBite<h.direct && s.surf.finishing(s,here,t) &&
      BiteWindow.armed(c,s,p,here,t) && s.surf.leave(c,s,p,here,pf,null,bite))return s.motive.set(Motive.Why.BANK,t);
  if((s.gear.depth>0 || hazard==null && s.swimmer.dares(c,s,p,here,center,t,bite,wet)) && hazard==null && (visible || wet && d<=SwimChase.RANGE && w.hasLineOfSight(p)) &&
      s.swimmer.pursue(c,s,p,here,center,front,pf,t,bite,wet))return s.motive.set(Motive.Why.SWIM,t);
  if(!urgent && hazard==null && d>reach+.35 && s.surf.ashore(c,s,p,here,t))return s.motive.set(Motive.Why.BANK,t);
  // Before the finer walks below. They stop and start, and never close on someone who keeps running.
  if(visible && !wet && !urgent && hazard==null && !(ShoreApproach.near(c,center) && h.tactics.bait(wet,t,d,reach,urgent)) &&
      NarrowLane.runDown(c,s,p,here,center,pf,dot*d,bite,t))return s.motive.set(Motive.Why.RUN_DOWN,t);
  if(!wet && !urgent && hazard==null &&
      s.survey.move(c,s,p,here,center,role,t,bite,visible))return s.motive.set(Motive.Why.DETOUR,t);
  if(!wet && !urgent && hazard==null && !bow &&
      s.waypoint.move(c,s,p,here,center,pf,t))return s.motive.set(Motive.Why.DETOUR,t);
  s.stride.cancelWaypoint(c,s,pf);
  if(!wet && !urgent && hazard==null &&
      s.perch.move(c,s,p,here,center,radial,role,pf,t,visible))return s.motive.set(Motive.Why.PERCH,t);
  s.stride.cancelPerch(c,s,pf);
  boolean lure=h.tactics.bait(wet,t,d,reach,urgent);
  boolean shore=wet||ShoreApproach.near(c,center);
  if(wet||(ford?Puddle.deep(w):w.isInWater())||shore&&lure) {
   if(Bank.move(c,s,h,p,here,center,front,radial,role,pf,hazard,urgent,lure,bite))return s.motive.set(Motive.Why.BANK,t);
   if(w.isInWater())return false;
  }
  boolean avoid=wet||lure&&shore||t<h.blockedUntil;
  if(!avoid&&d>14){
   s.flank=false;s.controlling=false;s.goal=null;s.next=0;
   return false;
  }
  boolean shield=visible&&p.isBlocking()&&dot>-.08&&d<=reach+1.5;
  if(shield!=s.duel.shield){s.next=0;s.stride.reset();s.duel.shield=shield;}
  // Contact, interception and fine steering all follow the original strike check.
  if(!wet && !urgent && hazard==null && d>reach+2.5 && Passage.waiting(c,here,center))return s.motive.set(Motive.Why.NARROW,t);
  if(!wet&&(d>bite||!visible)&&hazard==null&&s.precision.move(c,here,center,Pace.WALK)){
   h.fails=0;h.blockedUntil=0;s.controlling=true;s.next=0;s.goal=null;return s.motive.set(Motive.Why.STEP,t);
  }
  if(!wet && d<=12 && (d>bite || !visible) &&
      Ledge.move(c,s,p,here,center,front,radial,role,pf,hazard))return s.motive.set(Motive.Why.STEP,t);
  if(!wet && d<=14 && !urgent && Hunt.join(c,s,h,p,here,center,role,pf,hazard))return s.motive.set(Motive.Why.HUNT,t);
  if(!wet && visible && (d<=bite || !avoid || d<=reach+.5) &&
      Hunt.move(c,s,h,p,here,center,front,role,pf,hazard,urgent,bite))return s.motive.set(Motive.Why.HUNT,t);
  if(!wet && !urgent && !avoid && hazard==null && visible && d>bite && s.blast.approach(c,s,p,here,center,bite))return s.motive.set(Motive.Why.BLAST,t);
  if(d<=bite&&!wet&&!shield&&(visible||w.hasLineOfSight(p))){
   s.flank=false;s.avoiding=false;s.next=0;
   hold(s,pf);return s.motive.set(Motive.Why.BITE,t);
  }
  if(shore && !wet && !avoid && !bow && !shield && !urgent && hazard==null && visible && d>bite &&
      s.survey.window.bridge(c,s,p,here,center,pf,t,bite))return s.motive.set(Motive.Why.STEP,t);
  boolean focused=s.evasion.pressured(t);
  if(s.goal!=null&&s.controlling&&(s.goal.getWorld()!=here.getWorld()||Traversal.pad(c,s.goal)==null||
          ShoreApproach.near(c,s.goal)||PvpTactics.nearAvoid(s.goal,hazard)||!Routes.continuePath(c,s,pf,t,hazard))){
   if(pf.hasPath())pf.stopPathfinding();
   s.next=0;s.goal=null;s.controlling=false;
  }
  if(avoid!=s.avoiding||s.flank&&dot<-.4)s.next=0;
  if(t<s.next&&(!s.controlling||s.goal==null||pf.hasPath())){s.motive.keep(t);return s.controlling;}
  // In open ground, move first. Spread the redundant centre probes across
  // subsequent ticks. A blocked sight line or a bank still gets an early check.
  if(t==s.started&&visible&&!ShoreApproach.near(c,center)&&h.fails==0&&t>=h.check)
   h.check=t+5+Math.floorMod(w.getEntityId(),9);
  // No budget is a scheduling event, not a route failure. Try in the
  // next tick without abandoning an already usable path or spinning up fallback goals.
  if(c.app.paths>=c.app.cfg.pathBudget){
   s.next=t+1;
   if(avoid&&!s.avoiding)hold(s,pf);
   s.motive.keep(t);return true;
  }
  s.next=t+6+s.random.nextInt(5);
  // A wolf in the air after a hit has no route. That says nothing about the way.
  if(t>=h.check&&d>2&&w.isOnGround()&&c.app.paths+1<c.app.cfg.pathBudget&&c.app.reservePath()){
   h.check=t+15;var route=c.far.insist(c,NavRange.find(c,pf,center),center);
   if(route==null||!route.canReachFinalPoint()||!PvpManeuvers.dry(route,c)){
    if(++h.fails>=2)h.blockedUntil=t+45;
   }else{h.fails=0;h.blockedUntil=0;}
   avoid=wet||lure&&shore||t<h.blockedUntil;
  }
  s.avoiding=avoid;
  role.plan(c,p,center,front,t);
  int n=role.positions.size();
  Vitals condition=Vitals.of(c);
  double caution=Math.max(h.caution(t),condition.exposure);
  int patience=70+Math.floorMod(w.getEntityId()*17,39)-(h.recent(t)>=2?14:0);
  if(!avoid&&t-Math.max(s.started,Math.max(h.ownBite,h.success-25))>patience)h.rushUntil=t+42+s.random.nextInt(30);
  boolean helper=w.getUniqueId().equals(role.helper)&&!focused;
  boolean opening=visible&&(h.tactics.opening(p,t)||role.habits.miss(t))&&!p.isBlocking()&&condition.exposure<.74;
  boolean press=helper||opening||move==Campaign.Move.ADVANCE||role.holds>0&&!role.full(t);
  boolean skirt=shield&&!avoid&&!urgent;
  boolean direct=urgent||press||skirt||n<3||t<h.rushUntil||dot<-.35||d<2.65||t<s.approachUntil;
  boolean sword=h.tactics.wide(p,t);
  s.flank=!avoid&&!direct&&n>=4&&w.getUniqueId().equals(role.chosen);
  if(t>=s.arcUntil){
   s.arcUntil=t+22+s.random.nextInt(16);
   s.arcDistance=1.5+s.random.nextDouble()*(3-caution)+caution;
   if(s.random.nextDouble()<.23)s.side=-s.side;
  }
  double cross=front.clone().crossProduct(radial).getY();
  int turn=Math.abs(cross)>.24?(cross>0?1:-1):s.side;
  double r,angle=0,clearance=0;
  if(avoid){
   r=bow?14:reach+4;
   if(d>=r-.6){
    if(wet && !bow && !urgent && hazard==null &&
       GuardDuty.rejoinBank(c,s,h,p,here,center,role,t,d,reach))return s.motive.set(Motive.Why.BANK,t);
    hold(s,pf);if(!bow)w.lookAt(p,30,25);return s.motive.set(Motive.Why.KEEP_OFF,t);
   }
   r=Math.min(r,d+4);
  }else if(skirt){
   // Move toward the nearer edge. Don't take a wide lap around the player.
   r=Math.clamp(d-.65,1.28,1.95);angle=turn*Duel.turn(dot);
  }else if(press&&!urgent&&dot>-.35){
   // A clean opening is shorter than a full orbit. Enter from the nearer shoulder.
   r=d>reach+2?Math.max(1.25,d-4.5):1.02;
   angle=turn*(helper?.68:.23);
  }else if(s.flank){
   r=reach+4.7;angle=role.side*.79;clearance=Math.min(d-.85,reach+1.3);
  }else if(!direct&&d<reach+5.5){
   boolean pressed=focused||t-h.hurtAt<24;
   if(!pressed&&s.random.nextDouble()<.32*(1-.6*caution)){
    s.approachUntil=t+13;r=1.1;angle=turn*.48;
   }else{
    r=reach+s.arcDistance;angle=turn*(.38+s.random.nextDouble()*.33);
   }
  }else{
   r=d>reach+2?Math.max(1.2,d-4):1.05;
   angle=n>1&&dot>-.35?turn*(d>reach+2?.26:1.12):0;
   if(direct&&dot<-.35)s.approachUntil=Math.max(s.approachUntil,t+10);
  }
  Motive.Why plain=avoid?Motive.Why.KEEP_OFF:urgent?Motive.Why.SCREEN:skirt?Motive.Why.SHIELD:s.flank?Motive.Why.FLANK:
    press?Motive.Why.PRESS:!direct&&d<reach+5.5&&t>=s.approachUntil?Motive.Why.ORBIT:Motive.Why.APPROACH;
  // Prefer less crowded destinations. Never wait for a perfect slot.
  Location best=null,second=null;double firstCost=Double.MAX_VALUE,secondCost=Double.MAX_VALUE;
  double space=sword?2.48:1.25;
  Vector lead=!avoid&&!urgent&&!shield&&direct&&!focused?s.duel.lead(radial,d):null;
  double homeLimit=c.sitHome==null?0:PvpManeuvers.limit(c,p);

  for(double offset:new double[]{0,s.side*.55,-s.side*.55,s.side*1.08,-s.side*1.08}){
   Vector route=radial.clone().rotateAroundY(angle+offset);
   Location goal=center.clone().add(route.clone().multiply(r));
   // Keep the unmodified alternatives in case the predicted step is unsafe.
   if(lead!=null&&offset==0)goal.add(lead);
   goal.setY(here.getY());
   for(int y:new int[]{0,1,-1,-2}){
    Location a=Traversal.pad(c,goal.clone().add(0,y,0));
    if(a==null)continue;
    if(c.sitHome!=null&&!PvpManeuvers.within(a,c.sitHome,homeLimit*homeLimit))continue;
    if(ShoreApproach.near(c,a)||hazard!=null&&PvpTactics.nearAvoid(a,hazard))continue;
    double cost=Math.abs(offset)+.2*Math.abs(y)+h.tactics.trapCost(a,t);
    cost+=Routes.terrain(condition,a,a.getY()-here.getY(),Routes.eta(condition,a.distance(here)));
    if(bow&&d>reach&&Traversal.sheltered(a))cost-=.85+condition.exposure*.4;
    if(move==Campaign.Move.SCREEN&&urgent)cost+=.25*a.distance(owner.getLocation());
    if(skirt)cost+=1.5*Math.max(0,route.dot(front));
    for(Role.Member other:role.positions)if(!other.id().equals(w.getUniqueId())){
     double gap=a.distance(other.at());
     State member=data.get(c.app.pets.get(other.id()));
     Location booked=member==null?null:member.goal;
     if(booked!=null&&booked.getWorld()==a.getWorld()&&t-member.last<10)gap=Math.min(gap,a.distance(booked));
     cost+=Math.max(0,space-gap)*(sword?1.5:.72);
    }
    if(cost<firstCost){second=best;secondCost=firstCost;best=a;firstCost=cost;}
    else if(cost<secondCost){second=a;secondCost=cost;}
    break;
   }
  }
  if(best!=null&&s.controlling&&s.goal!=null&&s.goal.getWorld()==best.getWorld()&&s.goal.distanceSquared(best)<(skirt?.25:1.44)&&pf.hasPath()&&Traversal.pad(c,s.goal)!=null
    &&!ShoreApproach.near(c,s.goal)&&(hazard==null||!PvpTactics.nearAvoid(s.goal,hazard)))return s.motive.set(plain,t);
  if(best!=null&&path(c,s,pf,best,hazard,center,clearance)||second!=null&&path(c,s,pf,second,hazard,center,clearance))return s.motive.set(plain,t);
  if(s.failed==0)s.failed=t;
  s.next=t+3;
  // Every place on a narrow way over water is near water. With a dry way to
  // the enemy the ordinary chase goes on instead of waiting for a better one.
  boolean causeway=h.fails==0&&NarrowLane.unsafe(c,center);
  if(avoid||ShoreApproach.near(c,center)&&!causeway){hold(s,pf);return s.motive.set(Motive.Why.SHORE_WAIT,t);}
  if(t-s.failed>12){s.approachUntil=t+18;s.flank=false;}
  s.goal=null;s.controlling=false;return false;
 }
 @EventHandler(priority=EventPriority.MONITOR,ignoreCancelled=true)
 public void landed(EntityDamageByEntityEvent e){
  if(e.isCancelled()||e.getFinalDamage()<=0)return;
  Entity source=e.getDamager();
  if(source instanceof Projectile q&&q.getShooter() instanceof Player shooter)source=shooter;
  if(source instanceof Player p&&e.getEntity() instanceof Wolf w){
   for(var entry:data.entrySet())if(entry.getKey().wolf==w){
    Companion c=entry.getKey();
    if(c.ownerId.equals(p.getUniqueId())||w.isAlliedTo(p))return;
    GuardLog.met(c,p,GuardLog.Kind.FOUGHT);
    History h=entry.getValue().enemy(p.getUniqueId());
    if(c.grudge.foes.contains(p.getUniqueId()) && switch(e.getCause()){
     // Eight blocks away from an archer is no safer than in front of it.
     case ENTITY_ATTACK,ENTITY_SWEEP_ATTACK -> true;
     default -> false;
    }){
     h.disengage.hit(c.app.time,p.getLocation());
      var group=role(p,c.ownerId);
      group.lane.struck(w.getLocation(),c.app.time);
      if(w.isInWater() || p.isInWater())group.exchange.hit(c.app.time);
      if(p.isInWater() && (w.isInWater() || ShoreApproach.near(w.getLocation()))){
       group.lipThreat=p.getLocation();
       group.lipThreatUntil=c.app.time+36;
      }
    }
    if(e.getCause()==EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK && c.app.cfg.sweepSpacing && c.grudge.foes.contains(p.getUniqueId()))
     role(p,c.ownerId).berth.cut(e.getDamage(),c.app.time);
    if(e.getCause()==EntityDamageEvent.DamageCause.PROJECTILE){
     c.reflex.struck(c.app.time);
     if(e.getDamager() instanceof org.bukkit.entity.AbstractArrow && c.grudge.foes.contains(p.getUniqueId()))
      role(p,c.ownerId).lane.arrow(p.getLocation(),w.getLocation(),c.app.time);
    }
    if(e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK && c.grudge.foes.contains(p.getUniqueId())) {
     role(p,c.ownerId).habits.hurt(w.getUniqueId(),c.app.time);
     role(p,c.ownerId).shore.struck(p,w,c.app.time);
     role(p,c.ownerId).shoal.struck(c.app.time);
     if(!p.isInWater() && c.app.time-entry.getValue().wetLast<=20)role(p,c.ownerId).wading.struck(c.app.time);
     // Out of a puddle the wolf jumps, see Puddle.hop.
     if(h.ownBite<=h.direct && WayDown.notch(w.getLocation()) && !Puddle.at(c,w.getLocation()))Counterplay.pit(c,p,w.getLocation(),c.app.time);
     role(p,c.ownerId).ambush.hurt(w.getUniqueId(),c.app.time);
     role(p,c.ownerId).concert.hurt(w.getUniqueId(),c.app.time);
     role(p,c.ownerId).concert.swing(c.app.time);
     if(c.app.time-h.direct<=18 && c.app.time>h.direct)Pincer.alert(c,p);
     h.direct=c.app.time;
     entry.getValue().survey.strike(p,w.getLocation(),c.app.time,h.ownBite);
    }
    if(c.grudge.foes.contains(p.getUniqueId()))role(p,c.ownerId).siege.toll.hurt(e.getFinalDamage(),c.app.time);
    h.hurt=Math.max(e.getFinalDamage(),h.caution(c.app.time)*6);h.hurtAt=c.app.time;return;
   }
  }
  if(source instanceof Wolf w&&e.getEntity() instanceof Player p){
   for(var entry:data.entrySet())if(entry.getKey().wolf==w){
    Companion c=entry.getKey();
    History h=entry.getValue().enemy(p.getUniqueId());
    GuardLog.met(c,p,GuardLog.Kind.BITTEN);
    if(e.getCause()==EntityDamageEvent.DamageCause.ENTITY_ATTACK){
     h.disengage.bite(c.app.time);
     role(p,c.ownerId).siege.toll.bite(e.getFinalDamage(),c.app.time);
     role(p,c.ownerId).lane.bite(c.app.time);
     role(p,c.ownerId).exchange.bite(c.app.time);
     role(p,c.ownerId).concert.bite(w.getUniqueId(),c.app.time);
     role(p,c.ownerId).shore.bite(c.app.time);
     role(p,c.ownerId).shoal.bite(c.app.time);
     if(c.app.cfg.foresight)role(p,c.ownerId).ambush.bite(w.getUniqueId(),w.getLocation(),p.getLocation(),c.app.time);
    }
    h.ownBite=c.app.time;h.chain=0;
    for(Companion m:c.app.pets.values())if(m.ownerId.equals(c.ownerId)&&m.wolf.getTarget()==p)state(m).enemy(p.getUniqueId()).success=c.app.time;
    return;
   }
  }
 }
}
