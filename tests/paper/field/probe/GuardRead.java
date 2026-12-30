package probe;

import java.util.Map;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.entity.Wolf;

/** Only reads state created by a real sit order. No changes to the target, goal list or grudge. */
final class GuardRead {
    static Object state(Wolf w) {
        try {
            var plugin=Bukkit.getPluginManager().getPlugin("TrailFang");
            var f=plugin.getClass().getDeclaredField("pets");
            f.setAccessible(true);
            return ((Map<?,?>)f.get(plugin)).get(w.getUniqueId());
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    static boolean gone(Wolf w) {
        try {
            Object c=state(w);
            if(c==null)return false;
            var field=c.getClass().getDeclaredField("exile");
            field.setAccessible(true);
            return field.get(c)!=null;
        }catch(ReflectiveOperationException e){throw new AssertionError(e);}
    }
    static void check(Wolf w,boolean post,boolean fighting) {
        try {
            Object c=state(w);
            if (c==null) throw new AssertionError("unregistered pet "+w);
            var g=c.getClass().getDeclaredField("sitHome");
            g.setAccessible(true);
            Location at=(Location)g.get(c);
            if (post!=(at!=null||!fighting&&w.isSitting()) || post && at!=null && !fighting && at.distanceSquared(w.getLocation())>1.45)
                throw new AssertionError("Wrong duty "+w+" "+at+" "+post);
        } catch(ReflectiveOperationException e) {throw new AssertionError(e);}
    }
}
