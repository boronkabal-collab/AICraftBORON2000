package com.watermelon0117.aicraft.items;
import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import com.watermelon0117.aicraft.init.ItemInit;
import net.minecraft.core.BlockPos;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class WoodenUtilitiesTest {
    private static ItemStack item(String id,String name) {
        var s=NativeTestSupport.item("");var root=s.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("id",id);root.getCompound("aicraft").putString("name",name);
        s.set(DataComponents.CUSTOM_DATA,CustomData.of(root));return s;
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_wooden(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_wooden"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var stilts=item("Wooden Stilts__17e78e2e65fed42d","Деревянные ходули");
        var helmet=item("Wooden Helmet__814b93b54c178e70","Деревянный шлем");
        var press=item("Wooden Apple Press__470649cf30e526e9","Деревянный яблочный пресс");
        p.setItemInHand(InteractionHand.MAIN_HAND,stilts);stilts.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        p.setItemInHand(InteractionHand.MAIN_HAND,helmet);helmet.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        p.doTick();
        h.assertTrue(p.getAttributeValue(Attributes.STEP_HEIGHT)>1,"Equipped stilts must increase step height");
        h.assertTrue(p.getArmorValue()==2,"Equipped wooden helmet must grant armor");
        p.setItemSlot(EquipmentSlot.FEET,ItemStack.EMPTY);p.setItemSlot(EquipmentSlot.HEAD,ItemStack.EMPTY);p.doTick();
        h.assertTrue(p.getAttributeValue(Attributes.STEP_HEIGHT)<1 && p.getArmorValue()==0,"Unequipping must remove bonuses");
        p.setItemInHand(InteractionHand.MAIN_HAND,press);
        p.getInventory().setItem(1,new ItemStack(Items.APPLE,3));
        press.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(Items.APPLE)==3,"Missing bottle must not consume apples");
        p.getInventory().setItem(2,new ItemStack(Items.GLASS_BOTTLE,2));
        press.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(Items.APPLE)==1 && p.getInventory().countItem(Items.GLASS_BOTTLE)==1,"Press must consume exact ingredients");
        h.assertTrue(p.getInventory().countItem(ItemInit.APPLE_JUICE.get())==1,"Press must produce real juice");
        press.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(ItemInit.APPLE_JUICE.get())==1,"Repeated use cannot duplicate juice");
        p.getFoodData().setFoodLevel(10);
        var juice=new ItemStack(ItemInit.APPLE_JUICE.get());
        var remainder=juice.finishUsingItem(h.getLevel(),p);
        h.assertTrue(p.getFoodData().getFoodLevel()==16,"Juice must restore six hunger");
        h.assertTrue(remainder.is(Items.GLASS_BOTTLE),"Drinking must return bottle");
        h.succeed();
    }
}

