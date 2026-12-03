package top.goldgom.aibotassist;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.architectury.platform.Platform;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Persistent configuration for handbook behaviors (config/aibotassist-handbook.json). */
public final class HandbookConfig {
    private static final Gson PRETTY = new GsonBuilder().setPrettyPrinting().create();

    public static final class Data {
        public boolean starterChoicePrompt = true;
        /** Mode used when the first-join prompt is disabled. Values are 1..3. */
        public int starterMode = 1;
    }

    private static volatile Data current = new Data();

    private HandbookConfig() {}

    private static Path path() {
        return Platform.getConfigFolder().resolve("aibotassist-handbook.json");
    }

    public static synchronized void reload() {
        Path file = path();
        try {
            if (Files.exists(file)) {
                Data parsed = PRETTY.fromJson(Files.readString(file), Data.class);
                current = normalize(parsed != null ? parsed : new Data());
            } else {
                current = new Data();
                save(current);
            }
        } catch (Exception e) {
            current = new Data();
            org.slf4j.LoggerFactory.getLogger("aibotassist").error("Handbook config invalid/unreadable; safe defaults applied");
        }
    }

    public static boolean starterChoicePrompt() {
        return current.starterChoicePrompt;
    }

    public static int starterMode() {
        return Math.clamp(current.starterMode, 1, 3);
    }

    public static synchronized void setStarterChoicePrompt(boolean enabled) {
        Data next = new Data();
        next.starterChoicePrompt = enabled;
        next.starterMode = starterMode();
        current = next;
        try {
            save(next);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("aibotassist").error("Failed to save handbook config", e);
        }
    }

    public static synchronized void setStarterMode(int mode) {
        Data next = new Data();
        next.starterChoicePrompt = current.starterChoicePrompt;
        next.starterMode = Math.clamp(mode, 1, 3);
        current = next;
        try {
            save(next);
        } catch (Exception e) {
            org.slf4j.LoggerFactory.getLogger("aibotassist").error("Failed to save handbook config", e);
        }
    }

    private static Data normalize(Data data) {
        data.starterMode = Math.clamp(data.starterMode, 1, 3);
        return data;
    }

    private static void save(Data data) throws Exception {
        Path file = path().toAbsolutePath();
        Files.createDirectories(file.getParent());
        Path temp = Files.createTempFile(file.getParent(), "aibot-handbook-", ".tmp");
        try {
            Files.writeString(temp, PRETTY.toJson(data) + "\n");
            try {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
