package probe;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.*;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.util.Vector;

/**
 * Passes drive the other body. Battles let both AIs run. The separate
 * COAST/COOLED/INWARD and ledge frame controls start with one measured velocity.
 * Only the separate resistance control changes the test wolf's knockback
 * attribute. After setup the probe gives no movement or damage inputs to the wolf.
 */
class BodyLane extends FieldProbe.Lane {
    final String floor, foe, test;
    private final boolean live, hunt;
    private final boolean junction, rim, basin;
    private final boolean moving;
    private final BridgeRail rail;
    private final boolean slip = Boolean.getBoolean("body.slip");
    private final boolean glide;
    private final DeltaCut sample;
    private final int site;
    final double side, offset, speed;
    Mob mob;
    private double width, height;
    private double minY=100, maxSide, startX, startZ, enemyX, enemyZ;
    private int touch=-1, near=-1, overlaps, firstHit=-1, direct, heat=-1, cliff=-1, hot=-1;
    private int hurtAt=-1, lastBefore=-1, knock=-1, shoveAt=-1, fallAt=-1, firstDanger=-1;
    private int ticks, targeted, ignored, bodySeen, attacks;
    private double hitDamage, fallDamage, otherHeat;
    private boolean vanished;
    private long began;
    private final boolean cover = Boolean.getBoolean("body.cover");
    private final boolean resist = Boolean.getBoolean("body.resist");
    private final String gear = System.getProperty("body.gear", "");
    private final boolean endurance = Boolean.getBoolean("body.endurance");
    private int bodyChecks;
    private final String landing = System.getProperty("body.deck", "");
    private final String contacts = System.getProperty("body.contacts", "");
    private int lastDurability = -1;
    private double lastHealth = -1;
    private final int withdraw = Integer.getInteger("body.withdraw", -1);
    private int steps;
    private boolean pushed;

    BodyLane(FieldProbe app,String kind,int index) {
        super(app, kind, index);
        var spec=kind.split("_");
        floor=spec[1]; foe=spec[2]; test=spec[3];
        rail=BridgeRail.selected(floor);
        glide=floor.equals("COAST") || floor.equals("COOLED") || floor.equals("INWARD");
        if(glide && (!foe.equals("EMPTY") || !test.equals("CLEAR")))
            throw new IllegalArgumentException("Use a solo drift control");
        moving=floor.equals("CROSS") || floor.equals("CROSSWIDE") || floor.equals("CROSSLAVA");
        basin=floor.equals("BASINTEE") || floor.equals("BASINRIM") || floor.equals("STEM");
        rim=floor.equals("RIM") || floor.equals("PINCH") || floor.equals("BASINRIM");
        junction=floor.equals("TEE") || floor.equals("POOL") || rim || basin;
        hunt=test.equals("HUNT");
        live=hunt || test.equals("FIGHT");
        if (!live && !test.equals("PASS") && !test.equals("CLEAR") ||
                !contacts.isEmpty() && !contacts.equals("both") || Boolean.getBoolean("body.split_contact"))
            throw new IllegalArgumentException("Only normal body collisions can be measured here");
        site=Integer.getInteger("body.site",run);
        sample=floor.equals("NATURAL") || floor.equals("LEDGE") ? DeltaCut.get(app,site) : null;
        if (endurance && (!floor.equals("NATURAL") || !test.equals("FIGHT") || gear.isEmpty()
                || !"full".equals(System.getProperty("body.depth")) || resist || !contacts.isEmpty()))
            throw new IllegalArgumentException("Expected full collision with normal knockback");
        if(slip && (site!=14 || live || !floor.equals("LEDGE") || !foe.equals("RAVAGER")))
            throw new IllegalArgumentException("A slip needs the ravager on crop 14");
        side=sample==null ? (site%2==0 ? 1 : -1) : sample.side();
        offset=slip ? .018 : glide ? -1.275 : side*(.08+.09*(site/2%4));
        speed=glide ? new double[]{.074,.038,.051,.088,.108,.15}[run/2%6] : .13+.06*(site/8%3);
    }

    @Override int length() {return basin || endurance ? 300 : 110;}

    // A second shove off the end of the T can clear the original lava pool.
    // Keep the deck unchanged and follow the chase for a full fifteen seconds.
    private int halfPool() {return basin ? 19 : 11;}

    private int drop() {
        return switch (floor) {
            case "DROP1" -> 1;
            case "DROP3" -> 3;
            case "DROP4" -> 4;
            case "DROP8" -> 8;
            default -> 0;
        };
    }

    @Override void build() {
        if(sample!=null) {
            sample.place(this);
            if(slip) {
                // Reproduce the first unsupported tick. Only the pre-roll
                // needs support. Remove it before either actor is released.
                if(!world.getBlockAt(7, FieldProbe.Y-1, z).isEmpty())
                    throw new IllegalStateException("Expected air under the last paw");
                block(7,-1,0,Material.BLACKSTONE);
            }
        } else if (drop()!=0) {
            deck(-3,2,3);
            deck(5,7,2);
            fill(3,15,-1-drop(),-7,7,Material.STONE);
        } else if (glide) {
            fill(-6,22,-2,-7,7,Material.BLACKSTONE);
            fill(-6,22,-1,-7,7,Material.BASALT);
            for(int x : new int[]{5,7})
                fill(x,x,-1,-6,6,floor.equals("COOLED") ? Material.AIR : Material.LAVA);
        } else if (floor.equals("FLAT")) {
            deck(-8,24,11);
        } else if (floor.equals("DELTA") || floor.equals("POOL") || floor.equals("PINCH") || floor.equals("CROSSLAVA")) {
            // Discontinuous basalt islands in shallow lava, bounded on all four sides.
            for (int y=-4;y<=-2;y++) fill(-5,21,y,-10,10,Material.BLACKSTONE);
            for (int x=-5;x<=21;x++) for (int k=-10;k<=10;k++) {
                boolean path=(junction ? x==6 || x>=6 && k==0 || x<2 : k==0 || x<4) || x>=13;
                int pattern=Math.floorMod((x*29+Math.abs(k)*13+site/2*7),17);
                Material top=path || x==-5 || Math.abs(k)==10 || Math.abs(k)>1 && pattern>5 ? Material.BASALT
                    : Math.abs(k)>1 && pattern==5 ? Material.MAGMA_BLOCK : Material.LAVA;
                block(x,-1,k,top);
                if (top==Material.BASALT && !path && Math.abs(k)>2 && pattern>=9)
                    for(int h=0;h<(pattern-8)%4+1;h++)block(x,h,k,Material.BASALT);
            }
        } else {
            // Source blocks sit six blocks below the deck and are completely contained.
            int half=halfPool();
            for (int h=-8;h<=-7;h++) fill(-6,22,h,-half,half,Material.BLACKSTONE);
            fill(-5,21,-7,1-half,half-1,Material.LAVA);
            if(junction)fill(6,6,-1,-9,9,Material.BLACKSTONE);
            else deck(-6,3,6);
            if(!landing.isEmpty()) extendOwnerEnd();
            deck(14,22,6);
            deck(junction?6:4,13,junction || floor.equals("BRIDGE") || floor.equals("CROSS")?0:1);
            int barrier=switch(floor) {
                case "RAIL" -> 1;
                case "TALL" -> 2;
                case "HIGH" -> 3;
                default -> 0;
            };
            if(barrier>0)for (int k:new int[]{-2,2})
                for (int h=-1;h<barrier;h++) fill(4,13,h,k,k,Material.BLACKSTONE);
            if(rail!=null)rail.place(this);
        }
    }

    // Only the end behind the owner changes. Keep the opposite escape route,
    // the crossing, start positions and lava basin identical.
    private void extendOwnerEnd() {
        if(!basin || withdraw < 0) throw new IllegalStateException("Unexpected platform");
        int half = landing.equals("long") ? 0 : 3;
        int reach = landing.equals("wide") ? 9 : 15;
        int cells = 0;
        for (int d=7; d<=15; d++) {
            int dz = -d * (int)side;
            for (int x=3; x<=9; x++) {
                boolean floor = d <= reach && Math.abs(x-6) <= half;
                if (floor) {
                    block(x,-1,dz,Material.BLACKSTONE);
                    cells++;
                }
                if ((floor ? world.getBlockAt(x,FieldProbe.Y-1,z+dz).getType() != Material.BLACKSTONE
                           : !world.getBlockAt(x,FieldProbe.Y-1,z+dz).isEmpty())
                        || !world.getBlockAt(x,FieldProbe.Y,z+dz).isEmpty())
                    throw new IllegalStateException("Incorrect floor at " + x + "," + dz);
            }
        }
        app.getLogger().info("BODY_DECK " + kind + " " + run + " " + landing + " " + cells);
    }

    @Override void clean() {
        if(sample!=null) {
            sample.clear(this);
            return;
        }
        super.clean();
        if(!landing.isEmpty()) {
            fill(3,9,-1,-15,-15,Material.AIR);
            fill(3,9,-1,15,15,Material.AIR);
        }
        if(drop()!=0)fill(3,15,-1-drop(),-7,7,Material.AIR);
        for(int y=-8;y<=-6;y++)fill(-6,22,y,-halfPool(),halfPool(),Material.AIR);
    }

    @Override void spawn() throws Exception {
        owner=glide ? fake(0,6.5,4) : moving ? fake(0,12.5,0) : sample!=null ? fake(0,6.5+sample.ownerX(),sample.ownerZ())
            : junction ? fake(0,6.5,-4*side) : fake(0,2.5,0);
        owner.look(at(11,1,0));
        wolf=pet(start(),offset);
        if (gear.equals("armor")) {
            wolf.getEquipment().setItem(org.bukkit.inventory.EquipmentSlot.BODY,
                    org.bukkit.inventory.ItemStack.of(Material.WOLF_ARMOR), true);
        }
        wolf.setAware(false);
    }

    double start(){
        if(slip)return 7.305;
        if(glide)return 6.5-.666*side;
        if (floor.equals("LEDGE")) return run%2==0 ? 6.875 : 7.125; // centre just inside or outside, paws still supported
        return rim ? 6.025+.10*(site/2%4) : 6.5;
    }

    boolean paired() { return sample != null || withdraw >= 0 || rail != null; }

    Location approach() {
        return slip ? at(run%2==0 ? 8.41 : 8.60,run%2==0 ? -.464 : -.234,.31)
            : at(10.5,0,rim ? offset : -side*.31);
    }

    private void release() {
        if(rail!=null)rail.verify(this);
        startX=wolf.getX(); startZ=wolf.getZ()-z-.5;
        if(Math.abs(startX-start())>.03 || Math.abs(startZ-offset)>.03 || Math.abs(wolf.getY()-FieldProbe.Y)>.03)
            throw new IllegalStateException("Unexpected starting point "+kind+" "+run+" "+wolf.getLocation());
        Vector drift=wolf.getVelocity();
        if(slip) {
            // Crop 14, run 11 tick 12 and run 49 tick 11. These are
            // observed inputs, not a replay of the AI's internal state.
            block(7,-1,0,Material.AIR);
            wolf.setVelocity(new Vector(run%2==0 ? -.001 : .004,-.078,run%2==0 ? .015 : .002));
        } else if(glide) {
            // Mirrors the first grounded tick after a two-block descent in
            // PINCH 17. Vary horizontal speed and side, keep forward speed.
            double dx=(floor.equals("INWARD") ? 1 : -1)*speed*side;
            wolf.setVelocity(new Vector(dx,-.078,.087));
        } else if(Math.abs(drift.getX())+Math.abs(drift.getZ())>1e-8 || drift.getY()>0)
            wolf.setVelocity(new Vector(0,Math.min(0,drift.getY()),0));
        wolf.setAware(true);
        if(drop()!=0)fill(5,7,-1,-2,2,Material.AIR);
        if(foe.equals("EMPTY"))return;
        Class<? extends Mob> species=switch(foe) {
            case "SLIME" -> Slime.class;
            case "MAGMA" -> MagmaCube.class;
            case "IRON" -> IronGolem.class;
            case "RAVAGER" -> Ravager.class;
            case "HOGLIN" -> Hoglin.class;
            default -> throw new IllegalArgumentException(foe);
        };
        boolean paired = paired() && TrialStreams.enabled();
        if(resist) {
            var resistance=wolf.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE);
            if(!paired || !live || resistance==null || resistance.getValue()!=0)
                throw new IllegalStateException("Expected an unarmored control wolf");
            resistance.setBaseValue(1);
            app.getLogger().info("BODY_RESIST "+kind+" "+run+" "+resistance.getValue());
        }
        Location source=approach();
        mob=world.spawn(source,species,false,m->{
            if(m instanceof AbstractCubeMob cube)cube.setSize(4);
            if(m instanceof Hoglin hog) {
                hog.setAdult();
                hog.setImmuneToZombification(true);
            }
            if(m instanceof IronGolem golem)golem.setPlayerCreated(false);
            m.setAware(live);
            m.setRemoveWhenFarAway(false);
        });
        // Keep the lead wolf and the mob in the same random streams when followers join.
        if(slip)mob.setVelocity(new Vector(-speed,run%2==0 ? -.304 : -.230,0));
        actors.add(1, mob);
        requireContact(wolf, mob);
        requireContact(owner.bukkit, mob);
        requireContact(owner.bukkit, wolf);
        width=mob.getWidth(); height=mob.getHeight();
        if(width<1.2 || mob instanceof AbstractCubeMob cube && (cube.getSize()!=4 || Math.abs(width-2.08)>.001))
            throw new IllegalStateException("Unexpected mob size for "+foe+": "+width+" x "+height);
        enemyX=mob.getX();enemyZ=mob.getZ()-z-.5;
        if(TrialStreams.enabled()) {
            try {
                TrialStreams streams = new TrialStreams();
                streams.sample(this,1);
                if (paired) {
                    app.getLogger().info("BODY_PHASE "+kind+" "+run+" "+streams.sensors(mob,run).substring(1));
                }
                app.getLogger().info("BODY_START "+kind+" "+run+" "+owner.bukkit.getEntityId()+" "
                     +wolf.getEntityId()+" "+mob.getEntityId()+" "+Long.getLong("trial.actor_seed"));
            } catch(ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
        if (!contacts.isEmpty() && (!live || !basin || withdraw != 0 || gear.isEmpty() || !paired))
            throw new IllegalArgumentException("Expected a paired stationary battle");
        if(live)mob.setTarget(hunt ? owner.bukkit : wolf);
    }

    // Keep the earlier collision-off data available to offline readers only.
    // During a live trial the probe must never grant an entity a collision exception.
    final void requireContact(LivingEntity a, LivingEntity b) {
        if (!a.isValid() || !b.isValid() || a.isDead() || b.isDead()) return;
        if (!a.isCollidable() || !b.isCollidable()
                || a.getCollidableExemptions().contains(b.getUniqueId())
                || b.getCollidableExemptions().contains(a.getUniqueId()))
            throw new IllegalStateException("Unexpected collision exception " + kind + " " + run);
    }

    private void observeOwner(int t) {
        var p = owner.bukkit;
        boolean alive = !p.isDead() && p.isValid();
        var box = p.getBoundingBox();
        StringBuilder line = new StringBuilder("BODY_FOOT ").append(kind).append(' ').append(run)
                .append(' ').append(t).append(' ').append(contacts)
                .append(' ').append(alive ? 1 : 0)
                .append(' ').append(f(p.getX())).append(' ').append(f(p.getY()-FieldProbe.Y))
                .append(' ').append(f(p.getZ()-z-.5)).append(' ').append(p.isOnGround() ? 1 : 0);
        for (LivingEntity e : new LivingEntity[]{wolf, mob}) {
            if (!alive || e.isDead() || !e.isValid()) line.append(" -1");
            else {
                requireContact(p, e);
                var b = e.getBoundingBox();
                line.append(' ').append(box.overlaps(b) ? 2 : box.clone().expand(.2,0,.2).overlaps(b) ? 1 : 0);
            }
        }
        app.getLogger().info(line.toString());
    }

    @Override void play(int t) {
        if(index==0 && Integer.getInteger("rate",80)==20) {
            if(t==1)began=System.nanoTime();
            if(t==length())app.getLogger().info("BODY_CLOCK "+kind+" "+run+" "
                +Bukkit.getServerTickManager().getTickRate()+" "+(System.nanoTime()-began));
        }
        if(t==1)release();
        if(resist && wolf.isValid() && !wolf.isDead()
                && wolf.getAttribute(org.bukkit.attribute.Attribute.KNOCKBACK_RESISTANCE).getValue()!=1)
            throw new IllegalStateException("Lost knockback resistance control "+kind+" "+run);
        if(moving && t<=25)owner.place(12.5+.24*t,FieldProbe.Y,z+.5,true);
        if(withdraw > 0 && t >= withdraw && t < withdraw + 20) walkBack(t);
        if(withdraw >= 0 && t == length()) {
            app.getLogger().info("BODY_WALK "+kind+" "+run+" "+withdraw+" "+steps);
        }
        if(mob==null || !mob.isValid() || mob.isDead())return;
        if(!live && t<60 && mob.getX()>(junction ? 6.8 : 3.9)) {
            // Steer the passing mob, retain gravity, and never steer the wolf.
            mob.setVelocity(new Vector(-speed,mob.getVelocity().getY(),0));
        }
        if(mob.getTarget()==wolf)targeted++;
        if(!wolf.isValid() || wolf.isDead())return;
        if(mob.getBoundingBox().expand(.2,0,.2).overlaps(wolf.getBoundingBox())) {
            if(near<0)near=t;
            bodySeen++;
        }
        if(mob.getBoundingBox().overlaps(wolf.getBoundingBox())) {
            if(touch<0)touch=t;
            overlaps++;
        }
    }

    // A slime can damage other entities on contact even without pathfinding.
    boolean silence(EntityDamageByEntityEvent damage) {
        if(live)return false;
        if(damage.getDamager()==mob || damage.getEntity()==mob) {
            ignored++;
            return true;
        }
        return false;
    }

    private void danger(int t) {
        if(firstDanger<0) {
            firstDanger=t;
            lastBefore=hurtAt;
            shoveAt=knock;
        }
    }

    void impulse(int t) {knock=t;}

    void ownerPushed() { pushed = true; }

    // Follow the existing arm of the T. Do not overwrite a shove or relocate an owner
    // who already fell, was hit or moved away from the scheduled footstep.
    private void walkBack(int t) {
        if (pushed || ownerHits != 0 || steps != t - withdraw || owner.bukkit.isDead()) return;
        double here = z + .5 - side * (4 + .2 * steps);
        var at = owner.bukkit.getLocation();
        if (Math.abs(at.getX()-6.5) > .01 || Math.abs(at.getY()-FieldProbe.Y) > .01
                || Math.abs(at.getZ()-here) > .01 || !owner.bukkit.isOnGround()) return;
        double next = here - side * .2;
        if (world.getBlockAt(6, FieldProbe.Y-1, Location.locToBlock(next)).getType() != Material.BLACKSTONE)
            throw new IllegalStateException("Walk missed the bridge");
        owner.place(6.5, FieldProbe.Y, next, true);
        steps++;
    }

    void brake(int t,org.bukkit.Location from,org.bukkit.Location to) {
        if(tracePaths())app.getLogger().info("BODY_BRAKE "+kind+" "+run+" "+t+" "+f(from.getX())+" "
            +f(from.getZ()-z-.5)+" "+f(to.getX())+" "+f(to.getZ()-z-.5)+" "
            +f(from.getY()-FieldProbe.Y)+" "+f(to.getY()-FieldProbe.Y)+" "+f(wolf.getFallDistance()));
    }

    @Override void hurt(EntityDamageEvent event,int t) {
        super.hurt(event,t);
        if(cover && event.getEntity()==owner.bukkit) {
            String attacker=event instanceof EntityDamageByEntityEvent hit
                ? (hit.getDamager()==mob ? "FOE" : hit.getDamager().getType().name()) : "-";
            app.getLogger().info("BODY_OWNER "+kind+" "+run+" "+t+" "+event.getCause()+" "+attacker+" "
                +f(event.getFinalDamage())+" "+bites+" "+f(owner.bukkit.getHealth()));
        }
        if(event.getEntity()!=wolf || event.getFinalDamage()<=0)return;
        if(event instanceof EntityDamageByEntityEvent attack && attack.getDamager()==mob) {
            if(firstHit<0)firstHit=t;
            direct++;
            hitDamage+=event.getFinalDamage();
            hurtAt=t;
        }
        switch(event.getCause()) {
            case FALL -> { if(fallAt<0)fallAt=t;fallDamage+=event.getFinalDamage(); danger(t); }
            case HOT_FLOOR -> { if(hot<0)hot=t; otherHeat+=event.getFinalDamage(); danger(t); }
            case FIRE,FIRE_TICK,LAVA -> { if(heat<0)heat=t; danger(t); }
            default -> { }
        }
        if(tracePaths())app.getLogger().info("BODY_HIT "+kind+" "+run+" "+t+" "+event.getCause()+" "+f(event.getFinalDamage()));
    }

    private boolean tracePaths(){return Boolean.getBoolean("trace");}

    // Record the actual equipment and health on the entity. Damage events can
    // differ from HP consumed if armor absorbs damage or the last hit overkills.
    private void recordGear(int t) {
        var body = wolf.getEquipment().getItem(org.bukkit.inventory.EquipmentSlot.BODY);
        if (!body.isEmpty() && body.getType()!=Material.WOLF_ARMOR)
            throw new IllegalStateException("Unexpected item in wolf slot");
        int capacity = Material.WOLF_ARMOR.getMaxDurability();
        int durability = body.isEmpty() ? 0
                : capacity - ((org.bukkit.inventory.meta.Damageable) body.getItemMeta()).getDamage();
        double hp = wolf.getHealth();
        if (t == 1 && (hp != 40 || durability != (gear.equals("armor") ? capacity : 0)))
            throw new IllegalStateException("Unexpected armor trial start " + hp + "/" + durability);
        if (durability != lastDurability || hp != lastHealth || t == length()) {
            app.getLogger().info("BODY_GEAR " + kind + " " + run + " " + t + " "
                    + f(hp) + " " + durability + " " + capacity);
            lastHealth = hp;
            lastDurability = durability;
        }
    }

    @Override void sample(int t) {
        if (!contacts.isEmpty()) observeOwner(t);
        if(wolf.isDead() || !wolf.isValid()){vanished=true;return;}
        if (mob != null && mob.isValid() && !mob.isDead()) {
            requireContact(wolf, mob);
            bodyChecks++;
        }
        if (endurance && wolf.isInLava()) app.getLogger().info("BODY_LAVA " + kind + " " + run + " " + t);
        if (!gear.isEmpty()) recordGear(t);
        ticks++;
        var p=wolf.getLocation();
        double dy=p.getY()-FieldProbe.Y, dz=p.getZ()-z-.5;
        minY=Math.min(minY,dy);
        maxSide=Math.max(maxSide,dz*side);
        if(dy< -1.01 && cliff<0) {cliff=t;danger(t);}
        if(wolf.isInLava()) {lava++;danger(t);}
        if(wolf.getFireTicks()>0)burns++;
        if(dy< -3)falls++;
        if(mob!=null && wolf.getTarget()==mob)attacks++;
        if(cover) {
            try {
                String towards=mob==null || !mob.isValid() ? "-" : mob.getTarget()==wolf ? "W"
                    : mob.getTarget()==owner.bukkit ? "O" : "N";
                String aim=mob!=null && wolf.getTarget()==mob ? "M" : wolf.getTarget()==null ? "-" : "X";
                app.getLogger().info("BODY_COVER "+kind+" "+run+" "+t+" "+towards+" "+aim+" "
                    +RouteLane.status(wolf,z));
            } catch(ReflectiveOperationException ex) {
                throw new IllegalStateException(ex);
            }
        }
        if(tracePaths() && t<=length()) {
            if (drop()!=0 || Boolean.getBoolean("body.vertical")) app.getLogger().info("BODY_FALL "+kind+" "+run+" "+t+" "
                +f(wolf.getFallDistance())+" "+f(dy)+" "+f(wolf.getVelocity().getY()));
            String enemy=mob==null || !mob.isValid()?"-":f(mob.getX())+" "+f(mob.getY()-FieldProbe.Y)+" "+f(mob.getZ()-z-.5);
            app.getLogger().info("BODY_PATH "+kind+" "+run+" "+t+" "+f(p.getX())+" "+f(dy)+" "+f(dz)
                +" "+f(wolf.getVelocity().getX())+" "+f(wolf.getVelocity().getY())+" "+f(wolf.getVelocity().getZ())
                +" "+f(wolf.getHealth())+" "+(wolf.isOnGround()?1:0)+" "+enemy);
        }
    }

    @Override String header() {
        return super.header()+",floor,mob,mode,width,height,startX,startZ,mobX,mobZ,pace,ticks,targeted,attacks,ignored,"
            +"near,touch,overlaps,nearTicks,firstHit,direct,directDamage,firstDanger,hitBefore,knockBefore,"
            +"cliff,fallAt,heatAt,hotAt,fallDamage,thermal,magmablock,minY,maxSide,dead";
    }

    @Override String row() {
        app.getLogger().info("BODY_SOLID " + kind + " " + run + " " + bodyChecks);
        return super.row()+","+String.join(",",floor,foe,test,f(width),f(height),f(startX),f(startZ),f(enemyX),f(enemyZ),
            f(speed),""+ticks,""+targeted,""+attacks,""+ignored,""+near,""+touch,""+overlaps,""+bodySeen,
            ""+firstHit,""+direct,f(hitDamage),""+firstDanger,""+lastBefore,""+shoveAt,""+cliff,
            ""+fallAt,""+heat,""+hot,f(fallDamage),f(thermal),f(otherHeat),f(minY),f(maxSide),vanished?"1":"0");
    }
}
