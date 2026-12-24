package io.github.platong34821.skriptpkl;

import io.github.platong34821.skriptpkl.PklManager.PathCheck;
import io.github.platong34821.skriptpkl.PklManager.RenderFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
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

        // Scalar lookups
        assertEquals("ดาบเหล็ก", mgr.getValue("shop", "items.sword.name"));
        assertEquals(18.5, ((Number) mgr.getValue("shop", "items.sword.price")).doubleValue(), 1e-9);
        assertEquals(250L, ((Number) mgr.getValue("shop", "items.shield.price")).longValue());
        assertEquals(Duration.ofSeconds(5), mgr.getValue("shop", "cooldown"));

        // List & indexed lookup
        assertEquals(List.of("common", "rare", "legendary"), mgr.getList("shop", "tiers"));
        assertEquals("melee", mgr.getValue("shop", "items.sword.tags.0"));
        assertEquals("starter", mgr.getValue("shop", "items.sword.tags.1"));

        // Order-preserving keys & full nodes
        assertEquals(List.of("sword", "shield"), mgr.getKeys("shop", "items", false));
        assertEquals(List.of("items.sword", "items.shield"), mgr.getKeys("shop", "items", true));
        assertEquals(List.of("cooldown", "tiers", "items"), mgr.getKeys("shop", null, false));

        // Recursive nodes
        List<String> rec = mgr.getRecursiveNodes("shop", "items.sword");
        assertEquals(List.of(
                "items.sword.category",
                "items.sword.name",
                "items.sword.price",
                "items.sword.tags",
                "items.sword.tags.0",
                "items.sword.tags.1"
        ), rec);

        // Size, type, empty, and map checks
        assertEquals(2L, mgr.getSize("shop", "items"));
        assertEquals(3L, mgr.getSize("shop", "tiers"));
        assertEquals(3L, mgr.getSize("shop", null));
        assertEquals("string", mgr.getType("shop", "items.sword.name"));
        assertEquals("number", mgr.getType("shop", "items.sword.price"));
        assertEquals("duration", mgr.getType("shop", "cooldown"));
        assertEquals("list", mgr.getType("shop", "tiers"));
        assertEquals("map", mgr.getType("shop", "items.sword"));
        assertFalse(mgr.isEmpty("shop", null));
        assertFalse(mgr.isEmpty("shop", "items.sword.tags"));
        assertTrue(mgr.isEmpty("shop", "items.shield.tags"));
        assertTrue(mgr.isEmpty("shop", "items.missing"));

        // Path existence checks
        assertTrue(mgr.pathExists("shop", "items.sword", PathCheck.ANY));
        assertTrue(mgr.pathExists("shop", "items.sword", PathCheck.MAP));
        assertFalse(mgr.pathExists("shop", "items.sword", PathCheck.VALUE));
        assertTrue(mgr.pathExists("shop", "items.sword.price", PathCheck.VALUE));
        assertTrue(mgr.pathExists("shop", "tiers", PathCheck.LIST));
        assertFalse(mgr.pathExists("shop", "tiers", PathCheck.MAP));
        assertFalse(mgr.pathExists("shop", "items.missing", PathCheck.ANY));
    }

    @Test
    void validationErrorRecordsLastErrorAndPreservesPreviousValidCache(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("config.pkl");
        Files.writeString(file, "price: Number(this > 0) = 42.0\n");

        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("config.pkl", "cfg"));
        assertEquals(42.0, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        // Break the constraint (negative price)
        Files.writeString(file, "price: Number(this > 0) = -5.0\n");
        assertFalse(mgr.reload("cfg"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("this > 0"), () -> "Unexpected error: " + mgr.getLastError());

        // Previous valid value must stay intact
        assertEquals(42.0, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        // Fix file & reload
        Files.writeString(file, "price: Number(this > 0) = 99.5\n");
        assertTrue(mgr.reload("cfg"));
        assertNull(mgr.getLastError());
        assertEquals(99.5, ((Number) mgr.getValue("cfg", "price")).doubleValue(), 1e-9);

        assertTrue(mgr.unload("cfg"));
        assertFalse(mgr.isLoaded("cfg"));
    }

    @Test
    void loadsDirectoryFlatAndRecursiveWithExclusionsAndPrefix(@TempDir Path tempDir) throws Exception {
        Path dir = tempDir.resolve("configs");
        Path sub = dir.resolve("nested");
        Files.createDirectories(sub);

        Files.writeString(dir.resolve("base_schema.pkl"), "title: String\n");
        Files.writeString(dir.resolve("alpha.pkl"), "amends \"base_schema.pkl\"\ntitle = \"Alpha\"\n");
        Files.writeString(dir.resolve("beta.pkl"), "amends \"base_schema.pkl\"\ntitle = \"Beta\"\n");
        Files.writeString(sub.resolve("gamma.pkl"), "title = \"Gamma\"\n");

        PklManager mgr = new PklManager(tempDir, LOG);
        List<String> flatIds = mgr.loadDirectory("configs", "cfg_", false, List.of("*_schema.pkl"), Map.of());
        assertEquals(List.of("cfg_alpha", "cfg_beta"), flatIds);
        assertEquals("Alpha", mgr.getValue("cfg_alpha", "title"));
        assertEquals("Beta", mgr.getValue("cfg_beta", "title"));
        assertFalse(mgr.isLoaded("cfg_base_schema"));
        assertFalse(mgr.isLoaded("cfg_nested/gamma"));

        mgr.unloadAll();
        List<String> recIds = mgr.loadDirectory("configs", "", true, List.of("*_schema.pkl"), Map.of());
        assertEquals(List.of("alpha", "beta", "nested/gamma"), recIds);
        assertEquals("Gamma", mgr.getValue("nested/gamma", "title"));
    }

    @Test
    void supportsExternalPropertiesPklProjectAndNativeRenderers(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("PklProject"), """
                amends "pkl:Project"

                evaluatorSettings {
                  externalProperties {
                    ["projectEnv"] = "from_project"
                  }
                }
                """);

        Files.writeString(tempDir.resolve("app.pkl"), """
                env: String = read("prop:env")
                projectEnv: String = read("prop:projectEnv")
                mult: Float = read("prop:mult").toFloat()
                basePrice = 100 * mult
                nested {
                  enabled = true
                  label = "ร้านค้า"
                }
                """);

        PklManager mgr = new PklManager(tempDir, LOG);
        Map<String, String> props = PklManager.parseExternalProperties(new String[]{"env=prod", "mult=1.5"});
        assertTrue(mgr.load("app.pkl", "app", props), () -> "Load failed: " + mgr.getLastError());

        assertEquals("prod", mgr.getValue("app", "env"));
        assertEquals("from_project", mgr.getValue("app", "projectEnv"));
        assertEquals(150.0, ((Number) mgr.getValue("app", "basePrice")).doubleValue(), 1e-9);

        // Reload preserves external properties
        assertTrue(mgr.reload("app"));
        assertEquals(150.0, ((Number) mgr.getValue("app", "basePrice")).doubleValue(), 1e-9);

        // Render full module & subtree as JSON, YAML, PCF, Properties
        String json = mgr.render("app", null, RenderFormat.JSON);
        assertNotNull(json);
        assertTrue(json.contains("\"env\": \"prod\""));
        assertTrue(json.contains("\"basePrice\": 150.0"));

        String yaml = mgr.render("app", "nested", RenderFormat.YAML);
        assertNotNull(yaml);
        assertTrue(yaml.contains("enabled: true"));
        assertTrue(yaml.contains("label: ร้านค้า"));

        String pcf = mgr.render("app", "nested", RenderFormat.PCF);
        assertNotNull(pcf);
        assertTrue(pcf.contains("enabled = true"));

        String properties = mgr.render("app", null, RenderFormat.PROPERTIES);
        assertNotNull(properties);
        assertTrue(properties.contains("env = prod"));

        String nestedProps = mgr.render("app", "nested", RenderFormat.PROPERTIES);
        assertNotNull(nestedProps);
        assertTrue(nestedProps.contains("enabled = true"));
        assertTrue(nestedProps.contains("label ="));

        // Unsupported renderer type (Duration -> JSON) returns null and records lastError instead of throwing
        Files.writeString(tempDir.resolve("dur.pkl"), "timeout = 5.s\n");
        assertTrue(mgr.load("dur.pkl", "dur"));
        assertNull(mgr.render("dur", null, RenderFormat.JSON));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("Duration"), () -> "Unexpected render error: " + mgr.getLastError());
        String durPcf = mgr.render("dur", null, RenderFormat.PCF);
        assertNotNull(durPcf);
        assertTrue(durPcf.contains("5.s"));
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

    @Test
    void directoryAndReloadAllPreservePartialFailureErrorsAndHandleBadGlobs(@TempDir Path tempDir) throws Exception {
        Path dir = tempDir.resolve("batch");
        Files.createDirectories(dir);

        Files.writeString(dir.resolve("a_good.pkl"), "value = 1\n");
        Files.writeString(dir.resolve("b_broken.pkl"), "price: Number(this > 0) = -10\n");
        Files.writeString(dir.resolve("c_good.pkl"), "value = 3\n");

        PklManager mgr = new PklManager(tempDir, LOG);
        List<String> loaded = mgr.loadDirectory("batch", "", false, List.of(), Map.of());
        assertEquals(List.of("a_good", "c_good"), loaded);
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("b_broken"), () -> "Expected b_broken in error: " + mgr.getLastError());
        assertTrue(mgr.getLastError().contains("1 file(s) failed"));

        // Break a_good on disk, keep c_good valid, then reloadAll -> must report error even if c_good reloads after a_good
        Files.writeString(dir.resolve("a_good.pkl"), "value: Int(this > 0) = -1\n");
        int reloaded = mgr.reloadAll();
        assertEquals(1, reloaded);
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("a_good"));
        // Previous valid cache for a_good must remain intact
        assertEquals(1L, ((Number) mgr.getValue("a_good", "value")).longValue());

        // Malformed exclude glob must record error gracefully instead of throwing
        List<String> badGlob = mgr.loadDirectory("batch", "", false, List.of("[unclosed"), Map.of());
        assertTrue(badGlob.isEmpty());
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("Invalid exclude pattern"));
    }

    @Test
    void handlesLeadingSlashesInvalidPathsCommentsOnlyTabsAndNullableLists(@TempDir Path tempDir) throws Exception {
        Path sub = tempDir.resolve("sub");
        Files.createDirectories(sub);
        Files.writeString(sub.resolve("tabs.pkl"), "// comment header\nitem {\n\tname = \"Tab OK\"\n\ttags = new Listing { \"a\"; null; \"b\" }\n}\n");
        Files.writeString(sub.resolve("comments_only.pkl"), "// only comments here\n/* block comment */\n");

        PklManager mgr = new PklManager(tempDir, LOG);

        // Leading forward slash and backslash both resolve relative to baseDir
        assertTrue(mgr.load("/sub/tabs.pkl", "slash_ok"), () -> "Load failed: " + mgr.getLastError());
        assertEquals("Tab OK", mgr.getValue("slash_ok", "item.name"));
        assertTrue(mgr.load("\\sub\\tabs.pkl", "backslash_ok"), () -> "Load failed: " + mgr.getLastError());
        assertEquals("Tab OK", mgr.getValue("backslash_ok", "item.name"));

        // Nullable list contains nulls in PklManager (filtered in ExprPklValue)
        List<Object> rawList = mgr.getList("slash_ok", "item.tags");
        assertNotNull(rawList);
        assertEquals(3, rawList.size());
        assertNull(rawList.get(1));

        // Comments-only file loads cleanly as an empty module
        assertTrue(mgr.load("sub/comments_only.pkl", "empty_mod"), () -> "Load failed: " + mgr.getLastError());
        assertTrue(mgr.isLoaded("empty_mod"));
        assertTrue(mgr.isEmpty("empty_mod", null));
        assertEquals(0L, mgr.getSize("empty_mod", null));

        // Illegal path characters record error instead of throwing InvalidPathException
        assertFalse(mgr.load("bad\0path.pkl", "bad_path"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("Invalid Pkl path"));
    }

    @Test
    void supportsInlineTextEnvVariablesAndSharedEvaluatorBatch(@TempDir Path tempDir) throws Exception {
        PklManager mgr = new PklManager(tempDir, LOG);

        // Inline Pkl text with both external properties and environment variables
        String src = """
                envMode: String = read("env:SK_MODE")
                propMult: Float = read("prop:mult").toFloat()
                total = (100 * propMult).round()
                """;
        assertTrue(mgr.loadText(src, "inline_cfg", Map.of("mult", "2.5"), Map.of("SK_MODE", "live")),
                () -> "loadText failed: " + mgr.getLastError());
        assertEquals("live", mgr.getValue("inline_cfg", "envMode"));
        assertEquals(250.0, ((Number) mgr.getValue("inline_cfg", "total")).doubleValue(), 1e-9);

        // Reloading inline text fails gracefully without NPE
        assertFalse(mgr.reload("inline_cfg"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("inline text"));

        // Shared Evaluator batch with 20 valid files amending one schema + 1 broken file
        Path dir = tempDir.resolve("bulk");
        Files.createDirectories(dir);
        Files.writeString(dir.resolve("item_schema.pkl"), "name: String\nprice: Int(this > 0)\nenvTag: String = read(\"env:BATCH_TAG\")\n");
        for (int i = 1; i <= 20; i++) {
            Files.writeString(dir.resolve(String.format("item_%02d.pkl", i)),
                    "amends \"item_schema.pkl\"\nname = \"Item " + i + "\"\nprice = " + (i * 10) + "\n");
        }
        Files.writeString(dir.resolve("item_bad.pkl"), "amends \"item_schema.pkl\"\nname = \"Bad\"\nprice = -5\n");

        List<String> ids = mgr.loadDirectory("bulk", "b_", false, List.of("*_schema.pkl"), Map.of(), Map.of("BATCH_TAG", "v12"));
        assertEquals(20, ids.size());
        assertEquals("Item 20", mgr.getValue("b_item_20", "name"));
        assertEquals("v12", mgr.getValue("b_item_01", "envTag"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("b_item_bad"));
    }

    @Test
    void enforcesSandboxRootDirNetworkBlockAndEvaluationTimeout(@TempDir Path tempDir) throws Exception {
        Path serverRoot = tempDir.resolve("server");
        Files.createDirectories(serverRoot);
        Path outsideFile = tempDir.resolve("secret.pkl");
        Files.writeString(outsideFile, "secret = \"nope\"\n");

        PklConfig strict = new PklConfig(1L, true, false, 100L);
        PklManager mgr = new PklManager(serverRoot, LOG, strict);

        // 1. Path traversal outside server root is blocked
        assertFalse(mgr.load("../secret.pkl", "escape"));
        assertNotNull(mgr.getLastError());
        assertTrue(mgr.getLastError().contains("outside server root"));

        // 2. Pkl-level import outside rootDir is also blocked by Pkl SecurityManager
        Files.writeString(serverRoot.resolve("evil_import.pkl"), "import \"../secret.pkl\" as s\nx = s.secret\n");
        assertFalse(mgr.load("evil_import.pkl", "evil"));
        assertNotNull(mgr.getLastError());

        // 3. Network import is blocked when allowNetworkImports=false
        Files.writeString(serverRoot.resolve("net_import.pkl"), "import \"https://example.com/remote.pkl\" as r\nx = r\n");
        assertFalse(mgr.load("net_import.pkl", "net"));
        assertNotNull(mgr.getLastError());

        // 4. Infinite recursion aborts cleanly within timeout
        Files.writeString(serverRoot.resolve("infinite.pkl"), "function spin(n) = spin(n + 1)\nval = spin(0)\n");
        assertFalse(mgr.load("infinite.pkl", "inf"));
        assertNotNull(mgr.getLastError());
    }

    @Test
    void listenerCallbacksAndFileWatcherHotReloadWork(@TempDir Path tempDir) throws Exception {
        Path file = tempDir.resolve("watched.pkl");
        Files.writeString(file, "version = 1\n");

        PklConfig fastWatch = new PklConfig(10L, true, false, 100L);
        PklManager mgr = new PklManager(tempDir, LOG, fastWatch);

        List<String> events = Collections.synchronizedList(new ArrayList<>());
        CountDownLatch watchLatch = new CountDownLatch(1);
        AtomicBoolean sawWatcherFlag = new AtomicBoolean(false);

        mgr.setListener(new PklManager.PklListener() {
            @Override
            public void onLoad(PklManager.LoadedPkl entry) {
                events.add("load:" + entry.id());
            }

            @Override
            public void onReload(PklManager.LoadedPkl entry, boolean fromWatcher) {
                events.add("reload:" + entry.id() + ":" + fromWatcher);
                if (fromWatcher && "watched".equals(entry.id())) {
                    sawWatcherFlag.set(true);
                    watchLatch.countDown();
                }
            }

            @Override
            public void onError(String id, String error) {
                events.add("error:" + id);
            }
        });

        assertTrue(mgr.load("watched.pkl", "watched"));
        assertEquals(1L, ((Number) mgr.getValue("watched", "version")).longValue());
        assertTrue(events.contains("load:watched"));

        try (PklFileWatcher watcher = new PklFileWatcher(mgr, LOG)) {
            assertTrue(watcher.watch("watched"));
            assertTrue(watcher.isWatching("watched"));

            // Ensure filesystem mtime advances and modify the watched file
            Thread.sleep(150);
            Files.writeString(file, "version = 2\n");

            assertTrue(watchLatch.await(5, TimeUnit.SECONDS), "Expected file watcher hot-reload within 5s");
            assertTrue(sawWatcherFlag.get());
            assertEquals(2L, ((Number) mgr.getValue("watched", "version")).longValue());
            assertTrue(events.contains("reload:watched:true"));

            assertTrue(watcher.unwatch("watched"));
            assertFalse(watcher.isWatching("watched"));
        }
    }
}
