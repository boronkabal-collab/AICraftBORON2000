package com.watermelon0117.aicraft.common;
import com.watermelon0117.aicraft.abilities.*;
import com.watermelon0117.aicraft.nativecode.NativeTestReporter;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import java.util.Arrays;
import java.util.HashSet;
@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class LiveResearchTest {
    /** Explicit manual-only paid TEXT + search check; never generates an image. */
    @GameTest(template="empty",manualOnly=true,timeoutTicks=12000)
    public static void verify_liveresearch(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new NativeTestReporter("item_liveresearch"));
        var recipe=new ItemStackArray();
        recipe.items[0]=new ItemStack(Items.OAK_PLANKS);recipe.items[4]=new ItemStack(Items.IRON_INGOT);
        recipe.items[6]=new ItemStack(Items.REDSTONE);recipe.items[8]=new ItemStack(Items.GLASS);
        var pending=AbilityPlanner.ideas(recipe,"ru_ru").thenCompose(first -> AbilityPlanner.ideas(recipe,"ru_ru").thenApply(second -> {
            var names=new HashSet<String>();for(String name:first.names)names.add(CraftResearch.normalize(name));
            for(String name:second.names)if(!names.add(CraftResearch.normalize(name)))throw new IllegalStateException("Duplicate live idea "+name);
            if(!first.concepts[0].contains("Источники:\n"))throw new IllegalStateException("No live research provenance");
            var proof=new com.google.gson.JsonObject();
            proof.add("first",AbilityProgram.JSON.toJsonTree(first.names));proof.add("second",AbilityProgram.JSON.toJsonTree(second.names));
            proof.addProperty("report",first.concepts[0]);
            try {java.nio.file.Files.writeString(java.nio.file.Path.of("../../../build/live-craft-research-result.json"),proof.toString(),java.nio.charset.StandardCharsets.UTF_8);}
            catch(java.io.IOException failure){throw new IllegalStateException(failure);}
            return second;
        }));
        h.onEachTick(()->{
            if(!pending.isDone())return;
            try {pending.join();h.succeed();}catch(RuntimeException error){h.fail("Live web research failed: "+error);}
        });
    }
}
