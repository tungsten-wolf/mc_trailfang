package dev.trailfang;

import java.util.List;
import org.bukkit.entity.Player;
import org.bukkit.entity.Wolf;

final class Call {
    private long start=-1, last=-10;
    boolean fixed(long now) {
        if (now-last>1) start=now;
        last=now;
        return now-start>=40;
    }
    static void check(Player p,List<Companion> pack,long now) {
        if (!(p.getTargetEntity(18,false) instanceof Wolf w) || WorkSpace.placing(p)) return;
        for (Companion c:pack) {
            if (c.wolf!=w || !c.free() || c.inCombat() || c.retreating || c.rest.deepOwner
                    || c.diving.active || !p.hasLineOfSight(w)) continue;
            if (c.gaze.fixed(now)) {
                c.calledUntil=now+70;
                c.fetch=null;
                c.rest.spot=null;
            }
            return;
        }
    }
}
