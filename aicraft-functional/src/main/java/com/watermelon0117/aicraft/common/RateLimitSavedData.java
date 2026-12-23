package com.watermelon0117.aicraft.common;

import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Persistent, per-world rate-limit state for AI Crafting Table requests.
 *
 * <p>All public operations must run on the Minecraft server thread. The data is
 * stored in the overworld data storage so every dimension in one save shares
 * the same limits, while different saves remain independent.</p>
 */
public final class RateLimitSavedData extends SavedData {
    private static final String FILE_ID = "aicraft_rate_limits";
    private static final String LAST_OBSERVED_TIME_TAG = "LastObservedTime";
    private static final String PLAYERS_TAG = "Players";
    private static final String PLAYER_ID_TAG = "PlayerId";
    private static final String IDEA_REQUESTS_TAG = "IdeaRequests";
    private static final String CRAFTS_TAG = "Crafts";

    private final Map<UUID, PlayerLimits> players = new HashMap<>();
    private long lastObservedTime;

    /**
     * Attempts to spend one idea-generation request from the player's shared
     * quota. A request is spent immediately, including one which later fails.
     */
    public static ConsumeResult tryConsumeIdea(MinecraftServer server, UUID playerId,
                                                int limit, long cooldownMillis) {
        return getOnServerThread(server).tryConsume(playerId, limit, cooldownMillis, LimitType.IDEA);
    }

    /**
     * Attempts to spend one completed AI-item craft from the player's quota.
     * The quota is shared by every AI-generated item belonging to that player.
     */
    public static ConsumeResult tryConsumeCraft(MinecraftServer server, UUID playerId,
                                                 int limit, long cooldownMillis) {
        return getOnServerThread(server).evaluate(playerId, limit, cooldownMillis, LimitType.CRAFT, true);
    }

    /**
     * Checks the player's shared AI-item craft quota without spending a use.
     * The caller must still use {@link #tryConsumeCraft} when the craft is
     * actually completed, because this method does not reserve capacity.
     */
    public static ConsumeResult checkCraft(MinecraftServer server, UUID playerId,
                                            int limit, long cooldownMillis) {
        return getOnServerThread(server).evaluate(playerId, limit, cooldownMillis, LimitType.CRAFT, false);
    }

    private static RateLimitSavedData getOnServerThread(MinecraftServer server) {
        if (server == null) {
            throw new IllegalArgumentException("server must not be null");
        }
        if (!server.isSameThread()) {
            throw new IllegalStateException("Rate limits must be accessed on the Minecraft server thread");
        }
        return server.overworld().getDataStorage().computeIfAbsent(
                new SavedData.Factory<>(RateLimitSavedData::new, RateLimitSavedData::load),
                FILE_ID);
    }

    private ConsumeResult tryConsume(UUID playerId, int limit, long cooldownMillis, LimitType type) {
        return evaluate(playerId, limit, cooldownMillis, type, true);
    }

    private ConsumeResult evaluate(UUID playerId, int limit, long cooldownMillis,
                                   LimitType type, boolean consume) {
        if (playerId == null) {
            throw new IllegalArgumentException("playerId must not be null");
        }
        if (limit < 0) {
            return new ConsumeResult(true, Integer.MAX_VALUE, 0L);
        }
        if (limit == 0) {
            return new ConsumeResult(false, 0, 0L);
        }
        if (cooldownMillis <= 0L) {
            throw new IllegalArgumentException("cooldownMillis must be greater than zero");
        }

        long systemTime = System.currentTimeMillis();
        long now = Math.max(systemTime, lastObservedTime);
        if (now != lastObservedTime) {
            lastObservedTime = now;
            setDirty();
        }

        PlayerLimits playerLimits = players.get(playerId);
        ArrayDeque<Long> timestamps = playerLimits == null
                ? new ArrayDeque<>()
                : type == LimitType.IDEA ? playerLimits.ideaRequests : playerLimits.crafts;
        long cutoff = subtractSaturated(now, cooldownMillis);
        boolean pruned = false;
        while (!timestamps.isEmpty() && timestamps.peekFirst() <= cutoff) {
            timestamps.removeFirst();
            pruned = true;
        }
        if (pruned) {
            if (playerLimits.ideaRequests.isEmpty() && playerLimits.crafts.isEmpty()) {
                players.remove(playerId);
                playerLimits = null;
            }
            setDirty();
        }

        if (timestamps.size() < limit) {
            if (consume) {
                if (playerLimits == null) {
                    playerLimits = new PlayerLimits();
                    players.put(playerId, playerLimits);
                    timestamps = type == LimitType.IDEA
                            ? playerLimits.ideaRequests
                            : playerLimits.crafts;
                }
                timestamps.addLast(now);
                setDirty();
            }
            return new ConsumeResult(true, limit - timestamps.size(), 0L);
        }

        long retryAt = addSaturated(timestampOpeningNextSlot(timestamps, limit), cooldownMillis);
        long retryAfter = Math.max(1L, subtractSaturated(retryAt, now));
        return new ConsumeResult(false, 0, retryAfter);
    }

    private static long timestampOpeningNextSlot(ArrayDeque<Long> timestamps, int limit) {
        int targetIndex = timestamps.size() - limit;
        int index = 0;
        for (long timestamp : timestamps) {
            if (index++ == targetIndex) {
                return timestamp;
            }
        }
        throw new IllegalStateException("Unable to determine the next rate-limit slot");
    }

    @Override
    public CompoundTag save(CompoundTag tag, HolderLookup.Provider registries) {
        tag.putLong(LAST_OBSERVED_TIME_TAG, lastObservedTime);
        ListTag playerList = new ListTag();
        players.forEach((playerId, limits) -> {
            CompoundTag playerTag = new CompoundTag();
            playerTag.putUUID(PLAYER_ID_TAG, playerId);
            playerTag.putLongArray(IDEA_REQUESTS_TAG, toLongArray(limits.ideaRequests));
            playerTag.putLongArray(CRAFTS_TAG, toLongArray(limits.crafts));
            playerList.add(playerTag);
        });
        tag.put(PLAYERS_TAG, playerList);
        return tag;
    }

    private static RateLimitSavedData load(CompoundTag tag, HolderLookup.Provider registries) {
        RateLimitSavedData data = new RateLimitSavedData();
        data.lastObservedTime = Math.max(0L, tag.getLong(LAST_OBSERVED_TIME_TAG));

        ListTag playerList = tag.getList(PLAYERS_TAG, Tag.TAG_COMPOUND);
        for (Tag entry : playerList) {
            CompoundTag playerTag = (CompoundTag) entry;
            if (!playerTag.hasUUID(PLAYER_ID_TAG)) {
                continue;
            }

            UUID playerId = playerTag.getUUID(PLAYER_ID_TAG);
            PlayerLimits limits = new PlayerLimits();
            loadQueue(playerTag.getLongArray(IDEA_REQUESTS_TAG), limits.ideaRequests);
            loadQueue(playerTag.getLongArray(CRAFTS_TAG), limits.crafts);
            if (!limits.ideaRequests.isEmpty() || !limits.crafts.isEmpty()) {
                data.players.put(playerId, limits);
                data.lastObservedTime = Math.max(data.lastObservedTime,
                        Math.max(lastOrZero(limits.ideaRequests), lastOrZero(limits.crafts)));
            }
        }
        return data;
    }

    private static void loadQueue(long[] stored, ArrayDeque<Long> destination) {
        List<Long> valid = new ArrayList<>(stored.length);
        for (long timestamp : stored) {
            if (timestamp >= 0L) {
                valid.add(timestamp);
            }
        }
        valid.sort(Comparator.naturalOrder());
        destination.addAll(valid);
    }

    private static long[] toLongArray(ArrayDeque<Long> timestamps) {
        long[] result = new long[timestamps.size()];
        int index = 0;
        for (long timestamp : timestamps) {
            result[index++] = timestamp;
        }
        return result;
    }

    private static long lastOrZero(ArrayDeque<Long> timestamps) {
        Long value = timestamps.peekLast();
        return value == null ? 0L : value;
    }

    private static long addSaturated(long left, long right) {
        if (right > 0L && left > Long.MAX_VALUE - right) {
            return Long.MAX_VALUE;
        }
        return left + right;
    }

    private static long subtractSaturated(long left, long right) {
        if (right > 0L && left < Long.MIN_VALUE + right) {
            return Long.MIN_VALUE;
        }
        return left - right;
    }

    private enum LimitType {
        IDEA,
        CRAFT
    }

    /**
     * @param allowed whether one use was consumed
     * @param remaining uses still available in the current rolling window
     * @param retryAfterMillis delay until the next use becomes available; zero
     *                         when allowed
     */
    public record ConsumeResult(boolean allowed, int remaining, long retryAfterMillis) {
    }

    private static final class PlayerLimits {
        private final ArrayDeque<Long> ideaRequests = new ArrayDeque<>();
        private final ArrayDeque<Long> crafts = new ArrayDeque<>();
    }
}
