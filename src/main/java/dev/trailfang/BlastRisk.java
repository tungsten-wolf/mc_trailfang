package dev.trailfang;

import java.util.*;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.entity.*;
import org.bukkit.entity.minecart.ExplosiveMinecart;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/**
 * Compare the two impacts of the SAME blast. Never mutate a cached hazard list,
 * claim an enemy or change damage. Only a visible sentry opponent can qualify.
 */
final class BlastRisk {
    // The projected zone is a value record, not a live entity. Preserve the real
    // power instead of treating the avoidance radius as the explosion diameter.
    // Two worlds can project identical zones. Only the specific instance
    // produced from a known explosive may qualify for this exception.
    private record Source(Vector center,double power,boolean anchor) {}
    private static final Map<Hazards.Zone,Source> sources=new com.google.common.collect.MapMaker().weakKeys().makeMap();
    static Hazards.Zone source(Hazards.Zone z,Entity entity) {
        if(z==null || z.kind()!=Hazards.Kind.TNT)return z;
        double power;
        if(entity instanceof EnderCrystal)power=6;
        else if(entity instanceof TNTPrimed t)power=t.getYield();
        else if(entity instanceof ExplosiveMinecart cart) {
            // Allow for the speed-dependent spread of a moving cart.
            power=cart.getYield()+Math.min(5,cart.getVelocity().setY(0).length())*cart.getExplosionSpeedFactor();
        } else return z;
        if(power>0 && power<=12 && Double.isFinite(power)) {
            sources.put(z,new Source(z.from().clone().add(z.travel()),power,false));
        }
        return z;
    }

    static double raw(double power,double distance,double exposure) {
        if(!(power>0) || distance>2*power)return 0;
        double impact=(1-distance/(2*power))*exposure;
        return (impact*impact+impact)*7*power+1;
    }

    static double after(double amount,double armor,double toughness,int protection,int resistance,double shield) {
        double effective=Math.min(20,Math.max(armor*.20,armor-amount/(2+toughness/4)));
        return Math.max(0,amount*(1-effective/25)*(1-Math.clamp(resistance,0,5)*.2)*
                (1-Math.clamp(protection,0,20)/25.)-shield);
    }

    static boolean better(double enemy,double own,double hp,boolean coat) {
        return Double.isFinite(enemy) && Double.isFinite(own) && own>=0 &&
                enemy>own+1e-5 && hp>0 && (coat || own<hp);
    }

    private static double attr(LivingEntity e,Attribute a){
        var value=e.getAttribute(a);
        return value==null?0:value.getValue();
    }

    private static int protection(ItemStack item) {
        if(item==null || item.getType().isAir())return 0;
        int value=0;
        for(var enchant:item.getEnchantments().entrySet()) {
            var key=enchant.getKey().getKey();
            if(!key.getNamespace().equals("minecraft"))continue;
            int level=Math.clamp(enchant.getValue(),0,20);
            if(key.getKey().equals("blast_protection"))value+=2*level;
            else if(key.getKey().equals("protection"))value+=level;
        }
        return value;
    }

    private static final class Body {
        final double width,height,armor,toughness,absorption,hp;
        final int protection,resistance;
        final boolean coat;
        Body(LivingEntity actor) {
            width=actor.getWidth();height=actor.getHeight();
            armor=attr(actor,Attribute.ARMOR);toughness=attr(actor,Attribute.ARMOR_TOUGHNESS);
            absorption=actor.getAbsorptionAmount();hp=actor.getHealth();
            int gear=0,level=0;
            var equipment=actor.getEquipment();
            ItemStack body=null;
            if(equipment!=null) {
                if(actor instanceof Wolf) {
                    body=equipment.getItem(EquipmentSlot.BODY);
                    gear=protection(body);
                }else for(ItemStack part:equipment.getArmorContents())gear+=protection(part);
            }
            coat=body!=null && body.getType()==Material.WOLF_ARMOR;
            for(var effect:actor.getActivePotionEffects())
                if(effect.getType().getKey().getKey().equals("resistance"))level=Math.max(level,effect.getAmplifier()+1);
            resistance=level;protection=gear;
        }
        double impact(double raw) {
            // Count absorbed wolf-armour wear at its post-mitigation damage
            // value. An intact coat is not a licence to walk through every blast.
            return after(raw,armor,toughness,protection,resistance,absorption);
        }
        boolean ordinary(){return width>0 && width<=1.2 && height>0 && height<=2.1;}
    }

    // No ray should force a chunk load. Check the complete X/Z rectangle once.
    static boolean loaded(World world,Vector src,Location feet,double half) {
        int x0=Location.locToBlock(Math.min(src.getX(),feet.getX()-half))>>4;
        int x1=Location.locToBlock(Math.max(src.getX(),feet.getX()+half))>>4;
        int z0=Location.locToBlock(Math.min(src.getZ(),feet.getZ()-half))>>4;
        int z1=Location.locToBlock(Math.max(src.getZ(),feet.getZ()+half))>>4;
        if(x1-x0>3 || z1-z0>3)return false;
        for(int x=x0;x<=x1;x++)for(int z=z0;z<=z1;z++)if(!world.isChunkLoaded(x,z))return false;
        return true;
    }

    // Paper 26.4 ServerExplosion.getSeenPercent samples from the collision
    // box to the centre, ignoring liquids. A detonated anchor vacates its cell.
    static double exposed(Location feet,double width,double height,Vector src,boolean anchor) {
        World world=feet.getWorld();
        double dx=1/(2*width+1),dy=1/(2*height+1),offset=(1-Math.floor(1/dx)*dx)*.5;
        int seen=0,total=0;
        for(double x=0;x<=1;x+=dx)for(double y=0;y<=1;y+=dy)for(double z=0;z<=1;z+=dx) {
            Location point=feet.clone().add((x-.5)*width+offset,y*height,(z-.5)*width+offset);
            Vector ray=src.clone().subtract(point.toVector());
            total++;
            if(ray.lengthSquared()<1e-9){seen++;continue;}
            var result=world.rayTraceBlocks(point,ray,ray.length(),FluidCollisionMode.NEVER,true);
            if(result==null)seen++;
            else if(anchor && result.getHitBlock()!=null) {
                var hit=result.getHitBlock();
                if(hit.getX()==src.getBlockX() && hit.getY()==src.getBlockY() && hit.getZ()==src.getBlockZ())seen++;
            }
        }
        return (double)seen/total;
    }

    static double difficulty(double damage,org.bukkit.Difficulty difficulty) {
        return switch(difficulty){
            case PEACEFUL -> 0;
            case EASY -> Math.min(damage,damage*.5+1);
            case HARD -> damage*1.5;
            default -> damage;
        };
    }

    /** Owner damage estimate for a creeper. Sample three heights along the near
     * and far sides before committing a wolf. No world access across a chunk gap. */
    static double creeper(Player owner, Creeper bomb, double closing) {
        Location at = owner.getLocation(), src = bomb.getLocation();
        double power = bomb.getExplosionRadius() * (bomb.isPowered() ? 2.0 : 1.0);
        double distance = Math.max(0, at.distance(src) - closing);
        if (power <= 0 || distance > 2 * power || distance >= 12 || owner.isMarkedInvulnerable()
                || owner.getGameMode() == org.bukkit.GameMode.CREATIVE
                || owner.getGameMode() == org.bukkit.GameMode.SPECTATOR) return 0;
        Vector center = src.toVector().add(new Vector(0, .02, 0));
        World world = at.getWorld();
        double half = Math.min(owner.getWidth() * .45, .6);
        if (!loaded(world, center, at, half)) return 0;
        Vector side = new Vector(src.getZ() - at.getZ(), 0, at.getX() - src.getX());
        if (side.lengthSquared() > 1e-6) side.normalize().multiply(half);
        int visible = 0;
        for (int n = -1; n <= 1; n += 2) {
            Location edge = at.clone().add(side.clone().multiply(n));
            for (int i = 0; i < 3; i++) {
                Location point = edge.clone().add(0, owner.getHeight() * (.10 + i * .40), 0);
                Vector ray = center.clone().subtract(point.toVector());
                if (ray.lengthSquared() < 1e-9 || world.rayTraceBlocks(point, ray, ray.length(),
                        FluidCollisionMode.NEVER, true) == null) visible++;
            }
        }
        if (visible == 0) return 0;
        double hit = difficulty(raw(power, distance, visible / 6.0), world.getDifficulty());
        return new Body(owner).impact(hit);
    }

    // Per-wolf, one server tick only. Values contain no entity or world
    // reference. A changed target must not inherit the previous comparison.
    private long sampled=Long.MIN_VALUE;
    private UUID opponent;
    private Body guard;
    private View view;
    private int traces;
    // Worst observed difference in the current assessment. No target/AI state
    // is derived from the training observer. Do not retain a player or a world.
    long assessed=Long.MIN_VALUE;
    double attackerCost,guardCost;
    boolean advance;
    Vector origin;
    private List<Hazards.Zone> seen,decision;
    private double hereX,hereY,hereZ;
    private long seenTick=Long.MIN_VALUE;
    private boolean recorded;
    private void record(Vector src,double foe,double own,boolean allowed) {
        if(!recorded || advance && !allowed || advance==allowed && foe-own<attackerCost-guardCost) {
            origin=src;guardCost=own;attackerCost=foe;advance=allowed;
            recorded=true;assessed=sampled;
        }
    }
    Player routing; // set only for the duration of Pack.combat, restored in finally

    private boolean prepare(Companion c,Player p,Location here) {
        if(c.sitHome==null || c.sitHome.getWorld()!=here.getWorld() || c.transferring ||
                c.retreating || c.returningHome || c.restricted || c.kite!=null || c.intercept!=null ||
                c.diving.active || c.app.time<c.recallUntil || !c.free() || !c.wolf.isAdult() ||
                p==null || p.isMarkedInvulnerable() || !Evasion.threat(c,p,here) ||
                !CombatRules.pvpAllowed(here.getWorld()))return false;
        if(sampled!=c.app.time || !p.getUniqueId().equals(opponent)){
            sampled=c.app.time;opponent=p.getUniqueId();traces=0;recorded=false;assessed=Long.MIN_VALUE;
            guard=null;view=null;
            if(!Evasion.visible(c,p))return false;
            guard=new Body(c.wolf);
            Location at=p.getLocation();
            view=views.get(p);
            if(view==null || !view.matches(sampled,at,p.isBlocking())){
                view=new View(sampled,p,at);
                views.put(p,view);
            }
        }
        return guard!=null && guard.ordinary() && view.attacker.ordinary();
    }

    static boolean faces(Vector look,Vector toward) {
        return look.getX()*toward.getX()+look.getZ()*toward.getZ()>0;
    }

    // Share only what is common to the wolves: the same player's exposure
    // to the same blast in the same tick. No world or entity in these values.
    private static final Map<Player,View> views=new com.google.common.collect.MapMaker().weakKeys().makeMap();
    private static final int LIMIT=18;
    private static final class View {
        final long tick;
        final Body attacker;
        final UUID world;
        final Vector feet;
        final float yaw;
        final boolean shield;
        final Map<Source,Double> costs=new HashMap<>();
        View(long tick,Player p,Location at){
            this.tick=tick;attacker=new Body(p);shield=p.isBlocking();
            world=at.getWorld().getUID();feet=at.toVector();yaw=at.getYaw();
        }
        boolean matches(long t,Location at,boolean blocking){
            return tick==t && shield==blocking && yaw==at.getYaw() &&
                    world.equals(at.getWorld().getUID()) && feet.equals(at.toVector());
        }
        double enemy(Player p,Source blast){
            Double cached=costs.get(blast);
            if(cached!=null)return cached;
            if(costs.size()>=LIMIT)return Double.NaN;
            Location at=p.getLocation();
            Vector src=blast.center;
            double d=src.distance(feet),result=0;
            if(d<=blast.power*2 && !(shield && faces(at.getDirection(),src.clone().subtract(feet)))){
                if(!loaded(at.getWorld(),src,at,attacker.width*.5))return Double.NaN;
                double seen=exposed(at,attacker.width,attacker.height,src,blast.anchor);
                result=attacker.impact(difficulty(raw(blast.power,d,seen),at.getWorld().getDifficulty()));
            }
            costs.put(blast,result);
            return result;
        }
    }

    // Paper rounds grid nodes. A running wolf can coast beyond the selected
    // point. Keep braking room on the approach if it has no armour to absorb
    // a lethal hit. Never inflate the damage reported at its current feet.
    private boolean survivesStep(double power,double d,double exposure,boolean measure) {
        return measure || guard.coat || guard.impact(raw(power,Math.max(0,d-.65),exposure))<guard.hp;
    }

    private boolean preferable(Location at,Vector src,double power,double foe,boolean anchor,boolean measure) {
        if(!Double.isFinite(foe)) {
            // An incomplete group comparison must never report permission.
            if(measure){recorded=true;advance=false;assessed=Long.MIN_VALUE;}
            return false;
        }
        if(!measure && !(foe>0))return false;
        double d=src.distance(at.toVector());
        double exposure=1;
        double self=guard.impact(raw(power,d,exposure));
        // On route probes, full exposure is a conservative upper bound.
        // For the wolf itself compute the observed impact even if already safe.
        if(!measure && better(foe,self,guard.hp,guard.coat) && survivesStep(power,d,1,false))return true;
        if(!loaded(at.getWorld(),src,at,guard.width*.5))return false;
        double y=src.getY();
        // Rays from below to a crystal centred exactly on top of a solid
        // pedestal all meet that cube before reaching its upper face.
        if(!anchor && at.getY()+guard.height<y && y==src.getBlockY() &&
                src.getX()==src.getBlockX()+.5 && src.getZ()==src.getBlockZ()+.5 &&
                y>at.getWorld().getMinHeight() && y<at.getWorld().getMaxHeight() &&
                pedestal(at.getWorld().getBlockAt(src.getBlockX(),src.getBlockY()-1,src.getBlockZ()).getType())) {
            exposure=0;
        } else if(++traces<=LIMIT) {
            exposure=exposed(at,guard.width,guard.height,src,anchor);
        }
        self=guard.impact(raw(power,d,exposure));
        boolean allowed=better(foe,self,guard.hp,guard.coat) && survivesStep(power,d,exposure,measure);
        if(measure)record(src,foe,self,allowed);
        return allowed;
    }

    private static boolean pedestal(Material m){return m==Material.OBSIDIAN || m==Material.BEDROCK;}

    private boolean allow(Companion c,Player p,Hazards.Zone zone,Location at,boolean measure) {
        Source blast=sources.get(zone);
        if(blast==null || !prepare(c,p,at))return false;
        return preferable(at,blast.center,blast.power,view.enemy(p,blast),false,measure);
    }

    // A skipped grid node can lie closer to the blast than either endpoint.
    private boolean crossing(Companion c,Player p,Hazards.Zone zone,Location from,Location to) {
        if(from.getWorld()!=to.getWorld() || zone.clearance(Hazards.body(from))<=0 &&
                !allow(c,p,zone,from,false))return false;
        Vector step=to.toVector().subtract(from.toVector());
        double n=step.lengthSquared();
        if(n<1e-8)return true;
        Vector center=sources.get(zone).center;
        double t=step.dot(center.clone().subtract(from.toVector()))/n;
        return t<=0 || t>=1 || allow(c,p,zone,from.clone().add(step.multiply(t)),false);
    }

    private static List<Hazards.Zone> filter(List<Hazards.Zone> zones,Companion c,Location at,
                                             Location from,boolean moving) {
        if(zones.isEmpty() || c.sitHome==null || at==null || c.wolf.getWorld()!=at.getWorld())return zones;
        var state=Pack.data.get(c);
        if(state==null || moving && state.blast.routing==null)return zones;
        var policy=state.blast;
        List<Hazards.Zone> result=null;
        Player foe=null;
        Vector body=null;
        for(int i=0;i<zones.size();i++) {
            var z=zones.get(i);
            if(z.kind()==Hazards.Kind.TNT){
                if(body==null)body=Hazards.body(at);
                if(z.clearance(body)<=0) {
                    if(foe==null) {
                        if(moving)foe=policy.routing;
                        else if(c.wolf.getTarget() instanceof Player p)foe=p;
                        else if(c.wolf.getTarget()==null)foe=c.findSentryFoe(at,16);
                        if(foe==null)return zones;
                    }
                    if(policy.allow(c,foe,z,at,!moving) && (from==null || policy.crossing(c,foe,z,from,at))) {
                        if(result==null)result=new ArrayList<>(zones.subList(0,i));
                        continue;
                    }
                }
            }
            if(result!=null)result.add(z);
        }
        return result==null?zones:result;
    }

    static List<Hazards.Zone> alert(List<Hazards.Zone> zones,Companion c,Location here) {
        if(zones.isEmpty() || c.sitHome==null)return zones;
        var s=Pack.data.get(c);
        if(s==null)return zones;
        BlastRisk b=s.blast;
        // The normal threat check and its fallback consult the same position.
        if(b.seen==zones && b.seenTick==c.app.time && b.assessed==c.app.time &&
                (c.wolf.getTarget()==null || c.wolf.getTarget().getUniqueId().equals(b.opponent)) && b.hereX==here.getX() &&
                b.hereY==here.getY() && b.hereZ==here.getZ())return b.decision;
        b.seen=zones;b.seenTick=c.app.time;b.hereX=here.getX();b.hereY=here.getY();b.hereZ=here.getZ();
        b.decision=filter(zones,c,here,null,false);
        return b.decision;
    }
    // Escape temporarily drops the combat target. In that case filter()
    // still compares the actual visible sentry foe, never a remembered one.
    static UUID assessedOpponent(Companion c,long now) {
        var state=Pack.data.get(c);
        if(state==null || c.sitHome==null)return null;
        var risk=state.blast;
        var target=c.wolf.getTarget();
        return risk.assessed==now && risk.seenTick==now &&
                (target==null || target.getUniqueId().equals(risk.opponent))?risk.opponent:null;
    }

    static boolean cleared(Companion c,long now,UUID foe) {
        return foe!=null && foe.equals(assessedOpponent(c,now)) && Pack.data.get(c).blast.advance;
    }

    static List<Hazards.Zone> route(List<Hazards.Zone> zones,Companion c,Location at) {
        return filter(zones,c,at,null,true);
    }
    static List<Hazards.Zone> leg(List<Hazards.Zone> zones,Companion c,Location from,Location to) {
        return filter(zones,c,to,from,true);
    }

    // A route to the attacker's own square may be lethal even though
    // the near edge is safe. Keep the ordinary tactic if one was found.
    boolean approach(Companion c,Pack.State s,Player p,Location here,Location enemy,double bite) {
        if(assessed!=c.app.time || !advance || !p.getUniqueId().equals(opponent) ||
                !c.wolf.isOnGround() || c.wolf.isInWater() || c.wolf.getFireTicks()>0 ||
                c.motion.airborne() || p.isBlocking() || Math.abs(here.getY()-enemy.getY())>.55 ||
                c.wolf.getTarget()!=p || s.evasion.pressured(c.app.time))return false;
        var nav=c.wolf.getPathfinder();
        if(s.stride.keep(c,s,p,here,nav,null,Stride.Kind.ALIGN))return true;
        if(nav.hasPath() && s.goal!=null && s.goal.getWorld()==enemy.getWorld() &&
                s.goal.distanceSquared(enemy)<here.distanceSquared(enemy))return false;
        Vector axis=enemy.toVector().subtract(here.toVector()).setY(0);
        double d=axis.length();
        if(d<=bite || d>10)return false;
        axis.multiply(1/d);
        for(double length=Math.min(2.1,d-1.25);length>.35;length-=.55) {
            Location at=here.clone().add(axis.clone().multiply(length));
            if(!Perch.guardRoom(c,at) || !Bank.land(here,at) ||
                    !Stride.dry(c,p,at,null) || !c.motion.safeCombatPath(here,at) ||
                    !Stride.dry(c,p,at.clone().add(axis.clone().multiply(.35)),null) ||
                    Traversal.walk(c,here,at,false)==null)continue;
            if(s.stride.issue(c,s,p,here,nav,null,at,Stride.Kind.ALIGN,4))return true;
        }
        // Don't alternate a retreat and a new approach at a lethal edge.
        // Give the ordinary planners another chance on the very next tick.
        if(!guard.coat && seen!=null && seenTick==sampled) {
            Location next=here.clone().add(axis.multiply(.85));
            for(var z:seen) {
                if(!sources.containsKey(z) || z.clearance(Hazards.body(next))>0)continue;
                if(!allow(c,p,z,next,false)){
                    Pack.hold(s,nav);
                    s.stride.reset();s.next=0;
                    return true;
                }
            }
        }
        return false;
    }

    boolean anchor(Companion c,Player p,Location here,Location center) {
        if(!prepare(c,p,here))return false;
        Vector src=center.toVector();
        double foe=view.enemy(p,new Source(src,5,true));
        if(!preferable(here,src,5,foe,true,true))return false;
        Vector toward=p.getLocation().toVector().subtract(here.toVector());
        double d=toward.length();
        return d<=1.65 || preferable(here.clone().add(toward.multiply(Math.min(.65,d-1.65)/d)),src,5,foe,true,true);
    }
}
