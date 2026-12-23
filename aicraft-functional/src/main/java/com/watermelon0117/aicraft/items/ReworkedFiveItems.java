package com.watermelon0117.aicraft.items;

import java.util.*;
import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.*;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Snowball;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.*;
import net.minecraft.world.phys.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** New independent mechanics selected from the five saved item identities. */
@EventBusSubscriber(modid="aicraft")
public final class ReworkedFiveItems {
    private static final String SHOT="aicraft_reworked_shot";
    private static final String ACTIVE="aicraft:reworked_guided";
    private static final Set<Item> IRON_GEAR=Set.of(Items.IRON_SWORD,Items.IRON_AXE,Items.IRON_PICKAXE,
        Items.IRON_SHOVEL,Items.IRON_HOE,Items.SHEARS,Items.IRON_HELMET,Items.IRON_CHESTPLATE,Items.IRON_LEGGINGS,Items.IRON_BOOTS);
    public static String kind(ItemStack stack) {
        if(!MainItem.isMainItem(stack))return "";
        var data=MainItem.getAICraftData(stack);
        String id=data.getString("id"),name=data.getString("name").toLowerCase(Locale.ROOT).replace('ё','е').strip();
        if(id.equals("controlled_emerald_bomb__d954ceeb2ab826bd")||name.equals("управляемая изумрудная бомба"))return "guided";
        if(id.equals("water_bomb__1a453b67373ecb8a")||name.equals("водяная бомба"))return "water";
        if(id.equals("emerald_bomb__185687456912eecb")||name.equals("изумрудная бомба"))return "crystal";
        if(id.equals("green_iron_ore__fa42459226a7769f")||name.equals("зеленая железная руда"))return "ore";
        if(id.equals("lime_iron_granules__2682ca19265034cf")||name.equals("салатовые железные гранулы"))return "granules";
        return "";
    }
    public static String usage(ItemStack stack) {
        return switch(kind(stack)) {
            case "guided" -> "ПКМ: запустить за 1 изумруд. Веди взглядом; повторный ПКМ — подрыв. 12 урона, радиус 3,5; автоподрыв через 5 с.";
            case "water" -> "ПКМ: бросить. Всплеск тушит огонь в радиусе 4 и отталкивает существ; ифритам наносит 6 урона. Вода не остаётся.";
            case "crystal" -> "ПКМ: бросить. Кристальный всплеск: 8 урона в радиусе 3 и подсветка целей на 8 с. Блоки сохраняются.";
            case "ore" -> "ПКМ: рудная проба находит ближайшую железную руду в радиусе 8 блоков. Успех расходует 1 пробу; пауза 3 с.";
            case "granules" -> "ПКМ: ремонт железного снаряжения в другой руке на 24 прочности за 1 порцию гранул.";
            default -> "";
        };
    }
    public static InteractionResultHolder<ItemStack> use(Level world,Player p,InteractionHand hand,ItemStack stack) {
        if(!(world instanceof ServerLevel level))return InteractionResultHolder.success(stack);
        String kind=kind(stack);
        if(kind.equals("granules")) {
            ItemStack gear=p.getItemInHand(hand==InteractionHand.MAIN_HAND?InteractionHand.OFF_HAND:InteractionHand.MAIN_HAND);
            if(!IRON_GEAR.contains(gear.getItem())||!gear.isDamaged())return fail(p,stack,"Держи повреждённое железное снаряжение в другой руке.");
            gear.setDamageValue(Math.max(0,gear.getDamageValue()-24));stack.consume(1,p);
            level.playSound(null,p.blockPosition(),SoundEvents.ANVIL_USE,SoundSource.PLAYERS,.45F,1.5F);
            return InteractionResultHolder.consume(stack);
        }
        long now=level.getGameTime();String timer="aicraft:reworked_"+kind+"_ready";
        if(p.getPersistentData().getLong(timer)>now)return InteractionResultHolder.fail(stack);
        if(kind.equals("ore")) {
            BlockPos origin=p.blockPosition(),nearest=null;double distance=Double.MAX_VALUE;
            for(BlockPos pos:BlockPos.betweenClosed(origin.offset(-8,-8,-8),origin.offset(8,8,8))) {
                double d=pos.distSqr(origin);
                if(d<=64&&d<distance&&level.hasChunkAt(pos)&&level.getBlockState(pos).is(BlockTags.IRON_ORES)) {nearest=pos.immutable();distance=d;}
            }
            p.getPersistentData().putLong(timer,now+60);
            if(nearest==null)return fail(p,stack,"В радиусе 8 блоков железной руды не найдено. Проба сохранена.");
            stack.consume(1,p);
            p.displayClientMessage(Component.literal("Железо: X "+nearest.getX()+", Y "+nearest.getY()+", Z "+nearest.getZ()+" ("+Math.round(Math.sqrt(distance))+" м)"),false);
            level.sendParticles(ParticleTypes.HAPPY_VILLAGER,nearest.getX()+.5,nearest.getY()+.5,nearest.getZ()+.5,18,.3,.3,.3,0);
            level.playSound(null,p.blockPosition(),SoundEvents.AMETHYST_BLOCK_CHIME,SoundSource.PLAYERS,.8F,1.1F);
            return InteractionResultHolder.consume(stack);
        }
        if(kind.equals("guided")) {
            var data=p.getPersistentData();
            Entity active=data.hasUUID(ACTIVE)?level.getEntity(data.getUUID(ACTIVE)):null;
            if(active instanceof Snowball shot&&shot.getPersistentData().getString(SHOT).equals("guided")) {
                burst(shot);data.remove(ACTIVE);data.putLong(timer,now+8);
                return InteractionResultHolder.consume(stack);
            }
            data.remove(ACTIVE);
            ItemStack ammo=ItemStack.EMPTY;
            for(int i=0;i<p.getInventory().getContainerSize();i++)if(p.getInventory().getItem(i).is(Items.EMERALD)){ammo=p.getInventory().getItem(i);break;}
            if(ammo.isEmpty()&&!p.getAbilities().instabuild)return fail(p,stack,"Для управляемого заряда нужен 1 изумруд в инвентаре.");
            Snowball shot=launch(level,p,stack,kind);
            if(shot==null)return InteractionResultHolder.fail(stack);
            if(!p.getAbilities().instabuild)ammo.shrink(1);
            data.putUUID(ACTIVE,shot.getUUID());
        } else {
            if(launch(level,p,stack,kind)==null)return InteractionResultHolder.fail(stack);
            stack.consume(1,p);
        }
        p.getInventory().setChanged();p.getPersistentData().putLong(timer,now+8);
        return InteractionResultHolder.consume(stack);
    }
    private static InteractionResultHolder<ItemStack> fail(Player p,ItemStack stack,String reason) {
        p.displayClientMessage(Component.literal(reason),true);return InteractionResultHolder.fail(stack);
    }
    private static Snowball launch(ServerLevel level,Player p,ItemStack stack,String kind) {
        Snowball shot=new Snowball(level,p);
        shot.setItem(new ItemStack(kind.equals("water")?Items.HEART_OF_THE_SEA:Items.EMERALD));
        Vec3 start=p.getEyePosition().add(p.getLookAngle().scale(.45));shot.setPos(start);
        shot.shootFromRotation(p,p.getXRot(),p.getYRot(),0,kind.equals("guided")?.65F:1.2F,.2F);
        shot.getPersistentData().putString(SHOT,kind);shot.getPersistentData().putLong("reworked_expires",level.getGameTime()+100);
        shot.setNoGravity(kind.equals("guided"));
        if(!level.addFreshEntity(shot))return null;
        level.playSound(null,p.blockPosition(),SoundEvents.SNOWBALL_THROW,SoundSource.PLAYERS,.8F,.9F);
        return shot;
    }
    @SubscribeEvent public static void tick(EntityTickEvent.Post event) {
        if(!(event.getEntity() instanceof Snowball shot)||!(shot.level() instanceof ServerLevel level)||shot.isRemoved())return;
        String kind=shot.getPersistentData().getString(SHOT);if(kind.isEmpty())return;
        if(level.getGameTime()>=shot.getPersistentData().getLong("reworked_expires")) {burst(shot);return;}
        if(kind.equals("guided")&&shot.getOwner() instanceof Player owner&&owner.isAlive()
            &&(kind(owner.getMainHandItem()).equals("guided")||kind(owner.getOffhandItem()).equals("guided"))) {
            Vec3 aim=owner.getLookAngle().scale(.65),velocity=shot.getDeltaMovement().scale(.7).add(aim.scale(.3));
            shot.setDeltaMovement(velocity.normalize().scale(.65));shot.hurtMarked=true;
        }
        if(shot.tickCount%2==0)level.sendParticles(kind.equals("water")?ParticleTypes.SPLASH:ParticleTypes.END_ROD,
            shot.getX(),shot.getY(),shot.getZ(),1,0,0,0,0);
    }
    @SubscribeEvent(priority=net.neoforged.bus.api.EventPriority.HIGHEST)
    public static void impact(ProjectileImpactEvent event) {
        if(!(event.getProjectile() instanceof Snowball shot)||shot.getPersistentData().getString(SHOT).isEmpty())return;
        if(!(shot.level() instanceof ServerLevel))return;
        event.setCanceled(true);
        HitResult hit=event.getRayTraceResult();
        Vec3 center=hit instanceof EntityHitResult entityHit?entityHit.getEntity().getBoundingBox().getCenter():hit.getLocation();
        if(hit instanceof BlockHitResult blockHit)center=center.add(Vec3.atLowerCornerOf(blockHit.getDirection().getNormal()).scale(.08));
        shot.setPos(center);burst(shot);
    }
    private static void burst(Snowball shot) {
        if(shot.isRemoved()||!(shot.level() instanceof ServerLevel level))return;
        String kind=shot.getPersistentData().getString(SHOT);
        Vec3 center=shot.position();Entity owner=shot.getOwner();boolean water=kind.equals("water");double radius=water?4:kind.equals("guided")?3.5:3;
        for(LivingEntity target:level.getEntitiesOfClass(LivingEntity.class,new AABB(center,center).inflate(radius),e->e.isAlive()&&!e.isSpectator())) {
            if(target.position().distanceToSqr(center)>radius*radius)continue;
            if(!water&&(target==owner||owner!=null&&target.isAlliedTo(owner)))continue;
            if(!water&&owner instanceof Player p&&target instanceof Player other&&!p.canHarmPlayer(other))continue;
            if(level.clip(new net.minecraft.world.level.ClipContext(center,target.getBoundingBox().getCenter(),
                net.minecraft.world.level.ClipContext.Block.COLLIDER,net.minecraft.world.level.ClipContext.Fluid.NONE,shot)).getType()!=HitResult.Type.MISS)continue;
            if(water) {
                target.clearFire();target.fallDistance=0;
                if(target instanceof net.minecraft.world.entity.monster.Blaze)target.hurt(level.damageSources().drown(),6);
            } else {
                boolean hit=target.hurt(level.damageSources().thrown(shot,owner),kind.equals("guided")?12:8);
                if(hit&&kind.equals("crystal"))target.addEffect(new MobEffectInstance(MobEffects.GLOWING,160,0),owner);
            }
            Vec3 push=target.position().subtract(center).multiply(1,0,1).normalize().scale(water?.9:.45);
            target.push(push.x,.25,push.z);target.hurtMarked=true;
        }
        if(water&&owner instanceof Player p) {
            for(BlockPos pos:BlockPos.betweenClosed(BlockPos.containing(center).offset(-4,-4,-4),BlockPos.containing(center).offset(4,4,4))) {
                if(pos.getCenter().distanceToSqr(center)>16||!level.hasChunkAt(pos)||!level.mayInteract(p,pos))continue;
                var state=level.getBlockState(pos);
                if(state.is(Blocks.FIRE)||state.is(Blocks.SOUL_FIRE))level.removeBlock(pos,false);
                else if(state.getBlock() instanceof CampfireBlock&&state.getValue(CampfireBlock.LIT))level.setBlockAndUpdate(pos,state.setValue(CampfireBlock.LIT,false));
            }
        }
        level.sendParticles(water?ParticleTypes.SPLASH:ParticleTypes.HAPPY_VILLAGER,center.x,center.y,center.z,60,radius*.5,.5,radius*.5,.15);
        level.playSound(null,BlockPos.containing(center),water?SoundEvents.GENERIC_SPLASH:SoundEvents.GLASS_BREAK,SoundSource.PLAYERS,1F,water?.8F:.6F);
        if(owner instanceof Player p&&p.getPersistentData().hasUUID(ACTIVE)&&p.getPersistentData().getUUID(ACTIVE).equals(shot.getUUID()))p.getPersistentData().remove(ACTIVE);
        shot.discard();
    }
}
