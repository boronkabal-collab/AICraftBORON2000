package com.watermelon0117.aicraft.common;

import com.watermelon0117.aicraft.abilities.*;
import com.watermelon0117.aicraft.blockentities.AICraftingTableBlockEntity;
import com.watermelon0117.aicraft.init.BlockInit;
import com.watermelon0117.aicraft.menu.AICraftingTableMenu;
import com.watermelon0117.aicraft.nativecode.*;
import com.watermelon0117.aicraft.network.*;
import com.watermelon0117.aicraft.gpt.opanai.OpenAIResponsesClient;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.item.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.RegistryFriendlyByteBuf;
import io.netty.buffer.Unpooled;
import java.util.Arrays;

@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class GridResearchTests {
    @GameTest(template="empty",manualOnly=true)
    public static void verify_gridresearch(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new NativeTestReporter("item_gridresearch"));
        var legacy=new ItemStack[9];Arrays.fill(legacy,ItemStack.EMPTY);
        legacy[0]=new ItemStack(Items.OAK_PLANKS,2);legacy[4]=new ItemStack(Items.IRON_INGOT,3);
        var padded=new ItemStackArray(legacy);
        h.assertTrue(padded.items.length==9&&padded.items[4].is(Items.IRON_INGOT)&&padded.items[8].isEmpty(),"Craft input must remain exactly 3x3");
        var pos=new BlockPos(2,1,2);h.setBlock(pos,BlockInit.AI_CRAFTING_TABLE.get());
        var be=(AICraftingTableBlockEntity)h.getBlockEntity(pos);
        var oldHandler=new net.neoforged.neoforge.items.ItemStackHandler(10);
        oldHandler.setStackInSlot(1,legacy[0].copy());oldHandler.setStackInSlot(5,legacy[4].copy());
        var saved=new CompoundTag();var inner=new CompoundTag();inner.put("Inventory",oldHandler.serializeNBT(h.getLevel().registryAccess()));saved.put("aicraft",inner);
        be.loadWithComponents(saved,h.getLevel().registryAccess());
        h.assertTrue(be.getInventory().getSlots()==10&&be.getInventory().getStackInSlot(5).getCount()==3,"Existing 3x3 table inventory must load without lost ingredients");
        be.getInventory().setStackInSlot(9,new ItemStack(Items.DIAMOND,2));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var menu=new AICraftingTableMenu(3,p.getInventory(),be);p.containerMenu=menu;
        h.assertTrue(menu.slots.size()==46&&menu.submittedRecipeMatches(be.copyInputGrid().items),"All 9 recipe slots and 36 inventory slots must be available");
        var recipe=be.copyInputGrid();int task=be.beginGeneration(recipe);
        h.assertTrue(task>=0&&be.armGeneratedResult(task,new ItemStack(Items.EMERALD),recipe),"9-slot generation must authorize output");
        menu.quickMoveStack(p,0);
        h.assertTrue(p.getInventory().countItem(Items.EMERALD)==2&&be.getInventory().getStackInSlot(9).isEmpty()
            &&be.getInventory().getStackInSlot(1).isEmpty()&&be.getInventory().getStackInSlot(5).getCount()==1,
            "Taking batch must consume two ingredients from final and first slots; actual output="+p.getInventory().countItem(Items.EMERALD));
        be.getInventory().setStackInSlot(9,new ItemStack(Items.DIAMOND));
        var moved=menu.quickMoveStack(p,9);
        h.assertTrue(moved.is(Items.DIAMOND)&&be.getInventory().getStackInSlot(9).isEmpty(),"Shift-click final input slot must move to player inventory");
        var packet=new SGenIdeaPacket(h.absolutePos(pos),recipe,"ru_ru");
        var buf=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess());
        var roundtrip=new RegistryFriendlyByteBuf(Unpooled.buffer(),h.getLevel().registryAccess());
        try {
            SGenIdeaPacket.STREAM_CODEC.encode(buf,packet);byte[] original=new byte[buf.readableBytes()];buf.getBytes(0,original);
            var decoded=SGenIdeaPacket.STREAM_CODEC.decode(buf);h.assertTrue(!buf.isReadable(),"Packet decoder must read all 9 slots");
            SGenIdeaPacket.STREAM_CODEC.encode(roundtrip,decoded);byte[] again=new byte[roundtrip.readableBytes()];roundtrip.readBytes(again);
            h.assertTrue(Arrays.equals(original,again),"9-slot packet roundtrip must retain final ingredient");
        } finally {buf.release();roundtrip.release();}
        var output=new ItemStack(Items.GOLD_INGOT);
        RecipeManager.get().addRecipe(output,legacy,false);
        h.assertTrue(RecipeManager.get().match(padded.items).is(Items.GOLD_INGOT),"Legacy shaped recipes must remain craftable");
        RecipeManager.get().addRecipe(new ItemStack(Items.COPPER_INGOT),legacy,true);
        var shuffled=new ItemStackArray();shuffled.items[8]=legacy[0];shuffled.items[7]=legacy[4];
        h.assertTrue(RecipeManager.get().match(shuffled.items).is(Items.COPPER_INGOT),"Shapeless recipe must match across full 3x3 grid without null slots");
        be.cancelOperation();
        be.getInventory().setStackInSlot(5,ItemStack.EMPTY);
        be.getInventory().setStackInSlot(1,new ItemStack(Items.OAK_PLANKS));
        be.getInventory().setStackInSlot(5,new ItemStack(Items.IRON_INGOT));
        h.assertTrue(be.restoreKnownRecipe(),"Known recipes must restore immediately");
        be.suspendRecipeRecall();be.cancelOperation();
        int requestId=menu.beginIdeaRequest(be.copyInputGrid());
        h.assertTrue(requestId>=0&&!be.restoreKnownRecipe(),"New-ideas request must suppress old result recall");
        var choices=new com.watermelon0117.aicraft.gpt.ItemIdeas();
        choices.id=new String[]{"new-one","new-two","new-three"};choices.names=new String[]{"One","Two","Three"};
        h.assertTrue(menu.completeIdeaRequest(requestId,be.copyInputGrid(),choices),"New choices must complete on same ingredients");
        h.assertTrue(!be.restoreKnownRecipe(),"Choosing variants must keep old output hidden");
        menu.invalidateIdeaRequest();
        h.assertTrue(be.restoreKnownRecipe(),"Recall must resume when leaving the choice request");
        var recipeTag=RecipeManager.ServerSide.data().save(new CompoundTag(),h.getLevel().registryAccess());
        h.assertTrue(!RecipeSavedData.load(recipeTag,h.getLevel().registryAccess()).recipes.isEmpty(),"Existing recipes must save and reload");
        String report=OpenAIResponsesClient.researchText("{\"status\":\"completed\",\"output\":[{\"type\":\"web_search_call\",\"status\":\"completed\",\"action\":{\"sources\":[{\"url\":\"https://example.org/manual\"}]}},{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Reference report\"}]}]}");
        h.assertTrue(report.contains("https://example.org/manual"),"Verified source URLs must survive response parsing");
        boolean rejected=false;try {OpenAIResponsesClient.researchText("{\"status\":\"completed\",\"output\":[{\"type\":\"message\",\"content\":[{\"type\":\"output_text\",\"text\":\"Pretend research\"}]}]}");}catch(IllegalStateException expected){rejected=true;}
        h.assertTrue(rejected,"Research without a real completed search must fail");
        CraftResearch.remember("test-repeat",new String[]{"Берёзовая кирка"},new String[]{"Birch Pickaxe"});
        h.assertTrue(CraftResearch.previous("test-repeat").contains(CraftResearch.normalize("БЕРЕЗОВАЯ КИРКА")),"Repeat history must ignore case and ё spelling");
        h.assertTrue(IngredientContext.describe(recipe).contains("\"row\":2,\"column\":2"),"Prompt must describe the final slot as row 2 column 2");
        h.succeed();
    }
}
