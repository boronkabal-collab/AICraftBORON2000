package com.watermelon0117.aicraft.gpt.delegate;

import com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.gpt.GeneratedItem;
import com.watermelon0117.aicraft.gpt.GenerationContext;
import com.watermelon0117.aicraft.gpt.opanai.GPTItemGenerator;
import com.watermelon0117.aicraft.gpt.opanai.ItemResult;
import java.util.Base64;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

/** New crafts contain only identity and visual assets. No gameplay generation. */
public class ItemGenerator {
    public CompletableFuture<GeneratedItem> generate(String id,String name,ItemStackArray recipe,String user) {
        return generate(id, name, recipe, user, null);
    }
    public CompletableFuture<GeneratedItem> generateForPlayer(String id, String name, ItemStackArray recipe, UUID player, String mode) {
        return generate(id, name, recipe, player.toString(), new GenerationContext(player, mode));
    }
    private CompletableFuture<GeneratedItem> generate(String id, String name, ItemStackArray recipe, String user,
                                                        GenerationContext context) {
        if(AICraftingTableCommonConfigs.useOpenAI)
            return com.watermelon0117.aicraft.abilities.CosmeticModel.plan(name,
                com.watermelon0117.aicraft.abilities.ItemConcepts.get(id)).thenCompose(model ->
                new GPTItemGenerator().generateVisualOnly(name,recipe,model.icon,context).thenApply(texture -> {
                    var item=GeneratedItem.fromJson(new ItemResult(),id,name,Base64.getDecoder().decode(texture));
                    model.apply(item.itemStack());
                    String research=com.watermelon0117.aicraft.abilities.ItemConcepts.get(id);
                    if(!research.isBlank()) {
                        var root=item.itemStack().getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                            net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
                        root.getCompound("aicraft").putString("craftResearch",research);
                        item.itemStack().set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,
                            net.minecraft.world.item.component.CustomData.of(root));
                    }
                    return item;
                }));
        return CompletableFuture.failedFuture(new IllegalStateException("Item generation is not configured on this server."));
    }
}
