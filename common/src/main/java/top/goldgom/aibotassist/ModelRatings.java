package top.goldgom.aibotassist;

import com.google.gson.JsonParser;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.Pattern;

/** Ratings on one Arena scale. A base ID may denote several measured snapshots or reasoning settings. */
public final class ModelRatings {
    public static final int MAX_CHILDREN = 4;
    public record Rating(double low, double high) {
        Rating include(Rating other) {
            return new Rating(Math.min(low, other.low), Math.max(high, other.high));
        }
    }
    private static final Pattern QUALIFIERS = Pattern.compile("^(.+?)\\s*\\(([^()]+)\\)$");
    private static final Pattern DATE = Pattern.compile("\\b(?:20\\d\\d-?\\d\\d-?\\d\\d|\\d{4}|00[1-9])\\b");
    private static final Map<String, Rating> ratings = load();

    private static String key(String id) {
        String value = id.toLowerCase(Locale.ROOT).strip().replaceAll("[\\s_(),]+", "-")
            .replaceAll("-+", "-").replaceAll("-$", "");
        // Anthropic API IDs use both 4-5 and 4.5. Preserve size, version, effort and other qualifiers.
        if (value.startsWith("claude-"))
            value = value.replaceFirst("(?<=-)([1-9])-(\\d{1,2})(?=-|$)", "$1.$2");
        return value.replaceAll("(?<=-)(20\\d{2})-(\\d{2})-(\\d{2})(?=$|-)", "$1$2$3");
    }
    private static Map<String, Rating> load() {
        var index = new HashMap<String, Rating>();
        try (var stream = Objects.requireNonNull(ModelRatings.class.getResourceAsStream("/aibotassist/model-ratings.json"));
             var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            for (var row : JsonParser.parseReader(reader).getAsJsonObject().getAsJsonArray("models")) {
                var fields = row.getAsJsonArray();
                String name = fields.get(0).getAsString(), org = fields.get(1).getAsString();
                double score = fields.get(2).getAsDouble();
                var aliases = new HashSet<String>();
                aliases.add(key(name));
                var qualifiers = QUALIFIERS.matcher(name);
                if (qualifiers.matches()) {
                    String base = key(qualifiers.group(1));
                    aliases.add(base);
                    for (String qualifier : qualifiers.group(2).split(",\\s*")) {
                        if (DATE.matcher(qualifier).matches()) aliases.add(key(base + "-" + qualifier));
                    }
                }
                var prefixes = switch (org) {
                    case "alibaba" -> List.of("alibaba", "qwen");
                    case "moonshot" -> List.of("moonshot", "moonshotai");
                    case "zai" -> List.of("zai", "z-ai");
                    case "meta" -> List.of("meta", "meta-llama");
                    case "mistral" -> List.of("mistral", "mistralai");
                    case "xai" -> List.of("xai", "x-ai");
                    default -> org.isEmpty() ? List.<String>of() : List.of(org);
                };
                var rating = new Rating(score, score);
                for (String alias : aliases) {
                    index.merge(alias, rating, Rating::include);
                    for (String prefix : prefixes) index.merge(prefix + "/" + alias, rating, Rating::include);
                }
            }
        } catch (IOException e) { throw new UncheckedIOException(e); }
        return Map.copyOf(index);
    }
    public static Rating lookup(String model) {
        int slash = model.indexOf('/');
        if (slash == -1) return ratings.get(key(model));
        return ratings.get(model.substring(0, slash).toLowerCase(Locale.ROOT) + "/" + key(model.substring(slash + 1)));
    }
    public static boolean permits(String parent, String child) {
        if (parent.isBlank() || child.isBlank()) return false;
        if (parent.equals(child)) return true;
        var main = lookup(parent);
        var candidate = lookup(child);
        return main != null && candidate != null && candidate.high <= main.low;
    }
    private ModelRatings() {}
}
