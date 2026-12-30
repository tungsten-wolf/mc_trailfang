package probe;

import io.papermc.paper.event.entity.EntityKnockbackEvent;
import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.util.Vector;

/** Active evasion on real terrain. The probe supplies no wolf movement or attacks. */
final class TeamLane extends BodyLane {
    private final int size = switch (System.getProperty("body.team")) {
        case "solo" -> 1;
        case "pack" -> 3;
        case "six" -> 6;
        case "twelve" -> 12;
        default -> throw new IllegalArgumentException("Unknown team");
    };
    private final boolean armor = Boolean.getBoolean("team.armor");
    private final List<LivingEntity> group = new ArrayList<>(5);
    private final List<Location> pads = new ArrayList<>(3);
    private TeamPilot pilot;
    private BufferedWriter file;
    private int checks;

    TeamLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
    }

    @Override boolean paired() { return true; }
    @Override int length() { return Integer.getInteger("team.ticks", 300); }
    boolean junction() { return floor.equals("STEM") || floor.equals("BASINTEE"); }
    @Override double start() { return floor.equals("STEM") ? 9.5 : super.start(); }
    @Override Location approach() {
        return floor.equals("STEM") ? at(13.5, 0, -side*.31) : super.approach();
    }

    @Override void build() {
        super.build();
        if (!junction()) return;
        // Both escape arms have a 7 x 9 landing, with the single-width
        // crossing unchanged. The stem variant moves both starts out by 3.
        fill(3,9,-1,-15,-7,Material.BLACKSTONE);
        fill(3,9,-1,7,15,Material.BLACKSTONE);
        if (floor.equals("STEM")) {
            fill(14,16,-1,-6,6,Material.AIR);
            deck(14,16,0);
        }
    }

    @Override void clean() {
        super.clean();
        if (junction()) {
            fill(3,9,-1,-15,-15,Material.AIR);
            fill(3,9,-1,15,15,Material.AIR);
        }
    }

    @Override void spawn() throws Exception {
        super.spawn();
        group.add(owner.bukkit);
        group.add(null);
        group.add(wolf);
        pads.add(wolf.getLocation());
        pilot = new TeamPilot(this);
        for (int i = 0; i < Math.max(2,size-1); i++) {
            if (size==1) {
                // Reserve IDs in the same stream, without spawning anything.
                world.createEntity(at(0,0,0), ArmorStand.class);
                continue;
            }
            Location pad = i>=2 ? naturalPad(i) : switch (floor) {
                case "BASINTEE", "BASINRIM" -> at(6.5,0,(i==0 ? -1 : 1)*side*1.35);
                case "STEM" -> at(8.4-1.1*i,0,0);
                case "NATURAL" -> naturalPad(i);
                default -> at(5.4,0,i==0 ? -side : side);
            };
            Wolf pet = pet(pad.getX(), pad.getZ()-z-.5);
            pet.setAware(false);
            group.add(pet);
            pads.add(pad);
        }
        if (armor) for (int i=2; i<group.size(); i++)
            group.get(i).getEquipment().setItem(EquipmentSlot.BODY, ItemStack.of(Material.WOLF_ARMOR), true);
        file = new BufferedWriter(new OutputStreamWriter(new GZIPOutputStream(
            Files.newOutputStream(Path.of("team-"+kind+"-"+run+".csv.gz"))), StandardCharsets.US_ASCII));
        file.write("t,slot,id,alive,x,y,z,vx,vy,vz,hp,ground,lava,burning,target,yaw,width,input,ax,az,gear,body,head,height\n");
    }

    // Find ordinary exposed full blocks near the pack, not an artificial pad.
    private Location naturalPad(int slot) {
        Location best = null;
        double cost = Double.POSITIVE_INFINITY;
        int edge = slot<2 ? 5 : 9;
        // On a bridge the extra dogs must queue on the arms or behind the lead.
        int front = slot>=2 && !floor.equals("NATURAL") ? 0 : 1;
        for (int x=-edge; x<=front; x++) for (int k=-edge; k<=edge; k++) {
            Location p=at(6.5+x,0,k);
            Material below=p.clone().subtract(0,1,0).getBlock().getType();
            if (!below.isOccluding() || below==Material.MAGMA_BLOCK || !p.getBlock().isEmpty()
                    || p.distanceSquared(owner.bukkit.getLocation())<.99
                    || pads.stream().anyMatch(a -> a.distanceSquared(p)<.95)) continue;
            double c = x*x + k*k + (x>=0 ? 3 : 0) + .4*Math.abs(k-(slot==0 ? side : -side));
            if (c<cost) {
                cost=c;
                best=p;
            }
        }
        if (best == null) throw new IllegalStateException("No pack start on crop " + run);
        return best;
    }

    void input(int t) { pilot.input(t); }

    @Override void play(int t) {
        super.play(t);
        if (t == 1) {
            group.set(1,mob);
            for (int i=2; i<group.size(); i++) {
                Wolf pet = (Wolf)group.get(i);
                if (pet.getLocation().distanceSquared(pads.get(i-2))>.0009 || pet.getHealth()!=40)
                    throw new IllegalStateException("Moved before release " + pet.getLocation());
                if (i==2) continue;
                Vector v = pet.getVelocity();
                if (Math.abs(v.getX())+Math.abs(v.getZ())>1e-8 || v.getY()>0)
                    pet.setVelocity(new Vector(0,Math.min(0,v.getY()),0));
                pet.setAware(true);
            }
        }
        for (int i=0; i<group.size(); i++) {
            LivingEntity e=group.get(i);
            if (!alive(e)) continue;
            for (int j=0; j<i; j++) if (alive(group.get(j))) {
                requireContact(e,group.get(j));
                checks++;
            }
        }
    }

    private boolean alive(LivingEntity e) { return e != null && e.isValid() && !e.isDead(); }

    private int slot(Entity e) { return e == null ? -3 : group.indexOf(e)-2; }

    private long mm(double d) { return Math.round(1000*d); }

    @Override void sample(int t) {
        super.sample(t);
        for (int i=0; i<group.size(); i++) {
            LivingEntity e=group.get(i);
            boolean up=alive(e);
            Vector v=e.getVelocity();
            int gear=0;
            if (e instanceof Wolf && armor) {
                ItemStack coat=e.getEquipment().getItem(EquipmentSlot.BODY);
                if (!coat.isEmpty()) gear = Material.WOLF_ARMOR.getMaxDurability()
                    - ((org.bukkit.inventory.meta.Damageable)coat.getItemMeta()).getDamage();
            }
            int target=e instanceof Mob m && up ? slot(m.getTarget()) : -3;
            String step=i==0 ? pilot.action : "-";
            try {
                if (traced() && up && e instanceof Wolf dog)
                    step = RouteLane.status(dog,z).replace(' ',':').replace(',','.');
                file.write(t+","+(i-2)+","+e.getEntityId()+","+(up?1:0)+","+mm(e.getX())+","
                        +mm(e.getY()-FieldProbe.Y)+","+mm(e.getZ()-z-.5)+","+mm(v.getX())+","+mm(v.getY())+","+mm(v.getZ())
                        +","+mm(e.getHealth())+","+(e.isOnGround()?1:0)+","+(e.isInLava()?1:0)+","+(e.getFireTicks()>0?1:0)
                        +","+target+","+mm(e.getYaw())+","+mm(e.getWidth())+","+step+","+(i==0?mm(pilot.ax):0)
                        +","+(i==0?mm(pilot.az):0)+","+gear+","+mm(e.getBodyYaw())
                        +","+mm(((org.bukkit.craftbukkit.entity.CraftLivingEntity)e).getHandle().getYHeadRot())
                        +","+mm(e.getHeight())+"\n");
            } catch (IOException ex) { throw new UncheckedIOException(ex); }
            catch (ReflectiveOperationException ex) { throw new IllegalStateException(ex); }
        }
    }

    void event(int t, String type, int who, int other, double... args) {
        if (file == null) return;
        StringBuilder line=new StringBuilder("TEAM_EVENT ").append(kind).append(' ').append(run)
            .append(' ').append(t).append(' ').append(type).append(' ').append(who).append(' ').append(other);
        for (double a : args) line.append(' ').append(f(a));
        app.getLogger().info(line.toString());
    }

    @Override void hurt(EntityDamageEvent e, int t) {
        super.hurt(e,t);
        int victim=slot(e.getEntity());
        if (victim < -2) return;
        int attacker=e instanceof EntityDamageByEntityEvent hit ? slot(hit.getDamager()) : -3;
        LivingEntity v=(LivingEntity)e.getEntity();
        if (victim==-2 && e.getFinalDamage()>0) pilot.hit(t);
        event(t,e.getCause().name(),victim,attacker,e.getFinalDamage(),v.getHealth(),
                v.getX(),v.getY()-FieldProbe.Y,v.getZ()-z-.5, mob==null?0:mob.getYaw());
    }

    void force(EntityKnockbackEvent e, int t) {
        int who=slot(e.getEntity());
        if (who < -2) return;
        if (who==-2) pilot.hit(t);
        Vector v=e.getKnockback();
        event(t,"PUSH",who,-3,v.getX(),v.getY(),v.getZ());
    }

    void ported(Entity e, int t) {
        int who=slot(e);
        if (who>=-2) event(t,"PORT",who,-3,e.getX(),e.getY()-FieldProbe.Y,e.getZ()-z-.5);
    }

    @Override void close() {
        try { file.close(); }
        catch (IOException ex) { throw new UncheckedIOException(ex); }
        app.getLogger().info("TEAM_CHECK " + kind + " " + run + " " + checks);
        super.close();
    }
}
