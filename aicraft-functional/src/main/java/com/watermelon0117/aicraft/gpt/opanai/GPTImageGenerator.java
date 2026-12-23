package com.watermelon0117.aicraft.gpt.opanai;

import com.watermelon0117.aicraft.gpt.GenerationContext;
import java.util.concurrent.CompletableFuture;

public class GPTImageGenerator {
    OpenAIImageClient imgClient = new OpenAIImageClient();
    public CompletableFuture<String> generateSurfaces(String name, String design) {
        String prompt = "Minecraft pixel-art block texture atlas, exactly 3 columns and 2 rows of equal square tiles, filling the whole image edge-to-edge. No gaps, labels, letters, borders, perspective or inventory icons. "
            + "Top row left-to-right: WOOD surface, STONE surface, METAL surface. Bottom row left-to-right: GLASS surface (transparent center), OBSIDIAN surface, DECORATIVE front illustration. "
            + "Each tile is a flat material surface, never a picture of the entire block. Adapt colors and ornament to this block and its ingredients. The decorative tile shows only its food or emblem. Crisp vanilla Minecraft pixel-art style. Block: " + name + ". Authoritative geometry and behavior: " + design;
        return imgClient.generateAsync(prompt, "1536x1024", "transparent", "auto", "medium");
    }
    public CompletableFuture<String> generateItem(String name, String desc) {
        return generateItem(name, desc, null);
    }
    public CompletableFuture<String> generateItem(String name, String desc, GenerationContext context) {
        // PNG with real alpha avoids asking the model to paint a checkerboard backdrop.
        String prompt = "A 16x16 iconic 2D pixel art of a Minecraft " + name + " item, transparent background, centered readable silhouette. No text. " + desc + " In 16x16 Minecraft style.";
        return imgClient.generateAsync(prompt, "1024x1024", "transparent", "low", "low", com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs.OPENAI_IMAGE_MODEL.get(), "png", context);
    }
}
