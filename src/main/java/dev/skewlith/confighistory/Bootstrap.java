package dev.skewlith.confighistory;

import io.papermc.paper.plugin.bootstrap.BootstrapContext;
import io.papermc.paper.plugin.bootstrap.PluginBootstrap;
import io.papermc.paper.plugin.bootstrap.PluginProviderContext;
import java.io.IOException;
import java.nio.file.Path;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.java.JavaPlugin;

public final class Bootstrap implements PluginBootstrap {
    private History history;
    private Messages messages;
    private int intervalMinutes;

    @Override
    public void bootstrap(BootstrapContext context) {
        try {
            Path folder = context.getDataDirectory();
            YamlConfiguration config = YamlFile.load(folder, "config.yml", context.getLogger());
            messages = new Messages(folder, config.getString("language"), context.getLogger());
            intervalMinutes = Math.max(1, config.getInt("interval-minutes"));
            History created = new History(Path.of(""), folder.resolve("history"), new History.Settings(
                    Math.max(2, config.getInt("keep-versions")), config.getInt("keep-days"),
                    config.getLong("max-file-size-kb") * 1024, config.getInt("max-changes-per-day"),
                    config.getStringList("exclude")), context.getLogger());
            long start = System.nanoTime();
            created.scan(History.When.BETWEEN_RUNS);
            context.getLogger().info("Checked {} config files in {} ms.", created.watched(),
                    (System.nanoTime() - start) / 1_000_000);
            history = created;
        } catch (IOException | RuntimeException e) {
            context.getLogger().error("Cannot open the config history", e);
        }
    }

    @Override
    public JavaPlugin createPlugin(PluginProviderContext context) {
        return new ConfigHistory(history, messages, intervalMinutes);
    }
}
