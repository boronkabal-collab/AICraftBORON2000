package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.living.LivingEvent;

@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class JetBootsTest {
    @GameTest(template="empty", manualOnly=true, timeoutTicks=120)
    public static void verify_jetboots(GameTestHelper h) {
        net.minecraft.gametest.framework.GlobalTestReporter.replaceWith(
            new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_jetboots"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var boots=NativeTestSupport.item("");
        var root=boots.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("name","Ракетные ботинки");
        root.getCompound("aicraft").putString("id","Rocket Boots__e275538b8bfff27e");
        boots.set(DataComponents.CUSTOM_DATA,CustomData.of(root));
        h.assertTrue(JetBoots.matches(boots),"Actual saved Rocket Boots identity must match");
        var alias=boots.copy();
        var aliasRoot=root.copy();
        aliasRoot.getCompound("aicraft").putString("id","unrelated-fixture");
        alias.set(DataComponents.CUSTOM_DATA,CustomData.of(aliasRoot));
        h.assertTrue(JetBoots.matches(alias),"Actual Russian name must match independently of ID");
        aliasRoot.getCompound("aicraft").putString("name","Обычные ботинки");
        alias.set(DataComponents.CUSTOM_DATA,CustomData.of(aliasRoot));
        h.assertTrue(!JetBoots.matches(alias),"Unrelated footwear must remain unchanged");
        p.setItemInHand(InteractionHand.MAIN_HAND,boots);
        p.setItemSlot(EquipmentSlot.FEET,new ItemStack(Items.IRON_BOOTS));
        boots.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getItemBySlot(EquipmentSlot.FEET).is(Items.IRON_BOOTS)&&!boots.isEmpty(),"Occupied footwear must be preserved");
        p.setItemSlot(EquipmentSlot.FEET,ItemStack.EMPTY);
        boots.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(JetBoots.matches(p.getItemBySlot(EquipmentSlot.FEET))&&boots.isEmpty(),"Use must equip exactly one pair");
        h.assertTrue(p.getEquipmentSlotForItem(p.getItemBySlot(EquipmentSlot.FEET))==EquipmentSlot.FEET,"Inventory must recognize footwear");
        p.setShiftKeyDown(true);
        NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
        h.assertTrue(!p.hasEffect(MobEffects.SLOW_FALLING),"No fuel must not activate");
        p.getInventory().setItem(1,new ItemStack(Items.GUNPOWDER,3));
        p.setShiftKeyDown(false);
        NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
        h.assertTrue(p.getInventory().getItem(1).getCount()==3,"Normal jump must not consume fuel");
        p.setShiftKeyDown(true);
        NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
        h.assertTrue(p.getDeltaMovement().y>1 && p.hasEffect(MobEffects.SLOW_FALLING),"Boost must supply lift and slow falling");
        h.assertTrue(p.getInventory().getItem(1).getCount()==2,"Boost consumes one gunpowder");
        NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
        h.assertTrue(p.getInventory().getItem(1).getCount()==2,"Cooldown prevents repeated fuel consumption");
        h.runAfterDelay(61,()->{
            NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
            h.assertTrue(p.getInventory().getItem(1).getCount()==1,"Cooldown must expire");
            p.setItemSlot(EquipmentSlot.FEET,ItemStack.EMPTY);
            p.getPersistentData().remove("aicraft:jet_boots_ready");
            NeoForge.EVENT_BUS.post(new LivingEvent.LivingJumpEvent(p));
            h.assertTrue(p.getInventory().getItem(1).getCount()==1,"Unequipped boots cannot activate");
            h.succeed();
        });
    }
}
