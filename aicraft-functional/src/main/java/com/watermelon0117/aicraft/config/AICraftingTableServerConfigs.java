package com.watermelon0117.aicraft.config;

import net.neoforged.neoforge.common.ModConfigSpec;

/**
 * Server-authoritative rate-limit settings shared by dedicated and integrated servers.
 */
public final class AICraftingTableServerConfigs {
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.IntValue IDEA_REQUESTS_PER_COOLDOWN;
    public static final ModConfigSpec.IntValue CRAFTS_PER_COOLDOWN;
    public static final ModConfigSpec.ConfigValue<String> COOLDOWN;

    static {
        ModConfigSpec.Builder builder = new ModConfigSpec.Builder();

        IDEA_REQUESTS_PER_COOLDOWN = builder
                .comment("Maximum accepted AI idea-generation requests per player during one cooldown window.",
                        "An accepted request is counted even if the AI service later returns an error.")
                .defineInRange("ideaRequestsPerCooldown", 50, 1, Integer.MAX_VALUE);

        CRAFTS_PER_COOLDOWN = builder
                .comment("Maximum AI-item crafts per player during one cooldown window.",
                        "This quota is shared by all AI-generated items crafted by that player.",
                        "Use -1 for unlimited crafts; 0 blocks crafting.")
                .defineInRange("craftsPerCooldown", -1, -1, Integer.MAX_VALUE);

        COOLDOWN = builder
                .comment("Cooldown window. Use a positive integer followed by s, m, h, or d, for example 30m or 24h.")
                .define("cooldown", "24h", CooldownDuration::isValid);

        SPEC = builder.build();
    }

    private AICraftingTableServerConfigs() {
    }

    public static long cooldownMillis() {
        return CooldownDuration.parseMillis(COOLDOWN.get());
    }
}
