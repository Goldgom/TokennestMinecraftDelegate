package top.goldgom.aibotassist.client;

import com.google.gson.*;
import java.util.*;

/** Save/player-local conversation, inline per-turn tool traces, and transient work status. */
public final class AgentChatState {
    private static final Gson GSON = new Gson();
    public enum Role { USER, ASSISTANT, NOTICE, TRACE }
    public enum Phase { IDLE, PREPARING, THINKING, TOOL, WAITING, COMPLETED, FAILED, CANCELLED }
    public record Message(Role role, String text) {}
    public record Progress(Phase phase, String tool, int modelTurns, int toolCalls) {}
    public record ToolStep(int turn, String tool, String argHint, String status, long durationMs) {}
    public record TurnTrace(
        String id,
        Phase phase,
        String activeTool,
        int modelTurns,
        int toolCalls,
        long started,
        long updated,
        List<ToolStep> steps
    ) {
        public boolean active() {
            return switch (phase) {
                case PREPARING, THINKING, TOOL, WAITING -> true;
                default -> false;
            };
        }
    }
    public record Work(Phase phase, String tool, int modelTurns, int toolCalls, long started, long updated) {
        public boolean active() {
            return switch (phase) {
                case PREPARING, THINKING, TOOL, WAITING -> true;
                default -> false;
            };
        }
    }

    private final List<Message> messages = new ArrayList<>();
    private Work work = new Work(Phase.IDLE, "", 0, 0, 0, 0);
    private String activeTraceId = "";
    private final List<ToolStep> activeSteps = new ArrayList<>();
    private long revision;
    private String draft = "";
    private volatile int livePings;
    private volatile long liveDataBytes;

    public void serverHeartbeat(int pings, long dataBytes) {
        this.livePings = Math.max(0, pings);
        this.liveDataBytes = Math.max(0L, dataBytes);
    }

    public int livePings() {
        return livePings;
    }

    public long liveDataBytes() {
        return liveDataBytes;
    }

    public synchronized void append(Role role, String text) {
        if (text == null || text.isBlank()) return;
        messages.add(new Message(role, text.substring(0, Math.min(6000, text.length()))));
        trimMessages();
        revision++;
    }

    private void trimMessages() {
        while (messages.size() > 160) {
            messages.removeFirst();
        }
    }

    public synchronized List<Message> messages() {
        return List.copyOf(messages);
    }

    public synchronized long revision() {
        return revision;
    }

    public synchronized Work work() {
        return work;
    }

    public synchronized void begin() {
        long now = System.currentTimeMillis();
        work = new Work(Phase.PREPARING, "", 0, 0, now, now);
        activeTraceId = "";
        activeSteps.clear();
        livePings = 0;
        liveDataBytes = 0L;
    }

    /** Starts a new tracked agent turn and inserts its live collapsible trace entry into the chat stream. */
    public synchronized void beginTurn() {
        begin();
        activeTraceId = UUID.randomUUID().toString().substring(0, 8);
        String json = encodeTrace(currentTurnTrace());
        messages.add(new Message(Role.TRACE, json));
        trimMessages();
        revision++;
    }

    public synchronized void progress(Progress progress) {
        if (!work.active()) return;
        work = new Work(
            progress.phase(),
            progress.tool(),
            progress.modelTurns(),
            progress.toolCalls(),
            work.started(),
            System.currentTimeMillis()
        );
        syncActiveTraceMessage();
    }

    public synchronized void recordToolStep(int turn, String tool, String argHint, String status, long durationMs) {
        if (!work.active()) return;
        while (activeSteps.size() >= 32) {
            activeSteps.removeFirst();
        }
        activeSteps.add(new ToolStep(
            Math.max(1, turn),
            tool == null ? "" : tool,
            clamp(argHint, 40),
            clamp(status, 42),
            Math.max(0L, durationMs)
        ));
        work = new Work(work.phase(), work.tool(), work.modelTurns(), work.toolCalls(), work.started(), System.currentTimeMillis());
        syncActiveTraceMessage();
    }

    public synchronized void finish(Phase phase) {
        if (phase != Phase.COMPLETED && phase != Phase.FAILED && phase != Phase.CANCELLED) {
            throw new IllegalArgumentException("Expected terminal phase");
        }
        work = new Work(phase, work.tool(), work.modelTurns(), work.toolCalls(), work.started(), System.currentTimeMillis());
        syncActiveTraceMessage();
        activeTraceId = "";
        activeSteps.clear();
        livePings = 0;
        liveDataBytes = 0L;
    }

    private TurnTrace currentTurnTrace() {
        return new TurnTrace(
            activeTraceId,
            work.phase(),
            work.tool(),
            work.modelTurns(),
            work.toolCalls(),
            work.started(),
            work.updated(),
            List.copyOf(activeSteps)
        );
    }

    private void syncActiveTraceMessage() {
        if (activeTraceId.isEmpty()) return;
        String prefix = "{\"id\":\"" + activeTraceId + "\"";
        for (int i = messages.size() - 1; i >= 0; i--) {
            Message m = messages.get(i);
            if (m.role() == Role.TRACE && m.text().startsWith(prefix)) {
                messages.set(i, new Message(Role.TRACE, encodeTrace(currentTurnTrace())));
                revision++;
                return;
            }
        }
    }

    public static String encodeTrace(TurnTrace trace) {
        String json = GSON.toJson(trace);
        if (json.length() <= 5800) return json;
        List<ToolStep> steps = trace.steps();
        for (int keep = Math.min(24, steps.size()); keep >= 0; keep -= 4) {
            List<ToolStep> tail = keep == 0 ? List.of() : steps.subList(steps.size() - keep, steps.size());
            String candidate = GSON.toJson(new TurnTrace(
                trace.id(), trace.phase(), trace.activeTool(),
                trace.modelTurns(), trace.toolCalls(), trace.started(), trace.updated(), tail
            ));
            if (candidate.length() <= 5800) return candidate;
        }
        return GSON.toJson(new TurnTrace(
            trace.id(), trace.phase(), "", trace.modelTurns(), trace.toolCalls(), trace.started(), trace.updated(), List.of()
        ));
    }

    public static TurnTrace decodeTrace(String json) {
        try {
            TurnTrace t = GSON.fromJson(json, TurnTrace.class);
            if (t == null || t.id() == null || t.phase() == null) return null;
            List<ToolStep> safeSteps = t.steps() == null ? List.of() : t.steps().stream().filter(Objects::nonNull).toList();
            // Imported/restored sessions must never appear actively spinning.
            return new TurnTrace(
                t.id(),
                t.phase(),
                t.activeTool() == null ? "" : t.activeTool(),
                Math.max(0, t.modelTurns()),
                Math.max(0, t.toolCalls()),
                t.started(),
                t.updated(),
                safeSteps
            );
        } catch (Exception e) {
            return null;
        }
    }

    public static String summarizeToolArgs(String tool, JsonObject args) {
        if (args == null || args.isEmpty()) return "";
        try {
            return switch (tool) {
                case "query_recipes", "craft_items" -> shortId(str(args, "item"));
                case "query_jei" -> {
                    String it = str(args, "item");
                    if (!it.isBlank()) yield shortId(it);
                    String cat = str(args, "category");
                    yield !cat.isBlank() ? shortId(cat) : "";
                }
                case "process_items" -> shortId(str(args, "device")) + (args.has("input") ? " · " + shortId(str(args, "input")) : "");
                case "build_structure" -> str(args, "kind") + " " + str(args, "width") + "×" + str(args, "depth") + "×" + str(args, "height");
                case "execute_task", "preview_task" -> {
                    JsonObject p = args.has("plan") && args.get("plan").isJsonObject() ? args.getAsJsonObject("plan") : null;
                    if (p == null) yield "";
                    int b = p.has("blocks") && p.get("blocks").isJsonArray() ? p.getAsJsonArray("blocks").size() : 0;
                    int v = p.has("volumes") && p.get("volumes").isJsonArray() ? p.getAsJsonArray("volumes").size() : 0;
                    yield (v > 0 ? "体块" + v + " " : "") + "方块" + b;
                }
                case "inspect_machine" -> str(args, "x") + "," + str(args, "y") + "," + str(args, "z");
                case "inspect_area" -> args.has("radius") ? "r=" + str(args, "radius") : "";
                case "run_commands" -> args.has("commands") && args.get("commands").isJsonArray()
                    ? args.getAsJsonArray("commands").size() + " 条指令" : "";
                case "run_advanced_command" -> {
                    String cmd = str(args, "command").trim();
                    while (cmd.startsWith("/")) cmd = cmd.substring(1).trim();
                    int sp = cmd.indexOf(' ');
                    yield "/" + (sp > 0 ? cmd.substring(0, sp) : cmd);
                }
                case "read_skill" -> args.has("name") && !str(args, "name").isBlank() ? str(args, "name") : "list";
                case "query_registry" -> str(args, "query");
                case "machine_blueprint" -> str(args, "kind");
                case "fakeplayer_control" -> str(args, "action");
                case "manage_waypoints" -> str(args, "action") + (args.has("name") ? " " + str(args, "name") : "");
                default -> "";
            };
        } catch (Exception ignored) {
            return "";
        }
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && o.get(key).isJsonPrimitive() ? o.get(key).getAsString().trim() : "";
    }

    private static String shortId(String id) {
        if (id == null) return "";
        return id.startsWith("minecraft:") ? id.substring("minecraft:".length()) : id;
    }

    private static String clamp(String s, int max) {
        if (s == null) return "";
        String clean = s.replaceAll("[\\r\\n\\t]+", " ").trim();
        return clean.length() <= max ? clean : clean.substring(0, max) + "…";
    }

    public synchronized String draft() {
        return draft;
    }

    public synchronized void draft(String value) {
        draft = value.substring(0, Math.min(2000, value.length()));
    }

    public synchronized void clearMessages() {
        messages.clear();
        activeTraceId = "";
        revision++;
    }

    public synchronized void reset() {
        clearMessages();
        draft = "";
        activeSteps.clear();
        work = new Work(Phase.IDLE, "", 0, 0, 0, 0);
    }

    public synchronized void restore(List<Message> history, String draft) {
        reset();
        for (var message : history) {
            if (message.role() == Role.TRACE) {
                TurnTrace decoded = decodeTrace(message.text());
                if (decoded != null && decoded.active()) {
                    decoded = new TurnTrace(
                        decoded.id(), Phase.CANCELLED, decoded.activeTool(),
                        decoded.modelTurns(), decoded.toolCalls(), decoded.started(), decoded.updated(), decoded.steps()
                    );
                    append(Role.TRACE, encodeTrace(decoded));
                    continue;
                }
            }
            append(message.role(), message.text());
        }
        draft(draft);
    }

    public synchronized String promptWithHistory(String prompt) {
        List<Message> recent = messages.stream()
            .filter(m -> m.role() == Role.USER || m.role() == Role.ASSISTANT)
            .toList();
        if (recent.isEmpty()) return prompt;
        StringBuilder context = new StringBuilder("以下是当前世界中最近的对话，仅作为对话背景。重新观察当前世界，不复用旧token，不假定先前操作仍有效。\n");
        for (Message message : recent.subList(Math.max(0, recent.size() - 8), recent.size())) {
            context.append(message.role() == Role.USER ? "玩家：" : "助手：")
                .append(message.text(), 0, Math.min(1500, message.text().length()))
                .append('\n');
        }
        return context.append("\n当前玩家请求：\n").append(prompt).toString();
    }
}
