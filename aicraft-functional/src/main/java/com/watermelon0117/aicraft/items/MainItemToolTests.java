package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.gpt.GeneratedItem;
import com.watermelon0117.aicraft.gpt.opanai.ItemResult;
import com.watermelon0117.aicraft.init.ItemInit;
import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import io.netty.buffer.Unpooled;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Tiers;
import net.minecraft.world.item.component.Tool;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import net.neoforged.neoforge.network.connection.ConnectionType;

@GameTestHolder("aicraft")
@PrefixGameTestTemplate(false)
public final class MainItemToolTests {
    @GameTest(template = "empty", manualOnly = true)
    public static void verify_mainitemtool(GameTestHelper h) {
        var kit = new ItemStack(ItemInit.MAIN_ITEM.get());
        int durability = 4 * Tiers.STONE.getUses();
        float speed = Tiers.STONE.getSpeed();
        kit.set(DataComponents.MAX_STACK_SIZE, 1);
        kit.set(DataComponents.MAX_DAMAGE, durability);
        kit.set(DataComponents.DAMAGE, 0);
        // A nonstandard damagePerBlock exposes accidental double application of the vanilla path.
        kit.set(DataComponents.TOOL, new Tool(List.of(
                Tool.Rule.deniesDrops(BlockTags.INCORRECT_FOR_STONE_TOOL),
                Tool.Rule.minesAndDrops(BlockTags.MINEABLE_WITH_PICKAXE, speed),
                Tool.Rule.minesAndDrops(BlockTags.MINEABLE_WITH_SHOVEL, speed),
                Tool.Rule.minesAndDrops(BlockTags.MINEABLE_WITH_AXE, speed)), 1.0F, 2));

        // The same getters serve client prediction; a decoded stack needs no active module or legacy flags.
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), h.getLevel().registryAccess(), ConnectionType.NEOFORGE);
        ItemStack synced;
        try {
            ItemStack.STREAM_CODEC.encode(buffer, kit);
            synced = ItemStack.STREAM_CODEC.decode(buffer);
        } finally {
            buffer.release();
        }
        h.assertTrue(synced.getMaxDamage() == 524 && synced.getMaxStackSize() == 1 && synced.isDamageableItem(),
                "Synchronized components must define size and maximum damage");
        var blocks = List.of(Blocks.STONE, Blocks.DIRT, Blocks.OAK_LOG);
        for (var block : blocks) {
            var state = block.defaultBlockState();
            h.assertTrue(synced.isCorrectToolForDrops(state) && synced.getDestroySpeed(state) == speed,
                    "Component tool must harvest stone, dirt and wood with stone speed");
        }
        h.assertTrue(!synced.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState()),
                "Stone-tier mining must not permit diamond drops");
        h.assertTrue(synced.getDestroySpeed(Blocks.WHITE_WOOL.defaultBlockState()) == 1.0F,
                "Nonmatching blocks must use the component's default speed");

        var player = NativeTestSupport.player(h, new BlockPos(2, 2, 2));
        player.setItemInHand(InteractionHand.MAIN_HAND, synced);
        var pos = h.absolutePos(new BlockPos(2, 1, 2));
        for (int i = 0; i < blocks.size(); i++) {
            synced.mineBlock(h.getLevel(), blocks.get(i).defaultBlockState(), pos, player);
            h.assertTrue(synced.getDamageValue() == i + 1, "Base mining must spend exactly one point per nonzero-hardness block");
        }
        synced.mineBlock(h.getLevel(), Blocks.AIR.defaultBlockState(), pos, player);
        h.assertTrue(synced.getDamageValue() == blocks.size(), "Zero-hardness blocks must not apply wear");
        synced.setDamageValue(durability - 1);
        synced.mineBlock(h.getLevel(), Blocks.STONE.defaultBlockState(), pos, player);
        h.assertTrue(synced.isEmpty(), "The tool must break at its component durability limit");

        var result = new ItemResult();
        result.is_suitable_for_breaking_stone = true;
        result.tier = "stone";
        var legacy = GeneratedItem.makeItem(result, "legacy-test-pick", "Legacy pickaxe");
        h.assertTrue(!legacy.has(DataComponents.TOOL) && legacy.getMaxStackSize() == 1 && legacy.getMaxDamage() == 131
                        && legacy.getDestroySpeed(Blocks.STONE.defaultBlockState()) == speed
                        && legacy.isCorrectToolForDrops(Blocks.STONE.defaultBlockState())
                        && !legacy.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState()),
                "A legacy pickaxe without TOOL must retain the existing flag-and-tier behavior");
        h.succeed();
    }
}
