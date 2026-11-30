package dev.toprak.sentrix.antiesp;

import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntitySpawnEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.world.EntitiesLoadEvent;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Hides entities below the mask limit from players who get masked chunks there, with the server's own
 * {@link Player#hideEntity}/{@link Player#showEntity}: the server stops tracking the entity for that player and, when
 * shown again, sends it with everything it needs (spawn, metadata, equipment, passengers).
 */
final class EntityHider implements Listener {

    private final Engine engine;
    private final Server server;
    private final Plugin owner;
    private final Consumer<String> warn;
    /** Separate visibility owner: Sentrix's spectate feature hides staff with the plugin itself, we must not undo that. */
    private Plugin key;
    private final Map<UUID, Map<UUID, Entity>> hidden = new HashMap<>();

    EntityHider(Engine engine, Server server, Plugin owner, Consumer<String> warn) {
        this.engine = engine;
        this.server = server;
        this.owner = owner;
        this.warn = warn;
        this.key = visibilityKey(owner);
    }

    /**
     * @param real the Sentrix plugin
     * @return a plugin object that behaves like Sentrix but is its own entry in the server's per-plugin hide lists
     */
    static Plugin visibilityKey(Plugin real) {
        return (Plugin) Proxy.newProxyInstance(Plugin.class.getClassLoader(), new Class<?>[]{Plugin.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "equals" -> proxy == args[0];
                    case "hashCode" -> System.identityHashCode(proxy);
                    case "toString" -> "Sentrix anti-ESP";
                    default -> {
                        try {
                            yield method.invoke(real, args);
                        } catch (InvocationTargetException e) {
                            throw e.getCause();
                        }
                    }
                });
    }

    int hiddenCount() {
        int n = 0;
        for (Map<UUID, Entity> m : hidden.values()) {
            n += m.size();
        }
        return n;
    }

    int hiddenCount(UUID viewer) {
        Map<UUID, Entity> m = hidden.get(viewer);
        return m == null ? 0 : m.size();
    }

    private boolean shouldHide(Player viewer, Viewer v, Entity e, Location at) {
        AntiEspSettings s = engine.settings;
        if (!s.entitiesEnabled() || v == null || e == viewer || at.getY() >= s.hideBelowY()
                || at.getWorld() != viewer.getWorld() || !s.hidesEntityType(e.getType().name())) {
            return false;
        }
        if (e instanceof Player target && target.getGameMode() == GameMode.SPECTATOR) {
            return false;
        }
        if (viewer.getVehicle() == e || e.getVehicle() == viewer) {
            return false;
        }
        return v.wantsMasked(s, at.getBlockX() >> 4, at.getBlockZ() >> 4);
    }

    private void hide(Player viewer, Viewer v, Entity e) {
        Map<UUID, Entity> map = hidden.computeIfAbsent(viewer.getUniqueId(), k -> new HashMap<>());
        if (map.put(e.getUniqueId(), e) != null) {
            return;
        }
        boolean tab = e instanceof Player && engine.settings.keepInTabList();
        if (tab) {
            v.tabKeep.add(e.getUniqueId());
        }
        try {
            viewer.hideEntity(key, e);
        } catch (IllegalArgumentException | UnsupportedOperationException ex) {
            if (key != owner) {
                warn.accept("This server refused a separate visibility owner (" + ex.getMessage()
                        + "); hiding entities as Sentrix itself");
                key = owner;
                viewer.hideEntity(key, e);
            } else {
                throw ex;
            }
        }
        engine.stats.entityHides.increment();
    }

    private void show(Player viewer, Entity e) {
        Viewer v = engine.viewers.get(viewer.getUniqueId());
        if (v != null) {
            v.tabKeep.remove(e.getUniqueId());
        }
        viewer.showEntity(key, e);
        engine.stats.entityShows.increment();
    }

    private Map<World, List<Entity>> candidates() {
        return new HashMap<>();
    }

    private List<Entity> candidatesIn(World w, Map<World, List<Entity>> cache) {
        return cache.computeIfAbsent(w, world -> {
            AntiEspSettings s = engine.settings;
            List<Entity> out = new ArrayList<>();
            for (Entity e : world.getEntities()) {
                if (e.getLocation().getY() < s.hideBelowY() && s.hidesEntityType(e.getType().name())) {
                    out.add(e);
                }
            }
            return out;
        });
    }

    /** Periodic pass over every player (main thread). */
    void cycle() {
        Map<World, List<Entity>> cache = candidates();
        for (Player p : server.getOnlinePlayers()) {
            viewerPass(p, cache);
        }
    }

    /** Re-checks one player now (state changed: went underground, came up, bypass, world). */
    void refreshViewer(Player p) {
        viewerPass(p, candidates());
    }

    private void viewerPass(Player p, Map<World, List<Entity>> cache) {
        AntiEspSettings s = engine.settings;
        Viewer v = engine.viewers.get(p.getUniqueId());
        Map<UUID, Entity> map = hidden.get(p.getUniqueId());
        if (map != null) {
            for (Iterator<Entity> it = map.values().iterator(); it.hasNext(); ) {
                Entity e = it.next();
                if (!e.isValid() || !shouldHide(p, v, e, e.getLocation())) {
                    it.remove();
                    show(p, e);
                }
            }
        }
        if (v == null || !s.entitiesEnabled() || !v.deepWorld || v.bypass) {
            return;
        }
        double range = (server.getViewDistance() + 1) * 16.0;
        Location pl = p.getLocation();
        for (Entity e : candidatesIn(p.getWorld(), cache)) {
            Location at = e.getLocation();
            if (Math.abs(at.getX() - pl.getX()) > range || Math.abs(at.getZ() - pl.getZ()) > range) {
                continue;
            }
            if ((map == null || !map.containsKey(e.getUniqueId())) && shouldHide(p, v, e, at)) {
                hide(p, v, e);
                map = hidden.get(p.getUniqueId());
            }
        }
    }

    /**
     * An entity appeared or moved below the limit: hide it from everyone who should not see it before the server
     * sends it to them.
     *
     * @param e  the entity
     * @param at where it is (or is about to be)
     */
    void targetMoved(Entity e, Location at) {
        AntiEspSettings s = engine.settings;
        if (!s.entitiesEnabled() || at.getWorld() == null || at.getY() >= s.hideBelowY()
                || !s.hidesEntityType(e.getType().name())) {
            return;
        }
        for (Player viewer : at.getWorld().getPlayers()) {
            Viewer v = engine.viewers.get(viewer.getUniqueId());
            Map<UUID, Entity> map = hidden.get(viewer.getUniqueId());
            if ((map == null || !map.containsKey(e.getUniqueId())) && shouldHide(viewer, v, e, at)) {
                hide(viewer, v, e);
            }
        }
    }

    /** Shows everything again (module disable or entity hiding turned off). */
    void showAll() {
        for (Map.Entry<UUID, Map<UUID, Entity>> en : hidden.entrySet()) {
            Player p = server.getPlayer(en.getKey());
            if (p == null) {
                continue;
            }
            for (Entity e : en.getValue().values()) {
                show(p, e);
            }
        }
        hidden.clear();
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSpawn(EntitySpawnEvent e) {
        targetMoved(e.getEntity(), e.getLocation());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onEntitiesLoad(EntitiesLoadEvent e) {
        for (Entity en : e.getEntities()) {
            targetMoved(en, en.getLocation());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        targetMoved(p, p.getLocation());
        refreshViewer(p);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        Player p = e.getPlayer();
        UUID id = p.getUniqueId();
        // As a target: show it to everyone while it is still online, so no viewer keeps a stale hide entry.
        for (Map.Entry<UUID, Map<UUID, Entity>> en : hidden.entrySet()) {
            if (en.getValue().remove(id) != null) {
                Player viewer = server.getPlayer(en.getKey());
                if (viewer != null) {
                    show(viewer, p);
                }
            }
        }
        hidden.remove(id);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorldChange(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Map<UUID, Entity> map = hidden.remove(p.getUniqueId());
        if (map != null) {
            for (Entity en : map.values()) {
                show(p, en);
            }
        }
        refreshViewer(p);
    }
}
