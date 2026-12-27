package dev.trailfang;

import java.util.List;
import java.util.Locale;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.entity.Wolf;

/**
 * The wolves of one owner that wear the same collar color. An order that an owner gives to several wolves
 * at once goes to one team, unless they ask for all of them (a sneaking middle click, or a horn without a dye). Nothing is stored: dyeing a collar moves the wolf to another team.
 *
 * <p>Teams decide only who hears an order. Which guards fight together is up to {@link Squad}.
 */
final class Team {
    /** How far an order given to one wolf reaches the others. */
    static final double REACH = 12.0;
    private static final String DYE = "_DYE";

    private Team() {
    }

    /** Whether an order given to one wolf is meant for the other as well. The caller checks the owner. */
    static boolean hears(Wolf ordered, Wolf other) {
        return other == ordered || other.getCollarColor() == ordered.getCollarColor() && near(ordered, other);
    }

    /** Within reach of the order, whatever the team. */
    static boolean near(Wolf ordered, Wolf other) {
        return other.getWorld() == ordered.getWorld()
            && other.getLocation().distanceSquared(ordered.getLocation()) <= REACH * REACH;
    }

    /** The team that a dye stands for, or null when the item is no dye. */
    static DyeColor of(Material dye) {
        String name = dye.name();
        if (!name.endsWith(DYE)) return null;
        String color = name.substring(0, name.length() - DYE.length());
        return List.of(DyeColor.values()).stream().filter(c -> c.name().equals(color)).findFirst().orElse(null);
    }

    static String label(DyeColor color) {
        String korean = switch (color) {
            case WHITE -> "하얀색";
            case ORANGE -> "주황색";
            case MAGENTA -> "자홍색";
            case LIGHT_BLUE -> "하늘색";
            case YELLOW -> "노란색";
            case LIME -> "연두색";
            case PINK -> "분홍색";
            case GRAY -> "회색";
            case LIGHT_GRAY -> "회백색";
            case CYAN -> "청록색";
            case PURPLE -> "보라색";
            case BLUE -> "파란색";
            case BROWN -> "갈색";
            case GREEN -> "초록색";
            case RED -> "빨간색";
            case BLACK -> "검은색";
        };
        return LocaleText.msg(korean, color.name().toLowerCase(Locale.ROOT).replace('_', ' '));
    }
}
