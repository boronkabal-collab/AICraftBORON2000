package com.watermelon0117.aicraft.gpt.delegate;

import com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.gpt.GenerationContext;
import com.watermelon0117.aicraft.gpt.ItemIdeas;

import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public class IdeaGenerator {
    public CompletableFuture<ItemIdeas> generate(ItemStackArray recipe, String lang, String user) {
        return generate(recipe,lang,user,"alchemy");
    }
    public CompletableFuture<ItemIdeas> generate(ItemStackArray recipe,String lang,String user,String mode) {
        return generate(recipe, lang, user, mode, null);
    }
    public CompletableFuture<ItemIdeas> generateForPlayer(ItemStackArray recipe, String lang, UUID player, String mode) {
        return generate(recipe, lang, player.toString(), mode, new GenerationContext(player, mode));
    }
    private CompletableFuture<ItemIdeas> generate(ItemStackArray recipe, String lang, String user, String mode,
                                                   GenerationContext context) {
        String fingerprint = com.watermelon0117.aicraft.abilities.RecipeIdentity.fingerprint(recipe,
                net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer().registryAccess())+"_"+mode;
        CompletableFuture<ItemIdeas> result;
        if (AICraftingTableCommonConfigs.useOpenAI)
            result = com.watermelon0117.aicraft.abilities.AbilityPlanner.ideas(recipe, lang, mode, context);
        else
            result = CompletableFuture.failedFuture(new IllegalStateException("Item generation is not configured on this server."));
        return result.thenApply(ideas -> com.watermelon0117.aicraft.abilities.RecipeIdentity.scope(ideas, fingerprint));
    }
}
