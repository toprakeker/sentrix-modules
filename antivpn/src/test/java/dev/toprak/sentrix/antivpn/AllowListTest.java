package dev.toprak.sentrix.antivpn;

import dev.toprak.sentrix.antivpn.net.IpAddress;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.util.List;
import java.util.UUID;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AllowListTest {

    @TempDir
    File dir;

    private static Logger quiet() {
        Logger l = Logger.getAnonymousLogger();
        l.setUseParentHandlers(false);
        return l;
    }

    private static IpAddress ip(String s) {
        return IpAddress.parse(s).orElseThrow();
    }

    @Test
    void kinds() {
        assertEquals(AllowList.Kind.UUID, AllowList.kind("069a79f4-44e9-4726-a5be-fca90e38aaf5"));
        assertEquals(AllowList.Kind.ADDRESS, AllowList.kind("1.2.3.4"));
        assertEquals(AllowList.Kind.ADDRESS, AllowList.kind("2001:db8::/32"));
        assertEquals(AllowList.Kind.NAME, AllowList.kind("Notch"));
        assertEquals(AllowList.Kind.NAME, AllowList.kind(".BedrockPlayer"));
        assertEquals(AllowList.Kind.INVALID, AllowList.kind("two words"));
        assertEquals(AllowList.Kind.INVALID, AllowList.kind(""));
    }

    @Test
    void commandEntriesPersistAndReload() throws Exception {
        File f = new File(dir, "allowlist.yml");
        AllowList a = new AllowList(f, quiet());
        a.load(List.of("ConfigGuy"), List.of("10.0.0.0/8"));
        UUID id = UUID.randomUUID();
        assertTrue(a.add(id.toString()));
        assertTrue(a.add("Alex"));
        assertTrue(a.add("203.0.113.0/24"));
        assertFalse(a.add("alex"), "duplicates are case-insensitive");
        assertFalse(a.add("not valid"));

        AllowList b = new AllowList(f, quiet());
        b.load(List.of("ConfigGuy"), List.of());
        assertTrue(b.allowsPlayer(id, "whoever"));
        assertTrue(b.allowsPlayer(null, "ALEX"));
        assertTrue(b.allowsPlayer(null, "configguy"));
        assertTrue(b.allowsAddress(ip("203.0.113.9")));
        assertFalse(b.allowsAddress(ip("203.0.114.9")));
        assertTrue(b.inConfig("configguy"));

        assertTrue(b.remove("ALEX"));
        assertFalse(b.remove("ConfigGuy"), "config.yml entries are not removed by command");
        assertFalse(b.allowsPlayer(null, "alex"));
        assertTrue(b.remove("203.0.113.0/24"));
        assertFalse(b.allowsAddress(ip("203.0.113.9")));
    }
}
