package probe;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.damage.DamageType;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import net.minecraft.world.phys.Vec3;

/** Repeated PvP crossings. No injected wolf targets, velocity, immunity or damage. */
final class EmberLane extends FieldProbe.Lane {
    private final String course, plan, bootsMode;
    private final int width, team;
    private final boolean post;
    private final List<Member> pack = new ArrayList<>();
    private final int sign;
    private final double near, far;
    private Fake foe;
    private Vec3 received, ownerPacket;
    private boolean outbound=true;
    private long turn, pressed;
    private int enemySide=-1, foeCross, ownerPress, ownerDamage, playerHeat, targeted, biteAll, crossings;
    private int paid, burned, hurt, deaths, reentered, nextSwing=1, jumpFoe, jumpWolf, arrived, broke;
    private double loss, bitten, walked;
    private String extra;

    EmberLane(FieldProbe app,String kind,int index) {
        super(app,kind,index);
        String[] p=kind.split("_");
        course=p[1];
        width=Integer.parseInt(p[2]);
        post=p[3].endsWith("G");
        team=Integer.parseInt(p[3].replace("G",""));
        plan=p[4];
        bootsMode=p[5];
        if (!List.of("TUNNEL","ROAD","SIDE","SKIP","FLAT").contains(course)
                || width<1 || width>4 || !List.of(1,3,6,12).contains(team)
                || !List.of("FROST","SNEAK","NONE").contains(bootsMode)
                || !List.of("BAIT","ONCE","RAID","SHIFT","DODGE","IRON").contains(plan))
            throw new IllegalArgumentException(kind);
        sign=run%2==0?1:-1;
        near=(aimed()?2.2:2.7)+run/2%3*.45;
        far=13.5+width+run/2%4*.8;
    }

    private boolean aimed() { return plan.equals("DODGE") || plan.equals("IRON"); }

    @Override int length() { return plan.equals("ONCE")?260:920; }

    @Override void build() {
        deck(-7,27,8);
        boolean low=course.equals("TUNNEL") || course.equals("SIDE");
        if (low) for(int h=0;h<=2;h++) {
            fill(-6,25,h,-5,-5,Material.STONE);
            fill(-6,25,h,5,5,Material.STONE);
        }
        if (low) fill(5,11+width,2,-4,4,Material.STONE);
        if (!course.equals("FLAT")) {
            int half=course.equals("SIDE")?1:8;
            fill(8,7+width,-1,-half,half,Material.MAGMA_BLOCK);
        }
        if (course.equals("SKIP")) {
            for(int k:new int[]{-3,3}) for(int h=0;h<2;h++)
                fill(7,8+width,h,k,k,Material.POLISHED_BLACKSTONE);
        }
    }

    @Override void spawn() throws Exception {
        owner=fake(0,1.5,0);
        if (plan.equals("IRON")) {
            var jacket=owner.bukkit.getInventory();
            jacket.setHelmet(ItemStack.of(Material.IRON_HELMET));
            jacket.setChestplate(ItemStack.of(Material.IRON_CHESTPLATE));
            jacket.setLeggings(ItemStack.of(Material.IRON_LEGGINGS));
            jacket.setBoots(ItemStack.of(Material.IRON_BOOTS));
        }
        foe=fake(1,3.75,0);
        actors.add(foe.bukkit);
        foe.onMotion=v->received=v;
        owner.onMotion=v->ownerPacket=v;
        var gear=foe.bukkit.getInventory();
        gear.setItemInMainHand(ItemStack.of(Material.IRON_SWORD));
        gear.setHelmet(ItemStack.of(Material.NETHERITE_HELMET));
        gear.setChestplate(ItemStack.of(Material.NETHERITE_CHESTPLATE));
        gear.setLeggings(ItemStack.of(Material.NETHERITE_LEGGINGS));
        var boots=ItemStack.of(Material.NETHERITE_BOOTS);
        if (bootsMode.equals("FROST")) boots.addEnchantment(Enchantment.FROST_WALKER,2);
        gear.setBoots(boots);
        for(int i=0;i<team;i++) {
            double side=i%3==0?0:i%3==1?-1.2:1.2;
            Wolf w=pet(-1.5-1.18*(i/3),side*sign);
            if(post) w.setSitting(true);
            if (wolf==null) wolf=w;
            w.setAware(false);
            pack.add(new Member(w));
        }
        foe.look(owner.bukkit.getEyeLocation());
    }

    void input(int t) {
        if (foe==null) return;
        foe.drain();owner.drain();
        if (t<=1) {
            foe.tick();
            return;
        }
        if (received!=null) {foe.nms.setDeltaMovement(received);received=null;}
        if (ownerPacket!=null) {owner.nms.setDeltaMovement(ownerPacket);ownerPacket=null;}
        var e=foe.bukkit;
        double x=e.getX(), dz=e.getZ()-z-.5;
        double before=owner.bukkit.getZ();
        if (!owner.bukkit.isDead()) {
            double target=sign*(t/36%2==0?1.65:-1.65);
            double ownerX=1.5;
            if (plan.equals("RAID") && !outbound) ownerX=3.3;
            if (aimed() && !outbound) ownerX=.65;
            step(owner,ownerX-owner.bukkit.getX(),target-(before-z-.5),.060);
        }
        if (!e.isDead()) {
            if (x>=far-.35 && outbound && !plan.equals("ONCE")) {
                outbound=false;
                turn=t+rest();
            } else if (!outbound && x<=near+.35) {
                outbound=true;
                turn=t+rest()/2;
            }
            double lane=plan.equals("SHIFT") ? sign*(outbound?2.5:-2.5) : 0;
            if (aimed() && !outbound && x<6) lane=before-z-.5;
            boolean careful=bootsMode.equals("SNEAK") && x>=7.1 && x<=8+width+.9;
            e.setSneaking(careful);
            if (t>=turn) {
                if (step(foe,(outbound?far:near)-x,lane-dz,careful?.036:.122)) pressed++;
            } else if (Math.abs(dz-lane)>.15) step(foe,0,lane-dz,.09);
            if (!bootsMode.equals("SNEAK") && e.isOnGround() && (course.equals("ROAD") || course.equals("SKIP")) && t>=turn
                    && (outbound?x>6.6&&x<7.2:x>8+width+.8&&x<8+width+1.4)) {
                Vec3 v=foe.nms.getDeltaMovement();
                if (Math.abs(v.y)<.1) {
                    foe.nms.setDeltaMovement(v.x,.42,v.z);
                    jumpFoe++;
                }
            }
            if ((plan.equals("RAID") || aimed()) && owner.bukkit.isValid()) foe.look(owner.bukkit.getEyeLocation());
        }
        foe.tick();
        if (!e.isDead()) walked+=Math.hypot(x-e.getX(),dz-(e.getZ()-z-.5));
    }

    private int rest() { return 8+run/8%4*16+run%4*3; }

    private boolean step(Fake player,double x,double z,double accel) {
        var v=player.nms.getDeltaMovement();
        double r=Math.hypot(x,z);
        if (r<.12 || !player.nms.onGround() || Math.abs(v.y)>.1 || v.horizontalDistance()>.185) return false;
        player.nms.setDeltaMovement(v.add(x/r*accel,0,z/r*accel));
        return true;
    }

    @Override void play(int t) {
        if (t==1) for(Member m:pack) {
            if (Math.abs(m.pet.getX()+1.5+1.18*(pack.indexOf(m)/3))>.08) throw new IllegalStateException("Wolf moved before trial");
            GuardRead.check(m.pet,post,false);
            m.pet.setAware(true);
        }
        if (t==1 || t>=nextSwing && (plan.equals("RAID") || aimed())) {
            if (!foe.bukkit.isDead() && !owner.bukkit.isDead() && foe.bukkit.hasLineOfSight(owner.bukkit)
                    && foe.bukkit.getLocation().distanceSquared(owner.bukkit.getLocation())<2.9*2.9) {
                if (aimed()) {
                    foe.look(owner.bukkit.getLocation().add(0,owner.bukkit.getHeight()*.52,0));
                    var eye=foe.bukkit.getEyeLocation();
                    var hit=world.rayTraceEntities(eye,eye.getDirection(),3,0,
                            e->e==owner.bukkit || (e instanceof Wolf && actors.contains(e)));
                    if (hit!=null && hit.getHitEntity()!=null) foe.bukkit.attack(hit.getHitEntity());
                    else if (t==1) throw new IllegalStateException("Missing opening strike");
                } else {
                    foe.look(owner.bukkit.getEyeLocation());
                    foe.bukkit.attack(owner.bukkit);
                }
                nextSwing=t+20;
                ownerPress++;
            }
        }
        if (t>1 && !foe.bukkit.isDead()) {
            int s=side(foe.bukkit.getX());
            if (s!=0 && s!=enemySide) {enemySide=s;foeCross++;}
        }
        for (Member m:pack) m.read(t);
        if (traced() && t%2==0) app.getLogger().info("EMBER_PLAYER "+kind+" "+run+" "+t+" "
           +f(foe.bukkit.getX())+" "+f(foe.bukkit.getY()-FieldProbe.Y)+" "+f(foe.bukkit.getZ()-z-.5)
           +" "+f(foe.bukkit.getHealth())+" "+f(owner.bukkit.getX())+" "+f(owner.bukkit.getZ()-z-.5));
    }

    private int side(double x){return x<7.65?-1:x>8+width+.35?1:0;}

    private int who(Entity e) {
        if (e==owner.bukkit) return -2;
        if (e==foe.bukkit) return -1;
        for (int i=0;i<pack.size();i++) if (e==pack.get(i).pet) return i;
        return -3;
    }

    @Override void hurt(EntityDamageEvent e,int t) {
        super.hurt(e,t);
        double hp=e.getFinalDamage();
        if (hp<=0) return;
        int victim=who(e.getEntity()), att=e instanceof EntityDamageByEntityEvent h?who(h.getDamager()):-3;
        boolean magma=e.getDamageSource().getDamageType()==DamageType.HOT_FLOOR;
        if (victim>=0 && magma) {
            loss+=hp;paid++;
            Member m=pack.get(victim);
            m.damage+=hp;
            m.charges++;
            if (!m.onHeat) m.hotVisits++;
            m.onHeat=true;
        }
        if (victim==-1 && att>=0) {bitten+=hp;biteAll++;}
        if (victim==-2 && att==-1 && t>1) ownerDamage++;
        if (victim==-1 && magma) playerHeat++;
        app.getLogger().info("EMBER_HIT "+kind+" "+run+" "+t+" "+victim+" "+att+" "
            +e.getDamageSource().getDamageType().getKey().getKey()+" "+f(hp)+" "+f(e.getEntity().getX())
            +" "+f(e.getEntity().getZ()-z-.5)+" "+f(foe.bukkit.getX()));
    }

    private final class Member {
        final Wolf pet;
        int charges,hotVisits,pos=-1;
        boolean onHeat,air,seen,checked;
        double damage;
        BiteMeter watch;
        Member(Wolf pet){this.pet=pet;}
        void read(int t){
            if (pet.isDead() || !pet.isValid())return;
            if (!pet.isCollidable() || !foe.bukkit.isDead() && (!foe.bukkit.isCollidable()
                    || pet.getCollidableExemptions().contains(foe.bukkit.getUniqueId())
                    || foe.bukkit.getCollidableExemptions().contains(pet.getUniqueId())))
                throw new IllegalStateException("Unexpected exemption");
            if (pet.getTarget()==foe.bukkit) {
                if(!checked && t>=6){GuardRead.check(pet,post,true);checked=true;}
                targeted++;
            }
            double x=pet.getX(),y=pet.getY()-FieldProbe.Y;
            int next=side(x);
            if (pet.isOnGround() && y>=-.05 && next!=0) {
                if (next!=pos) {
                    crossings++;
                    if (!seen) arrived++;
                    pos=next;
                    seen=true;
                }
                onHeat=false;
            }
            if (!air && y>.38 && x>=6 && x<10+width) jumpWolf++;
            air=y>.38;
            if (!traced())return;
            if (watch==null)watch=new BiteMeter(pet);
            watch.read();
            app.getLogger().info("EMBER_PATH "+kind+" "+run+" "+t+" "+pack.indexOf(this)
                +" "+f(x)+" "+f(y)+" "+f(pet.getZ()-z-.5)+" "+f(pet.getHealth())+" "
                +(pet.isOnGround()?1:0)+" "+(pet.getTarget()==foe.bukkit?1:0)+" "+watch.motive()+" "+watch.left);
        }

        void finish(){
            if (pet.isDead() || !pet.isValid()) deaths++;
            if (charges>0) hurt++;
            if (charges>=2) burned++;
            if (hotVisits>=2) reentered++;
            if (charges>=4) broke++;
            app.getLogger().info("EMBER_WOLF "+kind+" "+run+" "+pack.indexOf(this)+" "+charges+" "
                +hotVisits+" "+f(damage)+" "+f(pet.getHealth()));
        }
    }

    @Override void close() {
        for (Member m:pack) m.finish();
        extra=String.join(",",course,plan,bootsMode,post?"GUARD":"FOLLOW",""+team,""+width,""+foeCross,""+pressed,f(walked),""+jumpFoe,
                ""+ownerPress,""+ownerDamage,""+playerHeat,""+targeted,""+arrived,""+crossings,""+jumpWolf,
                ""+biteAll,f(bitten),""+paid,f(loss),""+hurt,""+burned,""+reentered,""+broke,""+deaths,
                foe.bukkit.isDead()?"1":"0",owner.bukkit.isDead()?"1":"0");
        actors.remove(foe.bukkit);
        foe.leave();
        super.close();
    }

    @Override String header() {
        return super.header()+",course,plan,bootsMode,duty,team,width,foeCross,inputs,walked,foeJump,attempts,afterFirst,playerHeat,"
            +"targetTicks,arrivedPets,crossings,wolfJump,teamBites,bitten,paid,loss,hurtPets,multiple,visits,four,lostPets,foeDead,ownerDead";
    }
    @Override String row(){return super.row()+","+extra;}
}
