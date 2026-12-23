package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.items.MainFoodItem;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.Item;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class ItemInit {
    public static final DeferredRegister<Item> ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, AICraftingTable.MODID);

    public static final DeferredHolder<Item, MainItem> MAIN_ITEM =
            ITEMS.register("meta_item", () -> new MainItem(new Item.Properties()));
    public static final DeferredHolder<Item, Item> APPLE_JUICE = ITEMS.register("apple_juice", () ->
        new Item(new Item.Properties().stacksTo(16).food(new net.minecraft.world.food.FoodProperties.Builder()
            .nutrition(6).saturationModifier(0.6F).usingConvertsTo(net.minecraft.world.item.Items.GLASS_BOTTLE).build())) {
            @Override public net.minecraft.world.item.UseAnim getUseAnimation(net.minecraft.world.item.ItemStack stack) {
                return net.minecraft.world.item.UseAnim.DRINK;
            }
        });
    public static final DeferredHolder<Item, MainFoodItem> MAIN_FOOD_ITEM =
            ITEMS.register("meta_food_item", () -> new MainFoodItem(new Item.Properties()));
/*PROGRAM INSERT POINT*/
}
