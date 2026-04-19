package kiffhub.essentials;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.text.*;
import net.minecraft.util.Formatting;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Vote Command – Democratic time/weather control for KiffHub Essentials.
 *
 * Commands:
 *   /vote time   <dawn|day|noon|night>  – Start a time-change vote
 *   /vote weather <clear|rain|thunder>  – Start a weather-change vote
 *   /vote accept                        – Vote YES
 *   /vote decline                       – Vote NO
 *   /vote cancel                        – Cancel active vote (requires OP, level 2)
 */
public class VoteCommand {

    // ──────────────────────────────────────────────
    // Constants
    // ──────────────────────────────────────────────

    /** How long a vote lasts (ticks). */
    private static final int VOTE_DURATION_TICKS = 20 * 60;   // 60 seconds

    /** Cooldown between votes of the same type (ticks). */
    private static final int COOLDOWN_TICKS = 20 * 300;       // 5 minutes

    /** Required YES fraction to pass the vote (60%). */
    private static final float PASS_THRESHOLD = 0.6f;

    // ──────────────────────────────────────────────
    // Data
    // ──────────────────────────────────────────────

    private static final Map<String, Integer> TIME_MAP = Map.of(
            "dawn",  0,
            "day",   1000,
            "noon",  6000,
            "night", 13000
    );

    private static final Set<String> WEATHER_TYPES = Set.of("clear", "rain", "thunder");

    // ──────────────────────────────────────────────
    // State
    // ──────────────────────────────────────────────

    private static final Set<UUID> yesVotes = ConcurrentHashMap.newKeySet();
    private static final Set<UUID> noVotes  = ConcurrentHashMap.newKeySet();

    private static volatile boolean voteActive   = false;
    private static volatile long    voteEndTick  = 0;
    private static volatile String  currentVoteKey = null;
    private static volatile String  voteStarter    = "";

    private static volatile long timeCooldownEnd    = 0;
    private static volatile long weatherCooldownEnd = 0;

    // Time animation
    private static volatile boolean isAnimating  = false;
    private static volatile long    targetTime;
    private static volatile double  speedPerTick;

    // ──────────────────────────────────────────────
    // Registration
    // ──────────────────────────────────────────────

    public static void register() {
        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> registerCommand(dispatcher)
        );

        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server == null) return;
            tickAnimation(server);
            tickVote(server);
        });
    }

    private static void registerCommand(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("vote")

                .then(CommandManager.literal("time")
                        .then(CommandManager.argument("value", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    TIME_MAP.keySet().forEach(builder::suggest);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> handle(
                                        ctx.getSource(),
                                        "time:" + StringArgumentType.getString(ctx, "value")
                                ))))

                .then(CommandManager.literal("weather")
                        .then(CommandManager.argument("value", StringArgumentType.word())
                                .suggests((ctx, builder) -> {
                                    WEATHER_TYPES.forEach(builder::suggest);
                                    return builder.buildFuture();
                                })
                                .executes(ctx -> handle(
                                        ctx.getSource(),
                                        "weather:" + StringArgumentType.getString(ctx, "value")
                                ))))

                .then(CommandManager.literal("accept") .executes(ctx -> voteYes(ctx.getSource())))
                .then(CommandManager.literal("decline").executes(ctx -> voteNo(ctx.getSource())))
                .then(CommandManager.literal("cancel") .executes(ctx -> cancelVote(ctx.getSource())))
        );
    }

    // ──────────────────────────────────────────────
    // Tick handlers
    // ──────────────────────────────────────────────

    private static void tickAnimation(MinecraftServer server) {
        if (!isAnimating) return;

        var world = server.getOverworld();
        long current = world.getTimeOfDay() % 24000;
        long diff = (targetTime - current + 24000) % 24000;

        if (diff <= speedPerTick) {
            world.setTimeOfDay(targetTime);
            isAnimating = false;
        } else {
            world.setTimeOfDay((current + (long) speedPerTick) % 24000);
        }
    }

    private static void tickVote(MinecraftServer server) {
        if (!voteActive) return;

        long ticksLeft = voteEndTick - server.getTicks();

        if (ticksLeft <= 0) {
            finishVote(server);
        } else {
            updateActionBar(server, ticksLeft);
        }
    }

    // ──────────────────────────────────────────────
    // Command handlers
    // ──────────────────────────────────────────────

    private static int handle(ServerCommandSource source, String voteKey) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return 0;

        MinecraftServer server = player.getServer();
        if (server == null) return 0;

        // Validate the vote type/value
        if (!isValid(voteKey)) {
            player.sendMessage(Text.literal("✗ Invalid vote option.").formatted(Formatting.RED), false);
            return 0;
        }

        int total = server.getPlayerManager().getPlayerList().size();
        long tick = server.getTicks();

        // Solo player → apply immediately without a vote
        if (total == 1) {
            applyVote(server, voteKey);
            player.sendMessage(
                    Text.literal("✓ Applied " + formatVoteName(voteKey) + " (solo player – no vote needed).").formatted(Formatting.GREEN),
                    false
            );
            return 1;
        }

        // Block if a vote is already running
        if (voteActive) {
            player.sendMessage(Text.literal("✗ A vote is already in progress.").formatted(Formatting.RED), false);
            return 0;
        }

        // Cooldown checks
        if (voteKey.startsWith("time:") && tick < timeCooldownEnd) {
            long remaining = (timeCooldownEnd - tick) / 20;
            player.sendMessage(
                    Text.literal("✗ Time vote on cooldown – wait " + remaining + "s.").formatted(Formatting.RED),
                    false
            );
            return 0;
        }
        if (voteKey.startsWith("weather:") && tick < weatherCooldownEnd) {
            long remaining = (weatherCooldownEnd - tick) / 20;
            player.sendMessage(
                    Text.literal("✗ Weather vote on cooldown – wait " + remaining + "s.").formatted(Formatting.RED),
                    false
            );
            return 0;
        }

        // Start the vote
        voteActive     = true;
        voteEndTick    = tick + VOTE_DURATION_TICKS;
        currentVoteKey = voteKey;
        voteStarter    = player.getName().getString();

        yesVotes.clear();
        noVotes.clear();

        // Auto-cast YES for the starter
        yesVotes.add(player.getUuid());

        Text accept = Text.literal("[ACCEPT]").styled(s ->
                s.withColor(Formatting.GREEN).withBold(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/vote accept")));

        Text decline = Text.literal("[DECLINE]").styled(s ->
                s.withColor(Formatting.RED).withBold(true)
                        .withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/vote decline")));

        server.getPlayerManager().broadcast(
                Text.literal("").formatted(Formatting.GRAY)
                        .append(Text.literal("📢 Vote by " + voteStarter + ": ").formatted(Formatting.GRAY))
                        .append(Text.literal(formatVoteName(voteKey)).formatted(Formatting.AQUA, Formatting.BOLD))
                        .append(Text.literal("\n"))
                        .append(accept)
                        .append(Text.literal("  "))
                        .append(decline),
                false
        );

        return 1;
    }

    private static int voteYes(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return 0;
        if (!voteActive) {
            player.sendMessage(Text.literal("✗ No vote is currently active.").formatted(Formatting.RED), false);
            return 0;
        }

        MinecraftServer server = player.getServer();
        if (server == null) return 0;

        UUID uuid = player.getUuid();
        if (yesVotes.contains(uuid)) {
            player.sendMessage(Text.literal("✗ You already voted YES.").formatted(Formatting.RED), false);
            return 0;
        }

        noVotes.remove(uuid);
        yesVotes.add(uuid);
        player.sendMessage(Text.literal("✓ Voted YES.").formatted(Formatting.GREEN), false);

        checkVote(server);
        return 1;
    }

    private static int voteNo(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return 0;
        if (!voteActive) {
            player.sendMessage(Text.literal("✗ No vote is currently active.").formatted(Formatting.RED), false);
            return 0;
        }

        MinecraftServer server = player.getServer();
        if (server == null) return 0;

        UUID uuid = player.getUuid();
        if (noVotes.contains(uuid)) {
            player.sendMessage(Text.literal("✗ You already voted NO.").formatted(Formatting.RED), false);
            return 0;
        }

        yesVotes.remove(uuid);
        noVotes.add(uuid);
        player.sendMessage(Text.literal("✓ Voted NO.").formatted(Formatting.RED), false);

        checkVote(server);
        return 1;
    }

    private static int cancelVote(ServerCommandSource source) {
        ServerPlayerEntity player = source.getPlayer();
        if (player == null) return 0;

        MinecraftServer server = player.getServer();
        if (server == null) return 0;

        if (!voteActive) {
            player.sendMessage(Text.literal("✗ No vote is active.").formatted(Formatting.RED), false);
            return 0;
        }
        if (!source.hasPermissionLevel(2)) {
            player.sendMessage(Text.literal("✗ You need OP (level 2) to cancel a vote.").formatted(Formatting.RED), false);
            return 0;
        }

        server.getPlayerManager().broadcast(
                Text.literal("✗ Vote cancelled by " + player.getName().getString() + ".").formatted(Formatting.RED),
                false
        );

        resetVote();
        return 1;
    }

    // ──────────────────────────────────────────────
    // Vote logic
    // ──────────────────────────────────────────────

    /**
     * Check after each vote whether the result is already decided.
     * Uses the same 60% threshold throughout.
     */
    private static void checkVote(MinecraftServer server) {
        int total  = server.getPlayerManager().getPlayerList().size();
        int needed = neededVotes(total);
        int yes    = yesVotes.size();
        int no     = noVotes.size();
        int remaining = total - yes - no;

        if (yes >= needed) {
            applyVote(server, currentVoteKey);
            broadcastResult(server, true, yes, no, total);
            resetVote();
            return;
        }

        // Early fail: even if all remaining vote YES, we still can't reach the threshold
        if (yes + remaining < needed) {
            broadcastResult(server, false, yes, no, total);
            resetVote();
        }
    }

    /**
     * Called when the timer runs out.
     * Uses the same 60% threshold as checkVote.
     */
    private static void finishVote(MinecraftServer server) {
        int total  = server.getPlayerManager().getPlayerList().size();
        int needed = neededVotes(total);
        int yes    = yesVotes.size();
        int no     = noVotes.size();

        boolean passed = yes >= needed;

        if (passed) {
            applyVote(server, currentVoteKey);
        }

        broadcastResult(server, passed, yes, no, total);
        resetVote();
    }

    private static void applyVote(MinecraftServer server, String key) {
        var world = server.getOverworld();
        String[] parts = key.split(":", 2);

        switch (parts[0]) {
            case "time" -> {
                startTimeAnimation(world.getTimeOfDay() % 24000, TIME_MAP.get(parts[1]));
                timeCooldownEnd = server.getTicks() + COOLDOWN_TICKS;
            }
            case "weather" -> {
                switch (parts[1]) {
                    case "clear"   -> world.setWeather(6000, 0,    false, false);
                    case "rain"    -> world.setWeather(0,    6000, true,  false);
                    case "thunder" -> world.setWeather(0,    6000, true,  true);
                }
                weatherCooldownEnd = server.getTicks() + COOLDOWN_TICKS;
            }
        }
    }

    // ──────────────────────────────────────────────
    // Action-bar display
    // ──────────────────────────────────────────────

    private static void updateActionBar(MinecraftServer server, long ticksLeft) {
        int total  = server.getPlayerManager().getPlayerList().size();
        int needed = neededVotes(total);
        int yes    = yesVotes.size();

        float progress = Math.min(1f, (float) yes / needed);
        int   bars     = (int) (progress * 10);
        String bar = "█".repeat(bars) + "░".repeat(10 - bars);

        Text text = Text.literal("Vote ")
                .append(Text.literal(bar).formatted(yes >= needed ? Formatting.GREEN : Formatting.YELLOW))
                .append(Text.literal(" " + yes + "/" + needed + " YES  "))
                .append(Text.literal((ticksLeft / 20) + "s").formatted(Formatting.AQUA));

        server.getPlayerManager().getPlayerList().forEach(p -> p.sendMessage(text, true));
    }

    // ──────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────

    private static int neededVotes(int total) {
        return Math.max(1, (int) Math.ceil(total * PASS_THRESHOLD));
    }

    private static void broadcastResult(MinecraftServer server, boolean passed, int yes, int no, int total) {
        String summary = " (" + yes + " yes / " + no + " no / " + total + " total)";
        if (passed) {
            server.getPlayerManager().broadcast(
                    Text.literal("✓ Vote passed!" + summary).formatted(Formatting.GREEN), false);
        } else {
            server.getPlayerManager().broadcast(
                    Text.literal("✗ Vote failed." + summary).formatted(Formatting.RED), false);
        }
    }

    private static void resetVote() {
        yesVotes.clear();
        noVotes.clear();
        voteActive     = false;
        currentVoteKey = null;
        voteStarter    = "";
    }

    private static boolean isValid(String key) {
        String[] parts = key.split(":", 2);
        if (parts.length < 2 || parts[1].isBlank()) return false;

        return switch (parts[0]) {
            case "time"    -> TIME_MAP.containsKey(parts[1]);
            case "weather" -> WEATHER_TYPES.contains(parts[1]);
            default        -> false;
        };
    }

    private static String formatVoteName(String key) {
        String[] parts = key.split(":", 2);
        String type  = parts[0].substring(0, 1).toUpperCase() + parts[0].substring(1);
        String value = parts[1].substring(0, 1).toUpperCase() + parts[1].substring(1);
        return type + " → " + value;
    }

    private static void startTimeAnimation(long start, int target) {
        targetTime = target;

        long diff = (target - start + 24000) % 24000;
        speedPerTick = Math.max(1, diff / 100.0);
        isAnimating  = true;
    }
}
