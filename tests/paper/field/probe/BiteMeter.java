package probe;

import java.lang.reflect.Field;
import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.entity.Wolf;

/** Read-only snapshot of the internal bite clock and the decision already made.
 * No state() call on Pack: that accessor would create records for idle wolves. */
final class BiteMeter {
    private static final Object app=Bukkit.getPluginManager().getPlugin("TrailFang");
    private static final Map<?,?> states;
    private static final Field time;
    private static Field attack,motive,why,at,exile;
    private final Object pet;
    private long previous;
    int left;
    boolean hidden;

    private static Field field(Class<?> type, String name) throws ReflectiveOperationException {
        var field=type.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    static {
        try {
            var plugin=app.getClass();
            time=field(plugin,"time");
            var pack=Class.forName(plugin.getPackageName()+".Pack",false,plugin.getClassLoader());
            states=(Map<?,?>)field(pack,"data").get(null);
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
    }

    BiteMeter(Wolf w) {
        pet=GuardRead.state(w);
        try {
            if(attack==null) {
                attack=field(pet.getClass(),"nextAttack");
                exile=field(pet.getClass(),"exile");
            }
            previous=attack.getLong(pet);
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
    }

    // The cooldown can start without a successful bite. Damage is counted separately.
    boolean read() {
        try {
            long now=time.getLong(app), next=attack.getLong(pet);
            boolean started=next>now && next>previous;
            previous=next;
            left=(int)Math.max(0,next-now);
            hidden=exile.get(pet)!=null;
            return started;
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
    }

    private static Field pause,pausedAt;
    String waitReason() {
        try {
            Object state=states.get(pet);
            if (state==null) return "-";
            if (motive==null)motive();
            if (motive==null)return "-";
            if (pause==null){
                pause=field(motive.getType(),"pause");
                pausedAt=field(motive.getType(),"pausedAt");
            }
            Object m=motive.get(state);
            return time.getLong(app)-pausedAt.getLong(m)<=1?String.valueOf(pause.get(m)):"-";
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
    }

    // Only the optional water-exit trials have these two markers. On older
    // releases keep the original motion labels, without calling any AI method.
    private static boolean triedStroke;
    private static Field errand,flight,paddled,towardLand;
    private String hiding() throws ReflectiveOperationException {
        if (!triedStroke) {
            triedStroke=true;
            try {
                errand=field(pet.getClass(),"errand");
                flight=field(errand.getType(),"escape");
                towardLand=field(flight.getType(),"towardLand");
                paddled=field(flight.getType(),"paddled");
            } catch(NoSuchFieldException absent){paddled=null;}
        }
        if(paddled!=null){
            Object e=errand.get(pet);
            Object run=e==null?null:flight.get(e);
            if(run!=null && time.getLong(app)-paddled.getLong(run)<=1)
                return towardLand.getBoolean(run)?"HIDING_LAND":"HIDING_SWIM";
        }
        return "HIDING";
    }

    String motive() {
        try {
            if (hidden) return hiding();
            Object state=states.get(pet);
            if(state==null)return "IDLE";
            if(motive==null) {
                motive=field(state.getClass(),"motive");
                why=field(motive.getType(),"why");
                at=field(motive.getType(),"at");
            }
            Object m=motive.get(state);
            return time.getLong(app)-at.getLong(m)<=4?String.valueOf(why.get(m)):"IDLE";
        } catch(ReflectiveOperationException ex) {throw new AssertionError(ex);}
    }
}
