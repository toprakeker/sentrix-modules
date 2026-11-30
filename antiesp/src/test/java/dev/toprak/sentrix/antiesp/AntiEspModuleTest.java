package dev.toprak.sentrix.antiesp;

import dev.toprak.sentrix.api.Sentrix;
import dev.toprak.sentrix.api.command.ModuleCommand;
import dev.toprak.sentrix.api.message.Messages;
import dev.toprak.sentrix.api.module.ModuleContext;
import net.kyori.adventure.text.Component;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockbukkit.mockbukkit.MockBukkit;
import org.mockbukkit.mockbukkit.ServerMock;
import org.mockbukkit.mockbukkit.command.ConsoleCommandSenderMock;

import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Without PacketEvents the module must stay quiet and harmless, and say why in /sentrix antiesp status. */
class AntiEspModuleTest {

    private ServerMock server;
    private Plugin sentrix;
    private final List<String> lines = new ArrayList<>();
    private final List<ModuleCommand> commands = new ArrayList<>();
    private final List<Runnable> tasks = new ArrayList<>();
    private final List<String> sent = new ArrayList<>();
    private YamlConfiguration messagesYml;

    @BeforeEach
    void setUp() {
        server = MockBukkit.mock();
        sentrix = MockBukkit.createMockPlugin("Sentrix");
        messagesYml = YamlConfiguration.loadConfiguration(new InputStreamReader(
                getClass().getClassLoader().getResourceAsStream("messages.yml"), StandardCharsets.UTF_8));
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
        Messages messages = new Messages() {
            @Override
            public Component render(String key, Map<String, String> placeholders) {
                String raw = raw(key);
                for (Map.Entry<String, String> e : placeholders.entrySet()) {
                    raw = raw.replace("<" + e.getKey() + ">", e.getValue());
                }
                sent.add(key + "|" + raw);
                return Component.text(raw);
            }

            @Override
            public String raw(String key) {
                return messagesYml.getString(key);
            }
        };
        return (ModuleContext) Proxy.newProxyInstance(getClass().getClassLoader(), new Class<?>[]{ModuleContext.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "plugin" -> sentrix;
                    case "logger" -> logger;
                    case "sentrix" -> null;
                    case "config" -> AntiEspSettingsTest.bundled();
                    case "messages" -> messages;
                    case "registerCommand" -> commands.add((ModuleCommand) args[0]);
                    case "runTask" -> {
                        tasks.add((Runnable) args[0]);
                        yield null;
                    }
                    default -> null;
                });
    }

    @Test
    void withoutPacketEventsOneLineIsLoggedAndStatusSaysWhy() throws Exception {
        AntiEspModule module = new AntiEspModule();
        module.onLoad(context());
        module.onEnable();
        assertEquals(1, lines.size(), lines.toString());
        assertTrue(lines.get(0).contains("PacketEvents is not installed"));
        assertTrue(tasks.isEmpty());
        assertEquals(1, commands.size());
        ModuleCommand cmd = commands.get(0);
        assertEquals("antiesp", cmd.name());
        assertEquals("sentrix.antiesp.admin", cmd.permission());
        assertNotNull(server.getPluginManager().getPermission("sentrix.antiesp.bypass"));

        ConsoleCommandSenderMock console = server.getConsoleSender();
        assertTrue(cmd.execute(console, "antiesp", new String[]{"status"}));
        assertTrue(sent.stream().anyMatch(s -> s.startsWith("antiesp.status.inactive|") && s.contains("not installed")),
                sent.toString());
        assertTrue(cmd.execute(console, "antiesp", new String[]{"reload"}));
        assertTrue(sent.stream().anyMatch(s -> s.startsWith("antiesp.reloaded|")));
        assertEquals(List.of("status", "reload"), cmd.tabComplete(console, "antiesp", new String[]{""}));
        module.onDisable();
        assertEquals(null, server.getPluginManager().getPermission("sentrix.antiesp.bypass"));
    }

    @Test
    void packetEventsPluginThatIsNotEnabledKeepsTheModuleOff() throws Exception {
        Plugin pe = MockBukkit.createMockPlugin("packetevents");
        server.getPluginManager().disablePlugin(pe);
        AntiEspModule module = new AntiEspModule();
        module.onLoad(context());
        module.onEnable();
        assertEquals(1, tasks.size());
        tasks.get(0).run();
        assertTrue(lines.stream().anyMatch(l -> l.contains("not enabled")), lines.toString());
        module.onDisable();
    }
}
