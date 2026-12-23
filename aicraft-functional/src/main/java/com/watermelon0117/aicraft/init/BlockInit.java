package com.watermelon0117.aicraft.init;

import com.watermelon0117.aicraft.blocks.AICraftingTableBlock;
import com.watermelon0117.aicraft.AICraftingTable;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.SoundType;
import net.minecraft.world.level.block.state.BlockBehaviour;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;


public class BlockInit {
    private static final ResourceLocation VANILLA_CRAFTING_TABLE_ID =
            ResourceLocation.withDefaultNamespace("crafting_table");

    public static final DeferredRegister<Block> BLOCKS =
            DeferredRegister.create(BuiltInRegistries.BLOCK, AICraftingTable.MODID);
    public static final DeferredRegister<Item> BLOCK_ITEMS =
            DeferredRegister.create(BuiltInRegistries.ITEM, AICraftingTable.MODID);

    public static final DeferredHolder<Block, AICraftingTableBlock> AI_CRAFTING_TABLE = BLOCKS.register("ai_crafting_table",
            () -> new AICraftingTableBlock(BlockBehaviour.Properties.of()
                    .strength(1f).explosionResistance(1f).sound(SoundType.WOOD)));
    public static final DeferredHolder<Item, BlockItem> AI_CRAFTING_TABLE_BLOCK_ITEM = BLOCK_ITEMS.register("ai_crafting_table",
            () -> new BlockItem(AI_CRAFTING_TABLE.get(), new Item.Properties()));

    public static final DeferredHolder<Block,AICraftingTableBlock> DECONSTRUCTOR=BLOCKS.register("deconstructor",()->new AICraftingTableBlock(BlockBehaviour.Properties.of().strength(2f).sound(SoundType.STONE)));
    public static final DeferredHolder<Item,BlockItem> DECONSTRUCTOR_ITEM=BLOCK_ITEMS.register("deconstructor",()->new BlockItem(DECONSTRUCTOR.get(),new Item.Properties()));
    public static final DeferredHolder<Block,AICraftingTableBlock> ENGINEERING_TABLE=BLOCKS.register("engineering_table",()->new AICraftingTableBlock(BlockBehaviour.Properties.of().strength(2f).sound(SoundType.WOOD)));
    public static final DeferredHolder<Item,BlockItem> ENGINEERING_TABLE_ITEM=BLOCK_ITEMS.register("engineering_table",()->new BlockItem(ENGINEERING_TABLE.get(),new Item.Properties()));

    // Keep the original public handles without trying to replace entries in the minecraft namespace.
    public static final Supplier<Block> MY_CRAFTING_TABLE =
            () -> BuiltInRegistries.BLOCK.get(VANILLA_CRAFTING_TABLE_ID);
    public static final Supplier<Item> MY_CRAFTING_TABLE_BLOCK_ITEM =
            () -> BuiltInRegistries.ITEM.get(VANILLA_CRAFTING_TABLE_ID);

public static final DeferredHolder<Block, com.watermelon0117.aicraft.generated.GeneratedBlock> GENERATED_BLOCK = BLOCKS.register("generated_block", () -> new com.watermelon0117.aicraft.generated.GeneratedBlock(BlockBehaviour.Properties.of().strength(2f).noOcclusion().dynamicShape()));
}
