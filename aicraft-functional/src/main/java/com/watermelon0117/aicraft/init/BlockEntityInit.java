package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.capabilities.Capabilities;
import net.neoforged.neoforge.capabilities.RegisterCapabilitiesEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

@EventBusSubscriber(modid = AICraftingTable.MODID)
public class BlockEntityInit {
    public static final DeferredRegister<BlockEntityType<?>> BLOCK_ENTITIES =
            DeferredRegister.create(BuiltInRegistries.BLOCK_ENTITY_TYPE, AICraftingTable.MODID);

    public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<AICraftingTableBlockEntity>> AI_CRAFTING_TABLE_BE =
            BLOCK_ENTITIES.register("ai_crafting_table", () -> BlockEntityType.Builder
                    .of(AICraftingTableBlockEntity::new, BlockInit.AI_CRAFTING_TABLE.get(),BlockInit.DECONSTRUCTOR.get(),BlockInit.ENGINEERING_TABLE.get())
                    .build(null));

    @SubscribeEvent
    public static void registerCapabilities(RegisterCapabilitiesEvent event) {
        event.registerBlockEntity(
                Capabilities.ItemHandler.BLOCK,
                AI_CRAFTING_TABLE_BE.get(),
                // Automation may manipulate only the nine recipe-input slots.
                // The generated output must be taken through the menu so input
                // consumption and the one-shot authorization cannot be bypassed.
                (blockEntity, side) -> blockEntity.getAutomationInventory()
        );
    }
public static final DeferredHolder<BlockEntityType<?>, BlockEntityType<com.watermelon0117.aicraft.generated.GeneratedBlockEntity>> GENERATED_BE = BLOCK_ENTITIES.register("generated_block", () -> BlockEntityType.Builder.of(com.watermelon0117.aicraft.generated.GeneratedBlockEntity::new, BlockInit.GENERATED_BLOCK.get()).build(null));
}
