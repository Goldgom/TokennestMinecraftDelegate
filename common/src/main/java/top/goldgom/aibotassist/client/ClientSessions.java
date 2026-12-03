package top.goldgom.aibotassist.client;

import dev.architectury.platform.Platform;
import java.util.*;
import java.util.concurrent.*;
import net.minecraft.client.Minecraft;

/** Render-thread binding, multi-session management, ordered background persistence, and stale-load isolation. */
public final class ClientSessions {
    private static final Set<String> DEFAULT_TITLES = Set.of("新对话", "默认会话", "New Chat", "Default Chat");
    private static final ChatSessionStore store = new ChatSessionStore(Platform.getConfigFolder().resolve("aibotassist/sessions"));
    private static final ExecutorService io = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "aibot-sessions");
        t.setDaemon(true);
        return t;
    });

    private static String fallback = "", bound = "", activeId = ChatSessionStore.DEFAULT_SESSION_ID, savedDraft = "";
    private static UUID player;
    private static String worldKey = "", moduleId="";
    public static String dataId() { return moduleId; }
    private static volatile List<ChatSessionStore.SessionMeta> sessions = List.of();
    private static int generation, ticks, saveFailures;
    private static long savedRevision = -1;
    private static boolean ready, writable;

    private ClientSessions() {}

    static String chatScope() { return bound.isEmpty() ? "" : bound + ":" + activeId; }
    public static boolean ready() { return ready; }
    public static String worldScope() { return ready ? worldKey : ""; }
    public static List<ChatSessionStore.SessionMeta> sessions() { return sessions; }
    public static String activeSessionId() { return activeId; }

    public static void join(String world, UUID uuid, boolean serverMod) {
        leave();
        fallback = world;
        player = uuid;
        ClientMod.chat.reset();
        if (!serverMod) {
            String local=UUID.nameUUIDFromBytes(("default:"+world).getBytes(java.nio.charset.StandardCharsets.UTF_8)).toString();
            bind("",false,local,local);
        }
    }

    public static void bind(String world, boolean shared,String instance,String defaultId) {
        if (player == null) return;
        String identity = world == null || world.isBlank() ? fallback : fallback + "|world:" + world;
        worldKey = ChatSessionStore.key(identity, player);
        String legacy = shared ? ChatSessionStore.sharedKey(identity, player) : worldKey;
        UUID id=null;
        if (instance!=null && !instance.isEmpty()) {
            try {
                UUID parsed=UUID.fromString(instance);
                if (parsed.toString().equalsIgnoreCase(instance)) id=parsed;
            } catch (IllegalArgumentException ignored) {}
        }
        String key=instance==null ? legacy : id==null ? "" : ChatSessionStore.key(legacy+"|module:"+id,player);
        moduleId=id==null ? "" : id.toString();
        if (key.equals(bound)) return;
        if (ClientMod.isBusy()) ClientMod.cancelAgent();
        var mc=Minecraft.getInstance();
        if (mc.screen instanceof AgentChatScreen chat) chat.saveDraft();
        else if (!(mc.screen instanceof SettingsScreen) && !bound.isEmpty() && mc.screen!=null && mc.screen.getClass().getPackageName().startsWith("top.goldgom.aibotassist.client")) mc.setScreen(null);
        save();
        bound = key;
        activeId = ChatSessionStore.DEFAULT_SESSION_ID;
        sessions = List.of();
        ready = false;
        writable = false;
        int run = ++generation;
        ClientMod.chat.reset();
        ClientSettings.bindProfile(key);
        if (mc.screen instanceof SettingsScreen settings) settings.reopenProfile();
        if (mc.screen instanceof AgentChatScreen chat) chat.loginModeChanged();
        if (key.isEmpty()) return;
        io.submit(() -> {
            try {
                if (instance!=null && instance.equals(defaultId)) store.importLegacy(legacy,key);
                var idx = store.loadOrInitIndex(key);
                String targetId = idx.activeId();
                var transcript = store.load(ChatSessionStore.sessionKey(key, targetId));
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    activeId = targetId;
                    sessions = idx.sessions();
                    ClientMod.chat.restore(transcript.messages(), transcript.draft());
                    savedRevision = ClientMod.chat.revision();
                    savedDraft = ClientMod.chat.draft();
                    saveFailures = 0;
                    ready = true;
                    writable = true;
                });
            } catch (Exception e) {
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    ready = true;
                    writable = false;
                    ClientMod.say("当前存档会话无法读取，原文件已保留。本次聊天暂不覆盖旧记录。");
                });
            }
        });
    }

    public static boolean createSession(String initialTitle) {
        if (!ready || !writable || bound.isBlank() || ClientMod.isBusy()) return false;
        if (sessions.size() >= ChatSessionStore.MAX_SESSIONS) return false;
        save();
        long now = System.currentTimeMillis();
        String newId = ChatSessionStore.newSessionId();
        String title = ChatSessionStore.sanitizeTitle(initialTitle, "新对话");
        var created = new ChatSessionStore.SessionMeta(newId, title, now, now, 0);
        List<ChatSessionStore.SessionMeta> updated = new ArrayList<>();
        updated.add(created);
        updated.addAll(sessions);
        sessions = List.copyOf(updated);
        activeId = newId;
        ClientMod.chat.restore(List.of(), "");
        savedRevision = ClientMod.chat.revision();
        savedDraft = "";
        persistIndexAndCurrent(bound, activeId, sessions, new ChatSessionStore.Transcript(1, List.of(), ""), generation);
        return true;
    }

    public static boolean switchSession(String targetId) {
        if (!ready || bound.isBlank() || ClientMod.isBusy() || targetId == null || targetId.equals(activeId)) return false;
        if (sessions.stream().noneMatch(s -> s.id().equals(targetId))) return false;
        save();
        String key = bound;
        activeId = targetId;
        ready = false;
        int run = ++generation;
        var indexSnapshot = new ChatSessionStore.SessionIndex(1, targetId, sessions);
        io.submit(() -> {
            try {
                if (writable) store.saveIndex(key, indexSnapshot);
                var transcript = store.load(ChatSessionStore.sessionKey(key, targetId));
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    ClientMod.chat.restore(transcript.messages(), transcript.draft());
                    savedRevision = ClientMod.chat.revision();
                    savedDraft = ClientMod.chat.draft();
                    ready = true;
                });
            } catch (Exception e) {
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    ready = true;
                    ClientMod.say("切换历史会话读取失败，已保留原记录。");
                });
            }
        });
        return true;
    }

    public static boolean renameSession(String targetId, String newTitle) {
        if (!ready || !writable || bound.isBlank() || targetId == null) return false;
        String clean = ChatSessionStore.sanitizeTitle(newTitle, "");
        if (clean.isEmpty()) return false;
        List<ChatSessionStore.SessionMeta> updated = new ArrayList<>(sessions.size());
        boolean found = false;
        long now = System.currentTimeMillis();
        for (var s : sessions) {
            if (s.id().equals(targetId)) {
                updated.add(new ChatSessionStore.SessionMeta(s.id(), clean, s.createdAt(), now, s.messageCount()));
                found = true;
            } else {
                updated.add(s);
            }
        }
        if (!found) return false;
        sessions = List.copyOf(updated);
        String key = bound;
        var idx = new ChatSessionStore.SessionIndex(1, activeId, sessions);
        io.submit(() -> { try { store.saveIndex(key, idx); } catch (Exception ignored) {} });
        return true;
    }

    public static boolean deleteSession(String targetId) {
        if (!ready || !writable || bound.isBlank() || targetId == null) return false;
        if (ClientMod.isBusy() && targetId.equals(activeId)) return false;
        if (sessions.stream().noneMatch(s -> s.id().equals(targetId))) return false;
        if (!targetId.equals(activeId)) save();

        String key = bound;
        List<ChatSessionStore.SessionMeta> remaining = new ArrayList<>();
        for (var s : sessions) if (!s.id().equals(targetId)) remaining.add(s);

        if (remaining.isEmpty()) {
            long now = System.currentTimeMillis();
            String freshId = ChatSessionStore.DEFAULT_SESSION_ID.equals(targetId)
                ? ChatSessionStore.newSessionId() : ChatSessionStore.DEFAULT_SESSION_ID;
            var fresh = new ChatSessionStore.SessionMeta(freshId, "新对话", now, now, 0);
            sessions = List.of(fresh);
            activeId = freshId;
            ClientMod.chat.restore(List.of(), "");
            savedRevision = ClientMod.chat.revision();
            savedDraft = "";
            int run = ++generation;
            var idx = new ChatSessionStore.SessionIndex(1, activeId, sessions);
            io.submit(() -> {
                try {
                    store.deleteSessionData(key, targetId);
                    store.save(ChatSessionStore.sessionKey(key, freshId), new ChatSessionStore.Transcript(1, List.of(), ""));
                    store.saveIndex(key, idx);
                } catch (Exception ignored) {}
                Minecraft.getInstance().execute(() -> { if (run == generation) ready = true; });
            });
            return true;
        }

        sessions = List.copyOf(remaining);
        if (!targetId.equals(activeId)) {
            var idx = new ChatSessionStore.SessionIndex(1, activeId, sessions);
            io.submit(() -> {
                try {
                    store.deleteSessionData(key, targetId);
                    store.saveIndex(key, idx);
                } catch (Exception ignored) {}
            });
            return true;
        }

        String nextActive = sessions.getFirst().id();
        activeId = nextActive;
        ready = false;
        int run = ++generation;
        var idx = new ChatSessionStore.SessionIndex(1, nextActive, sessions);
        io.submit(() -> {
            try {
                store.deleteSessionData(key, targetId);
                store.saveIndex(key, idx);
                var transcript = store.load(ChatSessionStore.sessionKey(key, nextActive));
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    ClientMod.chat.restore(transcript.messages(), transcript.draft());
                    savedRevision = ClientMod.chat.revision();
                    savedDraft = ClientMod.chat.draft();
                    ready = true;
                });
            } catch (Exception e) {
                Minecraft.getInstance().execute(() -> {
                    if (run != generation || !bound.equals(key)) return;
                    ready = true;
                });
            }
        });
        return true;
    }

    public static void tick() {
        if (++ticks >= 40) {
            ticks = 0;
            save();
        }
    }

    public static void save() {
        if (!ready || !writable || bound.isBlank()) return;
        var chat = ClientMod.chat;
        long revision = chat.revision();
        String draft = chat.draft();
        if (revision == savedRevision && draft.equals(savedDraft)) return;
        String key = bound;
        String sid = activeId;
        int run = generation;
        var msgs = chat.messages();
        var data = new ChatSessionStore.Transcript(1, msgs, draft);
        savedRevision = revision;
        savedDraft = draft;

        // Refresh metadata (auto-title on first user prompt, message count & updated timestamp)
        long now = System.currentTimeMillis();
        int dialogueCount = ChatSessionStore.countDialogueMessages(msgs);
        List<ChatSessionStore.SessionMeta> updatedList = new ArrayList<>(sessions.size() + 1);
        boolean matched = false;
        for (var s : sessions) {
            if (s.id().equals(sid)) {
                String title = s.title();
                if (DEFAULT_TITLES.contains(title) && dialogueCount > 0) {
                    title = ChatSessionStore.deriveTitle(msgs, title);
                }
                updatedList.add(new ChatSessionStore.SessionMeta(sid, title, s.createdAt(), now, dialogueCount));
                matched = true;
            } else {
                updatedList.add(s);
            }
        }
        if (!matched) {
            String title = dialogueCount > 0 ? ChatSessionStore.deriveTitle(msgs, "默认会话") : "新对话";
            updatedList.addFirst(new ChatSessionStore.SessionMeta(sid, title, now, now, dialogueCount));
        }
        sessions = List.copyOf(updatedList);
        persistIndexAndCurrent(key, sid, sessions, data, run);
    }

    private static void persistIndexAndCurrent(
        String key, String sid, List<ChatSessionStore.SessionMeta> list, ChatSessionStore.Transcript data, int run
    ) {
        var idx = new ChatSessionStore.SessionIndex(1, sid, list);
        io.submit(() -> {
            try {
                store.save(ChatSessionStore.sessionKey(key, sid), data);
                store.saveIndex(key, idx);
                Minecraft.getInstance().execute(() -> { if (run == generation) saveFailures = 0; });
            } catch (Exception e) {
                Minecraft.getInstance().execute(() -> {
                    if (run == generation) {
                        savedRevision = -1;
                        if (++saveFailures == 3) ClientMod.say("对话会话保存连续失败，将继续后台重试；未输出聊天内容。");
                    }
                });
            }
        });
    }

    public static void leave() {
        save();
        generation++;
        ready = false;
        writable = false;
        bound = "";
        ClientSettings.bindProfile("");
        activeId = ChatSessionStore.DEFAULT_SESSION_ID;
        sessions = List.of();
        worldKey = ""; moduleId="";
        player = null;
        savedRevision = -1;
        savedDraft = "";
        saveFailures = 0;
    }

    public static void stop() {
        leave();
        io.shutdown();
        try {
            io.awaitTermination(3, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
