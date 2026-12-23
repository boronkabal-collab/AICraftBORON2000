package com.watermelon0117.aicraft.items;
import com.watermelon0117.aicraft.nativecode.NativeTestSupport;
import net.minecraft.core.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.gametest.framework.*;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.*;
@net.neoforged.neoforge.gametest.GameTestHolder("aicraft")
@net.neoforged.neoforge.gametest.PrefixGameTestTemplate(false)
public class WorkshopItemsTest {
    static ItemStack item(String id,String name) {
        var s=NativeTestSupport.item("");var root=s.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        root.getCompound("aicraft").putString("id",id);root.getCompound("aicraft").putString("name",name);
        s.set(DataComponents.CUSTOM_DATA,CustomData.of(root));return s;
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_workshop(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_workshop"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var pick=item("Birch Pickaxe__f860aad407c67a04","Берёзовая кирка");
        p.setItemInHand(InteractionHand.MAIN_HAND,pick);
        h.assertTrue(pick.isCorrectToolForDrops(Blocks.STONE.defaultBlockState()),"Pickaxe must harvest stone");
        h.assertTrue(!pick.isCorrectToolForDrops(Blocks.DIAMOND_ORE.defaultBlockState()),"Wood cannot harvest diamond");
        h.assertTrue(pick.getDestroySpeed(Blocks.STONE.defaultBlockState())==2F,"Pickaxe mining speed");
        pick.getItem().mineBlock(pick,h.getLevel(),Blocks.STONE.defaultBlockState(),h.absolutePos(new BlockPos(2,1,2)),p);
        h.assertTrue(pick.getDamageValue()==1,"Mining must wear tool");
        var mallet=item("Wooden Mallet__e6100425ad80ff8a","Деревянная киянка");
        p.setItemInHand(InteractionHand.MAIN_HAND,mallet);
        mallet.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(Items.GRAVEL)==0,"No free gravel");
        p.getInventory().setItem(1,new ItemStack(Items.COBBLESTONE,2));
        mallet.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(Items.GRAVEL)==1 && p.getInventory().countItem(Items.COBBLESTONE)==1 && mallet.getDamageValue()==1,"Crushing consumes cobble and durability");
        mallet.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getInventory().countItem(Items.GRAVEL)==1,"Cooldown blocks duplication");
        var sticks=item("Wooden Sticks__853b9bd1eb056fa1","Деревянные палочки");
        p.setItemInHand(InteractionHand.MAIN_HAND,sticks);sticks.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(sticks.isEmpty()&&p.getInventory().countItem(Items.STICK)==4,"Bundle consumed for four sticks");
        var wick=item("Tallow Wick__a282184927ca2558","Сальный фитиль");
        p.setItemInHand(InteractionHand.MAIN_HAND,wick);
        var base=h.absolutePos(new BlockPos(3,1,3));h.getLevel().setBlockAndUpdate(base,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(base.above(),Blocks.AIR.defaultBlockState());
        wick.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(base).add(0,.5,0),Direction.UP,base,false)));
        h.assertTrue(h.getLevel().getBlockState(base.above()).is(Blocks.CANDLE)&&wick.isEmpty(),"Wick places a real candle and is consumed");
        var raft=item("Wooden Raft__e746ea2042ea5199","Деревянный плот");
        p.setItemInHand(InteractionHand.MAIN_HAND,raft);
        p.setPos(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(6,4,6))));
        p.setYRot(0);p.setXRot(-90);
        raft.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(!raft.isEmpty(),"Miss must not consume raft");
        for(int x=4;x<=8;x++) for(int z=4;z<=8;z++) {
            h.setBlock(new BlockPos(x,1,z),Blocks.WATER);
            for(int y=2;y<=6;y++) h.setBlock(new BlockPos(x,y,z),Blocks.AIR);
        }
        p.setXRot(90);
        raft.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var boats=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.vehicle.Boat.class,
            new AABB(Vec3.atLowerCornerOf(h.absolutePos(new BlockPos(4,1,4))),Vec3.atLowerCornerOf(h.absolutePos(new BlockPos(9,5,9)))));
        h.assertTrue(raft.isEmpty()&&boats.size()==1,"Use must place exactly one raft and consume item");
        var boat=boats.get(0);
        h.assertTrue(boat.getVariant()==net.minecraft.world.entity.vehicle.Boat.Type.BAMBOO,"Placed entity must use raft shape");
        boat.interact(p,InteractionHand.MAIN_HAND);
        h.assertTrue(p.getVehicle()==boat,"Player must be able to board raft");
        p.stopRiding();boat.discard();
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_hearth(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_hearth"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        h.setBlock(new BlockPos(3,1,3),Blocks.STONE);
        var camp=item("Stone Ring Campfire__d356c4509ad2970b","Костёр с каменным ободом");
        p.setItemInHand(InteractionHand.MAIN_HAND,camp);
        var base=h.absolutePos(new BlockPos(3,1,3));
        camp.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(base).add(0,.5,0),Direction.UP,base,false)));
        var placed=base.above();
        h.assertTrue(h.getLevel().getBlockState(placed).is(Blocks.CAMPFIRE)&&camp.isEmpty(),"Campfire must place and be consumed");
        h.assertTrue(WorkshopItems.stoneRing(h.getLevel(),placed),"Placed campfire must keep the stone-ring marker");
        p.setPos(Vec3.atCenterOf(placed));
        p.setHealth(20);p.invulnerableTime=0;
        p.hurt(h.getLevel().damageSources().campfire(),4);
        h.assertTrue(p.getHealth()==20,"Stone ring must block campfire damage");
        var plain=h.absolutePos(new BlockPos(5,1,3));
        h.getLevel().setBlockAndUpdate(plain,Blocks.CAMPFIRE.defaultBlockState());
        p.setPos(Vec3.atCenterOf(plain));
        p.setHealth(20);p.invulnerableTime=0;
        p.hurt(h.getLevel().damageSources().campfire(),4);
        h.assertTrue(p.getHealth()<20,"Ordinary campfire must still burn");
        var kit=item("Fire Starting Kit__cadfe49f966294af","Набор для розжига");
        WorkshopItems.prepare(kit);
        p.setItemInHand(InteractionHand.MAIN_HAND,kit);
        var unlit=h.absolutePos(new BlockPos(4,1,5));
        h.getLevel().setBlockAndUpdate(unlit,Blocks.CAMPFIRE.defaultBlockState().setValue(net.minecraft.world.level.block.CampfireBlock.LIT,false));
        kit.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(unlit),Direction.UP,unlit,false)));
        h.assertTrue(h.getLevel().getBlockState(unlit).getValue(net.minecraft.world.level.block.CampfireBlock.LIT)&&kit.getDamageValue()==1,"Kit lights a campfire and wears");
        var stone=h.absolutePos(new BlockPos(6,1,5));
        h.getLevel().setBlockAndUpdate(stone,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(stone.above(),Blocks.AIR.defaultBlockState());
        kit.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(stone).add(0,.5,0),Direction.UP,stone,false)));
        h.assertTrue(h.getLevel().getBlockState(stone.above()).is(Blocks.FIRE)&&kit.getDamageValue()==2,"Kit places fire and wears again");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_supplies(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_supplies"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var fat=item("Animal Fat__67fea47603e3450f","Животный жир");
        h.assertTrue(net.neoforged.neoforge.event.EventHooks.getItemBurnTime(fat,0,net.minecraft.world.item.crafting.RecipeType.SMELTING)==1600,"Fat must smelt eight items");
        WorkshopItems.prepare(fat);
        p.getFoodData().setFoodLevel(10);
        p.setItemInHand(InteractionHand.MAIN_HAND,fat);
        fat.getItem().finishUsingItem(fat,h.getLevel(),p);
        h.assertTrue(p.getFoodData().getFoodLevel()==12&&fat.isEmpty(),"Eating fat restores one hunger icon and consumes it");
        var full=item("Animal Fat__67fea47603e3450f","Животный жир");
        p.getFoodData().setFoodLevel(20);
        p.setItemInHand(InteractionHand.MAIN_HAND,full);
        full.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(!full.isEmpty(),"Full hunger must keep the fat for the furnace");
        var powder=item("Flint Abrasive Powder__a3c9c7418d4e043a","Абразивный кремнёвый порошок");
        powder.setCount(3);
        p.setItemInHand(InteractionHand.MAIN_HAND,powder);
        var rock=h.absolutePos(new BlockPos(3,1,3));
        h.getLevel().setBlockAndUpdate(rock,Blocks.COBBLESTONE.defaultBlockState());
        powder.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(rock).add(0,.5,0),Direction.UP,rock,false)));
        h.assertTrue(h.getLevel().getBlockState(rock).is(Blocks.GRAVEL)&&powder.getCount()==2,"Powder grinds cobble into gravel");
        powder.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(rock).add(0,.5,0),Direction.UP,rock,false)));
        h.assertTrue(h.getLevel().getBlockState(rock).is(Blocks.SAND)&&powder.getCount()==1,"Powder grinds gravel into sand");
        var dirt=h.absolutePos(new BlockPos(4,1,3));
        h.getLevel().setBlockAndUpdate(dirt,Blocks.DIRT.defaultBlockState());
        powder.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(dirt).add(0,.5,0),Direction.UP,dirt,false)));
        h.assertTrue(h.getLevel().getBlockState(dirt).is(Blocks.DIRT)&&powder.getCount()==1,"Dirt is not ground");
        var worn=new ItemStack(Items.WOODEN_PICKAXE);
        worn.setDamageValue(40);
        p.setItemInHand(InteractionHand.OFF_HAND,worn);
        powder.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(powder.isEmpty()&&worn.getDamageValue()==8,"One powder restores 32 durability");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_trap(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_trap"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var trap=item("Incendiary Trap__c8796c95dfd23310","Зажигательная ловушка");
        p.setItemInHand(InteractionHand.MAIN_HAND,trap);
        var floor=h.absolutePos(new BlockPos(4,1,4));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(floor.above(),Blocks.AIR.defaultBlockState());
        WorkshopItems.scan(h.getLevel());
        trap.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(floor).add(0,.5,0),Direction.UP,floor,false)));
        h.assertTrue(trap.isEmpty()&&WorkshopItems.armed(h.getLevel(),floor.above()),"Trap is placed and consumed");
        var pig=net.minecraft.world.entity.EntityType.PIG.create(h.getLevel());
        pig.moveTo(Vec3.atBottomCenterOf(floor.above()));
        h.getLevel().addFreshEntity(pig);
        WorkshopItems.scan(h.getLevel());
        h.assertTrue(pig.getRemainingFireTicks()<=0&&WorkshopItems.armed(h.getLevel(),floor.above()),"Trap waits two seconds before arming");
        WorkshopItems.ready(h.getLevel());
        WorkshopItems.scan(h.getLevel());
        h.assertTrue(pig.getRemainingFireTicks()>0&&!WorkshopItems.armed(h.getLevel(),floor.above()),"Armed trap ignites the first creature and disappears");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_gear(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_gear"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var wire=item("IronWire__d500fea9af3adfe3","Железная проволока");
        p.setItemInHand(InteractionHand.MAIN_HAND,wire);
        var wall=h.absolutePos(new BlockPos(6,2,3));
        h.getLevel().setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(wall.south(),Blocks.AIR.defaultBlockState());
        wire.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(wall),Direction.SOUTH,wall,false)));
        h.assertTrue(wire.isEmpty()&&h.getLevel().getBlockState(wall.south()).is(Blocks.TRIPWIRE_HOOK),"Wire places a tripwire hook and is consumed");
        var snare=item("Wire Snare__3dffd016c08fc5d9","Проволочная петля");
        p.setItemInHand(InteractionHand.MAIN_HAND,snare);
        var pad=h.absolutePos(new BlockPos(3,1,6));
        h.getLevel().setBlockAndUpdate(pad,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(pad.above(),Blocks.AIR.defaultBlockState());
        snare.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(pad).add(0,.5,0),Direction.UP,pad,false)));
        var caught=net.minecraft.world.entity.EntityType.PIG.create(h.getLevel());
        caught.moveTo(Vec3.atBottomCenterOf(pad.above()));
        h.getLevel().addFreshEntity(caught);
        WorkshopItems.ready(h.getLevel());
        WorkshopItems.scan(h.getLevel());
        h.assertTrue(snare.isEmpty()&&caught.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SLOWDOWN)&&!WorkshopItems.armed(h.getLevel(),pad.above()),"Snare slows the first creature and disappears");
        var flask=item("Incendiary Venom Flask__464b81195f553f67","Флакон огненного яда");
        p.setItemInHand(InteractionHand.MAIN_HAND,flask);
        flask.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var balls=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Snowball.class,new AABB(p.blockPosition()).inflate(8));
        h.assertTrue(flask.isEmpty()&&p.getInventory().countItem(Items.GLASS_BOTTLE)==1&&balls.size()==1&&balls.get(0).getPersistentData().getBoolean("aicraft_venom"),"Flask throws venom and returns the bottle");
        var target=net.minecraft.world.entity.EntityType.PIG.create(h.getLevel());
        target.moveTo(Vec3.atBottomCenterOf(h.absolutePos(new BlockPos(2,2,5))));
        h.getLevel().addFreshEntity(target);
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.ProjectileImpactEvent(balls.get(0),new BlockHitResult(target.position(),Direction.UP,target.blockPosition(),false)));
        h.assertTrue(target.hasEffect(net.minecraft.world.effect.MobEffects.POISON)&&target.getRemainingFireTicks()>0,"Venom splash poisons and ignites");
        var egg=item("Magma Companion Egg__1b694b6d914ab4da","Яйцо магмового питомца");
        p.setItemInHand(InteractionHand.MAIN_HAND,egg);
        egg.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var pets=h.getLevel().getEntities(net.minecraft.world.entity.EntityType.MAGMA_CUBE,c->c.getPersistentData().hasUUID("aicraft_owner")&&c.getPersistentData().getUUID("aicraft_owner").equals(p.getUUID()));
        h.assertTrue(egg.isEmpty()&&pets.size()==1&&pets.get(0).getSize()==1,"Egg hatches one small magma companion");
        var needle=item("Threaded Needle__50e11750da31fea4","Иголка с ниткой");
        var tunic=new ItemStack(Items.LEATHER_CHESTPLATE);
        tunic.setDamageValue(50);
        p.setItemInHand(InteractionHand.MAIN_HAND,needle);
        p.setItemInHand(InteractionHand.OFF_HAND,tunic);
        needle.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(needle.isEmpty()&&tunic.getDamageValue()==10,"Needle restores 40 leather durability");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_flag(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_flag"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var flag=item("russian_flag__32a0bf48a63d8770","Российский флаг");
        p.setItemInHand(InteractionHand.MAIN_HAND,flag);
        var floor=h.absolutePos(new BlockPos(4,1,4));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(floor.above(),Blocks.AIR.defaultBlockState());
        flag.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(floor).add(0,.5,0),Direction.UP,floor,false)));
        var placed=floor.above();
        h.assertTrue(flag.isEmpty()&&h.getLevel().getBlockState(placed).is(Blocks.WHITE_BANNER),"Flag places a white banner and is consumed");
        var banner=(net.minecraft.world.level.block.entity.BannerBlockEntity)h.getLevel().getBlockEntity(placed);
        boolean blue=false,red=false;
        for(var layer:banner.getPatterns().layers()) {
            if(layer.color()==net.minecraft.world.item.DyeColor.BLUE) blue=true;
            if(layer.color()==net.minecraft.world.item.DyeColor.RED) red=true;
        }
        h.assertTrue(banner.getBaseColor()==net.minecraft.world.item.DyeColor.WHITE&&blue&&red,"Banner must be white, blue and red");
        h.assertTrue(banner.getCustomName()!=null&&banner.getCustomName().getString().contains("Российский флаг"),"Banner keeps the flag name");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_decor(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_decor"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        p.setYRot(0);
        var level=h.getLevel();
        var wall=h.absolutePos(new BlockPos(6,2,6));
        level.setBlockAndUpdate(wall,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(wall.north(),Blocks.AIR.defaultBlockState());
        var collage=item("patriotic_collage__cbb1881f6538d5a5","Патриотический коллаж");
        p.setItemInHand(InteractionHand.MAIN_HAND,collage);
        collage.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(wall).add(0,0,-.5),Direction.NORTH,wall,false)));
        var frames=level.getEntitiesOfClass(net.minecraft.world.entity.decoration.ItemFrame.class,new AABB(wall.north()));
        h.assertTrue(collage.isEmpty()&&frames.size()==1,"Collage hangs one item frame and is consumed");
        boolean blue=false,red=false;
        var picture=frames.get(0).getItem();
        var patterns=picture.get(DataComponents.BANNER_PATTERNS);
        if(patterns!=null) for(var layer:patterns.layers()) {
            if(layer.color()==DyeColor.BLUE) blue=true;
            if(layer.color()==DyeColor.RED) red=true;
        }
        h.assertTrue(blue&&red&&picture.getHoverName().getString().contains("Патриотический коллаж"),"Frame holds a white-blue-red banner");
        var floor=h.absolutePos(new BlockPos(4,1,4));
        level.setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(floor.south(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(floor.above(),Blocks.AIR.defaultBlockState());
        level.setBlockAndUpdate(floor.south().above(),Blocks.AIR.defaultBlockState());
        var rug=item("blue_yellow_rug__f691802f39c7d3be","Сине-жёлтый ковёр");
        p.setItemInHand(InteractionHand.MAIN_HAND,rug);
        rug.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(floor).add(0,.5,0),Direction.UP,floor,false)));
        h.assertTrue(rug.isEmpty()&&level.getBlockState(floor.above()).is(Blocks.BLUE_CARPET)&&level.getBlockState(floor.south().above()).is(Blocks.YELLOW_CARPET),"Rug places a blue and yellow pair");
        p.setPos(Vec3.atBottomCenterOf(floor.above()));
        WorkshopItems.boostRug(p);
        h.assertTrue(p.hasEffect(net.minecraft.world.effect.MobEffects.MOVEMENT_SPEED),"Standing on the rug grants speed");
        var pole=h.absolutePos(new BlockPos(8,1,4));
        level.setBlockAndUpdate(pole,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(pole.above(),Blocks.AIR.defaultBlockState());
        var flag=item("flag__465fdbca458fdd5e","Флаг");
        p.setItemInHand(InteractionHand.MAIN_HAND,flag);
        flag.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(pole).add(0,.5,0),Direction.UP,pole,false)));
        var placed=(net.minecraft.world.level.block.entity.BannerBlockEntity)level.getBlockEntity(pole.above());
        boolean bands=false;
        if(placed!=null) for(var layer:placed.getPatterns().layers()) if(layer.color()==DyeColor.RED) bands=true;
        h.assertTrue(flag.isEmpty()&&placed!=null&&placed.getBaseColor()==DyeColor.WHITE&&bands&&placed.getCustomName()!=null&&placed.getCustomName().getString().contains("Флаг"),"Plain flag is a white banner with red bands");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_byflag(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_byflag"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var floor=h.absolutePos(new BlockPos(4,1,4));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(floor.above(),Blocks.AIR.defaultBlockState());
        var flag=item("blue_yellow_flag__e641414be798b452","Сине-жёлтый флаг");
        p.setItemInHand(InteractionHand.MAIN_HAND,flag);
        flag.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(floor).add(0,.5,0),Direction.UP,floor,false)));
        var placed=(net.minecraft.world.level.block.entity.BannerBlockEntity)h.getLevel().getBlockEntity(floor.above());
        boolean blue=false,yellow=false;
        if(placed!=null) for(var layer:placed.getPatterns().layers()) {
            if(layer.color()==DyeColor.BLUE) blue=true;
            if(layer.color()==DyeColor.YELLOW) yellow=true;
        }
        h.assertTrue(flag.isEmpty()&&placed!=null&&blue&&yellow&&placed.getCustomName()!=null&&placed.getCustomName().getString().contains("Сине-жёлтый флаг"),"Blue-yellow flag places both halves");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_cartridge(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_cartridge"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var floor=h.absolutePos(new BlockPos(4,1,4));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        var cartridge=item("powder_cartridge__87da7198e4f19df2","Пороховой патрон");
        p.setItemInHand(InteractionHand.MAIN_HAND,cartridge);
        cartridge.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var balls=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Snowball.class,new AABB(p.blockPosition()).inflate(8));
        h.assertTrue(cartridge.isEmpty()&&balls.size()==1&&balls.get(0).getPersistentData().getBoolean("aicraft_cartridge"),"Cartridge fires one tagged shot");
        var pig=new net.minecraft.world.entity.animal.Pig(net.minecraft.world.entity.EntityType.PIG,h.getLevel());
        pig.setPos(Vec3.atCenterOf(floor.above()));
        h.getLevel().addFreshEntity(pig);
        float before=pig.getHealth();
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.ProjectileImpactEvent(balls.get(0),new EntityHitResult(pig)));
        h.assertTrue(pig.getHealth()<before&&h.getLevel().getBlockState(floor).is(Blocks.STONE),"Impact hurts the pig and leaves the block");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_charges(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_charges"));
        var p=NativeTestSupport.player(h,new BlockPos(0,2,0));
        var level=h.getLevel();
        var quarry=h.absolutePos(new BlockPos(4,8,4));
        level.setBlockAndUpdate(quarry,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(quarry.below(),Blocks.IRON_ORE.defaultBlockState());
        level.setBlockAndUpdate(quarry.below(2),Blocks.CHEST.defaultBlockState());
        level.setBlockAndUpdate(quarry.below(3),Blocks.DIRT.defaultBlockState());
        level.setBlockAndUpdate(quarry.east(),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(quarry.east(2),Blocks.STONE.defaultBlockState());
        var charge=item("quarry_charge__9c8708fe6f621d37","Карьерный заряд");
        p.setItemInHand(InteractionHand.MAIN_HAND,charge);
        charge.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(quarry),Direction.UP,quarry,false)));
        h.assertTrue(charge.isEmpty()&&level.getBlockState(quarry).isAir()&&level.getBlockState(quarry.below()).isAir(),"Quarry removes stone and ore");
        h.assertTrue(level.getBlockState(quarry.below(2)).is(Blocks.CHEST)&&level.getBlockState(quarry.below(3)).is(Blocks.DIRT),"Quarry leaves chests and dirt");
        h.assertTrue(level.getBlockState(quarry.east()).isAir()&&level.getBlockState(quarry.east(2)).is(Blocks.STONE),"Quarry is 3 blocks wide");
        h.assertTrue(dropped(level,quarry,Items.COBBLESTONE)>0&&dropped(level,quarry,Items.RAW_IRON)>0,"Quarry drops cobble and raw iron");
        var wide=h.absolutePos(new BlockPos(10,8,4));
        level.setBlockAndUpdate(wide,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(wide.east(2),Blocks.STONE.defaultBlockState());
        var reinforced=item("reinforced_quarry_charge__1040a4a790ef6eed","Усиленный карьерный заряд");
        p.setItemInHand(InteractionHand.MAIN_HAND,reinforced);
        reinforced.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(wide),Direction.UP,wide,false)));
        h.assertTrue(reinforced.isEmpty()&&level.getBlockState(wide).isAir()&&level.getBlockState(wide.east(2)).isAir(),"Reinforced quarry is 5 blocks wide");
        var bore=h.absolutePos(new BlockPos(4,8,10));
        level.setBlockAndUpdate(bore,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(bore.below(7),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(bore.below(8),Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(bore.east(),Blocks.STONE.defaultBlockState());
        var iron=item("iron_encased_charge__80177a6276b5e2c7","Заряд в железном корпусе");
        p.setItemInHand(InteractionHand.MAIN_HAND,iron);
        iron.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(bore),Direction.UP,bore,false)));
        h.assertTrue(iron.isEmpty()&&level.getBlockState(bore).isAir()&&level.getBlockState(bore.below(7)).isAir()&&level.getBlockState(bore.below(8)).is(Blocks.STONE)&&level.getBlockState(bore.east()).is(Blocks.STONE),"Iron charge bores a straight 8-block hole");
        var mark=h.absolutePos(new BlockPos(4,2,4));
        var seat=h.absolutePos(new BlockPos(10,2,10));
        level.setBlockAndUpdate(mark,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(seat,Blocks.STONE.defaultBlockState());
        level.setBlockAndUpdate(seat.above(),Blocks.AIR.defaultBlockState());
        var dynamite=item("compressed_tnt__e2c57479ea5f1bd8","Спрессованный динамит");
        p.setItemInHand(InteractionHand.MAIN_HAND,dynamite);
        dynamite.useOn(new UseOnContext(p,InteractionHand.MAIN_HAND,new BlockHitResult(Vec3.atCenterOf(seat),Direction.UP,seat,false)));
        h.assertTrue(dynamite.isEmpty()&&level.getBlockState(seat).is(Blocks.STONE),"Dynamite arms without exploding immediately");
        WorkshopItems.forceBlasts(level);
        h.assertTrue(level.getBlockState(seat).isAir()&&level.getBlockState(mark).is(Blocks.STONE),"Dynamite breaks nearby stone and leaves a distant block");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_ore(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_ore"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var ore=item("green_iron_ore__fa42459226a7769f","Зелёная железная руда");
        p.setItemInHand(InteractionHand.MAIN_HAND,ore);
        ore.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(ore.isEmpty()&&p.getInventory().countItem(Items.RAW_IRON)==1,"Green ore crushes into raw iron");
        var granules=item("lime_iron_granules__2682ca19265034cf","Салатовые железные гранулы");
        granules.setCount(9);
        p.setItemInHand(InteractionHand.MAIN_HAND,granules);
        granules.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(granules.isEmpty()&&p.getInventory().countItem(Items.IRON_INGOT)==1,"Nine granules press into an iron ingot");
        p.getInventory().clearContent();
        var few=item("lime_iron_granules__2682ca19265034cf","Салатовые железные гранулы");
        few.setCount(4);
        p.setItemInHand(InteractionHand.MAIN_HAND,few);
        few.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        h.assertTrue(few.getCount()==4&&p.getInventory().countItem(Items.IRON_INGOT)==0,"Fewer than nine granules stay unpressed");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_ebomb(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_ebomb"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var floor=h.absolutePos(new BlockPos(6,1,6));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        var bomb=item("emerald_bomb__185687456912eecb","Изумрудная бомба");
        p.setItemInHand(InteractionHand.MAIN_HAND,bomb);
        bomb.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var balls=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Snowball.class,new AABB(p.blockPosition()).inflate(8));
        h.assertTrue(bomb.isEmpty()&&balls.size()==1&&balls.get(0).getPersistentData().getBoolean("aicraft_emerald_bomb"),"Emerald bomb throws one tagged shot");
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.ProjectileImpactEvent(balls.get(0),new BlockHitResult(Vec3.atCenterOf(floor),Direction.UP,floor,false)));
        h.assertTrue(h.getLevel().getBlockState(floor).isAir(),"Impact breaks the stone");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_guided(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_guided"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        p.setYRot(0);
        p.setXRot(0);
        var bomb=item("controlled_emerald_bomb__d954ceeb2ab826bd","Управляемая изумрудная бомба");
        p.setItemInHand(InteractionHand.MAIN_HAND,bomb);
        bomb.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var balls=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Snowball.class,new AABB(p.blockPosition()).inflate(8));
        h.assertTrue(bomb.isEmpty()&&balls.size()==1&&balls.get(0).getPersistentData().getBoolean("aicraft_guided_bomb"),"Guided bomb throws one tagged shot");
        p.setYRot(90);
        WorkshopItems.steerBombs(h.getLevel().getServer());
        h.assertTrue(balls.get(0).getDeltaMovement().x<-0.5,"Guided bomb turns toward the player's look");
        var floor=h.absolutePos(new BlockPos(6,1,6));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.ProjectileImpactEvent(balls.get(0),new BlockHitResult(Vec3.atCenterOf(floor),Direction.UP,floor,false)));
        h.assertTrue(h.getLevel().getBlockState(floor).isAir(),"Guided impact breaks the stone");
        h.succeed();
    }
    @GameTest(template="empty",manualOnly=true)
    public static void verify_wbomb(GameTestHelper h) {
        GlobalTestReporter.replaceWith(new com.watermelon0117.aicraft.nativecode.NativeTestReporter("item_wbomb"));
        var p=NativeTestSupport.player(h,new BlockPos(2,2,2));
        var floor=h.absolutePos(new BlockPos(6,1,6));
        h.getLevel().setBlockAndUpdate(floor,Blocks.STONE.defaultBlockState());
        h.getLevel().setBlockAndUpdate(floor.above(),Blocks.FIRE.defaultBlockState());
        var pig=new net.minecraft.world.entity.animal.Pig(net.minecraft.world.entity.EntityType.PIG,h.getLevel());
        pig.setPos(Vec3.atCenterOf(floor.above()));
        pig.setRemainingFireTicks(80);
        h.getLevel().addFreshEntity(pig);
        var bomb=item("water_bomb__1a453b67373ecb8a","Водяная бомба");
        p.setItemInHand(InteractionHand.MAIN_HAND,bomb);
        bomb.use(h.getLevel(),p,InteractionHand.MAIN_HAND);
        var balls=h.getLevel().getEntitiesOfClass(net.minecraft.world.entity.projectile.Snowball.class,new AABB(p.blockPosition()).inflate(8));
        h.assertTrue(bomb.isEmpty()&&balls.size()==1&&balls.get(0).getPersistentData().getBoolean("aicraft_water_bomb"),"Water bomb throws one tagged shot");
        net.neoforged.neoforge.common.NeoForge.EVENT_BUS.post(new net.neoforged.neoforge.event.entity.ProjectileImpactEvent(balls.get(0),new BlockHitResult(Vec3.atCenterOf(floor.above()),Direction.UP,floor.above(),false)));
        h.assertTrue(h.getLevel().getBlockState(floor.above()).isAir()&&pig.getRemainingFireTicks()<=0&&h.getLevel().getBlockState(floor).is(Blocks.STONE),"Splash puts out fire and leaves the stone");
        h.succeed();
    }
    static int dropped(net.minecraft.server.level.ServerLevel level,BlockPos pos,Item item) {
        int count=0;
        for(net.minecraft.world.entity.item.ItemEntity entity:level.getEntitiesOfClass(net.minecraft.world.entity.item.ItemEntity.class,new AABB(pos).inflate(6)))
            if(entity.getItem().is(item)) count+=entity.getItem().getCount();
        return count;
    }
}
