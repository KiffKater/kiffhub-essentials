package kiffhub.essentials;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.context.CommandContext;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.block.Blocks;
import net.minecraft.command.argument.EntityArgumentType;
import net.minecraft.server.command.CommandManager;
import net.minecraft.server.command.ServerCommandSource;
import net.minecraft.server.network.ServerPlayerEntity;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.text.ClickEvent;
import net.minecraft.text.MutableText;
import net.minecraft.text.Text;
import net.minecraft.util.Formatting;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.Heightmap;

import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * TPA Command – Teleport request system for KiffHub Essentials.
 *
 * Commands:
 *   /tpa <player>   – Request to teleport to <player>
 *   /tph <player>   – Request <player> to teleport to you
 *   /tpaccept       – Accept incoming teleport request
 *   /tpdeny         – Deny incoming teleport request
 *   /tpcancel       – Cancel outgoing request or pending countdown
 *   /tpr            – Random Overworld teleport (10-min cooldown)
 */
public class TpaCommand {

    // ──────────────────────────────────────────────
    // Constants
    // ──────────────────────────────────────────────

    private static final int  TELEPORT_DELAY_TICKS  = 100;             // 5 seconds
    private static final int  REQUEST_TIMEOUT_TICKS = 600;             // 30 seconds
    private static final int  TPR_RADIUS            = 100_000;
    private static final long TPR_COOLDOWN_MS       = 10 * 60 * 1_000L;

    // ──────────────────────────────────────────────
    // State
    // ──────────────────────────────────────────────

    /** Pending TPA requests keyed by the target player's UUID. */
    private static final Map<UUID, RequestData> requests = new ConcurrentHashMap<>();

    /** Active teleport countdowns keyed by the mover's UUID. */
    private static final Map<UUID, TeleportData> pendingTeleports = new ConcurrentHashMap<>();

    /** Tracks last /tpr use time. */
    private static final Map<UUID, Long> tprCooldown = new ConcurrentHashMap<>();

    private static final Random random = new Random();

    // ──────────────────────────────────────────────
    // Registration
    // ──────────────────────────────────────────────

    public static void register() {
        CommandRegistrationCallback.EVENT.register(
                (dispatcher, registryAccess, environment) -> registerCommands(dispatcher)
        );
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            tickRequests(server);
            tickTeleports(server);
        });
    }

    private static void registerCommands(CommandDispatcher<ServerCommandSource> dispatcher) {
        dispatcher.register(CommandManager.literal("tpa")
                .then(CommandManager.argument("player", EntityArgumentType.player())
                        .executes(ctx -> sendRequest(ctx, false))));

        dispatcher.register(CommandManager.literal("tph")
                .then(CommandManager.argument("player", EntityArgumentType.player())
                        .executes(ctx -> sendRequest(ctx, true))));

        dispatcher.register(CommandManager.literal("tpaccept").executes(TpaCommand::accept));
        dispatcher.register(CommandManager.literal("tpdeny")  .executes(TpaCommand::deny));
        dispatcher.register(CommandManager.literal("tpcancel").executes(TpaCommand::cancel));
        dispatcher.register(CommandManager.literal("tpr")     .executes(TpaCommand::tpr));
    }

    // ──────────────────────────────────────────────
    // Tick handlers
    // ──────────────────────────────────────────────

    private static void tickRequests(net.minecraft.server.MinecraftServer server) {
        for (Map.Entry<UUID, RequestData> entry : new HashMap<>(requests).entrySet()) {
            RequestData data = entry.getValue();
            data.ticks--;

            if (data.ticks <= 0) {
                requests.remove(entry.getKey());

                ServerPlayerEntity target    = server.getPlayerManager().getPlayer(entry.getKey());
                ServerPlayerEntity requester = server.getPlayerManager().getPlayer(data.requester);

                if (target    != null) target   .sendMessage(Text.literal("✗ Teleport request expired.").formatted(Formatting.RED), false);
                if (requester != null) requester.sendMessage(Text.literal("✗ Your teleport request expired.").formatted(Formatting.RED), false);
            }
        }
    }

    private static void tickTeleports(net.minecraft.server.MinecraftServer server) {
        for (Map.Entry<UUID, TeleportData> entry : new HashMap<>(pendingTeleports).entrySet()) {
            UUID       uuid = entry.getKey();
            TeleportData data = entry.getValue();

            ServerPlayerEntity player = server.getPlayerManager().getPlayer(uuid);
            if (player == null) { pendingTeleports.remove(uuid); continue; }

            ServerPlayerEntity target = data.target != null
                    ? server.getPlayerManager().getPlayer(data.target) : null;

            // Movement cancellation
            if (playerMoved(player, data)) {
                player.sendMessage(Text.literal("✗ Teleport cancelled – you moved.").formatted(Formatting.RED), false);
                if (target != null)
                    target.sendMessage(Text.literal("✗ " + player.getName().getString() + " moved; teleport cancelled.").formatted(Formatting.RED), false);
                pendingTeleports.remove(uuid);
                continue;
            }

            data.ticks--;
            int secondsLeft = data.ticks / 20;

            if (data.ticks % 20 == 0 && secondsLeft > 0) {
                Text msg = data.isRandom
                        ? Text.literal("Random teleport in " + secondsLeft + "s…").formatted(Formatting.YELLOW)
                        : Text.literal("Teleporting in " + secondsLeft + "s…").formatted(Formatting.YELLOW);
                player.sendMessage(msg, true);
                if (!data.isRandom && target != null) target.sendMessage(msg, true);
                playTickSound(player);
            }

            if (data.ticks <= 0) {
                if (data.isRandom) executeRandomTeleport(player, data, uuid);
                else               executeNormalTeleport(player, target, uuid);
            }
        }
    }

    // ──────────────────────────────────────────────
    // Teleport execution
    // ──────────────────────────────────────────────

    private static void executeRandomTeleport(ServerPlayerEntity player, TeleportData data, UUID uuid) {
        ServerWorld world = player.getServerWorld();
        int x = data.randX, z = data.randZ;

        world.getChunk(x >> 4, z >> 4);
        int y = world.getTopY(Heightmap.Type.WORLD_SURFACE, x, z);

        BlockPos ground = new BlockPos(x, y - 1, z);
        while (ground.getY() > world.getBottomY() && world.getBlockState(ground).isAir())
            ground = ground.down();

        var below = world.getBlockState(ground);
        if (below.getBlock() == Blocks.WATER || below.getBlock() == Blocks.LAVA) {
            player.sendMessage(Text.literal("✗ Unsafe landing spot – try again.").formatted(Formatting.RED), false);
            pendingTeleports.remove(uuid);
            return;
        }

        player.teleport(world, x + 0.5, ground.getY() + 1, z + 0.5, player.getYaw(), player.getPitch());
        tprCooldown.put(player.getUuid(), System.currentTimeMillis());
        playTeleportSound(player);
        player.sendMessage(Text.literal("✓ Teleported randomly!").formatted(Formatting.GREEN), false);
        pendingTeleports.remove(uuid);
    }

    private static void executeNormalTeleport(ServerPlayerEntity player, ServerPlayerEntity target, UUID uuid) {
        if (target != null) {
            player.teleport(target.getServerWorld(), target.getX(), target.getY(), target.getZ(),
                    target.getYaw(), target.getPitch());
            playTeleportSound(player);
            player.sendMessage(Text.literal("✓ Teleported to " + target.getName().getString() + ".").formatted(Formatting.GREEN), false);
            target.sendMessage(Text.literal("✓ " + player.getName().getString() + " arrived.").formatted(Formatting.GREEN), false);
        } else {
            player.sendMessage(Text.literal("✗ Target is no longer online.").formatted(Formatting.RED), false);
        }
        pendingTeleports.remove(uuid);
    }

    // ──────────────────────────────────────────────
    // Commands
    // ──────────────────────────────────────────────

    private static int tpr(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;

        long now  = System.currentTimeMillis();
        Long last = tprCooldown.get(player.getUuid());
        if (last != null) {
            long remaining = (TPR_COOLDOWN_MS - (now - last)) / 1000;
            if (remaining > 0) {
                player.sendMessage(Text.literal("✗ Wait " + remaining + "s before using /tpr again.").formatted(Formatting.RED), false);
                return 0;
            }
        }

        if (!player.getServerWorld().getRegistryKey().equals(net.minecraft.world.World.OVERWORLD)) {
            player.sendMessage(Text.literal("✗ /tpr can only be used in the Overworld.").formatted(Formatting.RED), false);
            return 0;
        }

        if (pendingTeleports.containsKey(player.getUuid())) {
            player.sendMessage(Text.literal("✗ You already have a pending teleport.").formatted(Formatting.RED), false);
            return 0;
        }

        int x = random.nextInt(TPR_RADIUS * 2) - TPR_RADIUS;
        int z = random.nextInt(TPR_RADIUS * 2) - TPR_RADIUS;

        pendingTeleports.put(player.getUuid(),
                new TeleportData(null, player.getX(), player.getY(), player.getZ(), TELEPORT_DELAY_TICKS, x, z, true));
        player.sendMessage(Text.literal("✈ Random teleport starting – don't move!").formatted(Formatting.YELLOW), false);
        return 1;
    }

    private static int sendRequest(CommandContext<ServerCommandSource> ctx, boolean here) {
        ServerPlayerEntity sender = ctx.getSource().getPlayer();
        if (sender == null) return 0;

        ServerPlayerEntity target;
        try {
            target = EntityArgumentType.getPlayer(ctx, "player");
        } catch (CommandSyntaxException e) {
            sender.sendMessage(Text.literal("✗ Player not found.").formatted(Formatting.RED), false);
            return 0;
        }

        if (target == sender) {
            sender.sendMessage(Text.literal("✗ You cannot teleport to yourself.").formatted(Formatting.RED), false);
            return 0;
        }
        if (requests.containsKey(target.getUuid())) {
            sender.sendMessage(Text.literal("✗ " + target.getName().getString() + " already has a pending request.").formatted(Formatting.RED), false);
            return 0;
        }

        requests.put(target.getUuid(), new RequestData(sender.getUuid(), REQUEST_TIMEOUT_TICKS, here));

        String action = here ? "teleport to you" : "teleport to them";
        sender.sendMessage(Text.literal("✓ Request sent to " + target.getName().getString() + " (expires in 30s).").formatted(Formatting.GREEN), false);

        MutableText header = Text.literal(sender.getName().getString()).formatted(Formatting.YELLOW)
                .append(Text.literal(" wants to " + action + ".\n").formatted(Formatting.GRAY));

        MutableText acceptBtn = Text.literal("[ACCEPT]")
                .formatted(Formatting.GREEN, Formatting.BOLD)
                .styled(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/tpaccept")));

        MutableText denyBtn = Text.literal("[DENY]")
                .formatted(Formatting.RED, Formatting.BOLD)
                .styled(s -> s.withClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, "/tpdeny")));

        target.sendMessage(header.append(acceptBtn).append(Text.literal("  ")).append(denyBtn), false);
        return 1;
    }

    private static int accept(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity target = ctx.getSource().getPlayer();
        if (target == null) return 0;

        RequestData data = requests.remove(target.getUuid());
        if (data == null) {
            target.sendMessage(Text.literal("✗ You have no pending teleport request.").formatted(Formatting.RED), false);
            return 0;
        }

        ServerPlayerEntity requester = ctx.getSource().getServer().getPlayerManager().getPlayer(data.requester);
        if (requester == null) {
            target.sendMessage(Text.literal("✗ The requesting player is no longer online.").formatted(Formatting.RED), false);
            return 0;
        }

        if (data.here) {
            // /tph: accepter teleports to requester
            pendingTeleports.put(target.getUuid(),
                    new TeleportData(requester.getUuid(), target.getX(), target.getY(), target.getZ(), TELEPORT_DELAY_TICKS));
            target   .sendMessage(Text.literal("✓ Accepted – don't move!").formatted(Formatting.GREEN), false);
            requester.sendMessage(Text.literal("✓ " + target.getName().getString() + " accepted – they will teleport to you.").formatted(Formatting.GREEN), false);
        } else {
            // /tpa: requester teleports to target
            pendingTeleports.put(requester.getUuid(),
                    new TeleportData(target.getUuid(), requester.getX(), requester.getY(), requester.getZ(), TELEPORT_DELAY_TICKS));
            target   .sendMessage(Text.literal("✓ Accepted – " + requester.getName().getString() + " will teleport to you.").formatted(Formatting.GREEN), false);
            requester.sendMessage(Text.literal("✓ Accepted – don't move!").formatted(Formatting.GREEN), false);
        }
        return 1;
    }

    private static int deny(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity target = ctx.getSource().getPlayer();
        if (target == null) return 0;

        RequestData data = requests.remove(target.getUuid());
        if (data == null) {
            target.sendMessage(Text.literal("✗ You have no pending teleport request.").formatted(Formatting.RED), false);
            return 0;
        }

        ServerPlayerEntity requester = ctx.getSource().getServer().getPlayerManager().getPlayer(data.requester);
        if (requester != null)
            requester.sendMessage(Text.literal("✗ " + target.getName().getString() + " denied your request.").formatted(Formatting.RED), false);

        target.sendMessage(Text.literal("✓ Request denied.").formatted(Formatting.GRAY), false);
        return 1;
    }

    private static int cancel(CommandContext<ServerCommandSource> ctx) {
        ServerPlayerEntity player = ctx.getSource().getPlayer();
        if (player == null) return 0;

        boolean cancelled = false;

        Iterator<Map.Entry<UUID, RequestData>> it = requests.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, RequestData> entry = it.next();
            if (entry.getValue().requester.equals(player.getUuid())) {
                it.remove();
                ServerPlayerEntity t = ctx.getSource().getServer().getPlayerManager().getPlayer(entry.getKey());
                if (t != null)
                    t.sendMessage(Text.literal("✗ " + player.getName().getString() + " cancelled their request.").formatted(Formatting.RED), false);
                cancelled = true;
            }
        }

        if (pendingTeleports.remove(player.getUuid()) != null) cancelled = true;

        if (cancelled) {
            player.sendMessage(Text.literal("✓ Cancelled.").formatted(Formatting.YELLOW), false);
        } else {
            player.sendMessage(Text.literal("✗ Nothing to cancel.").formatted(Formatting.RED), false);
        }
        return cancelled ? 1 : 0;
    }

    // ──────────────────────────────────────────────
    // Helpers
    // ──────────────────────────────────────────────

    private static boolean playerMoved(ServerPlayerEntity p, TeleportData d) {
        return Math.abs(p.getX() - d.x) > 0.1 || Math.abs(p.getY() - d.y) > 0.1 || Math.abs(p.getZ() - d.z) > 0.1;
    }

    private static void playTickSound(ServerPlayerEntity player) {
        player.getServerWorld().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.BLOCK_NOTE_BLOCK_HAT, SoundCategory.PLAYERS, 1f, 1.5f);
    }

    private static void playTeleportSound(ServerPlayerEntity player) {
        player.getServerWorld().playSound(null, player.getX(), player.getY(), player.getZ(),
                SoundEvents.ENTITY_ENDERMAN_TELEPORT, SoundCategory.PLAYERS, 1f, 1f);
    }

    // ──────────────────────────────────────────────
    // Data classes
    // ──────────────────────────────────────────────

    private static final class RequestData {
        final UUID requester;
        int ticks;
        final boolean here;

        RequestData(UUID requester, int ticks, boolean here) {
            this.requester = requester;
            this.ticks = ticks;
            this.here = here;
        }
    }

    private static final class TeleportData {
        final UUID target;
        final double x, y, z;
        int ticks;
        final int randX, randZ;
        final boolean isRandom;

        TeleportData(UUID target, double x, double y, double z, int ticks) {
            this(target, x, y, z, ticks, 0, 0, false);
        }

        TeleportData(UUID target, double x, double y, double z, int ticks, int randX, int randZ, boolean isRandom) {
            this.target = target; this.x = x; this.y = y; this.z = z;
            this.ticks = ticks;
            this.randX = randX; this.randZ = randZ;
            this.isRandom = isRandom;
        }
    }
}
