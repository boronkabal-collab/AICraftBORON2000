package com.watermelon0117.aicraft.abilities;

import com.google.gson.*;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.gpt.ItemIdeas;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.NbtOps;
import java.nio.charset.StandardCharsets;
import java.security.*;
import java.util.*;

/** Identity includes real ingredient components; a shared name cannot reuse another recipe's powers. */
public final class RecipeIdentity {
    private static JsonElement sorted(JsonElement value) {
        if (value.isJsonObject()) {
            JsonObject result = new JsonObject();
            value.getAsJsonObject().keySet().stream().sorted().forEach(key -> result.add(key, sorted(value.getAsJsonObject().get(key))));
            return result;
        }
        if (value.isJsonArray()) {
            JsonArray result = new JsonArray(); value.getAsJsonArray().forEach(entry -> result.add(sorted(entry))); return result;
        }
        return value;
    }
    public static String fingerprint(ItemStackArray recipe, HolderLookup.Provider registry) {
        JsonArray grid = new JsonArray();
        for (var stack : recipe.items) {
            var factual=stack.copyWithCount(1);
            factual.remove(net.minecraft.core.component.DataComponents.CUSTOM_NAME);
            factual.remove(net.minecraft.core.component.DataComponents.LORE);
            grid.add(sorted(NbtOps.INSTANCE.convertTo(com.mojang.serialization.JsonOps.INSTANCE,
                stack.isEmpty() ? new net.minecraft.nbt.CompoundTag() : factual.saveOptional(registry))));
        }
        grid.add("research-grid3-v4");
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(grid.toString().getBytes(StandardCharsets.UTF_8))).substring(0, 16);
        } catch (NoSuchAlgorithmException impossible) { throw new IllegalStateException(impossible); }
    }
    public static ItemIdeas scope(ItemIdeas ideas, String fingerprint) {
        for (int i = 0; i < 3; i++) {
            String concept = ideas.id[i];
            if (concept == null || concept.isBlank()) throw new IllegalStateException("Empty generated item identifier");
            concept = concept.replaceAll("[^A-Za-z0-9 _-]", "_");
            ideas.id[i] = concept.substring(0, Math.min(100, concept.length())) + "__" + fingerprint;
            if (ideas.concepts[i] != null && !ideas.concepts[i].isBlank())
                ItemConcepts.remember(ideas.id[i], ideas.concepts[i]);
        }
        return ideas;
    }
}
