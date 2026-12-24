package io.github.platong34821.skriptpkl;

import io.github.platong34821.skriptpkl.PklManager.PathCheck;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;

class PklManagerTest {

    private static final Logger LOG = Logger.getLogger("skript-pkl-test");

    @Test
    void loadsAmendsSchemaUnicodeStringsMapsListsAndDurations(@TempDir Path tempDir) throws Exception {
        Path schema = tempDir.resolve("schema.pkl");
        Files.writeString(schema, """
                typealias Category = "weapon" | "armor" | "consumable"

                class ShopItem {
                  category: Category
                  name: String
                  price: Number(this > 0)
                  tags: Listing<String> = new {}
                }

                cooldown: Duration
                tiers: Listing<String>
                items: Mapping<String, ShopItem>
                """);

        Path data = tempDir.resolve("shop.pkl");
        Files.writeString(data, """
                amends "schema.pkl"

                cooldown = 5.s

                tiers {
                  "common"
                  "rare"
                  "legendary"
                }

                items {
                  ["sword"] {
                    category = "weapon"
                    name = "ดาบเหล็ก"
                    price = 18.5
                    tags { "melee"; "starter" }
                  }
                  ["shield"] {
                    category = "armor"
                    name = "โล่ไม้"
                    price = 250
                  }
                }
                """);

        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("shop.pkl", "shop"), () -> "Load failed: " + mgr.getLastError());
        assertNull(mgr.getLastError());
        assertTrue(mgr.isLoaded("shop"));

        assertEquals("ดาบเหล็ก", mgr.getValue("shop", "items.sword.name"));
        assertEquals(18.5, ((Number) mgr.getValue("shop", "items.sword.price")).doubleValue(), 1e-9);
        assertEquals(250L, ((Number) mgr.getValue("shop", "items.shield.price")).longValue());
        assertEquals(Duration.ofSeconds(5), mgr.getValue("shop", "cooldown"));

        assertEquals(List.of("common", "rare", "legendary"), mgr.getList("shop", "tiers"));
        assertEquals("melee", mgr.getValue("shop", "items.sword.tags.0"));
        assertEquals("starter", mgr.getValue("shop", "items.sword.tags.1"));

        assertEquals(List.of("sword", "shield"), mgr.getKeys("shop", "items", false));
        assertEquals(List.of("items.sword", "items.shield"), mgr.getKeys("shop", "items", true));
        assertEquals(List.of("cooldown", "tiers", "items"), mgr.getKeys("shop", null, false));

        assertTrue(mgr.pathExists("shop", "items.sword", PathCheck.ANY));
        assertFalse(mgr.pathExists("shop", "items.sword", PathCheck.VALUE));
        assertTrue(mgr.pathExists("shop", "items.sword.price", PathCheck.VALUE));
        assertTrue(mgr.pathExists("shop", "tiers", PathCheck.LIST));
        assertFalse(mgr.pathExists("shop", "items.missing", PathCheck.ANY));
    }

    @Test
    void validationErrorRecordsLastErrorAndPreservesPreviousValidCache(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("config.pkl");
        Files.writeString(file, "price: Number(this > 0) = 42.0\n");

        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("config.pkl", "cfg"));
        assertEquals(42.0, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        Files.writeString(file, "price: Number(this > 0) = -5.0\n");
        assertFalse(mgr.reload("cfg"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("this > 0"));
        assertEquals(42.0, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        Files.writeString(file, "price: Number(this > 0) = 99.5\n");
        assertTrue(mgr.reload("cfg"));
        assertNull(mgr.getLastError());
        assertEquals(99.5, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        assertTrue(mgr.unload("cfg"));
        assertFalse(mgr.isLoaded("cfg"));
    }

    @Test
    void dottedKeysAndDefaultIdWork(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("my_settings.pkl");
        Files.writeString(file, """
                entries {
                  ["item.special"] = "ok"
                }
                """);

        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("my_settings.pkl", null));
        assertTrue(mgr.isLoaded("my_settings"));
        assertEquals("ok", mgr.getValue("my_settings", "entries.item.special"));
        assertEquals("ok", mgr.getValue("my_settings", "entries.\"item.special\""));
    }
}
