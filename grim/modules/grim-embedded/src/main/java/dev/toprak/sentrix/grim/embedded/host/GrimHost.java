package dev.toprak.sentrix.grim.embedded.host;

import io.papermc.paper.plugin.configuration.PluginMeta;
import io.papermc.paper.plugin.lifecycle.event.LifecycleEventManager;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.HandlerList;
import org.bukkit.generator.BiomeProvider;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.InvalidDescriptionException;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginBase;
import org.bukkit.plugin.PluginDescriptionFile;
import org.bukkit.plugin.PluginLoader;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.io.StringReader;
import java.net.URL;
import java.net.URLConnection;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * Stand-in for {@code JavaPlugin} as the superclass of Grim's Bukkit entry class. The converter
 * (tools/grim-convert) rewrites {@code GrimACBukkitLoaderPlugin extends JavaPlugin} to {@code extends GrimHost}, so
 * Grim gets a real Bukkit {@link Plugin} object without a Paper plugin class loader and without being listed in
 * {@code /plugins}.
 *
 * <p>The object has its own identity, named {@value #NAME}: {@link PluginBase#equals} compares names, and Grim cancels
 * "its" tasks and listeners on shutdown, which must never hit the Sentrix plugin itself. Listeners, tasks, plugin
 * channels and services are registered against this object and removed by {@link #sentrixCleanup()}. The one
 * exception is the {@code /grim} command: Paper looks a command's owner up by name in the plugin manager
 * ({@code APICommandMeta#plugin}), so converter rule R6 hands Grim's command manager the Sentrix plugin through
 * {@link #sentrixCommandOwner()}.</p>
 *
 * <p>Methods specific to the host start with {@code sentrix} so they cannot collide with members of Grim's subclass.</p>
 */
public abstract class GrimHost extends PluginBase {

    /** Plugin name the embedded Grim runs under (command fallback prefix {@code sentrixgrim:}, PacketEvents id). */
    public static final String NAME = "SentrixGrim";

    /** Everything the host needs, handed over by the module right before it creates the entry class. */
    public record Settings(Plugin sentrix, File dataFolder, File payloadJar, ClassLoader payloadLoader, Logger logger,
                           String pluginYml) {}

    private static final ThreadLocal<Settings> PENDING = new ThreadLocal<>();

    private final Settings settings;
    private final PluginDescriptionFile description;
    private final List<Permission> addedPermissions = new ArrayList<>();
    private volatile boolean enabled;
    private boolean naggable = true;
    private FileConfiguration config;

    /**
     * Creates Grim's entry class with these settings.
     *
     * @param settings host settings
     * @param entry    the converted entry class (a subclass of this one)
     * @return the instance
     * @throws ReflectiveOperationException if the constructor fails
     */
    public static GrimHost sentrixCreate(Settings settings, Class<?> entry) throws ReflectiveOperationException {
        if (!GrimHost.class.isAssignableFrom(entry)) {
            throw new IllegalStateException(entry.getName() + " does not extend GrimHost: the payload was not converted");
        }
        PENDING.set(settings);
        try {
            return (GrimHost) entry.getDeclaredConstructor().newInstance();
        } finally {
            PENDING.remove();
        }
    }

    protected GrimHost() {
        Settings s = PENDING.get();
        if (s == null) {
            throw new IllegalStateException("GrimHost can only be created by the Sentrix grim module");
        }
        this.settings = s;
        try {
            this.description = new PluginDescriptionFile(new StringReader(renamed(s.pluginYml())));
        } catch (InvalidDescriptionException e) {
            throw new IllegalStateException("Grim's plugin.yml in the payload is not valid: " + e.getMessage(), e);
        }
    }

    /** Grim's own plugin.yml with the name replaced, so version/authors/permissions stay Grim's. */
    static String renamed(String yml) {
        return yml.replaceFirst("(?m)^name:.*$", "name: " + NAME);
    }

    // ------------------------------------------------------------------------------------------ lifecycle (module)

    /**
     * Registers the permissions declared in Grim's plugin.yml that no one registered yet (so {@code grim.exempt}
     * keeps its default {@code false} and ops are not exempt), then enables Grim like {@code JavaPlugin#setEnabled}.
     */
    public final void sentrixEnable() {
        PluginManager pm = Bukkit.getPluginManager();
        for (Permission p : description.getPermissions()) {
            if (pm.getPermission(p.getName()) == null) {
                pm.addPermission(p);
                addedPermissions.add(p);
            }
        }
        if (!enabled) {
            enabled = true;
            onEnable();
        }
    }

    /** Disables Grim like {@code JavaPlugin#setEnabled(false)}. */
    public final void sentrixDisable() {
        if (enabled) {
            try {
                onDisable();
            } finally {
                enabled = false;
            }
        }
    }

    /**
     * Removes everything Bukkit still holds for this plugin object: listeners, tasks, plugin channels, services,
     * commands and the permissions added by {@link #sentrixEnable()}. Safe to call more than once.
     */
    public final void sentrixCleanup() {
        enabled = false;
        Server server = Bukkit.getServer();
        run(() -> HandlerList.unregisterAll(this));
        run(() -> server.getScheduler().cancelTasks(this));
        run(() -> server.getMessenger().unregisterIncomingPluginChannel(this));
        run(() -> server.getMessenger().unregisterOutgoingPluginChannel(this));
        run(() -> server.getServicesManager().unregisterAll(this));
        run(this::unregisterCommands);
        run(this::unregisterGrimListenersOfSentrix);
        run(() -> {
            for (Permission p : addedPermissions) {
                Bukkit.getPluginManager().removePermission(p);
            }
            addedPermissions.clear();
        });
    }

    /** Commands and listeners registered by Grim's classes, also those owned by the Sentrix plugin (rule R6). */
    private void unregisterCommands() {
        CommandMap map = Bukkit.getCommandMap();
        List<String> labels = new ArrayList<>();
        for (Map.Entry<String, Command> e : map.getKnownCommands().entrySet()) {
            Command c = e.getValue();
            if (fromGrim(c) || c instanceof PluginIdentifiableCommand pic && pic.getPlugin() == this) {
                labels.add(e.getKey());
            }
        }
        for (String label : labels) {
            Command c = map.getKnownCommands().remove(label);
            if (c != null) {
                c.unregister(map);
            }
        }
    }

    private void unregisterGrimListenersOfSentrix() {
        for (HandlerList list : HandlerList.getHandlerLists()) {
            for (RegisteredListener rl : list.getRegisteredListeners()) {
                if (rl.getPlugin() == settings.sentrix() && fromGrim(rl.getListener())) {
                    list.unregister(rl);
                }
            }
        }
    }

    private boolean fromGrim(Object o) {
        return o != null && o.getClass().getClassLoader() == settings.payloadLoader();
    }

    private void run(Runnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            settings.logger().log(Level.FINE, "cleanup step failed", t);
        }
    }

    /**
     * Called by Grim's converted entry class (rule R6) instead of passing itself to its command manager.
     *
     * @return the Sentrix plugin, owner of {@code /grim}
     */
    public final Plugin sentrixCommandOwner() {
        return settings.sentrix();
    }

    /** @return the Sentrix plugin that hosts Grim */
    public final Plugin sentrixPlugin() {
        return settings.sentrix();
    }

    // ------------------------------------------------------------------------------------------ Plugin

    @Override
    public File getDataFolder() {
        settings.dataFolder().mkdirs();
        return settings.dataFolder();
    }

    /** Same as {@code JavaPlugin#getFile()}: the jar Grim's classes come from. */
    public File getFile() {
        return settings.payloadJar();
    }

    /** Same as {@code JavaPlugin#getClassLoader()}. */
    public ClassLoader getClassLoader() {
        return settings.payloadLoader();
    }

    @Override
    public PluginDescriptionFile getDescription() {
        return description;
    }

    @Override
    public PluginMeta getPluginMeta() {
        return description;
    }

    @Override
    public FileConfiguration getConfig() {
        if (config == null) {
            reloadConfig();
        }
        return config;
    }

    @Override
    public InputStream getResource(String filename) {
        Objects.requireNonNull(filename, "filename");
        try {
            URL url = settings.payloadLoader().getResource(filename);
            if (url == null) {
                return null;
            }
            URLConnection c = url.openConnection();
            c.setUseCaches(false);
            return c.getInputStream();
        } catch (IOException e) {
            return null;
        }
    }

    @Override
    public void saveConfig() {
        try {
            getConfig().save(new File(getDataFolder(), "config.yml"));
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not save config.yml", e);
        }
    }

    @Override
    public void saveDefaultConfig() {
        if (!new File(getDataFolder(), "config.yml").exists()) {
            saveResource("config.yml", false);
        }
    }

    @Override
    public void saveResource(String resourcePath, boolean replace) {
        if (resourcePath == null || resourcePath.isEmpty()) {
            throw new IllegalArgumentException("ResourcePath cannot be null or empty");
        }
        String path = resourcePath.replace('\\', '/');
        File out = new File(getDataFolder(), path);
        try (InputStream in = getResource(path)) {
            if (in == null) {
                throw new IllegalArgumentException("The embedded resource '" + path + "' cannot be found");
            }
            if (out.exists() && !replace) {
                return;
            }
            out.getParentFile().mkdirs();
            try (OutputStream o = Files.newOutputStream(out.toPath())) {
                in.transferTo(o);
            }
        } catch (IOException e) {
            getLogger().log(Level.SEVERE, "Could not save " + out.getName(), e);
        }
    }

    @Override
    public void reloadConfig() {
        YamlConfiguration c = YamlConfiguration.loadConfiguration(new File(getDataFolder(), "config.yml"));
        InputStream def = getResource("config.yml");
        if (def != null) {
            c.setDefaults(YamlConfiguration.loadConfiguration(new InputStreamReader(def, StandardCharsets.UTF_8)));
        }
        config = c;
    }

    @Override
    @SuppressWarnings("deprecation")
    public PluginLoader getPluginLoader() {
        return settings.sentrix().getPluginLoader();
    }

    @Override
    public Server getServer() {
        return Bukkit.getServer();
    }

    @Override
    public boolean isEnabled() {
        return enabled && settings.sentrix().isEnabled();
    }

    @Override
    public void onDisable() {
    }

    @Override
    public void onLoad() {
    }

    @Override
    public void onEnable() {
    }

    @Override
    public boolean isNaggable() {
        return naggable;
    }

    @Override
    public void setNaggable(boolean canNag) {
        this.naggable = canNag;
    }

    @Override
    public ChunkGenerator getDefaultWorldGenerator(String worldName, String id) {
        return null;
    }

    @Override
    public BiomeProvider getDefaultBiomeProvider(String worldName, String id) {
        return null;
    }

    @Override
    public Logger getLogger() {
        return settings.logger();
    }

    @Override
    public LifecycleEventManager<Plugin> getLifecycleManager() {
        return settings.sentrix().getLifecycleManager();
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        return false;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return null;
    }

    @Override
    public String toString() {
        return description.getFullName() + " (embedded in " + settings.sentrix().getName() + ")";
    }
}
