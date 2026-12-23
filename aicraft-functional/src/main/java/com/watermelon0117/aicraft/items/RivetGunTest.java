package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.Blocks;

@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class RivetGunTest {
    @GameTest(template="empty", manualOnly=true)
    public static void verify_rivet(GameTestHelper h) {
        net.minecraft.gametest.framework.GlobalTestReporter.replaceWith(
            new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_rivet"));
        var player = NativeTestSupport.player(h, new BlockPos(2, 2, 2));
        var gun = NativeTestSupport.item("");
        var root = gun.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("name", "Залповый заклёпочный пистолет");
        gun.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        player.setItemInHand(InteractionHand.MAIN_HAND, gun);
        player.setYRot(0); player.setXRot(0);
        var target = h.spawn(EntityType.IRON_GOLEM, new BlockPos(2, 2, 7));
        target.setNoAi(true);
        float health = target.getHealth();
        gun.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(target.getHealth() == health, "No ammunition must not deal damage");
        player.getInventory().setItem(1, new ItemStack(Items.IRON_NUGGET, 2));
        gun.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(player.getInventory().getItem(1).getCount() == 2, "Partial ammo must not be consumed");
        player.getInventory().setItem(2, new ItemStack(Items.IRON_NUGGET, 4));
        gun.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(target.getHealth() < health, "Real item use must hit target");
        h.assertTrue(target.hasEffect(MobEffects.MOVEMENT_SLOWDOWN), "Hit must slow target");
        h.assertTrue(player.getInventory().getItem(1).isEmpty() && player.getInventory().getItem(2).getCount() == 3, "Ammo must be taken across slots");
        gun.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
        h.assertTrue(player.getInventory().getItem(2).getCount() == 3, "Cooldown must reject repeated use");
        h.runAfterDelay(31, () -> {
            for (int x=0; x<=4; x++) for (int y=1; y<=5; y++) h.setBlock(new BlockPos(x,y,5), Blocks.STONE);
            float before = target.getHealth();
            gun.use(h.getLevel(), player, InteractionHand.MAIN_HAND);
            h.assertTrue(target.getHealth() == before, "Stone wall must block all shots");
            h.assertTrue(player.getInventory().getItem(2).isEmpty(), "Cooldown expiry must allow next volley");
            h.succeed();
        });
    }
}

