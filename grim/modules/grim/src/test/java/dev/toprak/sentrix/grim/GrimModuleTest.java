package dev.toprak.sentrix.grim;

import dev.toprak.sentrix.api.Sentrix;
import dev.toprak.sentrix.api.module.ModuleContext;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;

import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The module must never break a server that has no (or an unusable) GrimAC. */
class GrimModuleTest {

    private ServerMock server;
    private Plugin sentrixStandIn;
    private final List<String> lines = new ArrayList<>();
    private final List<Listener> listeners = new ArrayList<>();
    private final List<Runnable> tasks = new ArrayList<>();

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        sentrixStandIn = MockBukkit.createMockPlugin("Sentrix");
    }

    @AfterEach
    void tearDown() {
        MockBukkit.unmock();
    }

    private ModuleContext context() {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override public void publish(LogRecord r) { lines.add(r.getLevel() + " " + r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
        Sentrix sentrix = (Sentrix) stub(Sentrix.class);
        return (ModuleContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ModuleContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "plugin" -> sentrixStandIn;
                    case "logger" -> logger;
                    case "sentrix" -> sentrix;
                    case "config" -> YamlConfiguration.loadConfiguration(new InputStreamReader(
                            getClass().getClassLoader().getResourceAsStream("config.yml"), StandardCharsets.UTF_8));
                    case "registerListener" -> listeners.add((Listener) args[0]);
                    case "runTask" -> {
                        tasks.add((Runnable) args[0]);
                        yield null;
                    }
                    case "runTaskTimer" -> null;
                    default -> null;
                });
    }

    /** An interface stub whose methods return nulls, zeros and further stubs. */
    private static Object stub(Class<?> type) {
        return Proxy.newProxyInstance(GrimModuleTest.class.getClassLoader(), new Class<?>[]{type}, (p, m, a) -> {
            Class<?> r = m.getReturnType();
            if (r == double.class) {
                return 0.0;
            }
            if (r == long.class) {
                return 0L;
            }
            return r.isInterface() && r.getName().startsWith("dev.toprak") ? stub(r) : null;
        });
    }

    @Test
    void withoutGrimOneLineIsLoggedAndNothingIsRegistered() throws Exception {
        GrimModule module = new GrimModule();
        module.onLoad(context());
        module.onEnable();
        module.onDisable();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).startsWith(Level.INFO.toString()));
        assertTrue(lines.get(0).contains("GrimAC is not installed"));
        assertTrue(listeners.isEmpty());
        assertTrue(tasks.isEmpty());
    }

    @Test
    void grimPluginWithoutUsableApiDisablesTheBridgeInsteadOfThrowing() throws Exception {
        MockBukkit.createMockPlugin("GrimAC"); // the Grim API classes are not on this test classpath
        GrimModule module = new GrimModule();
        module.onLoad(context());
        module.onEnable();
        assertEquals(1, tasks.size());
        tasks.get(0).run(); // must not throw (NoClassDefFoundError is caught)
        long warnings = lines.stream().filter(l -> l.contains("API could not be used")).count();
        assertEquals(1, warnings, lines.toString());
        module.onDisable();
    }
}
