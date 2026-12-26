package probe;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.jar.JarFile;
import org.bukkit.configuration.file.YamlConfiguration;

/** The settings of the JAR with a few changes, written before TrailFang is enabled. */
final class Config {
    private Config() {}

    /** Path and value in turns. */
    static void write(Object... changes) {
        try (var jars = Files.newDirectoryStream(Path.of("plugins"), "TrailFang*.jar"); JarFile jar = new JarFile(jars.iterator().next().toFile())) {
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(jar.getInputStream(jar.getEntry("config.yml")).readAllBytes(), java.nio.charset.StandardCharsets.UTF_8));
            for (int i = 0; i < changes.length; i += 2) yaml.set((String) changes[i], changes[i + 1]);
            Path to = Path.of("plugins/TrailFang/config.yml");
            Files.createDirectories(to.getParent());
            yaml.save(to.toFile());
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        } catch (org.bukkit.configuration.InvalidConfigurationException e) {
            throw new IllegalStateException(e);
        }
    }
}
