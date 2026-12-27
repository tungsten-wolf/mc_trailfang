package dev.trailfang;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.logging.Logger;
import org.bukkit.Location;
import org.bukkit.World;

/** Guard posts whose wolf died (plugins/TrailFang/wild.txt). Every row allows one pup, and is gone once it is born. */
final class Losses {
    /** More than this for one owner are forgotten, the oldest first. */
    static final int MOST = 32;

    record Post(UUID owner, UUID world, double x, double y, double z, float yaw) {
        static Post at(UUID owner, Location l) {
            return new Post(owner, l.getWorld().getUID(), l.getX(), l.getY(), l.getZ(), l.getYaw());
        }

        String encode() {
            return String.format(Locale.ROOT, "%s %s %.3f %.3f %.3f %.1f", this.owner, this.world, this.x, this.y, this.z, this.yaw);
        }

        static Post decode(String row) {
            String[] a = row.split(" ");
            // Rows from before 3.75.0 end with a seventh field, which is no longer used.
            if (a.length != 6 && a.length != 7) throw new IllegalArgumentException();
            Post p = new Post(UUID.fromString(a[0]), UUID.fromString(a[1]), Double.parseDouble(a[2]), Double.parseDouble(a[3]),
                Double.parseDouble(a[4]), Float.parseFloat(a[5]));
            if (!Double.isFinite(p.x) || !Double.isFinite(p.y) || !Double.isFinite(p.z) || !Float.isFinite(p.yaw)) throw new IllegalArgumentException();
            return p;
        }

        boolean near(Location l, double radius) {
            double dx = l.getX() - this.x, dy = l.getY() - this.y, dz = l.getZ() - this.z;
            return l.getWorld().getUID().equals(this.world) && dx * dx + dy * dy + dz * dz <= radius * radius;
        }

        Location in(World w) {
            return new Location(w, this.x, this.y, this.z, this.yaw, 0);
        }
    }

    private final Path file;
    private final Logger log;
    private final List<Post> posts = new ArrayList<>();
    private boolean dirty;

    Losses(Path file, Logger log) {
        this.file = file;
        this.log = log;
        if (!Files.isRegularFile(file)) return;
        try {
            for (String row : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                try {
                    this.posts.add(Post.decode(row));
                } catch (IllegalArgumentException ex) {
                    log.warning("Skipped malformed row in " + file.getFileName());
                }
            }
        } catch (IOException ex) {
            log.warning("Unable to read " + file.getFileName() + ": " + ex.getMessage());
        }
    }

    int size() {
        return this.posts.size();
    }

    void add(Post post) {
        this.posts.add(post);
        this.dirty = true;
        List<Post> own = this.posts.stream().filter(p -> p.owner.equals(post.owner)).toList();
        if (own.size() > MOST) this.posts.remove(own.getFirst());
    }

    boolean remove(Post post) {
        boolean known = this.posts.remove(post);
        this.dirty |= known;
        return known;
    }

    List<Post> near(UUID owner, Location at, double radius) {
        return this.posts.stream().filter(p -> p.owner.equals(owner) && p.near(at, radius)).toList();
    }

    void save() {
        if (!this.dirty) return;
        this.dirty = false;
        Path part = this.file.resolveSibling(this.file.getFileName() + ".tmp");
        try {
            Files.createDirectories(this.file.getParent());
            Files.write(part, this.posts.stream().map(Post::encode).toList(), StandardCharsets.UTF_8);
            try {
                Files.move(part, this.file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
            } catch (AtomicMoveNotSupportedException ex) {
                Files.move(part, this.file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException ex) {
            this.dirty = true;
            this.log.warning("Unable to save " + this.file.getFileName() + ": " + ex.getMessage());
        }
    }
}
