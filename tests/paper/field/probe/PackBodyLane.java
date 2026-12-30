package probe;

import java.util.ArrayList;
import java.util.List;
import org.bukkit.entity.ArmorStand;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Wolf;
import org.bukkit.event.entity.EntityDamageEvent;

/** Follow a moving owner in single file. No wolf receives a push from the probe. */
final class PackBodyLane extends BodyLane {
    private final String group = System.getProperty("body.pack");
    private final List<Member> team = new ArrayList<>(3);

    PackBodyLane(FieldProbe app, String kind, int index) {
        super(app, kind, index);
    }

    @Override boolean paired() { return true; }

    @Override void spawn() throws Exception {
        super.spawn();
        team.add(new Member(wolf));
        for (double x : new double[]{5.4, 4.3}) {
            if (group.equals("solo")) {
                // Keep the next lane's entity IDs aligned, without adding
                // these placeholders to the world or to the trial.
                world.createEntity(at(x, 0, 0), ArmorStand.class);
            } else {
                Wolf partner = pet(x, 0);
                partner.setAware(false);
                team.add(new Member(partner));
            }
        }
    }

    @Override void play(int t) {
        super.play(t);
        if (t == 1) {
            for (int i = 1; i < team.size(); i++) {
                Wolf mate = team.get(i).pet;
                if (mate.getLocation().distanceSquared(at(6.5 - i * 1.1, 0, 0)) > .0009)
                    throw new IllegalStateException("A pack member moved before release " + mate.getLocation());
                var velocity = mate.getVelocity();
                if (Math.abs(velocity.getX()) + Math.abs(velocity.getZ()) > 1e-8 || velocity.getY() > 0)
                    mate.setVelocity(new org.bukkit.util.Vector(0, Math.min(0, velocity.getY()), 0));
                mate.setAware(true);
            }
            if (mob == null) {
                try {
                    new TrialStreams().sample(this, t);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        if (mob != null) requireContact(mob, owner.bukkit);
        for (int i = 0; i < team.size(); i++) {
            Member m = team.get(i);
            if (mob != null) requireContact(m.pet, mob);
            requireContact(m.pet, owner.bukkit);
            for (int j = 0; j < i; j++) requireContact(m.pet, team.get(j).pet);
            m.read(t);
        }
    }

    void ported(Entity entity, int t) {
        for (Member m : team) if (entity == m.pet) {
            if (m.port < 0) m.port = t;
            m.ports++;
        }
    }

    @Override void hurt(EntityDamageEvent event, int t) {
        super.hurt(event, t);
        for (Member m : team) if (m.pet == event.getEntity() && event.getFinalDamage() > 0) {
            double hp = event.getFinalDamage();
            switch (event.getCause()) {
                case FALL -> m.fall += hp;
                case LAVA, FIRE, FIRE_TICK -> m.heat += hp;
                case HOT_FLOOR -> m.hot += hp;
                default -> m.other += hp;
            }
            if (m.hurt < 0) m.hurt = t;
        }
    }

    @Override void close() {
        for (int i = 0; i < team.size(); i++) team.get(i).finish(i);
        super.close();
    }

    private final class Member {
        final Wolf pet;
        int contact = -1, overlap = -1, down = -1, lavaAt = -1, hurt = -1;
        int port = -1, ports, crossed = -1, steps;
        double heat, hot, fall, other, minY;
        boolean safe;

        Member(Wolf pet) { this.pet = pet; }

        void read(int t) {
            if (pet.isDead() || !pet.isValid()) return;
            steps++;
            var box = pet.getBoundingBox();
            if (contact < 0 && mob != null && mob.isValid() && box.overlaps(mob.getBoundingBox())) contact = t;
            if (overlap < 0) for (Member m : team)
                if (pet != m.pet && m.pet.isValid() && !m.pet.isDead() && box.overlaps(m.pet.getBoundingBox()))
                    overlap = t;
            if (lavaAt < 0 && pet.isInLava()) lavaAt = t;
            double dy = pet.getY() - FieldProbe.Y;
            minY = Math.min(minY, dy);
            if (down < 0 && dy < -1.01) down = t;
            // The far bank starts at x=14, is level, and extends through x=22.
            safe = pet.getX() >= 14 && pet.getX() < 23 && Math.abs(dy) < .04
                && Math.abs(pet.getZ() - z - .5) <= 6.5 && pet.isOnGround() && !pet.isInLava();
            if (safe && crossed < 0) crossed = t;
            if (traced()) app.getLogger().info("BODY_LINE " + kind + " " + run + " " + t + " "
                + team.indexOf(this) + " " + f(pet.getX()) + " " + f(dy) + " " + f(pet.getZ() - z - .5)
                + " " + f(pet.getHealth()) + " " + (pet.isOnGround() ? 1 : 0));
        }

        void finish(int slot) {
            boolean dead = !pet.isValid() || pet.isDead();
            app.getLogger().info("BODY_MEMBER " + String.join(" ", kind, "" + run, group, "" + slot,
                "" + owner.bukkit.getEntityId(), "" + pet.getEntityId(), "" + (mob == null ? 0 : mob.getEntityId()),
                "" + steps, "" + contact, "" + overlap, "" + down, "" + lavaAt, "" + hurt,
                "" + port, "" + ports, "" + crossed, f(minY), f(heat), f(hot), f(fall), f(other),
                dead ? "1" : "0", safe && !dead ? "1" : "0"));
        }
    }
}
