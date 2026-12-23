package com.watermelon0117.aicraft;

import com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs;
import com.watermelon0117.aicraft.config.AICraftingTableServerConfigs;
import com.watermelon0117.aicraft.init.*;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.ModContainer;


@Mod(AICraftingTable.MODID)
public class AICraftingTable {
    public static final String MODID="aicraft";

    public AICraftingTable(IEventBus bus, ModContainer container){
        BlockInit.BLOCKS.register(bus);
        BlockInit.BLOCK_ITEMS.register(bus);
        ItemInit.ITEMS.register(bus);
        SoundInit.SOUNDS.register(bus);
        EntityInit.ENTITIES.register(bus);
        BlockEntityInit.BLOCK_ENTITIES.register(bus);
        RecipeInit.RECIPE_SERIALIZERS.register(bus);
        FluidInit.FLUID_TYPES.register(bus);
        FluidInit.FLUIDS.register(bus);
        MenuInit.MENU_TYPES.register(bus);
        ParticleInit.PARTICLE_TYPES.register(bus);
        ArgumentInit.ARGUMENTS.register(bus);
        CreativeModeTabInit.CREATIVE_MODE_TABS.register(bus);
        container.registerConfig(ModConfig.Type.COMMON, AICraftingTableCommonConfigs.SPEC);
        container.registerConfig(ModConfig.Type.SERVER, AICraftingTableServerConfigs.SPEC, "aicraft-server.toml");
    }
}
