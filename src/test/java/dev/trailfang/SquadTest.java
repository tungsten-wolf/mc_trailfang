package dev.trailfang;

import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Location;
import org.bukkit.World;

/** Which seats make a team. How a team moves is checked on a real server, see SquadProbe. */
public final class SquadTest {
    /** Only compared with itself. */
    private static final World WORLD = (World) Proxy.newProxyInstance(SquadTest.class.getClassLoader(), new Class<?>[]{World.class},
        (world, method, args) -> switch (method.getName()) {
            case "equals" -> world == args[0];
            case "hashCode" -> 1;
            default -> throw new UnsupportedOperationException(method.getName());
        });
    private static int checks;

    private static void check(boolean passed, String message) {
        checks++;
        if (!passed) throw new AssertionError(message);
    }

    private static List<Location> seats(double[]... at) {
        List<Location> seats = new ArrayList<>();
        for (double[] a : at) seats.add(new Location(WORLD, a[0], a[1], a[2]));
        return seats;
    }

    private static int teams(int[] team) {
        return (int) java.util.Arrays.stream(team).distinct().count();
    }

    public static void main(String[] args) {
        check(Squad.group(List.of()).length == 0, "nobody");
        check(teams(Squad.group(seats(new double[]{0, 64, 0}, new double[]{8, 64, 0}))) == 1, "eight blocks apart is one team");
        check(teams(Squad.group(seats(new double[]{0, 64, 0}, new double[]{8.5, 64, 0}))) == 2, "farther apart is not");
        check(teams(Squad.group(seats(new double[]{0, 64, 0}, new double[]{0, 69, 0}))) == 2, "the next floor is another place");
        int[] chain = Squad.group(seats(new double[]{0, 64, 0}, new double[]{6, 64, 0}, new double[]{12, 64, 0}));
        check(teams(chain) == 1, "the one in the middle links the other two");

        double[][] wall = new double[12][];
        for (int i = 0; i < wall.length; i++) wall[i] = new double[]{i * 6 + i * .01, 64, 0};
        List<Location> row = seats(wall);
        int[] team = Squad.group(row);
        check(teams(team) > 2, "a row along a wall is several teams");
        for (int i = 0; i < team.length; i++) for (int j = 0; j < i; j++)
            if (team[i] == team[j]) check(row.get(i).distance(row.get(j)) <= Squad.SPAN, "no team is wider than the span");

        int[] two = Squad.group(seats(new double[]{0, 64, 0}, new double[]{2, 64, 1}, new double[]{14, 64, 0}, new double[]{15, 64, 2}));
        check(two[0] == two[1] && two[2] == two[3] && two[0] != two[2], "two groups in one yard");
        System.out.println("SQUAD CHECKS PASSED (" + checks + " assertions).");
    }
}
