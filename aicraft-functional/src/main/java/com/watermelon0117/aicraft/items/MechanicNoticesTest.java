package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import java.util.List;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GlobalTestReporter;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("aicraft")
@PrefixGameTestTemplate(false)
public class MechanicNoticesTest {
    static ItemStack item(String id, String name) {
        ItemStack stack = NativeTestSupport.item("");
        var root = stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("id", id);
        root.getCompound("aicraft").putString("name", name);
        stack.set(DataComponents.CUSTOM_DATA, CustomData.of(root));
        return stack;
    }

    @GameTest(template = "empty", manualOnly = true)
    public static void verify_notices(GameTestHelper helper) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_notices"));
        var campfire = item("Stone Ring Campfire__d356c4509ad2970b", "Костёр с каменным ободом");
        var kit = item("Fire Starting Kit__cadfe49f966294af", "Набор для розжига");
        var pickaxe = item("Birch Pickaxe__f860aad407c67a04", "Берёзовая кирка");
        var unknown = item("Future Hammer__0000000000000001", "Будущий молот");
        helper.assertTrue(MechanicNotices.usage(campfire).equals("ПКМ: поставить костёр. Каменный обод не обжигает тех, кто стоит внутри."), "Campfire notice uses the tooltip line");
        helper.assertTrue(MechanicNotices.usage(kit).equals("ПКМ: разжечь костёр, свечу или огонь. Прочность 64."), "Kit notice uses the tooltip line");
        helper.assertTrue(MechanicNotices.usage(unknown).isEmpty(), "Item without a mechanic has no notice");

        var offline = new MechanicNotices.State();
        var waiting = MechanicNotices.collect(List.of(pickaxe, campfire, kit, unknown), offline, false);
        helper.assertTrue(waiting.isEmpty() && offline.seeded, "Offline delivery must not send or lose the notice");
        helper.assertTrue(!offline.announced.contains("Stone Ring Campfire__d356c4509ad2970b"), "Campfire stays pending while nobody is online");
        helper.assertTrue(offline.announced.contains("Birch Pickaxe__f860aad407c67a04"), "Older mechanics stay silent");

        var messages = MechanicNotices.collect(List.of(pickaxe, campfire, kit, unknown), offline, true);
        helper.assertTrue(messages.size() == 2, "Exactly the two new mechanics are announced");
        String text = messages.get(0).getString() + "\n" + messages.get(1).getString();
        helper.assertTrue(text.contains("Костёр с каменным ободом") && text.contains(MechanicNotices.usage(campfire)), "Campfire chat names the item and how to use it");
        helper.assertTrue(text.contains("Набор для розжига") && text.contains(MechanicNotices.usage(kit)), "Kit chat names the item and how to use it");
        helper.assertTrue(!text.contains("Берёзовая кирка") && !text.contains("Будущий молот"), "Older and unfinished items are not announced");
        var player = NativeTestSupport.player(helper, new net.minecraft.core.BlockPos(1, 2, 1));
        for (var message : messages) player.sendSystemMessage(message);
        var again = MechanicNotices.collect(List.of(pickaxe, campfire, kit, unknown), offline, true);
        helper.assertTrue(again.isEmpty(), "The same mechanic is not announced twice");

        var later = new MechanicNotices.State();
        later.seeded = true;
        later.announced.addAll(offline.announced);
        var fresh = item("Copper Bell__0000000000000002", "Медная рында");
        helper.assertTrue(MechanicNotices.usage(fresh).isEmpty(), "A brand-new item is quiet until it has a mechanic");
        var raft = item("Brand New Raft__0000000000000003", "Плот");
        var future = MechanicNotices.collect(List.of(fresh, raft), later, true);
        helper.assertTrue(future.size() == 1 && future.get(0).getString().contains("Плот") && future.get(0).getString().contains(MechanicNotices.usage(raft)), "A later item with a mechanic is announced once");
        helper.assertTrue(MechanicNotices.collect(List.of(fresh, raft), later, true).isEmpty(), "A later mechanic is not repeated");
        helper.succeed();
    }
}
