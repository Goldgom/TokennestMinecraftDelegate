package top.goldgom.aibotassist;

import com.google.gson.JsonArray;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/** Offline inference load in game units. Provider names are scoped to their own catalog. */
final class ModelPowerCatalog {
    private static final double REFERENCE_BILLIONS = 13;
    private static final Pattern ACTIVE = sizePattern("a");
    private static final Pattern SIZE = sizePattern("");
    private static final Pattern SEPARATORS = Pattern.compile("[\\s_:(),-]+");
    private static final Pattern VENDOR = Pattern.compile("^(?:(?:us|eu|apac|global)\\.)?(?:anthropic|openai|google|xai|deepseek|qwen)\\.");
    private static final Pattern ROUTING_TAGS = Pattern.compile("(?::(?:free|extended|online|nitro|floor|exacto|thinking))+$");
    private static final Pattern DS = Pattern.compile("^ds-?(?=v\\d|r\\d|flash|pro|chat|reasoner)");
    private static final String SUFFIX = "(?:-(?:instruct|chat|base|it|preview|latest|free|(?:non-)?thinking|(?:non-)?reasoning|high|medium|low|max|"
        + "bf16|fp(?:8|16|32)|f16|awq|gptq|gguf|[48]bit|q[2-8](?:-k(?:-[sml])?|-[01])?|"
        + "20\\d{2}-\\d{2}-\\d{2}|\\d{4,8}))*";

    private record SizeRule(Pattern id, double activeBillions) {}
    private record Tier(Pattern token, int units) {}
    private record Family(String name, Pattern prefix, List<Tier> tiers) {}
    private record Catalog(List<SizeRule> sizes, List<Family> families) {}
    private static final Catalog CATALOG = load();

    private static Catalog load() {
        var sizes = new ArrayList<SizeRule>();
        var families = new ArrayList<Family>();
        var stream = Objects.requireNonNull(ModelPowerCatalog.class.getResourceAsStream("/aibotassist/model-power.json"));
        try (var reader = new InputStreamReader(stream, StandardCharsets.UTF_8)) {
            var root = JsonParser.parseReader(reader).getAsJsonObject();
            for (var group : root.getAsJsonArray("parameterSources")) {
                for (var model : group.getAsJsonObject().getAsJsonArray("models")) {
                    JsonArray row = model.getAsJsonArray();
                    sizes.add(new SizeRule(Pattern.compile("(?:" + row.get(0).getAsString() + ")" + SUFFIX), row.get(1).getAsDouble()));
                }
            }
            for (var family : root.getAsJsonArray("families")) {
                var entry = family.getAsJsonObject();
                var tiers = new ArrayList<Tier>();
                for (var rule : entry.getAsJsonArray("tiers")) {
                    JsonArray row = rule.getAsJsonArray();
                    var token = Pattern.compile("(?:^|-)(?:" + row.get(0).getAsString() + ")(?=-|$)");
                    tiers.add(new Tier(token, row.get(1).getAsInt()));
                }
                families.add(new Family(entry.get("family").getAsString().toLowerCase(Locale.ROOT), Pattern.compile(entry.get("prefix").getAsString()), List.copyOf(tiers)));
            }
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
        return new Catalog(List.copyOf(sizes), List.copyOf(families));
    }

    private static Pattern sizePattern(String prefix) {
        return Pattern.compile("(?:^|-)" + prefix + "(\\d+(?:\\.\\d+)?)b(?=-|$)");
    }

    // The station monitor asks for the selected model on every render frame.
    private record Selection(String model, int units) {}
    private static volatile Selection last = new Selection("", WorkstationRules.BASE);

    static int units(String model) {
        if (model == null || model.isBlank()) return WorkstationRules.BASE;
        var selected = last;
        if (selected.model.equals(model)) return selected.units;
        int units = resolve(model);
        last = new Selection(model, units);
        return units;
    }

    private static String normalizedId(String model) {
        String id = model.substring(model.lastIndexOf('/') + 1).strip().toLowerCase(Locale.ROOT);
        if (id.startsWith("ft:")) id = id.substring(3).split(":", 2)[0];
        id = VENDOR.matcher(id).replaceFirst("");
        id = ROUTING_TAGS.matcher(id).replaceFirst("");
        id = SEPARATORS.matcher(id).replaceAll("-");
        if (id.endsWith("-")) id = id.substring(0, id.length() - 1);
        return DS.matcher(id).replaceFirst("deepseek-");
    }

    static String displayFamily(String model) {
        String id = normalizedId(model);
        for (var family : CATALOG.families)
            if (family.prefix.matcher(id).lookingAt()) return family.name;
        return "generic";
    }

    private static int resolve(String model) {
        String id = normalizedId(model);

        // Match A3B before 30B, and the published active size of gpt-oss-120b before 120B.
        var active = ACTIVE.matcher(id);
        if (active.find()) return fromBillions(Double.parseDouble(active.group(1)));
        for (var rule : CATALOG.sizes) {
            if (rule.id.matcher(id).matches()) return fromBillions(rule.activeBillions);
        }
        var size = SIZE.matcher(id);
        if (size.find()) return fromBillions(Double.parseDouble(size.group(1)));
        for (var family : CATALOG.families) {
            if (!family.prefix.matcher(id).lookingAt()) continue;
            for (var tier : family.tiers) {
                if (tier.token.matcher(id).find()) return tier.units;
            }
            break;
        }
        return WorkstationRules.BASE;
    }

    private static int fromBillions(double billions) {
        return Math.clamp((long) Math.ceil(billions * WorkstationRules.BASE / REFERENCE_BILLIONS), 1, 1_000_000);
    }

    private ModelPowerCatalog() {}
}
