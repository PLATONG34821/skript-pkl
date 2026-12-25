package io.github.platong34821.skriptpkl;

import io.github.platong34821.skriptpkl.PklManager.PathCheck;
import io.github.platong34821.skriptpkl.PklManager.RenderFormat;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.logging.Logger;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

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

    /** Imports {@link #createGate the gate} and takes its {@code v} from there. */
    static final String WAITS_FOR_GATE = "import \"gate.pkl\"\nv = gate.v\n";
    /** Java 21 can only read a named pipe the way Pkl does it without a root directory. */
    static final PklConfig GATE_CONFIG = new PklConfig(10, false, false, 100);

    /** Creates gate.pkl, a named pipe: an evaluation that imports it waits until it has been written and closed. */
    static Path createGate(Path dir) throws Exception {
        Path gate = dir.resolve("gate.pkl");
        boolean created = false;
        try {
            created = new ProcessBuilder("mkfifo", gate.toString()).start().waitFor() == 0;
        } catch (IOException ignored) {
            // no named pipes on this system
        }
        assumeTrue(created);
        return gate;
    }

    @Test
    void untypedBlocksWithOnlyElementsAreLists(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), """
                tags { "weapon"; "starter" }
                nested { new { 1; 2 }; new { name = "x" } }
                mixed { name = "x"; "element" }
                empty {}
                """);
        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("a.pkl", "a"), () -> "Load failed: " + mgr.getLastError());

        assertEquals(List.of("weapon", "starter"), mgr.getList("a", "tags"));
        assertEquals("starter", mgr.getValue("a", "tags.1"));
        assertEquals(List.of(1L, 2L), mgr.getList("a", "nested.0"));
        assertEquals("map", mgr.getType("a", "nested.1"));
        assertEquals("map", mgr.getType("a", "mixed"));
        assertEquals("map", mgr.getType("a", "empty"));

        assertEquals("[\"weapon\",\"starter\"]", mgr.render("a", "tags", RenderFormat.JSON).replaceAll("\\s", ""));
        assertEquals("- weapon\n- starter", mgr.render("a", "tags", RenderFormat.YAML).strip());
        assertTrue(mgr.render("a", null, RenderFormat.JSON).replaceAll("\\s", "").startsWith("{\"tags\":[\"weapon\",\"starter\"]"));
        // Properties files know no lists, there the elements keep their numbers.
        assertTrue(mgr.render("a", null, RenderFormat.PROPERTIES).contains("tags.1 = starter"));
    }

    @Test
    void nodePathsLeadBackToTheirValues(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), """
                items {
                  ["essentials.fly"] { name = "Fly" }
                  ["essentials"] { fly { name = "another one" } }
                  ["Bob's Sword"] { name = "Bob"; tags = List("a", "b") }
                  ["slot[1]"] { name = "Slot" }
                  ["say \\"hi\\""] { name = "Quotes" }
                  [""] { name = "Empty" }
                }
                """);
        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("a.pkl", "a"), () -> "Load failed: " + mgr.getLastError());

        List<String> keys = mgr.getKeys("a", "items", false);
        assertEquals(List.of("essentials.fly", "essentials", "Bob's Sword", "slot[1]", "say \"hi\"", ""), keys);
        List<String> nodes = mgr.getKeys("a", "items", true);
        List<Object> names = nodes.stream().map(node -> mgr.getValue("a", node + ".name")).toList();
        assertEquals(Arrays.asList("Fly", null, "Bob", "Slot", "Quotes", "Empty"), names);
        for (String node : mgr.getRecursiveNodes("a", null)) {
            assertTrue(mgr.pathExists("a", node, PathCheck.ANY), node);
        }
        assertEquals("Bob", mgr.getValue("a", "items.Bob's Sword.name"));
    }

    @Test
    void rendersNumericKeysAndSetElements(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), """
                levels = Map(1, "one", 2, "two")
                set = Set("a", "b")
                pair = Pair("left", "right")
                """);
        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("a.pkl", "a"));
        assertEquals("\"two\"", mgr.render("a", "levels.2", RenderFormat.JSON));
        assertEquals("\"b\"", mgr.render("a", "set.1", RenderFormat.JSON));
        assertEquals("\"right\"", mgr.render("a", "pair.1", RenderFormat.JSON));
    }

    @Test
    void whatCannotBeDoneIsReported(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), "x = 1\n");
        PklManager mgr = new PklManager(tempDir, LOG);
        List<String> ids = new ArrayList<>();
        mgr.setListener(new PklManager.PklListener() {
            @Override
            public void onError(String id, String error) {
                ids.add(id);
            }
        });
        assertTrue(mgr.load("a.pkl", "a"));

        assertFalse(mgr.load("../outside.pkl", " outside "));
        assertFalse(mgr.load(null, "b"));
        assertFalse(mgr.load("a.pkl", " "));
        assertFalse(mgr.loadText(null, "b", null, null));
        assertFalse(mgr.loadText("x = 1", null, null, null));
        assertFalse(mgr.reload(null));
        assertEquals(List.of(), mgr.loadDirectory(null, null, false, null, null));
        assertNull(mgr.render(null, null, RenderFormat.JSON));
        assertNull(mgr.render("unknown", null, RenderFormat.JSON));
        assertNull(mgr.render("a", "x.y", RenderFormat.JSON));
        assertEquals(Arrays.asList("outside", "b", null, "b", null, null, null, null, "unknown", "a"), ids);
        assertEquals(Set.of("a"), mgr.getLoadedIds());
    }

    @Test
    void anErrorHandlerIsNotCalledAgainForItsOwnError(@TempDir Path tempDir) {
        PklManager mgr = new PklManager(tempDir, LOG);
        List<String> errors = new ArrayList<>();
        mgr.setListener(new PklManager.PklListener() {
            @Override
            public void onError(String id, String error) {
                errors.add(id + ": " + error.split(" ")[2]);
                mgr.render(id, null, RenderFormat.JSON); // fails too, the id is not loaded
            }
        });

        assertFalse(mgr.loadText("v = ", "broken", null, null));
        assertEquals(List.of("broken: evaluate", "broken: render"), errors);

        errors.clear();
        assertNull(mgr.render("other", null, RenderFormat.JSON));
        assertNull(mgr.render("other", null, RenderFormat.JSON));
        assertEquals(List.of("other: render", "other: render"), errors, "the same error later on is a new one");
    }

    @Test
    void bytesBecomeBase64(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), "b = Bytes(1, 2, 255)\n");
        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.load("a.pkl", "a"));
        assertEquals("AQL/", mgr.getValue("a", "b"));
    }

    @Test
    void aTimedOutFileDoesNotAffectTheOthers(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), "v = 1\n");
        Files.writeString(tempDir.resolve("b_slow.pkl"),
                "local function f(n: Int): Int = if (n < 2) n else f(n - 1) + f(n - 2)\nv = f(60)\n");
        Files.writeString(tempDir.resolve("c.pkl"), "v = 3\n");
        Files.writeString(tempDir.resolve("d.pkl"), "v = 4\n");
        PklManager mgr = new PklManager(tempDir, LOG);
        assertTrue(mgr.loadText("v = 0", "first", null, null)); // the very first evaluation starts Pkl, which takes a while
        mgr.setConfig(new PklConfig(2, true, false, 100));
        assertEquals(List.of("a", "c", "d"), mgr.loadDirectory(".", "", false, List.of(), Map.of()));
        assertTrue(mgr.getLastError().contains("1 file(s) failed"), mgr.getLastError());
        assertTrue(mgr.getLastError().contains("timed out"), mgr.getLastError());
    }

    @Test
    void fractionsOfASecondAreAValidTimeLimit() {
        assertEquals(Duration.ofMillis(500), new PklConfig(0.5, true, false, 100).evaluationTimeout());
        assertEquals(Duration.ofSeconds(10), PklConfig.DEFAULT.evaluationTimeout());
        assertEquals(Duration.ofMillis(1), new PklConfig(0.0001, true, false, 100).evaluationTimeout());
        assertNull(new PklConfig(0, true, false, 100).evaluationTimeout());
        assertNull(new PklConfig(-1, true, false, 100).evaluationTimeout());
    }

    @Test
    void anUnreadableSubfolderIsReportedAndSkipped(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), "v = 1\n");
        Path locked = Files.createDirectories(tempDir.resolve("locked"));
        Files.writeString(Files.createDirectories(tempDir.resolve("z")).resolve("b.pkl"), "v = 2\n");
        assumeTrue(locked.toFile().setReadable(false) && !Files.isReadable(locked));
        try {
            PklManager mgr = new PklManager(tempDir, LOG);
            assertEquals(List.of("a", "z/b"), mgr.loadDirectory(".", "", true, List.of(), Map.of()));
            assertTrue(mgr.getLastError().contains("locked"), mgr.getLastError());
        } finally {
            locked.toFile().setReadable(true);
        }
    }

    @Test
    void linkedFoldersAreFollowedInsideTheServerRoot(@TempDir Path tempDir) throws Exception {
        Path server = Files.createDirectories(tempDir.resolve("server"));
        Path shared = Files.createDirectories(server.resolve("shared"));
        Path configs = Files.createDirectories(server.resolve("configs"));
        Path outside = Files.createDirectories(tempDir.resolve("outside"));
        Files.writeString(shared.resolve("a.pkl"), "v = 1\n");
        Files.writeString(outside.resolve("b.pkl"), "v = 2\n");
        try {
            Files.createSymbolicLink(configs.resolve("linked"), shared);
            Files.createSymbolicLink(configs.resolve("away"), outside);
            Files.createSymbolicLink(configs.resolve("loop"), configs);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "no symbolic links here");
        }

        PklManager mgr = new PklManager(server, LOG);
        assertEquals(List.of("linked/a"), mgr.loadDirectory("configs", "", true, List.of(), Map.of()));
        assertTrue(mgr.getLastError().contains("outside server root"), mgr.getLastError());
        assertTrue(mgr.getLastError().contains("1 file(s) failed"), mgr.getLastError());
    }

    @Test
    void generatedIdsHaveNoOuterSpaces(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("a.pkl"), "v = 1\n");
        PklManager mgr = new PklManager(tempDir, LOG);
        assertEquals(List.of("my a"), mgr.loadDirectory(".", " my ", false, List.of(), Map.of()));
        assertEquals(1L, mgr.getValue("my a", "v"));
        assertTrue(mgr.unload(" my a "));
    }

    @Test
    void errorsOfSeparateOperationsDoNotMix(@TempDir Path tempDir) throws Exception {
        Files.writeString(tempDir.resolve("good.pkl"), "v = 1\n");
        Files.writeString(tempDir.resolve("bad.pkl"), "v = \n");
        PklManager mgr = new PklManager(tempDir, LOG);

        // Off the main thread: the result is handed over, not published.
        assertFalse(mgr.load("bad.pkl", "bad"));
        assertNull(mgr.runDetached(() -> assertTrue(mgr.load("good.pkl", "good"))));
        assertTrue(mgr.getLastError().contains("'bad'"));
        assertTrue(mgr.load("good.pkl", "good"));
        String detached = mgr.runDetached(() -> {
            assertFalse(mgr.load("missing.pkl", "missing"));
            assertTrue(mgr.getLastError().contains("not found"));
        });
        assertTrue(detached.contains("not found"));
        assertNull(mgr.getLastError());

        // Whoever reacts to an error sees that one, and does not replace it by loading something else.
        List<String> seen = new ArrayList<>();
        mgr.setListener(new PklManager.PklListener() {
            @Override
            public void onError(String id, String error) {
                mgr.withLastError(error, () -> {
                    seen.add(mgr.getLastError());
                    assertTrue(mgr.load("good.pkl", "good"));
                    assertNull(mgr.getLastError());
                });
            }
        });
        assertFalse(mgr.load("bad.pkl", "bad"));
        assertEquals(List.of(mgr.getLastError()), seen);
    }

    @Test
    void anOlderReloadDoesNotReplaceANewerOne(@TempDir Path tempDir) throws Exception {
        Path file = Files.writeString(tempDir.resolve("a.pkl"), "v = 1\n");
        PklManager mgr = new PklManager(tempDir, LOG, GATE_CONFIG);
        assertTrue(mgr.load("a.pkl", "a"));

        Path gate = createGate(tempDir);
        Files.writeString(file, WAITS_FOR_GATE);
        AtomicBoolean slowSucceeded = new AtomicBoolean();
        Thread slow = new Thread(() -> slowSucceeded.set(mgr.reload("a")));
        slow.start();
        try (OutputStream out = Files.newOutputStream(gate)) { // opens once the evaluation is waiting
            out.write("v = \"old\"\n".getBytes(StandardCharsets.UTF_8));
            Files.writeString(file, "v = \"new\"\n");
            assertTrue(mgr.reload("a"));
        }
        slow.join();
        assertTrue(slowSucceeded.get());
        assertEquals("new", mgr.getValue("a", "v"));
    }
}
