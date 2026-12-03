package top.goldgom.aibotassist.api;

import com.google.gson.*;
import java.util.*;
import java.util.function.Predicate;
import net.minecraft.server.level.ServerPlayer;
import top.goldgom.aibotassist.AdvancedTools;

/** Common/server initializer API. Handlers receive the authenticated player on the game server thread. */
public final class AgentServerExtensions {
    public enum Access { PLAYER, CHEAT }
    @FunctionalInterface public interface Handler { JsonObject execute(ServerPlayer player, JsonObject args) throws Exception; }
    private record Action(AgentCapability capability, String description, String arguments, Access access,
                          Predicate<ServerPlayer> allowed, Handler handler) {}
    private static final Map<String, Action> actions = new TreeMap<>();

    public static synchronized void register(String modId, String localId, AgentCapability capability,
                                             String description, String arguments, Access access,
                                             Predicate<ServerPlayer> allowed, Handler handler) {
        if (!modId.matches("[a-z][a-z0-9_]{0,63}") || !localId.matches("[a-z0-9_][a-z0-9_-]{0,47}"))
            throw new IllegalArgumentException("Invalid operation id");
        var action = new Action(
            Objects.requireNonNull(capability, "capability"),
            Objects.requireNonNull(description, "description"),
            Objects.requireNonNull(arguments, "arguments"),
            Objects.requireNonNull(access, "access"),
            Objects.requireNonNull(allowed, "allowed"),
            Objects.requireNonNull(handler, "handler")
        );
        if (actions.putIfAbsent(modId + ":" + localId, action) != null)
            throw new IllegalArgumentException("Duplicate operation");
    }

    public static synchronized AgentCapability capabilityOf(String id) {
        if (id == null) return null;
        Action op = actions.get(id);
        return op == null ? null : op.capability();
    }

    public static synchronized JsonObject catalog() {
        var result = new JsonObject();
        actions.forEach((id, op) -> {
            var meta = new JsonObject();
            meta.addProperty("capability", op.capability().name());
            meta.addProperty("access", op.access().name());
            meta.addProperty("summary", op.description() + " " + op.arguments() + " [" + op.capability().name() + "/" + op.access() + "]");
            result.add(id, meta);
        });
        return result;
    }

    public static synchronized boolean cheat(JsonObject args) {
        if (args == null || !args.has("id") || args.get("id").isJsonNull()) return false;
        var op = actions.get(args.get("id").getAsString());
        return op != null && op.access() == Access.CHEAT;
    }

    public static JsonObject execute(ServerPlayer player, JsonObject args) throws Exception {
        Action op;
        synchronized (AgentServerExtensions.class) {
            op = actions.get(args.get("id").getAsString());
        }
        if (op == null || !op.allowed().test(player) || op.access() == Access.CHEAT && !player.hasPermissions(2))
            return AdvancedTools.error("extension_operation_unavailable");
        String raw = args.has("arguments") ? args.get("arguments").getAsString() : "{}";
        if (raw.length() > 8192) return AdvancedTools.error("extension_arguments_too_large");
        return Objects.requireNonNull(op.handler().execute(player, JsonParser.parseString(raw).getAsJsonObject()));
    }

    private AgentServerExtensions() {}
}
