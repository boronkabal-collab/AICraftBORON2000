package com.watermelon0117.aicraft.items;
import com.watermelon0117.aicraft.nativecode.*;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class ReworkedFiveItemsTest {
    static ItemStack item(String id,String name) {
        var s=NativeTestSupport.item("");var root=s.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("id",id);root.getCompound("aicraft").putString("name",name);
        s.set(DataComponents.CUSTOM_DATA,CustomData.of(root));return s;
    }
    @GameTest(template="empty",manualOnly=true,timeoutTicks=200)
    public static void verify_reworkedfive(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new NativeTestReporter("item_reworkedfive"));
        var previousDifficulty=h.getLevel().getDifficulty();
        h.getLevel().getServer().setDifficulty(net.minecraft.world.Difficulty.NORMAL,true);
        for(int x=0;x<=14;x++)for(int z=0;z<=22;z++)h.setBlock(new BlockPos(x,1,z),Blocks.STONE);
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));p.setYRot(0);p.setXRot(12);
        var granules=item("lime_iron_granules__2682ca19265034cf","Салатовые железные гранулы");granules.setCount(3);
        p.setItemInHand(InteractionHand.MAIN_HAND,granules);p.setItemInHand(InteractionHand.OFF_HAND,new ItemStack(Items.DIAMOND_PICKAXE));
        granules.use(h.getLevel(),p,InteractionHand.MAIN_HAND);h.assertTrue(granules.getCount()==3,"Wrong equipment must not spend granules");
        var iron=new ItemStack(Items.IRON_PICKAXE);iron.setDamageValue(50);p.setItemInHand(InteractionHand.OFF_HAND,iron);
        granules.use(h.getLevel(),p,InteractionHand.MAIN_HAND);h.assertTrue(iron.getDamageValue()==26&&granules.getCount()==2,"Iron repair must restore exactly 24 durability");
        var ore=item("green_iron_ore__fa42459226a7769f","Зелёная железная руда");ore.setCount(2);
        var probe=NativeTestSupport.player(h,new BlockPos(80,80,80));probe.setItemInHand(InteractionHand.MAIN_HAND,ore);
        ore.use(h.getLevel(),probe,InteractionHand.MAIN_HAND);h.assertTrue(ore.getCount()==2,"Empty probe must preserve ore");
        var survey=NativeTestSupport.player(h,new BlockPos(9,2,2));survey.setItemInHand(InteractionHand.MAIN_HAND,ore);
        h.setBlock(new BlockPos(10,2,2),Blocks.IRON_ORE);
        ore.use(h.getLevel(),survey,InteractionHand.MAIN_HAND);h.assertTrue(ore.getCount()==1,"Successful probe spends one ore");
        ore.use(h.getLevel(),survey,InteractionHand.MAIN_HAND);h.assertTrue(ore.getCount()==1,"Probe cooldown blocks repeated cost");
        var crystal=item("emerald_bomb__185687456912eecb","Изумрудная бомба");crystal.setCount(2);
        p.setItemInHand(InteractionHand.MAIN_HAND,crystal);
        var cow=h.spawn(EntityType.COW,new BlockPos(2,2,5));cow.setNoAi(true);
        var neighbor=h.spawn(EntityType.COW,new BlockPos(4,2,5));neighbor.setNoAi(true);
        h.setBlock(new BlockPos(3,2,6),Blocks.STONE);
        var shielded=h.spawn(EntityType.COW,new BlockPos(4,2,7));shielded.setNoAi(true);
        crystal.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(crystal.getCount()==1,"Thrown crystal must consume one item");
        h.runAfterDelay(12,()->{
            h.assertTrue(cow.getHealth()==cow.getMaxHealth()-8&&cow.hasEffect(MobEffects.GLOWING),"Natural projectile collision must deal 8 damage and reveal target: health="+cow.getHealth()+", glow="+cow.hasEffect(MobEffects.GLOWING));
            h.assertTrue(neighbor.getHealth()<neighbor.getMaxHealth(),"Crystal burst must reach another target");
            h.assertTrue(h.getBlockState(new BlockPos(3,2,6)).is(Blocks.STONE)&&shielded.getHealth()==shielded.getMaxHealth(),"Wall must block crystal damage and remain intact");
            cow.discard();neighbor.discard();shielded.discard();
            p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2,2,6))));
            var water=item("water_bomb__1a453b67373ecb8a","Водяная бомба");p.setItemInHand(InteractionHand.MAIN_HAND,water);
            var burning=h.spawn(EntityType.COW,new BlockPos(2,2,9));burning.setNoAi(true);burning.setRemainingFireTicks(200);
            var blaze=h.spawn(EntityType.BLAZE,new BlockPos(4,2,9));blaze.setNoAi(true);
            h.setBlock(new BlockPos(3,2,9),Blocks.FIRE);
            h.setBlock(new BlockPos(4,2,10),Blocks.CAMPFIRE);
            water.use(h.getLevel(),p,InteractionHand.MAIN_HAND);h.assertTrue(water.isEmpty(),"Water grenade is consumed on throw");
            h.runAfterDelay(12,()->{
                h.assertTrue(!burning.isOnFire()&&blaze.getHealth()<20,"Water must extinguish creatures and hurt blaze: fire="+burning.getRemainingFireTicks()+", blazeHealth="+blaze.getHealth()+", blazePos="+blaze.position());
                h.assertTrue(h.getBlockState(new BlockPos(3,2,9)).isAir(),"Water must put out fire blocks");
                h.assertTrue(!h.getBlockState(new BlockPos(4,2,10)).getValue(CampfireBlock.LIT),"Water must extinguish campfire");
                burning.discard();blaze.discard();
                p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(9,2,3))));p.setYRot(0);p.setXRot(0);
                var guided=item("controlled_emerald_bomb__d954ceeb2ab826bd","Управляемая изумрудная бомба");
                p.setItemInHand(InteractionHand.MAIN_HAND,guided);
                var bounds=new AABB(p.position(),p.position()).inflate(12);
                guided.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
                h.assertTrue(h.getLevel().getEntitiesOfClass(Snowball.class,bounds).isEmpty(),"No emerald must not launch guided shot");
                p.getInventory().setItem(2,new ItemStack(Items.EMERALD));guided.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
                var shots=h.getLevel().getEntitiesOfClass(Snowball.class,bounds);
                h.assertTrue(shots.size()==1&&guided.getCount()==1&&p.getInventory().getItem(2).isEmpty(),"Guided device stays; ammunition consumed once");
                var shot=shots.get(0);p.setYRot(90);
                h.runAfterDelay(9,()->{
                    h.assertTrue(shot.getDeltaMovement().x<-.3,"Natural entity ticks must steer toward changed aim: velocity="+shot.getDeltaMovement()+", ticks="+shot.tickCount+", removed="+shot.isRemoved()+", owner="+shot.getOwner()+", alive="+p.isAlive()+", aim="+p.getLookAngle());
                    var victim=EntityType.IRON_GOLEM.create(h.getLevel());victim.setNoAi(true);victim.setPos(shot.position().add(1,-.5,0));h.getLevel().addFreshEntity(victim);
                    guided.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
                    h.assertTrue(shot.isRemoved()&&victim.getHealth()==victim.getMaxHealth()-12&&guided.getCount()==1,"Second use must remotely deal 12 damage without consuming device");
                    victim.discard();
                    p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(9,40,3))));p.setXRot(-90);p.setYRot(0);
                    p.getInventory().setItem(2,new ItemStack(Items.EMERALD));
                    h.runAfterDelay(9,()->{
                        guided.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
                        var fuseShots=h.getLevel().getEntitiesOfClass(Snowball.class,new AABB(p.position(),p.position()).inflate(3));
                        h.assertTrue(fuseShots.size()==1,"A new guided shot must be available after detonation cooldown");
                        var timed=fuseShots.get(0);
                        h.runAfterDelay(102,()->{
                            h.assertTrue(timed.isRemoved()&&!p.getPersistentData().hasUUID("aicraft:reworked_guided"),"Natural ticks must detonate after five seconds and clear active state");
                            h.getLevel().getServer().setDifficulty(previousDifficulty,true);
                            h.succeed();
                        });
                    });
                });
            });
        });
    }
}
