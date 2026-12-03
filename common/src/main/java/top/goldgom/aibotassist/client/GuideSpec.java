package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.util.*;

/** Serializable chat cards describe a question or a bounded storyboard. Recipe counts come from the game. */
public record GuideSpec(String type, String item, int count, String recipe, String title, List<Step> steps) implements ChatCards.Segment {
    public record Cell(String block, int x, int y, int z, String facing) {}
    public record Step(String text, List<Cell> blocks) {}
    public static final String TERMINAL = "aibotassist:operation_terminal";

    static GuideSpec parse(JsonObject json, String type) {
        String item = json.has("item") ? id(json.get("item").getAsString()) : type.equals("ponder") ? TERMINAL : "";
        if (item.isEmpty()) return null;
        int count = json.has("count") ? json.get("count").getAsBigDecimal().intValueExact() : 1;
        if (count < 1 || count > 65536) return null;
        String recipe = json.has("recipe") ? id(json.get("recipe").getAsString()) : "";
        String title = text(json, "title", 80);
        List<Step> steps = new ArrayList<>();
        if (json.has("steps")) {
            JsonArray arr = json.getAsJsonArray("steps");
            if (!type.equals("ponder") || arr.isEmpty() || arr.size() > 16) return null;
            for (var entry : arr) {
                JsonObject step = entry.getAsJsonObject();
                String caption = text(step, "text", 200);
                if (caption.isBlank()) return null;
                var cells = new ArrayList<Cell>();
                if (step.has("blocks")) {
                    var blocks = step.getAsJsonArray("blocks");
                    if (blocks.size() > 32) return null;
                    for (var value : blocks) {
                        var c = value.getAsJsonObject();
                        String face = text(c, "facing", 5);
                        if (!Set.of("", "east", "west", "south", "north", "up", "down").contains(face)) return null;
                        cells.add(new Cell(id(c.get("id").getAsString()), coord(c,"x",0), coord(c,"y",1), coord(c,"z",0), face));
                    }
                }
                steps.add(new Step(caption, List.copyOf(cells)));
            }
        }
        return new GuideSpec(type,item,count,recipe,title,List.copyOf(steps));
    }

    public static GuideSpec station() { return new GuideSpec("ponder", TERMINAL, 1, "", "", List.of()); }

    private static int coord(JsonObject json, String key, int min) {
        int v = json.get(key).getAsBigDecimal().intValueExact();
        if (v < min || v > 6) throw new IllegalArgumentException();
        return v;
    }
    private static String text(JsonObject json, String key, int limit) {
        String s = json.has(key) ? json.get(key).getAsString().strip() : "";
        if (s.length() > limit) throw new IllegalArgumentException();
        return s;
    }
    private static String id(String value) {
        if (!value.matches("(?:[a-z0-9_.-]+:)?[a-z0-9_./-]+") || value.length() > 160) throw new IllegalArgumentException();
        return value.contains(":") ? value : "minecraft:" + value;
    }
}
