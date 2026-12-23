package com.watermelon0117.aicraft.common;

import net.neoforged.neoforge.common.ModConfigSpec;

public class AICraftingTableCommonConfigs {
    public static boolean useOpenAI;
    public static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();
    public static final ModConfigSpec SPEC;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_TEXT_MODEL;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_IMAGE_MODEL;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_KEY_FILE;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_API_BASE;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_IMAGE_API_BASE;
    public static final ModConfigSpec.ConfigValue<String> OPENAI_IMAGE_KEY_FILE;
    public static final ModConfigSpec.ConfigValue<String> ABILITY_OLLAMA_URL;
    public static final ModConfigSpec.ConfigValue<String> ABILITY_OLLAMA_MODEL;
    static {
        BUILDER.push("Configs for AICraftingTable");
        OPENAI_KEY_FILE=BUILDER.comment("Server-only secret file containing an OpenAI API key. Only the default OpenAI endpoint also accepts OPENAI_API_KEY. Never distribute a key to clients.").define("OpenAI Key File", "");
        OPENAI_TEXT_MODEL=BUILDER.define("OpenAI Text Model", "gpt-6.2-sol");
        OPENAI_IMAGE_MODEL=BUILDER.define("OpenAI Image Model", "gpt-image-2.5-sunburst");
        OPENAI_API_BASE=BUILDER.comment("OpenAI-compatible base URL for text generation, for example https://api.openai.com/v1 or https://api.z.ai/api/coding/paas/v4 for GLM.").define("OpenAI API Base", "https://api.openai.com/v1");
        OPENAI_IMAGE_API_BASE=BUILDER.comment("OpenAI-compatible base URL for image generation; can differ from the text base, for example https://api.z.ai/api/paas/v4 with model glm-image.").define("OpenAI Image API Base", "https://api.openai.com/v1");
        OPENAI_IMAGE_KEY_FILE=BUILDER.comment("Server-only secret file with an API key for the image endpoint; empty reuses the main key only if the URLs match. Never distribute a key to clients.").define("OpenAI Image Key File", "");
        ABILITY_OLLAMA_URL=BUILDER.comment("When no OpenAI key is configured, use this Ollama endpoint to design executable abilities, geometry and stateful mechanics. Empty disables AI planning but keeps material inheritance.")
                .define("Ability Ollama URL", "");
        ABILITY_OLLAMA_MODEL=BUILDER.define("Ability Ollama Model", "qwen3.5:9b-q4_K_M");
        BUILDER.pop();
        SPEC=BUILDER.build();
    }
}
