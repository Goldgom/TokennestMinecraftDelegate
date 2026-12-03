package top.goldgom.aibotassist.client;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** The terminal's live, scrollable breakdown of hardware and model requirements. */
final class StationRepairPanel {
    private static final int ROW = 19;
    private int selected, listOffset, scroll, maxScroll, visibleRows, issueCount;
    private int left, top, right, bottom, divider, listTop;

    static Component text(String key, Object... args) {
        return Component.translatable("aibotassist.station.repair." + key, args);
    }

    void reset() {
        selected = listOffset = scroll = 0;
    }

    void render(GuiGraphics g, Font font, JsonArray issues, int tier, int x, int y, int w, int h) {
        left = x;
        top = y;
        right = x + w;
        bottom = y + h;
        divider = x + Math.min(127, w / 3);
        listTop = y + 17;
        visibleRows = Math.max(0, (bottom - listTop) / ROW);
        issueCount = issues.size();
        selected = Math.clamp(selected, 0, issueCount - 1);
        listOffset = Math.clamp(listOffset, 0, Math.max(0, issueCount - visibleRows));

        g.fill(left, top, right, bottom, 0xFF0A121D);
        g.fill(divider, top, divider + 1, bottom, 0xFF263E58);
        g.drawString(font, text("count", issueCount), left + 5, top + 4, 0xFFF5B855, false);
        for (int i = listOffset; i < Math.min(issueCount, listOffset + visibleRows); i++) {
            int rowY = listTop + (i - listOffset) * ROW;
            g.fill(left + 2, rowY, divider - 2, rowY + ROW - 2, selected == i ? 0xFF29415A : 0xFF152435);
            var label = title(issues.get(i).getAsJsonObject());
            float scale = Math.min(1f, (divider - left - 12f) / Math.max(1, font.width(label)));
            g.pose().pushPose();
            g.pose().translate(left + 6, rowY + 4, 0);
            g.pose().scale(scale, scale, 1);
            g.drawString(font, label, 0, 0, 0xFFE6EDF7, false);
            g.pose().popPose();
        }

        int detailX = divider + 8;
        int detailW = right - detailX - 9;
        g.enableScissor(detailX, top, right - 4, bottom);
        try {
            var issue = issues.get(selected).getAsJsonObject();
            int end = renderIssue(g, font, issue, tier, detailX, top + 5 - scroll, detailW);
            maxScroll = Math.max(0, end + scroll - bottom);
            scroll = Math.clamp(scroll, 0, maxScroll);
        } finally {
            g.disableScissor();
        }
        if (maxScroll > 0) {
            int thumb = Math.max(8, h * h / (h + maxScroll));
            int thumbY = top + (h - thumb) * scroll / maxScroll;
            g.fill(right - 3, top, right - 1, bottom, 0xFF172A3C);
            g.fill(right - 3, thumbY, right - 1, thumbY + thumb, 0xFF6E9AB9);
        }
    }

    private int renderIssue(GuiGraphics g, Font font, JsonObject issue, int tier, int x, int y, int w) {
        String kind = issue.get("kind").getAsString();
        y = paragraph(g, font, title(issue), x, y, w, 0xFFFFCD7D);
        if (kind.equals("structure")) return structure(g, font, issue, x, y, w);
        if (kind.equals("ports")) {
            for (String key : new String[]{"power", "cold", "exchange", "extra"}) {
                int amount = issue.get(key).getAsInt();
                if (amount > 0) y = paragraph(g, font, text("ports_" + key, amount), x, y, w, 0xFFF5D39E);
            }
            y = flow(g, font, x, y, w, false, "aibotassist:server_casing", "aibotassist:energy_input",
                "aibotassist:cooling_port", "aibotassist:item_exchange");
            return body(g, font, "ports_steps", x, y, w);
        }
        if (kind.equals("capacity")) {
            y = paragraph(g, font, text("capacity_units", issue.get("required").getAsInt(),
                issue.get("available").getAsInt()), x, y, w, 0xFFF5D39E);
            y = flow(g, font, x, y, w, true, GuideSpec.TERMINAL, "aibotassist:data_link", GuideSpec.TERMINAL);
            return body(g, font, "capacity_steps", x, y, w);
        }
        if (issue.has("positions")) {
            y = paragraph(g, font, text(kind + "_amount", issue.get("amount").getAsLong()), x, y, w, 0xFFF5D39E);
            y = paragraph(g, font, text("at_station", issue.get("station").getAsString()), x, y, w, 0xFF9CBBD2);
            var coords = new StringBuilder();
            for (var pos : issue.getAsJsonArray("positions")) {
                if (!coords.isEmpty()) coords.append("  /  ");
                coords.append(pos.getAsString());
            }
            if (!coords.isEmpty()) {
                y = paragraph(g, font, text("at_ports", coords.toString()), x, y, w, 0xFF9CBBD2);
            } else {
                y = body(g, font, "ports_unavailable", x, y, w);
            }
            return switch (kind) {
                case "power" -> body(g, font, "power_steps", x,
                    flow(g, font, x, y, w, true, "aibotassist:thermal_generator", "aibotassist:energy_pipe", "aibotassist:energy_input"), w);
                case "cold" -> body(g, font, "cold_steps", x,
                    flow(g, font, x, y, w, true, "minecraft:water_bucket", "aibotassist:water_extractor", "aibotassist:fluid_pipe", "aibotassist:cooling_port"), w);
                case "hot" -> body(g, font, "hot_steps", x,
                    flow(g, font, x, y, w, true, "aibotassist:cooling_port", "aibotassist:water_pump", "aibotassist:hot_water_bucket"), w);
                default -> y;
            };
        }
        return y;
    }

    private int structure(GuiGraphics g, Font font, JsonObject issue, int x, int y, int w) {
        y = paragraph(g, font, text("structure_front", text("facing_" + issue.get("front").getAsString())),
            x, y, w, 0xFF9CBBD2);
        var cells = issue.getAsJsonArray("cells");
        int minSide = 0, maxSide = 0, maxDepth = 0;
        for (var element : cells) {
            var cell = element.getAsJsonObject();
            int side = cell.get("side").getAsInt();
            minSide = Math.min(minSide, side);
            maxSide = Math.max(maxSide, side);
            maxDepth = Math.max(maxDepth, cell.get("depth").getAsInt());
        }
        int tile = Math.clamp(w / (maxSide - minSide + 1), 8, 20);
        int gridX = x + (w - tile * (maxSide - minSide + 1)) / 2;
        for (var element : cells) {
            var cell = element.getAsJsonObject();
            int col = maxSide - cell.get("side").getAsInt();
            int row = cell.get("depth").getAsInt();
            int px = gridX + col * tile, py = y + row * tile;
            boolean ok = cell.get("matches").getAsBoolean();
            g.fill(px, py, px + tile - 1, py + tile - 1, ok ? 0xFF213B4C : 0xFFA7363E);
            var item = stack(cell.get(ok ? "actual" : "expected").getAsString());
            if (tile >= 17) g.renderItem(item, px + (tile - 16) / 2, py + (tile - 16) / 2);
        }
        y += (maxDepth + 1) * tile + 4;
        y = body(g, font, "structure_steps", x, y, w);
        for (var element : cells) {
            var cell = element.getAsJsonObject();
            if (cell.get("matches").getAsBoolean()) continue;
            String actual = cell.get("actual").getAsString();
            var expected = stack(cell.get("expected").getAsString());
            var found = actual.isEmpty() ? text("unloaded") : actual.equals("minecraft:air") ? text("empty") : name(actual);
            g.renderItem(expected, x, y + 1);
            int end = paragraph(g, font, text(cell.get("flexible").getAsBoolean() ? "cell_flexible" : "cell",
                cell.get("pos").getAsString(), found, expected.getHoverName()), x + 20, y, w - 20, 0xFFE9D5D4);
            y = Math.max(y + 20, end);
        }
        return y;
    }

    private int flow(GuiGraphics g, Font font, int x, int y, int w, boolean arrows, String... ids) {
        int slot = Math.min(58, w / ids.length);
        int start = x + (w - slot * ids.length) / 2;
        int bottom = y + 20;
        for (int i = 0; i < ids.length; i++) {
            int px = start + i * slot + slot / 2;
            g.fill(px - 10, y, px + 10, y + 19, 0xFF1C3245);
            g.renderItem(stack(ids[i]), px - 8, y + 1);
            if (arrows && i + 1 < ids.length && slot >= 29) g.drawCenteredString(font, "→", px + slot / 2, y + 5, 0xFF80CDEF);
            int ny = y + 21;
            for (var label : font.split(name(ids[i]), Math.max(1, slot - 3))) {
                g.drawString(font, label, px - font.width(label) / 2, ny, 0xFF9CBBD2, false);
                ny += font.lineHeight;
            }
            bottom = Math.max(bottom, ny);
        }
        return bottom + 5;
    }

    private static Component title(JsonObject issue) {
        String kind = issue.get("kind").getAsString();
        return kind.equals("structure") ? text(kind, issue.get("layer").getAsInt()) : text(kind);
    }

    private static int body(GuiGraphics g, Font font, String key, int x, int y, int w) {
        return paragraph(g, font, text(key), x, y, w, 0xFFDDE9F3);
    }

    private static int paragraph(GuiGraphics g, Font font, Component text, int x, int y, int w, int color) {
        for (var line : font.split(text, Math.max(1, w))) {
            g.drawString(font, line, x, y, color, false);
            y += font.lineHeight + 1;
        }
        return y + 5;
    }

    private static ItemStack stack(String id) {
        var item = BuiltInRegistries.ITEM.get(ResourceLocation.parse(id));
        return new ItemStack(item);
    }

    private static Component name(String id) {
        var item = stack(id);
        return item.isEmpty() ? Component.literal(id) : item.getHoverName();
    }

    boolean click(double x, double y) {
        if (x < left || x >= divider || y < listTop || y >= bottom) return false;
        int next = listOffset + ((int) y - listTop) / ROW;
        if (next >= issueCount || next >= listOffset + visibleRows) return false;
        selected = next;
        scroll = 0;
        return true;
    }

    boolean scroll(double x, double y, double delta) {
        if (x < left || x >= right || y < top || y >= bottom || delta == 0) return false;
        int step = delta > 0 ? -1 : 1;
        if (x < divider) listOffset = Math.clamp(listOffset + step, 0, Math.max(0, issueCount - visibleRows));
        else scroll = Math.clamp(scroll + step * 22, 0, maxScroll);
        return true;
    }
}
