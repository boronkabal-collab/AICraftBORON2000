package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import com.watermelon0117.aicraft.menu.MyCraftingMenu;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.inventory.MenuType;
import net.neoforged.neoforge.common.extensions.IMenuTypeExtension;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

public class MenuInit {
    public static final DeferredRegister<MenuType<?>> MENU_TYPES =
            DeferredRegister.create(BuiltInRegistries.MENU, AICraftingTable.MODID);

    public static final DeferredHolder<MenuType<?>, MenuType<AICraftingTableMenu>> MAIN_MENU =
            MENU_TYPES.register("ai_crafting_table_menu", () -> IMenuTypeExtension.create(AICraftingTableMenu::new));
    public static final DeferredHolder<MenuType<?>, MenuType<MyCraftingMenu>> MY_CRAFTING_MENU =
            MENU_TYPES.register("my_crafting_menu", () -> IMenuTypeExtension.create(MyCraftingMenu::new));
}
