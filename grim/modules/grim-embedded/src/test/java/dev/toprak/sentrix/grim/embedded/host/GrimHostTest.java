package dev.toprak.sentrix.grim.embedded.host;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GrimHostTest {

    @Test
    void pluginYmlKeepsEverythingButTheName() {
        String yml = "name: GrimAC\nversion: 2.3.75-e457d55\nmain: ac.grim.X\npermissions:\n  grim.exempt:\n    default: \"false\"\n";
        String out = GrimHost.renamed(yml);
        assertTrue(out.startsWith("name: SentrixGrim\n"), out);
        assertTrue(out.contains("version: 2.3.75-e457d55"));
        assertTrue(out.contains("grim.exempt"));
        assertFalse(out.contains("GrimAC"));
    }

    @Test
    void hostNameDiffersFromSentrix() {
        // PluginBase#equals compares names: the host must never equal the Sentrix plugin
        assertFalse(GrimHost.NAME.equalsIgnoreCase("Sentrix"));
        assertEquals("SentrixGrim", GrimHost.NAME);
    }
}
