package com.watermelon0117.aicraft.items;
import com.watermelon0117.aicraft.nativecode.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class EngineeringHydrogenBombTest {
    @GameTest(template="empty",manualOnly=true,timeoutTicks=200)
    public static void verify_engineeringhydrogen(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new NativeTestReporter("item_engineeringhydrogen"));
        for(int x=0;x<12;x++)for(int z=0;z<12;z++)h.setBlock(new BlockPos(x,1,z),Blocks.BEDROCK);
        var p=NativeTestSupport.player(h,new BlockPos(5,2,1));
        var stack=NativeTestSupport.item("");var root=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("id","Hydrogen Bomb__3a663eb8a149a083_alchemy");
        root.getCompound("aicraft").putString("name","Водородная бомба");
        stack.set(DataComponents.CUSTOM_DATA,CustomData.of(root));stack.setCount(2);p.setItemInHand(InteractionHand.MAIN_HAND,stack);
        var clicked=h.absolutePos(new BlockPos(2,1,2));
        var context=new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(clicked).add(0,.5,0),Direction.UP,clicked,false));
        stack.useOn(context);h.assertTrue(stack.getCount()==2,"Normal click must not arm or consume charge");
        p.setShiftKeyDown(true);h.setBlock(new BlockPos(2,2,2),Blocks.STONE);
        stack.useOn(context);h.assertTrue(stack.getCount()==2,"Blocked placement must preserve charge");
        h.setBlock(new BlockPos(2,2,2),Blocks.AIR);
        stack.useOn(context);
        var tnts=h.getLevel().getEntitiesOfClass(PrimedTnt.class,new AABB(Vec3.atLowerCornerOf(h.absolutePos(new BlockPos(0,1,0))),Vec3.atLowerCornerOf(h.absolutePos(new BlockPos(12,8,12)))));
        h.assertTrue(stack.getCount()==1&&tnts.size()==1&&tnts.get(0).getFuse()==140,"Successful placement must arm one seven-second charge");
        h.assertTrue(MainItem.getID(stack).equals("Hydrogen Bomb__3a663eb8a149a083_alchemy"),"Existing item identity must survive use");
        var tnt=tnts.get(0);var victim=h.spawn(EntityType.IRON_GOLEM,new BlockPos(10,2,10));victim.setNoAi(true);
        h.setBlock(new BlockPos(1,2,2),Blocks.DIRT);
        h.runAfterDelay(60,()->h.assertTrue(!tnt.isRemoved()&&victim.getHealth()==victim.getMaxHealth(),"Charge must not explode before fuse completes"));
        h.runAfterDelay(152,()->{
            h.assertTrue(tnt.isRemoved(),"Fuse must end through real world ticks");
            h.assertTrue(victim.getHealth()<victim.getMaxHealth(),"Blast must damage a target beyond ordinary TNT's eight-block entity range");
            h.assertTrue(h.getBlockState(new BlockPos(1,2,2)).isAir(),"Blast must destroy nearby ordinary blocks");
            h.assertTrue(h.getBlockState(new BlockPos(2,1,2)).is(Blocks.BEDROCK),"Vanilla bedrock resistance must remain effective");
            h.succeed();
        });
    }
}
