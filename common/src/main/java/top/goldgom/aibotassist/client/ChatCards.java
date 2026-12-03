package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.text.DecimalFormat;
import java.text.DecimalFormatSymbols;
import java.util.*;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parses assistant markdown messages into text blocks and interactive in-game cards
 * (coordinate teleport, safe command runner, item showcase, and visual crafting/smelting recipes).
 */
public final class ChatCards {
    private static final Pattern FENCED_BLOCK = Pattern.compile("```([a-zA-Z0-9_-]*)\\s*\\r?\\n([\\s\\S]*?)```");
    private static final Set<String> CARD_LANGS = Set.of("card", "mc-card", "aibot-card");
    private static final Set<String> BLOCKED_DIRECT_ROOTS = Set.of(
        "stop", "restart", "op", "deop", "ban", "ban-ip", "pardon", "pardon-ip", "whitelist", "save-off"
    );

    public sealed interface Segment permits TextSegment, TpCard, CommandCard, ItemsCard, RecipeCard, GuideSpec, ExtensionCard {}
    public record ExtensionCard(String type, JsonObject data) implements Segment {}
    public record TextSegment(String text) implements Segment {}
    public record ItemEntry(String id, int count, String label) {
        public boolean empty() {
            return id == null || id.isBlank() || id.equals("minecraft:air") || id.equals("air");
        }
    }
    public record TpCard(String title, double x, double y, double z, String dimension, String note) implements Segment {}
    public record CommandCard(String title, String command, String note) implements Segment {}
    public record ItemsCard(String title, List<ItemEntry> items, String note) implements Segment {}
    public record RecipeCard(
        String title,
        String station,
        boolean smeltingLayout,
        List<ItemEntry> grid,
        ItemEntry fuel,
        ItemEntry result,
        String note
    ) implements Segment {}

    private ChatCards() {}

    public static List<Segment> parse(String message) {
        if (message == null || message.isEmpty()) return List.of();
        Matcher matcher = FENCED_BLOCK.matcher(message);
        List<Segment> out = new ArrayList<>();
        int lastEnd = 0;
        while (matcher.find()) {
            String lang = matcher.group(1).trim().toLowerCase(Locale.ROOT);
            String body = matcher.group(2).trim();
            List<Segment> parsedCards = List.of();
            if (CARD_LANGS.contains(lang) || lang.equals("json")) {
                parsedCards = tryParseCardPayload(body, CARD_LANGS.contains(lang));
            }
            if (!parsedCards.isEmpty()) {
                if (matcher.start() > lastEnd) {
                    String before = message.substring(lastEnd, matcher.start()).trim();
                    if (!before.isEmpty()) out.add(new TextSegment(before));
                }
                out.addAll(parsedCards);
                lastEnd = matcher.end();
            }
        }
        if (lastEnd == 0) {
            return List.of(new TextSegment(message));
        }
        if (lastEnd < message.length()) {
            String tail = message.substring(lastEnd).trim();
            if (!tail.isEmpty()) out.add(new TextSegment(tail));
        }
        return List.copyOf(out);
    }

    private static List<Segment> tryParseCardPayload(String body, boolean explicitCardFence) {
        if (body.isEmpty() || body.length() > 8000) return List.of();
        List<Segment> cards = new ArrayList<>();
        try {
            JsonElement root = JsonParser.parseString(body);
            if (root.isJsonObject()) {
                Segment c = parseSingleCard(root.getAsJsonObject());
                if (c != null) cards.add(c);
            } else if (root.isJsonArray() && explicitCardFence) {
                for (JsonElement el : root.getAsJsonArray()) {
                    if (el.isJsonObject()) {
                        Segment c = parseSingleCard(el.getAsJsonObject());
                        if (c != null) cards.add(c);
                    }
                }
            }
            if (!cards.isEmpty()) return cards;
        } catch (Exception ignored) {
            // Try newline-delimited JSON objects inside ```card fence
        }
        if (explicitCardFence) {
            for (String line : body.split("\\r?\\n")) {
                String trimmed = line.trim();
                if (!trimmed.startsWith("{")) continue;
                try {
                    Segment c = parseSingleCard(JsonParser.parseString(trimmed).getAsJsonObject());
                    if (c != null) cards.add(c);
                } catch (Exception ignored) {}
            }
        }
        return cards;
    }

    private static Segment parseSingleCard(JsonObject obj) {
        if (obj == null || !obj.has("type") || !obj.get("type").isJsonPrimitive()) return null;
        String type = obj.get("type").getAsString().trim().toLowerCase(Locale.ROOT);
        return switch (type) {
            case "tp", "coord", "coords", "location", "waypoint" -> parseTp(obj);
            case "command", "cmd" -> parseCommand(obj);
            case "items", "materials", "inventory" -> parseItems(obj);
            case "recipe", "crafting", "smelting" -> parseRecipe(obj, type);
            case "ponder", "recipe_view", "craft_tree" -> GuideSpec.parse(obj, type);
            default -> type.matches("[a-z][a-z0-9_]{0,63}:[a-z0-9_][a-z0-9_-]{0,47}") ? new ExtensionCard(type,obj.deepCopy()) : null;
        };
    }

    private static TpCard parseTp(JsonObject o) {
        if (!o.has("x") || !o.has("y") || !o.has("z")) return null;
        try {
            double x = o.get("x").getAsDouble();
            double y = o.get("y").getAsDouble();
            double z = o.get("z").getAsDouble();
            if (!Double.isFinite(x) || !Double.isFinite(y) || !Double.isFinite(z)) return null;
            if (Math.abs(x) > 30_000_000 || Math.abs(z) > 30_000_000 || Math.abs(y) > 4096) return null;
            String title = str(o, "title", str(o, "label", ""));
            String dim = normalizeResourceId(str(o, "dimension", ""));
            String note = str(o, "note", "");
            return new TpCard(clamp(title, 48), x, y, z, dim, clamp(note, 80));
        } catch (Exception e) {
            return null;
        }
    }

    private static CommandCard parseCommand(JsonObject o) {
        String cmd = str(o, "command", str(o, "cmd", "")).trim();
        if (cmd.isEmpty() || cmd.length() > 256 || cmd.chars().anyMatch(c -> c < 32 || c == 127)) return null;
        if (!cmd.startsWith("/")) cmd = "/" + cmd;
        String title = str(o, "title", str(o, "label", ""));
        String note = str(o, "note", "");
        return new CommandCard(clamp(title, 48), cmd, clamp(note, 80));
    }

    private static ItemsCard parseItems(JsonObject o) {
        if (!o.has("items") || !o.get("items").isJsonArray()) return null;
        List<ItemEntry> items = new ArrayList<>();
        for (JsonElement el : o.getAsJsonArray("items")) {
            if (items.size() >= 27) break;
            ItemEntry entry = parseItemEntry(el);
            if (entry != null && !entry.empty()) items.add(entry);
        }
        if (items.isEmpty()) return null;
        String title = str(o, "title", str(o, "label", ""));
        String note = str(o, "note", "");
        return new ItemsCard(clamp(title, 48), List.copyOf(items), clamp(note, 80));
    }

    private static RecipeCard parseRecipe(JsonObject o, String typeHint) {
        ItemEntry result = o.has("result") ? parseItemEntry(o.get("result"))
            : (o.has("output") ? parseItemEntry(o.get("output")) : null);
        if (result == null || result.empty()) return null;

        String station = normalizeItemId(str(o, "station", str(o, "machine", "")));
        String title = str(o, "title", "");
        String note = str(o, "note", "");
        String kind = str(o, "kind", typeHint).toLowerCase(Locale.ROOT);

        // Smelting / single-input processing layout
        boolean hasSmeltInput = o.has("input") && !o.has("grid") && !o.has("pattern");
        if (kind.equals("smelting") || kind.equals("blasting") || kind.equals("smoking") || hasSmeltInput) {
            ItemEntry input = parseItemEntry(o.get("input"));
            if (input == null || input.empty()) return null;
            ItemEntry fuel = o.has("fuel") ? parseItemEntry(o.get("fuel")) : new ItemEntry("minecraft:coal", 1, "");
            if (station.isEmpty()) {
                station = kind.equals("blasting") ? "minecraft:blast_furnace"
                    : kind.equals("smoking") ? "minecraft:smoker" : "minecraft:furnace";
            }
            List<ItemEntry> single = List.of(input);
            return new RecipeCard(clamp(title, 48), station, true, single, fuel, result, clamp(note, 80));
        }

        if (station.isEmpty()) station = "minecraft:crafting_table";
        ItemEntry empty = new ItemEntry("", 0, "");
        List<ItemEntry> grid = new ArrayList<>(Collections.nCopies(9, empty));

        if (o.has("pattern") && o.get("pattern").isJsonArray() && o.has("key") && o.get("key").isJsonObject()) {
            JsonArray pat = o.getAsJsonArray("pattern");
            JsonObject keyMap = o.getAsJsonObject("key");
            for (int r = 0; r < Math.min(3, pat.size()); r++) {
                String rowStr = pat.get(r).isJsonPrimitive() ? pat.get(r).getAsString() : "";
                for (int c = 0; c < Math.min(3, rowStr.length()); c++) {
                    String ch = String.valueOf(rowStr.charAt(c));
                    if (!ch.equals(" ") && keyMap.has(ch)) {
                        ItemEntry parsed = parseItemEntry(keyMap.get(ch));
                        if (parsed != null) grid.set(r * 3 + c, parsed);
                    }
                }
            }
        } else if (o.has("grid") && o.get("grid").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("grid");
            // Support either flat 1..9 array or nested [[row0],[row1],[row2]] array
            if (!arr.isEmpty() && arr.get(0).isJsonArray()) {
                for (int r = 0; r < Math.min(3, arr.size()); r++) {
                    JsonArray rowArr = arr.get(r).getAsJsonArray();
                    for (int c = 0; c < Math.min(3, rowArr.size()); c++) {
                        ItemEntry parsed = parseItemEntry(rowArr.get(c));
                        if (parsed != null) grid.set(r * 3 + c, parsed);
                    }
                }
            } else {
                boolean twoByTwo = arr.size() == 4 && o.has("grid_size") && o.get("grid_size").getAsInt() == 2;
                for (int i = 0; i < Math.min(9, arr.size()); i++) {
                    ItemEntry parsed = parseItemEntry(arr.get(i));
                    if (parsed != null) {
                        int slot = twoByTwo ? ((i / 2) * 3 + (i % 2)) : i;
                        grid.set(slot, parsed);
                    }
                }
            }
        } else if (o.has("ingredients") && o.get("ingredients").isJsonArray()) {
            JsonArray arr = o.getAsJsonArray("ingredients");
            for (int i = 0; i < Math.min(9, arr.size()); i++) {
                ItemEntry parsed = parseItemEntry(arr.get(i));
                if (parsed != null) grid.set(i, parsed);
            }
        } else {
            return null;
        }

        if (grid.stream().allMatch(ItemEntry::empty)) return null;
        return new RecipeCard(clamp(title, 48), station, false, List.copyOf(grid), empty, result, clamp(note, 80));
    }

    private static ItemEntry parseItemEntry(JsonElement el) {
        if (el == null || el.isJsonNull()) return new ItemEntry("", 0, "");
        if (el.isJsonPrimitive() && el.getAsJsonPrimitive().isString()) {
            String raw = el.getAsString().trim();
            if (raw.isEmpty()) return new ItemEntry("", 0, "");
            // Support "minecraft:oak_planks*4" or "minecraft:oak_planks x 4" shorthand as well
            int count = 1;
            int mult = raw.indexOf('*');
            if (mult > 0) {
                try {
                    count = Math.max(1, Math.min(99999, Integer.parseInt(raw.substring(mult + 1).trim())));
                    raw = raw.substring(0, mult).trim();
                } catch (NumberFormatException ignored) {}
            }
            String id = normalizeItemId(raw);
            return id.isEmpty() ? null : new ItemEntry(id, count, "");
        }
        if (el.isJsonObject()) {
            JsonObject o = el.getAsJsonObject();
            String id = normalizeItemId(str(o, "id", str(o, "item", "")));
            if (id.isEmpty()) return new ItemEntry("", 0, "");
            int count = 1;
            if (o.has("count") && o.get("count").isJsonPrimitive()) {
                try {
                    count = Math.max(1, Math.min(99999, o.get("count").getAsInt()));
                } catch (Exception ignored) {}
            }
            String label = clamp(str(o, "label", str(o, "name", "")), 32);
            return new ItemEntry(id, count, label);
        }
        return null;
    }

    public static String normalizeItemId(String raw) {
        if (raw == null) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (s.isEmpty()) return "";
        if (!s.contains(":")) s = "minecraft:" + s;
        return s.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+") ? s : "";
    }

    private static String normalizeResourceId(String raw) {
        if (raw == null || raw.isBlank()) return "";
        String s = raw.trim().toLowerCase(Locale.ROOT);
        if (!s.contains(":")) s = "minecraft:" + s;
        return s.matches("[a-z0-9_.-]+:[a-z0-9_/.-]+") ? s : "";
    }

    public static boolean canDirectExecute(String commandWithOrWithoutSlash) {
        if (commandWithOrWithoutSlash == null) return false;
        String clean = stripSlash(commandWithOrWithoutSlash);
        if (clean.isEmpty() || clean.length() > 256 || clean.chars().anyMatch(c -> c < 32 || c == 127)) return false;
        int space = clean.indexOf(' ');
        String root = (space < 0 ? clean : clean.substring(0, space)).toLowerCase(Locale.ROOT);
        int colon = root.indexOf(':');
        if (colon >= 0) root = root.substring(colon + 1);
        return !BLOCKED_DIRECT_ROOTS.contains(root);
    }

    public static String stripSlash(String cmd) {
        String s = cmd == null ? "" : cmd.trim();
        while (s.startsWith("/")) s = s.substring(1).trim();
        return s;
    }

    public static String buildTeleportCommand(TpCard card, String currentDimension) {
        String coords = formatCoord(card.x()) + " " + formatCoord(card.y()) + " " + formatCoord(card.z());
        if (!card.dimension().isEmpty()
                && currentDimension != null
                && !currentDimension.isEmpty()
                && !card.dimension().equals(currentDimension)) {
            return "execute in " + card.dimension() + " run tp @s " + coords;
        }
        return "tp @s " + coords;
    }

    public static String formatCoord(double value) {
        if (Math.abs(value - Math.rint(value)) < 1e-4) {
            return Long.toString(Math.round(value));
        }
        DecimalFormat df = new DecimalFormat("0.##", DecimalFormatSymbols.getInstance(Locale.ROOT));
        return df.format(value);
    }

    public static String formatCount(int count) {
        if (count <= 1) return "";
        if (count < 1000) return Integer.toString(count);
        return (count / 1000) + "k+";
    }

    private static String str(JsonObject o, String key, String fallback) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString() : fallback;
    }

    private static String clamp(String s, int max) {
        if (s == null) return "";
        String clean = s.replaceAll("[\\r\\n\\t]+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }
}
