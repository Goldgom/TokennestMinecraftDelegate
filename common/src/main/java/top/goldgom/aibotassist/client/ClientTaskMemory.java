package top.goldgom.aibotassist.client;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.BooleanSupplier;
import top.goldgom.aibotassist.TaskMemory;

/** The login route and storage identity are captured when the player starts a turn. */
record ClientTaskMemory(Path localWorld, UUID player, UUID run, String revision) {
    interface Access { JsonObject request(boolean shared, JsonObject packet) throws Exception; }

    JsonObject execute(String operation, JsonObject args, Access access, BooleanSupplier current) throws Exception {
        if (!current.getAsBoolean()) throw new InterruptedException();
        boolean shared = localWorld == null;
        if (access != null) {
            var packet = shared ? args.deepCopy() : new JsonObject();
            packet.addProperty("operation",operation);
            packet.addProperty("run",run.toString());
            packet.addProperty("revision",revision);
            JsonObject result = access.request(shared,packet);
            if (!current.getAsBoolean()) throw new InterruptedException();
            if (shared) return result;
        } else if (shared) {
            throw new ClientServerApi.Failure("共享登录已断开");
        }
        var entry = args.deepCopy();
        entry.addProperty("operation",operation);
        try {
            return TaskMemory.handle(localWorld,player,run,entry);
        } catch (IOException failure) {
            throw new ClientServerApi.Failure("无法读写本机任务记忆，请检查游戏目录");
        }
    }
}
