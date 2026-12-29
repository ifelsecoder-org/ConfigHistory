package dev.skewlith.confighistory;

import io.papermc.paper.plugin.lifecycle.event.types.LifecycleEvents;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.server.ServerLoadEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class ConfigHistory extends JavaPlugin implements Listener {
    private final History history;
    private final Messages messages;
    private final int intervalMinutes;

    ConfigHistory(History history, Messages messages, int intervalMinutes) {
        this.history = history;
        this.messages = messages;
        this.intervalMinutes = intervalMinutes;
    }

    @Override
    public void onEnable() {
        if (history == null) {
            getLogger().severe("The config history could not be opened, see the error above.");
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        getLifecycleManager().registerEventHandler(LifecycleEvents.COMMANDS, event -> event.registrar().register(
                "confighistory", "List, compare and restore config files", List.of("cfh"),
                new HistoryCommand(this, history, messages)));
        getServer().getPluginManager().registerEvents(this, this);
    }

    @EventHandler
    public void onLoad(ServerLoadEvent event) {
        if (event.getType() != ServerLoadEvent.LoadType.STARTUP) {
            return;
        }
        getServer().getAsyncScheduler().runNow(this, task -> history.scan(History.When.STARTUP));
        getServer().getAsyncScheduler().runAtFixedRate(this, task -> history.scan(History.When.RUNNING),
                intervalMinutes, intervalMinutes, TimeUnit.MINUTES);
    }

    @Override
    public void onDisable() {
        if (history != null) {
            history.scan(History.When.SHUTDOWN);
        }
    }
}
