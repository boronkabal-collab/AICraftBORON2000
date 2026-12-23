package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.crafting.RecipeSerializer;
import net.neoforged.neoforge.registries.DeferredRegister;

public class RecipeInit {
    public static final DeferredRegister<RecipeSerializer<?>> RECIPE_SERIALIZERS =
            DeferredRegister.create(BuiltInRegistries.RECIPE_SERIALIZER, AICraftingTable.MODID);

    public static final java.util.function.Supplier<net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<com.watermelon0117.aicraft.common.SavedCraftingRecipe>> SAVED_CRAFT =
        RECIPE_SERIALIZERS.register("saved_craft",()->new net.minecraft.world.item.crafting.SimpleCraftingRecipeSerializer<>(com.watermelon0117.aicraft.common.SavedCraftingRecipe::new));
}
