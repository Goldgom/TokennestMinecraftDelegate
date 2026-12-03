package top.goldgom.aibotassist.client;

import com.google.gson.Gson;
import java.nio.file.Path;
import java.util.*;

/** Separate encrypted records for each save, player UUID, and conversation thread. */
public final class ChatSessionStore {
    static final int MAX_BYTES = 8 * 1024 * 1024;
    public static final int MAX_SESSIONS = 32;
    public static final String DEFAULT_SESSION_ID = "default";

    public record Transcript(int version, List<AgentChatState.Message> messages, String draft) {}
    public record SessionMeta(String id, String title, long createdAt, long updatedAt, int messageCount) {}
    public record SessionIndex(int version, String activeId, List<SessionMeta> sessions) {}

    private final LocalCredentials files;
    public ChatSessionStore(Path root) { files = new LocalCredentials(root); }

    public static String key(String world, UUID player) {
        if (world == null || world.isBlank() || world.length() > 2000 || player == null)
            throw new IllegalArgumentException("Invalid session identity");
        return LocalCredentials.scope("chat-v1\n" + world + "\n" + player);
    }

    static String sharedKey(String world, UUID player) {
        return LocalCredentials.scope("shared-chat-v1\n" + key(world, player));
    }

    public static String indexKey(String baseScope) {
        validateScope(baseScope);
        return LocalCredentials.scope("session-index-v1\n" + baseScope);
    }

    public static String sessionKey(String baseScope, String sessionId) {
        validateScope(baseScope);
        if (!isValidSessionId(sessionId)) throw new IllegalArgumentException("Invalid session id");
        if (DEFAULT_SESSION_ID.equals(sessionId)) return baseScope;
        return LocalCredentials.scope("chat-thread-v1\n" + baseScope + "\n" + sessionId);
    }

    public static String newSessionId() {
        return UUID.randomUUID().toString().replace("-", "").substring(0, 12);
    }

    public static boolean isValidSessionId(String id) {
        return DEFAULT_SESSION_ID.equals(id) || (id != null && id.matches("[a-f0-9]{12}"));
    }

    private static void validateScope(String scope) {
        if (scope == null || !scope.matches("[a-f0-9]{64}"))
            throw new IllegalArgumentException("Invalid base scope");
    }

    public static String sanitizeTitle(String raw, String fallback) {
        if (raw == null) return fallback;
        String clean = raw.replaceAll("[\\r\\n\\t]+", " ").trim();
        if (clean.isEmpty()) return fallback;
        return clean.length() <= 20 ? clean : clean.substring(0, 20) + "…";
    }

    public static int countDialogueMessages(List<AgentChatState.Message> messages) {
        if (messages == null) return 0;
        int n = 0;
        for (var m : messages) {
            if (m != null && (m.role() == AgentChatState.Role.USER || m.role() == AgentChatState.Role.ASSISTANT)) n++;
        }
        return n;
    }

    public static String deriveTitle(List<AgentChatState.Message> messages, String fallback) {
        if (messages != null) {
            for (var m : messages) {
                if (m != null && m.role() == AgentChatState.Role.USER && m.text() != null && !m.text().isBlank()) {
                    return sanitizeTitle(m.text(), fallback);
                }
            }
        }
        return fallback;
    }

    public SessionIndex loadOrInitIndex(String baseScope) throws Exception {
        String idxKey = indexKey(baseScope);
        String json = files.loadPayload(idxKey, 262_144);
        long now = System.currentTimeMillis();
        if (json != null) {
            SessionIndex parsed = new Gson().fromJson(json, SessionIndex.class);
            if (parsed != null && parsed.version() == 1 && parsed.sessions() != null && !parsed.sessions().isEmpty()
                    && parsed.sessions().size() <= MAX_SESSIONS) {
                List<SessionMeta> valid = new ArrayList<>();
                Set<String> seen = new HashSet<>();
                for (var s : parsed.sessions()) {
                    if (s == null || !isValidSessionId(s.id()) || !seen.add(s.id())) continue;
                    valid.add(new SessionMeta(
                        s.id(),
                        sanitizeTitle(s.title(), "新对话"),
                        Math.max(0L, s.createdAt()),
                        Math.max(0L, s.updatedAt()),
                        Math.max(0, s.messageCount())
                    ));
                }
                if (!valid.isEmpty()) {
                    String active = parsed.activeId() != null && seen.contains(parsed.activeId())
                        ? parsed.activeId() : valid.getFirst().id();
                    return new SessionIndex(1, active, List.copyOf(valid));
                }
            }
        }
        // Migrate or initialize from legacy default transcript seamlessly
        Transcript legacy = load(baseScope);
        int msgCount = countDialogueMessages(legacy.messages());
        String title = msgCount > 0 ? deriveTitle(legacy.messages(), "默认会话") : "新对话";
        var initial = new SessionMeta(DEFAULT_SESSION_ID, title, now, now, msgCount);
        return new SessionIndex(1, DEFAULT_SESSION_ID, List.of(initial));
    }

    void importLegacy(String legacy,String target) throws Exception {
        if (files.loadPayload(indexKey(target),262144)!=null) return;
        var index=loadOrInitIndex(legacy);
        for (var meta:index.sessions()) {
            var transcript=load(sessionKey(legacy,meta.id()));
            save(sessionKey(target,meta.id()),transcript);
        }
        saveIndex(target,index);
    }

    public void saveIndex(String baseScope, SessionIndex index) throws Exception {
        if (index == null || index.version() != 1 || index.sessions() == null || index.sessions().isEmpty()
                || index.sessions().size() > MAX_SESSIONS) {
            throw new IllegalArgumentException("Invalid session index");
        }
        files.savePayload(indexKey(baseScope), new Gson().toJson(index), 262_144);
    }

    public void deleteSessionData(String baseScope, String sessionId) throws Exception {
        files.delete(sessionKey(baseScope, sessionId));
    }

    public Transcript load(String key) throws Exception {
        String json = files.loadPayload(key, MAX_BYTES);
        if (json == null) return new Transcript(1, List.of(), "");
        Transcript data = new Gson().fromJson(json, Transcript.class);
        if (data == null || data.version() != 1 || data.messages() == null || data.messages().size() > 160
                || data.draft() == null || data.draft().length() > 2000)
            throw new IllegalArgumentException("Invalid chat session");
        for (var m : data.messages())
            if (m == null || m.role() == null || m.text() == null || m.text().length() > 6000)
                throw new IllegalArgumentException("Invalid chat message");
        return new Transcript(1, List.copyOf(data.messages()), data.draft());
    }

    public void save(String key, Transcript data) throws Exception {
        files.savePayload(key, new Gson().toJson(data), MAX_BYTES);
    }
}
