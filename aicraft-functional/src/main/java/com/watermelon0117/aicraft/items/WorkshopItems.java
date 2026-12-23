package com.watermelon0117.aicraft.items;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Locale;
import java.util.Set;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.damagesource.DamageTypes;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.monster.Enemy;
import net.minecraft.world.entity.monster.MagmaCube;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Snowball;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.entity.living.LivingChangeTargetEvent;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.food.FoodProperties;
import net.minecraft.world.item.*;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.event.furnace.FurnaceFuelBurnTimeEvent;
import net.minecraft.world.level.block.entity.CampfireBlockEntity;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingIncomingDamageEvent;

@EventBusSubscriber(modid="aicraft")
public final class WorkshopItems {
    public static String kind(ItemStack s) {
        if(!MainItem.isMainItem(s)) return "";
        var d=MainItem.getAICraftData(s);String id=d.getString("id"),name=d.getString("name").toLowerCase(Locale.ROOT).replace('ё','е').strip();
        if(id.equals("Birch Pickaxe__f860aad407c67a04")||name.equals("березовая кирка")) return "pickaxe";
        if(id.equals("Wooden Mallet__e6100425ad80ff8a")||name.equals("деревянная киянка")) return "mallet";
        if(id.equals("Tallow Wick__a282184927ca2558")||name.equals("сальный фитиль")) return "wick";
        if(id.equals("Wooden Sticks__853b9bd1eb056fa1")||name.equals("деревянные палочки")) return "sticks";
        if(id.equals("Wooden Raft__e746ea2042ea5199")||name.equals("деревянный плот")||name.equals("плот")) return "raft";
        if(id.equals("Fire Starting Kit__cadfe49f966294af")||name.equals("набор для розжига")) return "tinder";
        if(id.equals("Stone Ring Campfire__d356c4509ad2970b")||name.equals("костер с каменным ободом")) return "campfire";
        if(id.equals("Animal Fat__67fea47603e3450f")||name.equals("животный жир")) return "fat";
        if(id.equals("Flint Abrasive Powder__a3c9c7418d4e043a")||name.equals("абразивный кремневый порошок")) return "abrasive";
        if(id.equals("Incendiary Trap__c8796c95dfd23310")||name.equals("зажигательная ловушка")) return "trap";
        if(id.equals("IronWire__d500fea9af3adfe3")||name.equals("железная проволока")) return "wire";
        if(id.equals("Wire Snare__3dffd016c08fc5d9")||name.equals("проволочная петля")) return "snare";
        if(id.equals("Incendiary Venom Flask__464b81195f553f67")||name.equals("флакон огненного яда")) return "venom";
        if(id.equals("Magma Companion Egg__1b694b6d914ab4da")||name.equals("яйцо магмового питомца")) return "pet";
        if(id.equals("Threaded Needle__50e11750da31fea4")||name.equals("иголка с ниткой")) return "needle";
        if(id.equals("russian_flag__32a0bf48a63d8770")||name.equals("российский флаг")) return "flag";
        if(id.equals("patriotic_collage__cbb1881f6538d5a5")||name.equals("патриотический коллаж")) return "collage";
        if(id.equals("blue_yellow_rug__f691802f39c7d3be")||name.equals("сине-желтый ковер")) return "rug";
        if(id.equals("flag__465fdbca458fdd5e")||name.equals("флаг")) return "plainflag";
        if(id.equals("blue_yellow_flag__e641414be798b452")||name.equals("сине-желтый флаг")) return "blueyellow";
        if(id.equals("powder_cartridge__87da7198e4f19df2")||name.equals("пороховой патрон")) return "cartridge";
        if(id.equals("controlled_emerald_bomb__d954ceeb2ab826bd")||name.equals("управляемая изумрудная бомба")) return "guided";
        if(id.equals("emerald_bomb__185687456912eecb")||name.equals("изумрудная бомба")) return "ebomb";
        if(id.equals("water_bomb__1a453b67373ecb8a")||name.equals("водяная бомба")) return "waterbomb";
        if(id.equals("iron_encased_charge__80177a6276b5e2c7")||name.equals("заряд в железном корпусе")) return "ironcharge";
        if(id.equals("reinforced_quarry_charge__1040a4a790ef6eed")||name.equals("усиленный карьерный заряд")) return "reinforced";
        if(id.equals("quarry_charge__9c8708fe6f621d37")||name.equals("карьерный заряд")) return "quarry";
        if(id.equals("compressed_tnt__e2c57479ea5f1bd8")||name.equals("спрессованный динамит")) return "dynamite";
        if(id.equals("green_iron_ore__fa42459226a7769f")||name.equals("зеленая железная руда")) return "greenore";
        if(id.equals("lime_iron_granules__2682ca19265034cf")||name.equals("салатовые железные гранулы")) return "granules";
        return "";
    }
    public static boolean tool(ItemStack s) {return kind(s).equals("pickaxe")||kind(s).equals("mallet");}
    public static boolean tinder(ItemStack s) {return kind(s).equals("tinder");}
    public static void prepare(ItemStack s) {
        String k=kind(s);
        if(k.equals("fat")&&!s.has(DataComponents.FOOD))
            s.set(DataComponents.FOOD,new FoodProperties.Builder().nutrition(2).saturationModifier(0.2F).build());
        if(!tool(s)&&!k.equals("tinder")) return;
        s.set(DataComponents.MAX_STACK_SIZE,1);
        s.set(DataComponents.MAX_DAMAGE,k.equals("tinder")?64:96);
        if(!s.has(DataComponents.DAMAGE)) s.set(DataComponents.DAMAGE,0);
    }
    public static InteractionResult placeFlag(UseOnContext context) {
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        if(!(context.getLevel() instanceof ServerLevel level)) return InteractionResult.PASS;
        return placePatternedBanner(context,banner(level,"Российский флаг",true));
    }
    public static InteractionResult placePlainFlag(UseOnContext context) {
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        if(!(context.getLevel() instanceof ServerLevel level)) return InteractionResult.PASS;
        return placePatternedBanner(context,banner(level,"Флаг",false));
    }
    public static InteractionResult placeBlueYellowFlag(UseOnContext context) {
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        if(!(context.getLevel() instanceof ServerLevel level)) return InteractionResult.PASS;
        var lookup=level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BANNER_PATTERN);
        ItemStack banner=new ItemStack(Items.WHITE_BANNER);
        banner.set(DataComponents.BANNER_PATTERNS,new net.minecraft.world.level.block.entity.BannerPatternLayers.Builder()
            .add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.HALF_HORIZONTAL),net.minecraft.world.item.DyeColor.BLUE)
            .add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.HALF_HORIZONTAL_MIRROR),net.minecraft.world.item.DyeColor.YELLOW)
            .build());
        banner.set(DataComponents.CUSTOM_NAME,Component.literal("Сине-жёлтый флаг").withStyle(style->style.withItalic(false)));
        return placePatternedBanner(context,banner);
    }
    public static InteractionResult placeCollage(UseOnContext context) {
        Player player=context.getPlayer();
        if(player==null) return InteractionResult.PASS;
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        ServerLevel level=(ServerLevel)context.getLevel();
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        if(!level.getBlockState(spot).isAir()) {
            player.displayClientMessage(Component.literal("Нужна пустая клетка у стены."),true);
            return InteractionResult.FAIL;
        }
        var frame=new net.minecraft.world.entity.decoration.ItemFrame(level,spot,context.getClickedFace());
        if(!frame.survives()) {
            player.displayClientMessage(Component.literal("Рамка здесь не держится."),true);
            return InteractionResult.FAIL;
        }
        ItemStack picture=banner(level,"Патриотический коллаж",true);
        frame.setItem(picture,false);
        frame.setCustomName(Component.literal("Патриотический коллаж"));
        if(!level.addFreshEntity(frame)) return InteractionResult.FAIL;
        context.getItemInHand().shrink(1);
        frame.playPlacementSound();
        return InteractionResult.CONSUME;
    }
    public static InteractionResult placeRug(UseOnContext context) {
        Player player=context.getPlayer();
        if(player==null) return InteractionResult.PASS;
        Level level=context.getLevel();
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        BlockState blue=Blocks.BLUE_CARPET.defaultBlockState();
        if(!level.getBlockState(spot).canBeReplaced()||!blue.canSurvive(level,spot)) {
            player.displayClientMessage(Component.literal("Нужна пустая клетка над твёрдым блоком."),true);
            return InteractionResult.FAIL;
        }
        if(level.isClientSide()) return InteractionResult.SUCCESS;
        BlockPos next=spot.relative(player.getDirection());
        BlockState yellow=Blocks.YELLOW_CARPET.defaultBlockState();
        boolean pair=level.getBlockState(next).canBeReplaced()&&yellow.canSurvive(level,next);
        level.setBlockAndUpdate(spot,blue);
        if(pair) level.setBlockAndUpdate(next,yellow);
        context.getItemInHand().shrink(1);
        level.playSound(null,spot,SoundEvents.WOOL_PLACE,SoundSource.BLOCKS,0.8F,1F);
        if(!pair) player.displayClientMessage(Component.literal("Рядом нет места для жёлтой половины."),true);
        return InteractionResult.CONSUME;
    }
    static ItemStack banner(ServerLevel level,String name,boolean tricolor) {
        var lookup=level.registryAccess().lookupOrThrow(net.minecraft.core.registries.Registries.BANNER_PATTERN);
        ItemStack banner=new ItemStack(Items.WHITE_BANNER);
        var layers=new net.minecraft.world.level.block.entity.BannerPatternLayers.Builder();
        if(tricolor) {
            layers.add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.STRIPE_CENTER),net.minecraft.world.item.DyeColor.BLUE);
            layers.add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.STRIPE_BOTTOM),net.minecraft.world.item.DyeColor.RED);
        } else {
            layers.add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.STRIPE_TOP),net.minecraft.world.item.DyeColor.RED);
            layers.add(lookup.getOrThrow(net.minecraft.world.level.block.entity.BannerPatterns.STRIPE_BOTTOM),net.minecraft.world.item.DyeColor.RED);
        }
        banner.set(DataComponents.BANNER_PATTERNS,layers.build());
        banner.set(DataComponents.CUSTOM_NAME,Component.literal(name).withStyle(style->style.withItalic(false)));
        return banner;
    }
    static InteractionResult placePatternedBanner(UseOnContext context,ItemStack banner) {
        ServerLevel level=(ServerLevel)context.getLevel();
        InteractionResult result=Items.WHITE_BANNER.useOn(context);
        if(!result.consumesAction()) return result;
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        if(!(level.getBlockEntity(spot) instanceof net.minecraft.world.level.block.entity.BannerBlockEntity)) spot=context.getClickedPos();
        if(level.getBlockEntity(spot) instanceof net.minecraft.world.level.block.entity.BannerBlockEntity placed) {
            placed.fromItem(banner,net.minecraft.world.item.DyeColor.WHITE);
            placed.setChanged();
            level.sendBlockUpdated(spot,level.getBlockState(spot),level.getBlockState(spot),3);
        }
        return result;
    }
    static boolean rugPair(Level level,BlockPos pos) {
        BlockState state=level.getBlockState(pos);
        Block other=state.is(Blocks.BLUE_CARPET)?Blocks.YELLOW_CARPET:state.is(Blocks.YELLOW_CARPET)?Blocks.BLUE_CARPET:null;
        if(other==null) return false;
        for(net.minecraft.core.Direction direction:net.minecraft.core.Direction.Plane.HORIZONTAL)
            if(level.getBlockState(pos.relative(direction)).is(other)) return true;
        return false;
    }
    static void boostRugs(ServerLevel level) {
        for(Player player:level.players()) boostRug(player);
    }
    static void boostRug(Player player) {
        BlockPos feet=player.blockPosition();
        if(rugPair(player.level(),feet)||rugPair(player.level(),feet.below()))
            player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED,40,0,true,false));
    }
    public static InteractionResult placeQuarry(UseOnContext context) {return blastQuarry(context,1,4);}
    public static InteractionResult placeReinforcedQuarry(UseOnContext context) {return blastQuarry(context,2,6);}
    public static InteractionResult placeIronCharge(UseOnContext context) {return blastQuarry(context,0,8);}
    static InteractionResult blastQuarry(UseOnContext context,int radius,int depth) {
        Player player=context.getPlayer();
        if(player==null) return InteractionResult.PASS;
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        ServerLevel level=(ServerLevel)context.getLevel();
        net.minecraft.core.Direction into=context.getClickedFace().getOpposite();
        net.minecraft.core.Direction side1=into.getAxis()==net.minecraft.core.Direction.Axis.Y?net.minecraft.core.Direction.NORTH:net.minecraft.core.Direction.UP;
        net.minecraft.core.Direction side2=into.getAxis()==net.minecraft.core.Direction.Axis.Y?net.minecraft.core.Direction.EAST:into.getClockWise();
        BlockPos start=context.getClickedPos();
        ItemStack tool=new ItemStack(Items.DIAMOND_PICKAXE);
        int broken=0;
        for(int i=0;i<depth;i++) for(int a=-radius;a<=radius;a++) for(int b=-radius;b<=radius;b++) {
            BlockPos pos=start.relative(into,i).relative(side1,a).relative(side2,b);
            BlockState state=level.getBlockState(pos);
            if(!quarryBlock(state)) continue;
            Block.dropResources(state,level,pos,level.getBlockEntity(pos),player,tool);
            level.setBlockAndUpdate(pos,Blocks.AIR.defaultBlockState());
            broken++;
        }
        if(broken==0) {
            player.displayClientMessage(Component.literal("Заряд берёт только камень и руду."),true);
            return InteractionResult.FAIL;
        }
        context.getItemInHand().shrink(1);
        level.playSound(null,start,SoundEvents.GENERIC_EXPLODE.value(),SoundSource.BLOCKS,0.7F,1.2F);
        level.sendParticles(ParticleTypes.EXPLOSION,start.getX()+.5,start.getY()+.5,start.getZ()+.5,4,.3,.3,.3,.01);
        return InteractionResult.CONSUME;
    }
    static boolean quarryBlock(BlockState state) {
        if(state.hasBlockEntity()||state.isAir()) return false;
        return state.is(net.minecraft.tags.BlockTags.BASE_STONE_OVERWORLD)||state.is(net.minecraft.tags.BlockTags.BASE_STONE_NETHER)
            ||state.is(net.minecraft.tags.BlockTags.COAL_ORES)||state.is(net.minecraft.tags.BlockTags.IRON_ORES)||state.is(net.minecraft.tags.BlockTags.COPPER_ORES)
            ||state.is(net.minecraft.tags.BlockTags.GOLD_ORES)||state.is(net.minecraft.tags.BlockTags.REDSTONE_ORES)||state.is(net.minecraft.tags.BlockTags.LAPIS_ORES)
            ||state.is(net.minecraft.tags.BlockTags.DIAMOND_ORES)||state.is(net.minecraft.tags.BlockTags.EMERALD_ORES)
            ||state.is(Blocks.COBBLESTONE)||state.is(Blocks.COBBLED_DEEPSLATE)||state.is(Blocks.OBSIDIAN)
            ||state.is(Blocks.END_STONE)||state.is(Blocks.ANCIENT_DEBRIS)||state.is(Blocks.MAGMA_BLOCK)
            ||state.is(Blocks.CALCITE)||state.is(Blocks.DRIPSTONE_BLOCK);
    }
    public static InteractionResult placeDynamite(UseOnContext context) {
        Player player=context.getPlayer();
        if(player==null) return InteractionResult.PASS;
        if(context.getLevel().isClientSide()) return InteractionResult.SUCCESS;
        ServerLevel level=(ServerLevel)context.getLevel();
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        if(!level.getBlockState(spot).canBeReplaced()) {
            player.displayClientMessage(Component.literal("Нужна пустая клетка для динамита."),true);
            return InteractionResult.FAIL;
        }
        BLASTS.add(new Blast(level.dimension(),spot.getX()+.5,spot.getY()+.5,spot.getZ()+.5,level.getGameTime()+20,6F));
        context.getItemInHand().shrink(1);
        level.playSound(null,spot,SoundEvents.TNT_PRIMED,SoundSource.BLOCKS,1F,1F);
        level.sendParticles(ParticleTypes.SMOKE,spot.getX()+.5,spot.getY()+.5,spot.getZ()+.5,8,.1,.1,.1,.01);
        return InteractionResult.CONSUME;
    }
    private static final java.util.ArrayList<Blast> BLASTS=new java.util.ArrayList<>();
    private static final class Blast {
        final net.minecraft.resources.ResourceKey<Level> dimension;
        final double x,y,z;
        long when;
        final float power;
        Blast(net.minecraft.resources.ResourceKey<Level> dimension,double x,double y,double z,long when,float power) {
            this.dimension=dimension;this.x=x;this.y=y;this.z=z;this.when=when;this.power=power;
        }
    }
    static void blastDue(net.minecraft.server.MinecraftServer server) {
        java.util.Iterator<Blast> it=BLASTS.iterator();
        while(it.hasNext()) {
            Blast blast=it.next();
            ServerLevel level=server.getLevel(blast.dimension);
            if(level==null) {it.remove();continue;}
            if(level.getGameTime()<blast.when) continue;
            it.remove();
            level.explode(null,blast.x,blast.y,blast.z,blast.power,false,Level.ExplosionInteraction.TNT);
        }
    }
    static void forceBlasts(ServerLevel level) {
        for(Blast blast:BLASTS) if(blast.dimension.equals(level.dimension())) blast.when=0;
        blastDue(level.getServer());
    }
    public static InteractionResult placeCampfire(UseOnContext context) {
        InteractionResult result=Items.CAMPFIRE.useOn(context);
        if(!result.consumesAction()||context.getLevel().isClientSide()) return result;
        Level level=context.getLevel();
        BlockPos pos=context.getClickedPos();
        if(!level.getBlockState(pos).is(Blocks.CAMPFIRE)) pos=pos.relative(context.getClickedFace());
        if(level.getBlockEntity(pos) instanceof CampfireBlockEntity fire) {
            fire.getPersistentData().putBoolean("aicraft_stone_ring",true);
            fire.setChanged();
        }
        return result;
    }
    @SubscribeEvent
    public static void fuel(FurnaceFuelBurnTimeEvent event) {
        if(kind(event.getItemStack()).equals("fat")) event.setBurnTime(1600);
    }
    public static InteractionResult grind(UseOnContext context) {
        BlockState state=context.getLevel().getBlockState(context.getClickedPos());
        Block product=state.is(Blocks.GRAVEL)?Blocks.SAND
            :state.is(Blocks.STONE)||state.is(Blocks.COBBLESTONE)||state.is(Blocks.DEEPSLATE)||state.is(Blocks.COBBLED_DEEPSLATE)
                ||state.is(Blocks.ANDESITE)||state.is(Blocks.DIORITE)||state.is(Blocks.GRANITE)?Blocks.GRAVEL:null;
        if(product==null) return InteractionResult.PASS;
        if(!context.getLevel().isClientSide()) {
            context.getLevel().setBlockAndUpdate(context.getClickedPos(),product.defaultBlockState());
            context.getItemInHand().shrink(1);
            context.getLevel().playSound(null,context.getClickedPos(),SoundEvents.GRINDSTONE_USE,SoundSource.BLOCKS,0.7F,1.2F);
        }
        return InteractionResult.sidedSuccess(context.getLevel().isClientSide());
    }
    @SubscribeEvent
    public static void containRingFire(LivingIncomingDamageEvent event) {
        if(!event.getSource().is(DamageTypes.CAMPFIRE)) return;
        var entity=event.getEntity();
        BlockPos feet=entity.blockPosition();
        if(stoneRing(entity.level(),feet)||stoneRing(entity.level(),feet.below())) event.setCanceled(true);
    }
    static boolean stoneRing(Level level, BlockPos pos) {
        return level.getBlockEntity(pos) instanceof CampfireBlockEntity fire && fire.getPersistentData().getBoolean("aicraft_stone_ring");
    }
    public static InteractionResultHolder<ItemStack> use(Player p,ItemStack s,net.minecraft.world.InteractionHand hand) {
        String k=kind(s);
        if(k.equals("raft")) return Items.BAMBOO_RAFT.use(p.level(),p,hand);
        if(k.equals("pickaxe")||k.equals("wick")||k.equals("tinder")||k.equals("campfire")||k.equals("trap")||k.equals("wire")||k.equals("snare")||k.equals("flag")||k.equals("plainflag")||k.equals("collage")||k.equals("rug")||k.equals("blueyellow")||k.equals("quarry")||k.equals("reinforced")||k.equals("ironcharge")||k.equals("dynamite")) return InteractionResultHolder.pass(s);
        if(k.equals("venom")) return throwVenom(p,s);
        if(k.equals("cartridge")) return fireCartridge(p,s);
        if(k.equals("ebomb")) return throwEmeraldBomb(p,s);
        if(k.equals("guided")) return throwGuidedBomb(p,s);
        if(k.equals("waterbomb")) return throwWaterBomb(p,s);
        if(k.equals("pet")) return hatchPet(p,s);
        if(k.equals("needle")) return sew(p,s,hand);
        if(k.equals("fat")) {
            prepare(s);
            if(!p.canEat(false)) return InteractionResultHolder.pass(s);
            p.startUsingItem(hand);
            return InteractionResultHolder.consume(s);
        }
        if(k.equals("abrasive")) return polish(p,s,hand);
        if(k.equals("greenore")) return crushOre(p,s);
        if(k.equals("granules")) return pressGranules(p,s);
        if(p.level().isClientSide) return InteractionResultHolder.success(s);
        if(k.equals("sticks")) {
            s.shrink(1);give(p,new ItemStack(Items.STICK,4));
            return InteractionResultHolder.consume(s);
        }
        if(p.getPersistentData().getLong("aicraft:mallet_ready")>p.level().getGameTime()) return InteractionResultHolder.fail(s);
        ItemStack cobble=ItemStack.EMPTY;
        for(int i=0;i<p.getInventory().getContainerSize();i++) if(p.getInventory().getItem(i).is(Items.COBBLESTONE)) {cobble=p.getInventory().getItem(i);break;}
        if(cobble.isEmpty()) {p.displayClientMessage(Component.literal("Для дробления нужен булыжник в инвентаре."),true);return InteractionResultHolder.fail(s);}
        prepare(s);cobble.shrink(1);give(p,new ItemStack(Items.GRAVEL));
        s.hurtAndBreak(1,p,net.minecraft.world.entity.LivingEntity.getSlotForHand(hand));
        p.getPersistentData().putLong("aicraft:mallet_ready",p.level().getGameTime()+20);
        p.level().playSound(null,p.blockPosition(),net.minecraft.sounds.SoundEvents.STONE_BREAK,net.minecraft.sounds.SoundSource.PLAYERS,.7F,.7F);
        return InteractionResultHolder.consume(s);
    }
    private static InteractionResultHolder<ItemStack> polish(Player p,ItemStack powder,net.minecraft.world.InteractionHand hand) {
        ItemStack tool=p.getItemInHand(hand==net.minecraft.world.InteractionHand.MAIN_HAND?net.minecraft.world.InteractionHand.OFF_HAND:net.minecraft.world.InteractionHand.MAIN_HAND);
        if(!tool.isDamageableItem()||tool.getDamageValue()<=0||kind(tool).equals("abrasive")) {
            p.displayClientMessage(Component.literal("ПКМ по камню, булыжнику или гравию. Либо держи повреждённый инструмент в другой руке."),true);
            return InteractionResultHolder.fail(powder);
        }
        if(p.level().isClientSide()) return InteractionResultHolder.success(powder);
        tool.setDamageValue(Math.max(0,tool.getDamageValue()-32));
        powder.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.GRINDSTONE_USE,SoundSource.PLAYERS,0.8F,1F);
        return InteractionResultHolder.consume(powder);
    }
    private static InteractionResultHolder<ItemStack> crushOre(Player p,ItemStack ore) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(ore);
        ore.shrink(1);
        give(p,new ItemStack(Items.RAW_IRON));
        p.level().playSound(null,p.blockPosition(),SoundEvents.CALCITE_BREAK,SoundSource.PLAYERS,0.8F,0.8F);
        return InteractionResultHolder.consume(ore);
    }
    private static InteractionResultHolder<ItemStack> pressGranules(Player p,ItemStack granules) {
        int have=countKind(p,"granules");
        if(have<9) {
            p.displayClientMessage(Component.literal("Нужно 9 гранул в инвентаре, сейчас "+have+"."),true);
            return InteractionResultHolder.fail(granules);
        }
        if(p.level().isClientSide()) return InteractionResultHolder.success(granules);
        consumeKind(p,"granules",9);
        give(p,new ItemStack(Items.IRON_INGOT));
        p.level().playSound(null,p.blockPosition(),SoundEvents.GRINDSTONE_USE,SoundSource.PLAYERS,0.8F,0.6F);
        return InteractionResultHolder.consume(granules);
    }
    private static int countKind(Player p,String kind) {
        int count=0;
        for(int i=0;i<p.getInventory().getContainerSize();i++) {
            ItemStack stack=p.getInventory().getItem(i);
            if(kind(stack).equals(kind)) count+=stack.getCount();
        }
        return count;
    }
    private static void consumeKind(Player p,String kind,int amount) {
        for(int i=0;i<p.getInventory().getContainerSize()&&amount>0;i++) {
            ItemStack stack=p.getInventory().getItem(i);
            if(!kind(stack).equals(kind)) continue;
            int take=Math.min(amount,stack.getCount());
            stack.shrink(take);
            amount-=take;
        }
    }
    private static boolean sewable(ItemStack stack) {
        return stack.is(Items.LEATHER_HELMET)||stack.is(Items.LEATHER_CHESTPLATE)||stack.is(Items.LEATHER_LEGGINGS)||stack.is(Items.LEATHER_BOOTS)||stack.is(Items.ELYTRA);
    }
    private static InteractionResultHolder<ItemStack> sew(Player p,ItemStack needle,net.minecraft.world.InteractionHand hand) {
        ItemStack piece=p.getItemInHand(hand==net.minecraft.world.InteractionHand.MAIN_HAND?net.minecraft.world.InteractionHand.OFF_HAND:net.minecraft.world.InteractionHand.MAIN_HAND);
        if(!sewable(piece)||piece.getDamageValue()<=0) {
            p.displayClientMessage(Component.literal("Держи повреждённую кожаную броню или элитры в другой руке."),true);
            return InteractionResultHolder.fail(needle);
        }
        if(p.level().isClientSide()) return InteractionResultHolder.success(needle);
        piece.setDamageValue(Math.max(0,piece.getDamageValue()-40));
        needle.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.WOOL_PLACE,SoundSource.PLAYERS,0.7F,1.4F);
        return InteractionResultHolder.consume(needle);
    }
    private static void give(Player p,ItemStack output) {if(!p.getInventory().add(output)) p.drop(output,false);p.getInventory().setChanged();}
    public static InteractionResult placeSnare(UseOnContext context) {
        Level level=context.getLevel();
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        if(!level.getBlockState(spot).isAir()||level.getBlockState(spot.below()).isAir()) {
            if(context.getPlayer()!=null) context.getPlayer().displayClientMessage(Component.literal("Нужна пустая клетка над твёрдым блоком."),true);
            return InteractionResult.FAIL;
        }
        if(level.isClientSide()) return InteractionResult.SUCCESS;
        ServerLevel server=(ServerLevel)level;
        if(!Traps.get(server).add(spot,server.getGameTime()+40,true)) {
            if(context.getPlayer()!=null) context.getPlayer().displayClientMessage(Component.literal("Здесь уже есть ловушка."),true);
            return InteractionResult.FAIL;
        }
        context.getItemInHand().shrink(1);
        server.playSound(null,spot,SoundEvents.CHAIN_PLACE,SoundSource.BLOCKS,0.7F,1.3F);
        server.sendParticles(ParticleTypes.CRIT,spot.getX()+.5,spot.getY()+.2,spot.getZ()+.5,6,.2,.05,.2,.05);
        return InteractionResult.CONSUME;
    }
    private static InteractionResultHolder<ItemStack> throwVenom(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        Snowball ball=new Snowball(p.level(),p);
        ball.getPersistentData().putBoolean("aicraft_venom",true);
        ball.shootFromRotation(p,p.getXRot(),p.getYRot(),0,0.8F,1);
        p.level().addFreshEntity(ball);
        s.shrink(1);
        give(p,new ItemStack(Items.GLASS_BOTTLE));
        p.level().playSound(null,p.blockPosition(),SoundEvents.SPLASH_POTION_THROW,SoundSource.PLAYERS,0.6F,0.8F);
        return InteractionResultHolder.consume(s);
    }
    @SubscribeEvent
    public static void venomImpact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof Snowball ball)||!ball.getPersistentData().getBoolean("aicraft_venom")) return;
        if(!(ball.level() instanceof ServerLevel level)) return;
        var hit=event.getRayTraceResult().getLocation();
        for(LivingEntity entity:level.getEntitiesOfClass(LivingEntity.class,new AABB(hit,hit).inflate(2.5),e->e.isAlive()&&!e.isSpectator())) {
            entity.addEffect(new MobEffectInstance(MobEffects.POISON,160,0));
            entity.setRemainingFireTicks(80);
        }
        level.playSound(null,BlockPos.containing(hit),SoundEvents.SPLASH_POTION_BREAK,SoundSource.NEUTRAL,0.8F,1F);
        level.sendParticles(ParticleTypes.FLAME,hit.x,hit.y,hit.z,12,.4,.2,.4,.02);
    }
    private static InteractionResultHolder<ItemStack> fireCartridge(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        Snowball ball=new Snowball(p.level(),p);
        ball.getPersistentData().putBoolean("aicraft_cartridge",true);
        ball.shootFromRotation(p,p.getXRot(),p.getYRot(),0,1.5F,1);
        p.level().addFreshEntity(ball);
        s.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.CROSSBOW_SHOOT,SoundSource.PLAYERS,0.7F,1.4F);
        return InteractionResultHolder.consume(s);
    }
    @SubscribeEvent
    public static void cartridgeImpact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof Snowball ball)||!ball.getPersistentData().getBoolean("aicraft_cartridge")) return;
        if(!(ball.level() instanceof ServerLevel level)) return;
        var hit=event.getRayTraceResult().getLocation();
        level.explode(ball,hit.x,hit.y,hit.z,1.5F,Level.ExplosionInteraction.NONE);
    }
    private static InteractionResultHolder<ItemStack> throwEmeraldBomb(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        Snowball ball=new Snowball(p.level(),p);
        ball.getPersistentData().putBoolean("aicraft_emerald_bomb",true);
        ball.shootFromRotation(p,p.getXRot(),p.getYRot(),0,1.2F,1);
        p.level().addFreshEntity(ball);
        s.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.TNT_PRIMED,SoundSource.PLAYERS,0.6F,1.4F);
        return InteractionResultHolder.consume(s);
    }
    @SubscribeEvent
    public static void emeraldBombImpact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof Snowball ball)) return;
        boolean emerald=ball.getPersistentData().getBoolean("aicraft_emerald_bomb");
        boolean guided=ball.getPersistentData().getBoolean("aicraft_guided_bomb");
        if(!emerald&&!guided) return;
        if(!(ball.level() instanceof ServerLevel level)) return;
        var hit=event.getRayTraceResult().getLocation();
        level.explode(ball,hit.x,hit.y,hit.z,3F,false,Level.ExplosionInteraction.TNT);
        level.sendParticles(ParticleTypes.HAPPY_VILLAGER,hit.x,hit.y,hit.z,16,.6,.4,.6,.02);
    }
    private static final java.util.ArrayList<java.util.UUID> GUIDED=new java.util.ArrayList<>();
    private static InteractionResultHolder<ItemStack> throwGuidedBomb(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        Snowball ball=new Snowball(p.level(),p);
        ball.getPersistentData().putBoolean("aicraft_guided_bomb",true);
        ball.shootFromRotation(p,p.getXRot(),p.getYRot(),0,1.15F,1);
        p.level().addFreshEntity(ball);
        GUIDED.add(ball.getUUID());
        s.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.TNT_PRIMED,SoundSource.PLAYERS,0.6F,1.6F);
        return InteractionResultHolder.consume(s);
    }
    static void steerBombs(net.minecraft.server.MinecraftServer server) {
        java.util.Iterator<java.util.UUID> it=GUIDED.iterator();
        while(it.hasNext()) {
            net.minecraft.world.entity.Entity found=null;
            java.util.UUID id=it.next();
            for(ServerLevel level:server.getAllLevels()) {found=level.getEntity(id);if(found!=null) break;}
            if(!(found instanceof Snowball ball)||!ball.isAlive()||!ball.getPersistentData().getBoolean("aicraft_guided_bomb")) {it.remove();continue;}
            if(!(ball.getOwner() instanceof Player player)) continue;
            var aim=player.getLookAngle();
            var velocity=ball.getDeltaMovement().scale(0.45).add(aim.scale(0.7));
            if(velocity.lengthSqr()<1.0E-4) velocity=aim;
            ball.setDeltaMovement(velocity.normalize().scale(1.15));
        }
    }
    private static InteractionResultHolder<ItemStack> throwWaterBomb(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        Snowball ball=new Snowball(p.level(),p);
        ball.getPersistentData().putBoolean("aicraft_water_bomb",true);
        ball.shootFromRotation(p,p.getXRot(),p.getYRot(),0,1.2F,1);
        p.level().addFreshEntity(ball);
        s.shrink(1);
        p.level().playSound(null,p.blockPosition(),SoundEvents.BUCKET_EMPTY,SoundSource.PLAYERS,0.7F,1.2F);
        return InteractionResultHolder.consume(s);
    }
    @SubscribeEvent
    public static void waterBombImpact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof Snowball ball)||!ball.getPersistentData().getBoolean("aicraft_water_bomb")) return;
        if(!(ball.level() instanceof ServerLevel level)) return;
        var hit=event.getRayTraceResult().getLocation();
        BlockPos center=BlockPos.containing(hit);
        for(BlockPos pos:BlockPos.betweenClosed(center.offset(-2,-2,-2),center.offset(2,2,2))) {
            BlockPos at=pos.immutable();
            BlockState state=level.getBlockState(at);
            if(state.is(Blocks.FIRE)||state.is(Blocks.SOUL_FIRE)) level.setBlockAndUpdate(at,Blocks.AIR.defaultBlockState());
            else if(state.is(Blocks.CAMPFIRE)&&state.getValue(net.minecraft.world.level.block.CampfireBlock.LIT))
                level.setBlockAndUpdate(at,state.setValue(net.minecraft.world.level.block.CampfireBlock.LIT,false));
        }
        for(LivingEntity entity:level.getEntitiesOfClass(LivingEntity.class,new AABB(hit,hit).inflate(2.5),e->e.isAlive()&&!e.isSpectator())) {
            entity.setRemainingFireTicks(0);
            if(entity.getType()==EntityType.BLAZE||entity.getType()==EntityType.ENDERMAN) entity.hurt(level.damageSources().drown(),4);
        }
        level.playSound(null,center,SoundEvents.BUCKET_EMPTY,SoundSource.NEUTRAL,0.8F,1F);
        level.sendParticles(ParticleTypes.SPLASH,hit.x,hit.y,hit.z,20,.5,.3,.5,.02);
    }
    private static InteractionResultHolder<ItemStack> hatchPet(Player p,ItemStack s) {
        if(p.level().isClientSide()) return InteractionResultHolder.success(s);
        ServerLevel level=(ServerLevel)p.level();
        MagmaCube cube=EntityType.MAGMA_CUBE.create(level);
        if(cube==null) return InteractionResultHolder.fail(s);
        cube.setSize(1,true);
        cube.moveTo(p.getX(),p.getY(),p.getZ(),p.getYRot(),0);
        cube.setPersistenceRequired();
        cube.setCustomName(Component.literal("Магмовый питомец"));
        cube.setCustomNameVisible(true);
        cube.getPersistentData().putUUID("aicraft_owner",p.getUUID());
        level.addFreshEntity(cube);
        s.shrink(1);
        level.playSound(null,p.blockPosition(),SoundEvents.MAGMA_CUBE_SQUISH,SoundSource.NEUTRAL,0.8F,1.2F);
        return InteractionResultHolder.consume(s);
    }
    @SubscribeEvent
    public static void protectOwner(LivingChangeTargetEvent event) {
        if(!(event.getEntity() instanceof MagmaCube cube)||!cube.getPersistentData().hasUUID("aicraft_owner")) return;
        LivingEntity target=event.getNewAboutToBeSetTarget();
        if(target!=null&&(target.getUUID().equals(cube.getPersistentData().getUUID("aicraft_owner"))||target instanceof Player))
            event.setNewAboutToBeSetTarget(null);
    }
    static void guidePets(ServerLevel level) {
        for(MagmaCube cube:level.getEntities(EntityType.MAGMA_CUBE,c->c.getPersistentData().hasUUID("aicraft_owner"))) {
            Player owner=level.getServer().getPlayerList().getPlayer(cube.getPersistentData().getUUID("aicraft_owner"));
            if(owner==null||owner.level()!=level) continue;
            if(cube.distanceTo(owner)>16) cube.teleportTo(owner.getX(),owner.getY(),owner.getZ());
            else if(cube.distanceTo(owner)>4) cube.getNavigation().moveTo(owner,1.1);
            LivingEntity prey=null;
            double best=64;
            for(LivingEntity entity:level.getEntitiesOfClass(LivingEntity.class,cube.getBoundingBox().inflate(8),e->e instanceof Enemy&&e!=cube&&e.isAlive())) {
                double dist=cube.distanceToSqr(entity);
                if(dist<best) {best=dist;prey=entity;}
            }
            if(prey!=null) cube.setTarget(prey);
        }
    }
    public static InteractionResult placeTrap(UseOnContext context) {
        Level level=context.getLevel();
        BlockPos spot=context.getClickedPos().relative(context.getClickedFace());
        if(!level.getBlockState(spot).isAir()||level.getBlockState(spot.below()).isAir()) {
            if(context.getPlayer()!=null) context.getPlayer().displayClientMessage(Component.literal("Нужна пустая клетка над твёрдым блоком."),true);
            return InteractionResult.FAIL;
        }
        if(level.isClientSide()) return InteractionResult.SUCCESS;
        ServerLevel server=(ServerLevel)level;
        Traps traps=Traps.get(server);
        if(!traps.add(spot,server.getGameTime()+40,false)) {
            if(context.getPlayer()!=null) context.getPlayer().displayClientMessage(Component.literal("Здесь уже есть ловушка."),true);
            return InteractionResult.FAIL;
        }
        context.getItemInHand().shrink(1);
        server.playSound(null,spot,SoundEvents.FLINTANDSTEEL_USE,SoundSource.BLOCKS,0.7F,0.6F);
        server.sendParticles(ParticleTypes.FLAME,spot.getX()+.5,spot.getY()+.2,spot.getZ()+.5,8,.2,.05,.2,.01);
        return InteractionResult.CONSUME;
    }
    @SubscribeEvent
    public static void scanTraps(ServerTickEvent.Post event) {
        blastDue(event.getServer());
        steerBombs(event.getServer());
        if(event.getServer().getTickCount()%10!=0) return;
        for(ServerLevel level:event.getServer().getAllLevels()) {scan(level);guidePets(level);boostRugs(level);}
    }
    static void ready(ServerLevel level) {Traps.get(level).ready();}
    static boolean armed(ServerLevel level,BlockPos pos) {return Traps.get(level).has(pos);}
    static void scan(ServerLevel level) {
        Traps traps=Traps.get(level);
        long now=level.getGameTime();
        Iterator<Traps.Trap> it=traps.items.iterator();
        boolean changed=false;
        while(it.hasNext()) {
            Traps.Trap trap=it.next();
            if(!level.getBlockState(trap.pos).isAir()||level.getBlockState(trap.pos.below()).isAir()) {it.remove();changed=true;continue;}
            if(now<trap.ready) continue;
            var hits=level.getEntitiesOfClass(LivingEntity.class,new AABB(trap.pos),e->e.isAlive()&&!e.isSpectator()&&!(e instanceof net.minecraft.world.entity.decoration.ArmorStand));
            if(hits.isEmpty()) {
                level.sendParticles(trap.snare?ParticleTypes.CRIT:ParticleTypes.SMALL_FLAME,trap.pos.getX()+.5,trap.pos.getY()+.15,trap.pos.getZ()+.5,1,.15,.02,.15,0);
                continue;
            }
            LivingEntity victim=hits.get(0);
            if(trap.snare) {
                victim.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN,100,3));
                victim.hurt(level.damageSources().generic(),1);
                level.playSound(null,trap.pos,SoundEvents.CHAIN_PLACE,SoundSource.BLOCKS,0.8F,1.4F);
                level.sendParticles(ParticleTypes.CRIT,trap.pos.getX()+.5,trap.pos.getY()+.4,trap.pos.getZ()+.5,12,.3,.2,.3,.1);
            } else {
                victim.setRemainingFireTicks(80);
                victim.hurt(level.damageSources().inFire(),1);
                level.playSound(null,trap.pos,SoundEvents.FIRECHARGE_USE,SoundSource.BLOCKS,0.8F,1F);
                level.sendParticles(ParticleTypes.FLAME,trap.pos.getX()+.5,trap.pos.getY()+.4,trap.pos.getZ()+.5,16,.3,.2,.3,.02);
            }
            it.remove();changed=true;
        }
        if(changed) traps.setDirty();
    }
    static final class Traps extends SavedData {
        static final class Trap {final BlockPos pos;long ready;final boolean snare;Trap(BlockPos pos,long ready,boolean snare){this.pos=pos;this.ready=ready;this.snare=snare;}}
        // Resolve with the saved-data class. Placement used to be the first load of this type.
        static {Trap.class.getName();}
        final Set<Trap> items=new HashSet<>();
        static Traps get(ServerLevel level) {return level.getDataStorage().computeIfAbsent(new Factory<>(Traps::new,Traps::load),"aicraft_incendiary_traps");}
        boolean has(BlockPos pos) {for(Trap trap:items) if(trap.pos.equals(pos)) return true;return false;}
        boolean add(BlockPos pos,long ready,boolean snare) {if(has(pos)) return false;items.add(new Trap(pos,ready,snare));setDirty();return true;}
        void ready() {for(Trap trap:items) trap.ready=0;setDirty();}
        @Override public CompoundTag save(CompoundTag tag,HolderLookup.Provider registries) {
            ListTag list=new ListTag();
            for(Trap trap:items) {CompoundTag entry=new CompoundTag();entry.putLong("pos",trap.pos.asLong());entry.putLong("ready",trap.ready);entry.putBoolean("snare",trap.snare);list.add(entry);}
            tag.put("traps",list);return tag;
        }
        static Traps load(CompoundTag tag,HolderLookup.Provider registries) {
            Traps traps=new Traps();
            ListTag list=tag.getList("traps",Tag.TAG_COMPOUND);
            for(int i=0;i<list.size();i++) {CompoundTag entry=list.getCompound(i);traps.items.add(new Trap(BlockPos.of(entry.getLong("pos")),entry.getLong("ready"),entry.getBoolean("snare")));}
            return traps;
        }
    }
}
