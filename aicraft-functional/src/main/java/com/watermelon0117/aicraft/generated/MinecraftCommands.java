package com.watermelon0117.aicraft.generated;

import net.minecraft.commands.CommandSourceStack;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import java.util.ArrayList;
import java.util.List;

/** Legacy offline commands. Multiplayer mechanics use the signed Java loader. */
public final class MinecraftCommands {
    private MinecraftCommands() {}

    public static List<String> keep(List<String> commands) {
        var kept = new ArrayList<String>();
        if (commands == null) return kept;
        for (String raw : commands) {
            if (raw == null) continue;
            String command = raw.trim();
            if (command.startsWith("/")) command = command.substring(1).trim();
            if (command.isEmpty()) continue;
            command = visibleEffects(command);
            kept.add(command);
        }
        return kept;
    }

    /** Never hide an actual potion effect behind an invisible generated mechanic. */
    public static String visibleEffects(String command) {
        if (command.matches(".*\\beffect give\\b.*")) return command.replaceFirst("\\s+true$", " false");
        return command;
    }

    public static boolean allowed(String command) {
        return command != null && !command.isBlank();
    }

    public static boolean run(ServerLevel level, Player player, LivingEntity victim, List<String> commands) {
        if (level.getServer().isDedicatedServer() || !Boolean.getBoolean("aicraft.legacyCommands")) return false;
        List<String> kept = keep(commands);
        if (kept.isEmpty() || player == null) return false;
        boolean tagged = false;
        try {
            if (victim != null && victim != player) {
                victim.addTag("aicraft_victim");
                tagged = true;
            }
            CommandSourceStack source = level.getServer().createCommandSourceStack()
                    .withLevel(level)
                    .withEntity(player)
                    .withRotation(player.getRotationVector())
                    .withPosition(victim != null ? victim.position() : player.position())
                    .withPermission(4)
                    .withSuppressedOutput();
            boolean[] any = {false};
            boolean[] marked = {false};
            boolean[] other = {false};
            for (String command : kept) {
                try {
                    level.getServer().getCommands().performPrefixedCommand(source.withCallback((success, result) -> {
                        if (success && result > 0) {
                            any[0] = true;
                            if (command.contains("tag ") && command.contains(" add ")) marked[0] = true;
                            else other[0] = true;
                        }
                    }), command);
                } catch (RuntimeException ignored) {}
            }
            if (any[0]) {
                var center = victim == null ? player.position() : victim.position();
                if (player.getPersistentData().getLong("aicraftParticlesUntil") <= level.getGameTime()) {
                level.sendParticles(marked[0] && !other[0] ? net.minecraft.core.particles.ParticleTypes.ENCHANT : net.minecraft.core.particles.ParticleTypes.END_ROD,
                        center.x, center.y + .9, center.z, 12, .35, .45, .35, .02);
                level.playSound(null, net.minecraft.core.BlockPos.containing(center), net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP,
                        net.minecraft.sounds.SoundSource.PLAYERS, .45f, marked[0] && !other[0] ? 1.5f : .8f);
                player.getPersistentData().putLong("aicraftParticlesUntil",level.getGameTime()+5);
                }
                // Throttle text independently from the ability cooldown (timer blocks can fire often).
                long now = level.getGameTime();
                if (player.getPersistentData().getLong("aicraftFeedbackUntil") <= now) {
                    player.displayClientMessage(net.minecraft.network.chat.Component.literal(marked[0] && !other[0] ? "Метка наложена" : "Механика сработала"), true);
                    player.getPersistentData().putLong("aicraftFeedbackUntil", now + 10);
                }
            }
            return any[0];
        } finally {
            if (tagged) victim.removeTag("aicraft_victim");
        }
    }
}
