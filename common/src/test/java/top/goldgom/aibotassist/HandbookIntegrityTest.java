package top.goldgom.aibotassist;

import com.google.gson.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class HandbookIntegrityTest {
    private static Path repoRoot() {
        Path cwd = Path.of("").toAbsolutePath().normalize();
        return Files.isDirectory(cwd.resolve("common")) ? cwd : cwd.getParent();
    }

    private static JsonObject readJson(Path p) throws Exception {
        return JsonParser.parseString(Files.readString(p, StandardCharsets.UTF_8)).getAsJsonObject();
    }

    @Test
    void modonomiconHandbookStructureModeConditionsLinksRecipesAssetsAndTranslationsAreValid() throws Exception {
        Path root = repoRoot();
        Path res = root.resolve("common/src/main/resources");
        Path bookDir = res.resolve("data/aibotassist/modonomicon/books/handbook");
        Path mbDir = res.resolve("data/aibotassist/modonomicon/multiblocks");
        Path recipeDir = res.resolve("data/aibotassist/recipe");
        Path assetsDir = res.resolve("assets/aibotassist");

        JsonObject zh = readJson(assetsDir.resolve("lang/zh_cn.json"));
        JsonObject en = readJson(assetsDir.resolve("lang/en_us.json"));

        // 1) book.json
        JsonObject book = readJson(bookDir.resolve("book.json"));
        assertFalse(book.get("generate_book_item").getAsBoolean());
        assertEquals("aibotassist:guide_book", book.get("custom_book_item").getAsString());
        assertFalse(book.get("allow_open_book_with_invalid_links").getAsBoolean());
        assertLangBoth(zh, en, book.get("name").getAsString(), "book.json name");
        assertLangBoth(zh, en, book.get("description").getAsString(), "book.json description");
        assertLangBoth(zh, en, book.get("tooltip").getAsString(), "book.json tooltip");
        assertTrue(Files.isRegularFile(assetsDir.resolve("models/item/guide_book.json")));
        assertTrue(Files.isRegularFile(assetsDir.resolve("textures/item/guide_book.png")));
        assertTrue(Files.isRegularFile(recipeDir.resolve("guide_book.json")));

        // 2) Multiblocks
        Set<String> multiblocks = new HashSet<>();
        try (var s = Files.list(mbDir)) {
            for (Path p : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                String id = "aibotassist:" + p.getFileName().toString().replace(".json", "");
                JsonObject mb = readJson(p);
                assertEquals("modonomicon:dense", mb.get("type").getAsString(), id);
                JsonArray layers = mb.getAsJsonArray("pattern");
                JsonObject mapping = mb.getAsJsonObject("mapping");
                assertTrue(layers.size() > 0, id);
                int expX = layers.get(0).getAsJsonArray().size();
                int expZ = layers.get(0).getAsJsonArray().get(0).getAsString().length();
                int centerCount = 0;
                for (JsonElement layerEl : layers) {
                    JsonArray rows = layerEl.getAsJsonArray();
                    assertEquals(expX, rows.size(), "Row count mismatch in " + id);
                    for (JsonElement rowEl : rows) {
                        String row = rowEl.getAsString();
                        assertEquals(expZ, row.length(), "Col length mismatch in " + id);
                        for (int ci = 0; ci < row.length(); ci++) {
                            char c = row.charAt(ci);
                            if (c == '0') centerCount++;
                            if (c != '_' && c != ' ') {
                                assertTrue(mapping.has(String.valueOf(c)), "Unmapped char '" + c + "' in " + id);
                            }
                        }
                    }
                }
                assertEquals(1, centerCount, "Multiblock must have exactly one '0' center: " + id);
                multiblocks.add(id);
            }
        }
        assertTrue(multiblocks.containsAll(List.of(
            "aibotassist:workstation_grade_1",
            "aibotassist:workstation_grade_2",
            "aibotassist:workstation_grade_3",
            "aibotassist:ai_execution_unit",
            "aibotassist:cooling_loop_demo")));

        // 3) Categories & per-mode visibility matrix
        Set<String> categories = new HashSet<>();
        Map<String, Set<Integer>> categoryTiers = new HashMap<>();
        try (var s = Files.list(bookDir.resolve("categories"))) {
            for (Path p : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                String id = "aibotassist:" + p.getFileName().toString().replace(".json", "");
                JsonObject cat = readJson(p);
                assertLangBoth(zh, en, cat.get("name").getAsString(), id);
                assertLangBoth(zh, en, cat.get("description").getAsString(), id);
                if (cat.has("background")) {
                    String bg = cat.get("background").getAsString();
                    if (bg.startsWith("aibotassist:")) {
                        assertTrue(Files.isRegularFile(assetsDir.resolve(bg.substring("aibotassist:".length()))), "Missing bg: " + bg);
                    }
                }
                Set<Integer> allowedTiers = new HashSet<>(Set.of(1, 2, 3));
                if (cat.has("condition")) {
                    JsonObject cond = cat.getAsJsonObject("condition");
                    assertEquals("aibotassist:game_mode", cond.get("type").getAsString(), id);
                    allowedTiers.clear();
                    for (JsonElement te : cond.getAsJsonArray("tiers")) {
                        int t = te.getAsInt();
                        assertTrue(t >= 1 && t <= 3, "Invalid tier in " + id + ": " + t);
                        allowedTiers.add(t);
                    }
                    assertFalse(allowedTiers.isEmpty(), "Empty tiers in " + id);
                    if (cond.has("tooltip")) {
                        assertLangBoth(zh, en, cond.get("tooltip").getAsString(), id + " condition tooltip");
                    }
                }
                categories.add(id);
                categoryTiers.put(id, allowedTiers);
            }
        }
        assertEquals(9, categories.size(), "Expected 2 Mod Overview + 7 mode-tailored Gameplay Guide categories");
        assertEquals(Set.of("aibotassist:mod_intro", "aibotassist:mod_config", "aibotassist:guide_mode1"),
            visibleCategoriesForTier(categoryTiers, 1));
        assertEquals(Set.of("aibotassist:mod_intro", "aibotassist:mod_config", "aibotassist:guide_mode2"),
            visibleCategoriesForTier(categoryTiers, 2));
        assertEquals(Set.of("aibotassist:mod_intro", "aibotassist:mod_config", "aibotassist:guide_mode3_hw", "aibotassist:guide_mode3_chips",
            "aibotassist:guide_mode4_cluster", "aibotassist:guide_mode4_infra", "aibotassist:guide_mode4_chips"),
            visibleCategoriesForTier(categoryTiers, 3));

        // 4) Entries & pages
        Set<String> entries = new HashSet<>();
        Map<String, JsonObject> entryObjs = new LinkedHashMap<>();
        Map<String, String> entryCategory = new HashMap<>();
        try (var walk = Files.walk(bookDir.resolve("entries"))) {
            for (Path p : walk.filter(f -> f.toString().endsWith(".json")).toList()) {
                String rel = bookDir.resolve("entries").relativize(p).toString().replace('\\', '/').replace(".json", "");
                String id = "aibotassist:" + rel;
                JsonObject obj = readJson(p);
                entries.add(id);
                entryObjs.put(id, obj);
                entryCategory.put(id, obj.get("category").getAsString());
            }
        }
        assertTrue(entries.size() >= 35, "Expected rich two-part + 3-mode entry set, got " + entries.size());

        // 5) Commands
        Set<String> commands = new HashSet<>();
        Map<String, Set<String>> commandAllowed = new HashMap<>();
        try (var s = Files.list(bookDir.resolve("commands"))) {
            for (Path p : s.filter(f -> f.toString().endsWith(".json")).toList()) {
                String id = p.getFileName().toString().replace(".json", "");
                JsonObject cmd = readJson(p);
                assertEquals(-1, cmd.get("max_uses").getAsInt(), "Interactive shortcut commands should be reusable: " + id);
                assertLangBoth(zh, en, cmd.get("success_message").getAsString(), "command " + id);
                Set<String> allowed = new HashSet<>();
                for (JsonElement ae : cmd.getAsJsonArray("allowed_entries")) {
                    String entryRef = ae.getAsString();
                    assertTrue(entries.contains(entryRef), "Command " + id + " references missing entry: " + entryRef);
                    allowed.add(entryRef);
                }
                commands.add(id);
                commandAllowed.put(id, allowed);
            }
        }
        assertTrue(commands.containsAll(List.of(
            "open_settings", "open_chat", "open_ponder", "open_map", "open_game_mode", "open_mode_guide",
            "starter_mode_1", "starter_mode_2", "starter_mode_3")));

        // Verify Page 0 of mod_intro/welcome carries the one-time starter_choice_pending condition
        JsonObject welcomeEntry = entryObjs.get("aibotassist:mod_intro/welcome");
        assertNotNull(welcomeEntry);
        JsonObject welcomePage0 = welcomeEntry.getAsJsonArray("pages").get(0).getAsJsonObject();
        assertEquals("aibotassist:starter_choice_pending",
            welcomePage0.getAsJsonObject("condition").get("type").getAsString(),
            "Page 0 of mod_intro/welcome must be gated by aibotassist:starter_choice_pending");
        String starterZh = zh.get(welcomePage0.get("text").getAsString()).getAsString();
        assertTrue(starterZh.contains("command://starter_mode_1"));
        assertTrue(starterZh.contains("command://starter_mode_2"));
        assertTrue(starterZh.contains("command://starter_mode_3"));

        // Verify redrawn guide_book.png is a 16x16 PNG preserving vanilla book's tilted silhouette (transparent corners)
        var bookImg = javax.imageio.ImageIO.read(assetsDir.resolve("textures/item/guide_book.png").toFile());
        assertNotNull(bookImg);
        assertEquals(16, bookImg.getWidth());
        assertEquals(16, bookImg.getHeight());
        assertEquals(0, (bookImg.getRGB(0, 0) >>> 24), "Top-left corner must stay transparent like vanilla book");
        assertEquals(0, (bookImg.getRGB(15, 15) >>> 24), "Bottom-right corner must stay transparent like vanilla book");
        assertTrue((bookImg.getRGB(8, 5) >>> 24) == 255, "Center front cover must be opaque");

        // 6) Validate every entry, parent, page, recipe, image, multiblock, command permission & mode-safe link
        Pattern linkPattern = Pattern.compile("\\]\\((entry|category|command|item)://([^)#@]+)");
        Set<String> checkedCoords = new HashSet<>();
        for (var e : entryObjs.entrySet()) {
            String entryId = e.getKey();
            JsonObject obj = e.getValue();
            String catId = obj.get("category").getAsString();
            assertTrue(categories.contains(catId), "Unknown category in " + entryId + ": " + catId);
            Set<Integer> sourceTiers = categoryTiers.get(catId);
            String coordKey = catId + "@" + obj.get("x").getAsInt() + "," + obj.get("y").getAsInt();
            assertTrue(checkedCoords.add(coordKey), "Overlapping node coordinate " + coordKey + " on " + entryId);
            assertLangBoth(zh, en, obj.get("name").getAsString(), entryId);
            assertLangBoth(zh, en, obj.get("description").getAsString(), entryId);

            if (obj.has("parents")) {
                for (JsonElement pe : obj.getAsJsonArray("parents")) {
                    String pid = pe.getAsJsonObject().get("entry").getAsString();
                    assertTrue(entries.contains(pid), "Missing parent " + pid + " referenced by " + entryId);
                    assertTrue(categoryTiers.get(entryCategory.get(pid)).containsAll(sourceTiers),
                        "Parent " + pid + " is not unlocked in all modes where " + entryId + " is visible");
                }
            }

            for (JsonElement pageEl : obj.getAsJsonArray("pages")) {
                JsonObject page = pageEl.getAsJsonObject();
                String type = page.get("type").getAsString();
                for (String tk : List.of("title", "title1", "title2", "multiblock_name", "text")) {
                    if (page.has(tk) && !page.get(tk).getAsString().isEmpty()) {
                        String langKey = page.get(tk).getAsString();
                        assertLangBoth(zh, en, langKey, entryId + " " + tk);
                        if (tk.equals("text")) {
                            String zhText = zh.get(langKey).getAsString();
                            String enText = en.get(langKey).getAsString();
                            assertFalse(zhText.contains("`"), "Backticks are dropped by Modonomicon renderer in " + langKey + " (zh)");
                            assertFalse(enText.contains("`"), "Backticks are dropped by Modonomicon renderer in " + langKey + " (en)");
                            assertFalse(zhText.contains("\\n"), "Literal \\n escape in " + langKey + " (zh)");
                            assertFalse(enText.contains("\\n"), "Literal \\n escape in " + langKey + " (en)");
                            if ("modonomicon:crafting_recipe".equals(type) && page.has("recipe_id_2")) {
                                assertTrue(zhText.length() <= 36, "2-recipe zh caption too long (" + zhText.length() + " chars) in " + entryId);
                                assertTrue(enText.length() <= 64, "2-recipe en caption too long (" + enText.length() + " chars) in " + entryId);
                            }
                            validateLinks(zhText, entryId, sourceTiers, entryId + " (zh)", entries, categories, entryCategory, categoryTiers, commands, commandAllowed, linkPattern);
                            validateLinks(enText, entryId, sourceTiers, entryId + " (en)", entries, categories, entryCategory, categoryTiers, commands, commandAllowed, linkPattern);
                        }
                    }
                }
                if ("modonomicon:crafting_recipe".equals(type)) {
                    for (String rk : List.of("recipe_id_1", "recipe_id_2")) {
                        if (page.has(rk)) {
                            String rid = page.get(rk).getAsString();
                            assertTrue(rid.startsWith("aibotassist:"), rid);
                            Path rf = recipeDir.resolve(rid.substring("aibotassist:".length()) + ".json");
                            assertTrue(Files.isRegularFile(rf), "Missing recipe " + rid + " in " + entryId);
                        }
                    }
                } else if ("modonomicon:multiblock".equals(type)) {
                    String mbId = page.get("multiblock_id").getAsString();
                    assertTrue(multiblocks.contains(mbId), "Missing multiblock " + mbId + " in " + entryId);
                } else if ("modonomicon:image".equals(type)) {
                    for (JsonElement imgEl : page.getAsJsonArray("images")) {
                        String img = imgEl.getAsString();
                        if (img.startsWith("aibotassist:")) {
                            assertTrue(Files.isRegularFile(assetsDir.resolve(img.substring("aibotassist:".length()))),
                                "Missing image asset " + img + " in " + entryId);
                        }
                    }
                }
            }
        }
    }

    @Test
    void workstationAndExecutionUnitMultiblocksMatchStationEntityBlueprintsExactBlockForBlock() throws Exception {
        Path root = repoRoot();
        String stationSrc = Files.readString(root.resolve("common/src/main/java/top/goldgom/aibotassist/StationEntity.java"), StandardCharsets.UTF_8);
        String blocksSrc = Files.readString(root.resolve("common/src/main/java/top/goldgom/aibotassist/StationBlocks.java"), StandardCharsets.UTF_8);
        Map<String, String> fieldToBlockId = parseStationBlockFields(blocksSrc);

        Map<String, String> grade1Expected = parsePartSpecs(extractMethodBody(stationSrc, "blueprint(Direction front)"), fieldToBlockId);
        Map<String, String> grade2Expected = new LinkedHashMap<>(grade1Expected);
        grade2Expected.putAll(parsePartSpecs(extractMethodBody(stationSrc, "tier2Additions(Direction front)"), fieldToBlockId));
        Map<String, String> grade3Expected = new LinkedHashMap<>(grade2Expected);
        grade3Expected.putAll(parsePartSpecs(extractMethodBody(stationSrc, "tier3Additions(Direction front)"), fieldToBlockId));
        Map<String, String> execExpected = parsePartSpecs(extractMethodBody(stationSrc, "executorBlueprint(Direction front)"), fieldToBlockId);

        assertEquals(45, grade1Expected.size());
        assertEquals(76, grade2Expected.size());
        assertEquals(112, grade3Expected.size());
        assertEquals(47, execExpected.size());

        Path mbDir = root.resolve("common/src/main/resources/data/aibotassist/modonomicon/multiblocks");
        assertEquals(grade1Expected, parseMultiblockOffsets(readJson(mbDir.resolve("workstation_grade_1.json"))), "workstation_grade_1 mismatch");
        assertEquals(grade2Expected, parseMultiblockOffsets(readJson(mbDir.resolve("workstation_grade_2.json"))), "workstation_grade_2 mismatch");
        assertEquals(grade3Expected, parseMultiblockOffsets(readJson(mbDir.resolve("workstation_grade_3.json"))), "workstation_grade_3 mismatch");
        assertEquals(execExpected, parseMultiblockOffsets(readJson(mbDir.resolve("ai_execution_unit.json"))), "ai_execution_unit mismatch");
        assertEquals(execExpected, parseMultiblockOffsets(readJson(mbDir.resolve("execution_unit.json"))), "execution_unit mismatch");

        // Verify all 4 structures are genuinely non-rectangular (architectural negative space) & wireless mounts are clear
        assertNonRectangularAndClearWireless(grade1Expected, "0,3,1", "Grade 1 Server");
        assertNonRectangularAndClearWireless(grade2Expected, "0,3,1", "Grade 2 Server");
        assertNonRectangularAndClearWireless(grade3Expected, "0,3,1", "Grade 3 Server");
        assertNonRectangularAndClearWireless(execExpected,   "0,3,2", "AI Execution Unit");

        // Verify all 6 256x256 complete megastructure texture sheets exist and decode cleanly
        Path entityTexDir = root.resolve("common/src/main/resources/assets/aibotassist/textures/entity");
        for (String texName : List.of(
            "server_megastructure_g1.png",
            "server_megastructure_g2.png",
            "server_megastructure_g3.png",
            "server_megastructure_emissive.png",
            "executor_megastructure.png",
            "executor_megastructure_emissive.png"
        )) {
            Path tp = entityTexDir.resolve(texName);
            assertTrue(Files.isRegularFile(tp), "Missing megastructure texture: " + texName);
            var img = javax.imageio.ImageIO.read(tp.toFile());
            assertNotNull(img, "Unreadable PNG: " + texName);
            assertEquals(256, img.getWidth(), texName + " width");
            assertEquals(256, img.getHeight(), texName + " height");
        }

        // Guard against NeoForge generic erasure culling bug: StationMultiblockRenderer MUST expose
        // getRenderBoundingBox(BlockEntity) (not StationEntity) so NeoForge's IBlockEntityRendererExtension
        // invokeinterface resolves our 17x11x17 bounds instead of the default 1x1x1 terminal box!
        var mbRendererMethod = top.goldgom.aibotassist.client.StationMultiblockRenderer.class.getMethod(
            "getRenderBoundingBox", net.minecraft.world.level.block.entity.BlockEntity.class);
        assertEquals(net.minecraft.world.phys.AABB.class, mbRendererMethod.getReturnType());
    }

    private static void assertNonRectangularAndClearWireless(Map<String, String> cells, String wirelessCoord, String label) {
        assertFalse(cells.containsKey(wirelessCoord), label + " wireless mount collided with blueprint at " + wirelessCoord);
        int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
        for (String key : cells.keySet()) {
            String[] parts = key.split(",");
            int x = Integer.parseInt(parts[0]), y = Integer.parseInt(parts[1]), z = Integer.parseInt(parts[2]);
            minX = Math.min(minX, x); maxX = Math.max(maxX, x);
            minY = Math.min(minY, y); maxY = Math.max(maxY, y);
            minZ = Math.min(minZ, z); maxZ = Math.max(maxZ, z);
        }
        int bboxVolume = (maxX - minX + 1) * (maxY - minY + 1) * (maxZ - minZ + 1);
        assertTrue(cells.size() <= bboxVolume * 0.65,
            label + " should have irregular sci-fi negative space (<65% fill), got " + cells.size() + "/" + bboxVolume);
    }

    private static Set<String> visibleCategoriesForTier(Map<String, Set<Integer>> categoryTiers, int tier) {
        Set<String> out = new HashSet<>();
        categoryTiers.forEach((id, tiers) -> { if (tiers.contains(tier)) out.add(id); });
        return out;
    }

    private static Map<String, String> parseStationBlockFields(String blocksSrc) {
        Map<String, String> map = new HashMap<>();
        Matcher m = Pattern.compile("public static final RegistrySupplier<Block>\\s+([A-Z0-9_]+)\\s*=\\s*[a-zA-Z0-9_]+\\(\\s*\"([a-z0-9_]+)\"").matcher(blocksSrc);
        while (m.find()) {
            map.put(m.group(1), "aibotassist:" + m.group(2));
        }
        return map;
    }

    private static String extractMethodBody(String src, String signature) {
        int start = src.indexOf(signature);
        assertTrue(start >= 0, "Method signature not found: " + signature);
        int brace = src.indexOf('{', start);
        int depth = 0;
        for (int i = brace; i < src.length(); i++) {
            char c = src.charAt(i);
            if (c == '{') depth++;
            else if (c == '}' && --depth == 0) return src.substring(brace + 1, i);
        }
        throw new AssertionError("Unclosed method body: " + signature);
    }

    private static Map<String, String> parsePartSpecs(String body, Map<String, String> fieldToBlockId) {
        Map<String, String> out = new LinkedHashMap<>();
        Matcher m = Pattern.compile("new PartSpec\\(\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*(-?\\d+)\\s*,\\s*StationBlocks\\.([A-Z0-9_]+)\\.get\\(\\)").matcher(body);
        while (m.find()) {
            int side = Integer.parseInt(m.group(1));
            int up = Integer.parseInt(m.group(2));
            int depth = Integer.parseInt(m.group(3));
            String field = m.group(4);
            String blockId = fieldToBlockId.get(field);
            assertNotNull(blockId, "Unknown StationBlocks field: " + field);
            // For front=NORTH: dx = -side (portSide=WEST), dy = up, dz = depth (back=SOUTH)
            out.put((-side) + "," + up + "," + depth, blockId);
        }
        return out;
    }

    private static Map<String, String> parseMultiblockOffsets(JsonObject mb) {
        JsonArray layers = mb.getAsJsonArray("pattern");
        JsonObject mapping = mb.getAsJsonObject("mapping");
        int sizeY = layers.size();
        int offX = -1, offY = -1, offZ = -1;
        for (int yi = 0; yi < sizeY; yi++) {
            JsonArray rows = layers.get(yi).getAsJsonArray();
            for (int xi = 0; xi < rows.size(); xi++) {
                String row = rows.get(xi).getAsString();
                for (int zi = 0; zi < row.length(); zi++) {
                    if (row.charAt(zi) == '0') {
                        offX = xi;
                        offY = sizeY - 1 - yi;
                        offZ = zi;
                    }
                }
            }
        }
        assertTrue(offX >= 0, "Missing center '0'");
        Map<String, String> out = new LinkedHashMap<>();
        for (int yi = 0; yi < sizeY; yi++) {
            JsonArray rows = layers.get(yi).getAsJsonArray();
            int y = sizeY - 1 - yi;
            for (int xi = 0; xi < rows.size(); xi++) {
                String row = rows.get(xi).getAsString();
                for (int zi = 0; zi < row.length(); zi++) {
                    char c = row.charAt(zi);
                    if (c == '_' || c == ' ') continue;
                    String raw = mapping.getAsJsonObject(String.valueOf(c)).get("block").getAsString();
                    int bracket = raw.indexOf('[');
                    String blockId = bracket >= 0 ? raw.substring(0, bracket) : raw;
                    out.put((xi - offX) + "," + (y - offY) + "," + (zi - offZ), blockId);
                }
            }
        }
        return out;
    }

    private static void assertLangBoth(JsonObject zh, JsonObject en, String key, String ctx) {
        assertTrue(zh.has(key), "Missing zh_cn key '" + key + "' (" + ctx + ")");
        assertTrue(en.has(key), "Missing en_us key '" + key + "' (" + ctx + ")");
        assertFalse(zh.get(key).getAsString().isBlank(), "Blank zh_cn key '" + key + "'");
        assertFalse(en.get(key).getAsString().isBlank(), "Blank en_us key '" + key + "'");
    }

    private static void validateLinks(String text, String sourceEntryId, Set<Integer> sourceTiers, String ctx,
                                      Set<String> entries, Set<String> categories,
                                      Map<String, String> entryCategory, Map<String, Set<Integer>> categoryTiers,
                                      Set<String> commands, Map<String, Set<String>> commandAllowed, Pattern linkPattern) {
        Matcher m = linkPattern.matcher(text);
        while (m.find()) {
            String kind = m.group(1);
            String target = m.group(2);
            switch (kind) {
                case "entry" -> {
                    String full = target.contains(":") ? target : "aibotassist:" + target;
                    assertTrue(entries.contains(full), "Broken entry:// link '" + target + "' in " + ctx);
                    String targetCat = entryCategory.get(full);
                    assertTrue(categoryTiers.get(targetCat).containsAll(sourceTiers),
                        "Cross-mode locked entry:// link '" + full + "' from " + ctx + " (source tiers " + sourceTiers + ", target tiers " + categoryTiers.get(targetCat) + ")");
                }
                case "category" -> {
                    String full = target.contains(":") ? target : "aibotassist:" + target;
                    assertTrue(categories.contains(full), "Broken category:// link '" + target + "' in " + ctx);
                    assertTrue(categoryTiers.get(full).containsAll(sourceTiers),
                        "Cross-mode locked category:// link '" + full + "' from " + ctx);
                }
                case "command" -> {
                    String name = target.contains("/") ? target.substring(target.indexOf('/') + 1) : target;
                    assertTrue(commands.contains(name), "Broken command:// link '" + target + "' in " + ctx);
                    assertTrue(commandAllowed.get(name).contains(sourceEntryId),
                        "Command '" + name + "' missing allowed_entries permission for " + sourceEntryId);
                }
                default -> {}
            }
        }
    }
}
