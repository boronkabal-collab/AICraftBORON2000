package com.watermelon0117.aicraft.items;

import net.minecraft.core.*;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.*;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.item.PrimedTnt;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.EntityTickEvent;

/** Fictional Minecraft charge; no real-world device simulation or construction. */
@EventBusSubscriber(modid="aicraft")
public final class EngineeringHydrogenBomb {
    private static final String MARKER="aicraft_engineering_hydrogen";
    public static boolean matches(ItemStack stack) {
        return MainItem.isMainItem(stack)&&MainItem.getAICraftData(stack).getString("id").equals("Hydrogen Bomb__3a663eb8a149a083_alchemy");
    }
    public static String usage() {
        return "Shift + ПКМ по поверхности: установить. Таймер 7 с; мощность взрыва 8 (TNT — 4). Разрушает блоки и наносит урон.";
    }
    public static InteractionResult place(UseOnContext context) {
        var player=context.getPlayer();var level=context.getLevel();
        if(player==null||!player.isShiftKeyDown()) {
            if(player!=null&&!level.isClientSide)player.displayClientMessage(Component.literal(usage()),true);
            return InteractionResult.FAIL;
        }
        BlockPos pos=context.getClickedPos().relative(context.getClickedFace());
        if(!level.mayInteract(player,pos)||!player.mayUseItemAt(pos,context.getClickedFace(),context.getItemInHand()))return InteractionResult.FAIL;
        if(!level.getBlockState(pos).canBeReplaced()||!level.getFluidState(pos).isEmpty())return InteractionResult.FAIL;
        if(!(level instanceof ServerLevel server))return InteractionResult.SUCCESS;
        var tnt=new PrimedTnt(level,pos.getX()+.5,pos.getY(),pos.getZ()+.5,player);
        tnt.setDeltaMovement(Vec3.ZERO);tnt.setFuse(140);tnt.getPersistentData().putBoolean(MARKER,true);
        if(!level.noCollision(tnt,tnt.getBoundingBox())||!server.addFreshEntity(tnt))return InteractionResult.FAIL;
        context.getItemInHand().consume(1,player);
        level.playSound(null,pos,SoundEvents.TNT_PRIMED,SoundSource.BLOCKS,1F,.6F);
        player.displayClientMessage(Component.literal("Заряд установлен: 7 секунд до взрыва!"),true);
        return InteractionResult.CONSUME;
    }
    @SubscribeEvent public static void tick(EntityTickEvent.Pre event) {
        if(!(event.getEntity() instanceof PrimedTnt tnt)||!(tnt.level() instanceof ServerLevel level)
            ||!tnt.getPersistentData().getBoolean(MARKER)||tnt.isRemoved())return;
        if(tnt.getFuse()<=1) {
            event.setCanceled(true);tnt.discard();
            level.explode(tnt,Explosion.getDefaultDamageSource(level,tnt),null,tnt.getX(),tnt.getY()+.1,tnt.getZ(),8F,false,Level.ExplosionInteraction.TNT);
            level.sendParticles(ParticleTypes.EXPLOSION_EMITTER,tnt.getX(),tnt.getY()+2,tnt.getZ(),3,1,1,1,0);
            return;
        }
        if(tnt.getFuse()%20==0) {
            level.playSound(null,tnt.blockPosition(),SoundEvents.NOTE_BLOCK_BELL.value(),SoundSource.BLOCKS,1F,tnt.getFuse()<=40?1.8F:1F);
            level.sendParticles(ParticleTypes.FLAME,tnt.getX(),tnt.getY()+1,tnt.getZ(),8,.25,.2,.25,.02);
        }
    }
}
