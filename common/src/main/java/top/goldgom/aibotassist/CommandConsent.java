package top.goldgom.aibotassist;

import java.util.*;
import net.minecraft.network.chat.*;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.MinecraftServer;

final class CommandConsent {
    private record Proposal(UUID nonce, long deadline, Runnable accept, Runnable reject) {}
    private static final Map<UUID, Proposal> pending = new HashMap<>();
    static boolean waiting(ServerPlayer p) { return pending.containsKey(p.getUUID()); }
    static void request(ServerPlayer player, List<String> commands, Runnable accept, Runnable reject) {
        if (waiting(player)) throw new IllegalArgumentException("已有待授权的命令");
        UUID nonce = UUID.randomUUID();
        var proposal = new Proposal(nonce, player.server.overworld().getGameTime() + 1200, accept, reject);
        pending.put(player.getUUID(), proposal);
        for (String cmd : commands) BuildService.tell(player, "/" + cmd);
        player.sendSystemMessage(Component.literal("[AI] 60 秒内授权本次操作  ").append(Component.literal("[允许]").withStyle(s ->
            s.withColor(net.minecraft.ChatFormatting.GREEN).withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aibot approve " + nonce))))
            .append("  ").append(Component.literal("[拒绝]").withStyle(s -> s.withColor(net.minecraft.ChatFormatting.RED)
                .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/aibot deny " + nonce)))));
    }
    static int decide(ServerPlayer p, UUID nonce, boolean allow) {
        var proposal = pending.get(p.getUUID());
        if (proposal == null || !proposal.nonce.equals(nonce)) return 0;
        pending.remove(p.getUUID());
        if (allow && p.isAlive() && proposal.deadline > p.server.overworld().getGameTime() && SurvivalAccess.denial(p).isEmpty())
            proposal.accept.run();
        else proposal.reject.run();
        return 1;
    }
    static void cancel(ServerPlayer p) {
        var proposal = pending.remove(p.getUUID());
        if (proposal != null) proposal.reject.run();
    }
    static void tick(MinecraftServer server) {
        var expired = pending.entrySet().stream().filter(e -> e.getValue().deadline <= server.overworld().getGameTime()).toList();
        for (var e : expired) { pending.remove(e.getKey()); e.getValue().reject.run(); }
    }
    static void clear() { pending.clear(); }
}
