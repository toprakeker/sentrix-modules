package dev.toprak.sentrix.antivpn;

import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The files shipped in the module jar must parse and contain everything the code reads. */
class BundledResourcesTest {

    static YamlConfiguration load(String name) throws Exception {
        try (InputStream in = BundledResourcesTest.class.getClassLoader().getResourceAsStream(name)) {
            assertNotNull(in, name + " missing from the module resources");
            return YamlConfiguration.loadConfiguration(new InputStreamReader(in, StandardCharsets.UTF_8));
        }
    }

    @Test
    void defaultConfigParsesWithoutWarningsAndIsLocalOnly() throws Exception {
        List<String> warnings = new ArrayList<>();
        Settings s = Settings.parse(load("config.yml"), warnings::add);
        assertTrue(warnings.isEmpty(), warnings.toString());
        assertEquals(Action.KICK, s.action(Category.TOR));
        assertEquals(Action.FLAG, s.action(Category.VPN));
        assertEquals(Action.FLAG, s.action(Category.DATACENTER));
        assertFalse(s.external().any(), "third-party services must be off by default");
        assertFalse(s.kickBeforeJoin());
        assertFalse(s.showIpInAlerts());
        assertFalse(s.asnSource().enabled());
        assertEquals(3, s.sources().size());
        assertTrue(s.sources().stream().allMatch(x -> x.enabled() && x.urls().stream().allMatch(u -> u.startsWith("https://"))));
        assertEquals("sentrix.antivpn.bypass", s.bypassPermission());
    }

    @Test
    void badValuesFallBackWithWarnings() {
        YamlConfiguration cfg = new YamlConfiguration();
        cfg.set("actions.tor", "ban");
        cfg.set("lists.sources.bad.category", "other");
        cfg.set("lists.sources.bad.urls", List.of("https://x"));
        cfg.set("lists.sources.nourl.category", "vpn");
        cfg.set("lists.custom.vpn", List.of("1.2.3.0/24", "nope"));
        cfg.set("asn.enabled", true);
        cfg.set("asn.datacenter", List.of("AS16509", "x"));
        cfg.set("allow.addresses", List.of("1.1.1.1", "bad"));
        cfg.set("flag.severity", "LOUD");
        List<String> warnings = new ArrayList<>();
        Settings s = Settings.parse(cfg, warnings::add);
        assertEquals(Action.KICK, s.action(Category.TOR));
        assertTrue(s.sources().isEmpty());
        assertTrue(s.asnSource().enabled());
        assertEquals(Category.DATACENTER, s.asns().get(16509));
        assertEquals(List.of("1.1.1.1"), s.allowCidrs());
        assertEquals(7, warnings.size(), warnings.toString());
    }

    @Test
    void messagesContainEveryKeyTheCodeUsesAndRender() throws Exception {
        YamlConfiguration messages = load("messages.yml");
        Set<String> used = new HashSet<>();
        Pattern p = Pattern.compile("\"(antivpn\\.[a-z0-9.-]+)\"");
        Path src = Path.of("src/main/java");
        try (Stream<Path> files = Files.walk(src)) {
            for (Path f : files.filter(x -> x.toString().endsWith(".java")).toList()) {
                Matcher m = p.matcher(Files.readString(f));
                while (m.find()) {
                    String key = m.group(1);
                    if (!key.endsWith(".")) {
                        used.add(key);
                    }
                }
            }
        }
        assertTrue(used.size() > 30, "found " + used);
        for (String key : used) {
            assertTrue(messages.isString(key), "messages.yml lacks " + key);
        }
        for (Category c : Category.values()) {
            assertTrue(messages.isString("antivpn.category." + c.key()));
        }
        TagResolver ph = TagResolver.resolver(Placeholder.unparsed("player", "Steve"), Placeholder.unparsed("target", "Steve"));
        for (String key : messages.getKeys(true)) {
            if (messages.isString(key)) {
                String plain = PlainTextComponentSerializer.plainText().serialize(
                        MiniMessage.miniMessage().deserialize(messages.getString(key), ph));
                assertFalse(plain.contains("<red>") || plain.contains("<gray>"), key + " -> " + plain);
            }
        }
        String help = PlainTextComponentSerializer.plainText().serialize(
                MiniMessage.miniMessage().deserialize(messages.getString("antivpn.command.help")));
        assertTrue(help.contains("check <player|ip>"), help);
        String kick = PlainTextComponentSerializer.plainText().serialize(
                MiniMessage.miniMessage().deserialize(messages.getString("antivpn.kick")));
        assertFalse(kick.toLowerCase().contains("vpn") || kick.toLowerCase().contains("tor ")
                || kick.toLowerCase().contains("proxy"), "kick message must not reveal the detection: " + kick);
    }

    @Test
    void moduleDescriptorNamesTheEntryClass() throws Exception {
        YamlConfiguration module = load("module.yml");
        assertEquals("antivpn", module.getString("name"));
        assertTrue(dev.toprak.sentrix.api.module.SentrixModule.class
                .isAssignableFrom(Class.forName(module.getString("main"))));
        assertFalse(new File("src/main/resources/plugin.yml").exists());
    }
}
