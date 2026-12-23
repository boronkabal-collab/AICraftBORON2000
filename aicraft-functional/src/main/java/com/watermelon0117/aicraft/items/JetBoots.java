package com.watermelon0117.aicraft.items;

import java.util.Locale;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.network.protocol.game.ClientboundSetEntityMotionPacket;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingEvent;

@EventBusSubscriber(modid="aicraft")
public final class JetBoots {
    private static final String READY = "aicraft:jet_boots_ready";
    public static boolean matches(ItemStack stack) {
        if (!MainItem.isMainItem(stack)) return false;
        var data = MainItem.getAICraftData(stack);
        String name = data.getString("name").toLowerCase(Locale.ROOT).replace('ё','е').strip();
        return data.getString("id").equals("Rocket Boots__e275538b8bfff27e")
            || name.equals("реактивные ботинки") || name.equals("ракетные ботинки");
    }
    public static InteractionResultHolder<ItemStack> equip(Player player, ItemStack stack) {
        if (!player.getItemBySlot(EquipmentSlot.FEET).isEmpty()) {
            if (!player.level().isClientSide) player.displayClientMessage(Component.literal("Сначала освободи слот обуви."), true);
            return InteractionResultHolder.fail(stack);
        }
        if (!player.level().isClientSide) player.setItemSlot(EquipmentSlot.FEET, stack.split(1));
        return InteractionResultHolder.sidedSuccess(stack, player.level().isClientSide);
    }
    @SubscribeEvent public static void jump(LivingEvent.LivingJumpEvent event) {
        if (!(event.getEntity() instanceof Player player) || !(player.level() instanceof ServerLevel level)) return;
        if (!matches(player.getItemBySlot(EquipmentSlot.FEET)) || !player.isShiftKeyDown()
            || player.isInWaterOrBubble() || player.isInLava() || player.isPassenger()
            || player.isFallFlying() || player.getAbilities().flying) return;
        long now = level.getGameTime();
        if (player.getPersistentData().getLong(READY) > now) return;
        ItemStack fuel = ItemStack.EMPTY;
        for (int i=0; i<player.getInventory().getContainerSize(); i++) {
            var slot = player.getInventory().getItem(i);
            if (slot.is(Items.GUNPOWDER)) { fuel=slot; break; }
        }
        if (fuel.isEmpty() && !player.getAbilities().instabuild) {
            player.displayClientMessage(Component.literal("Для реактивного прыжка нужен 1 порох."), true);
            return;
        }
        if (!player.getAbilities().instabuild) { fuel.shrink(1); player.getInventory().setChanged(); }
        player.getPersistentData().putLong(READY, now+60);
        Vec3 forward = new Vec3(player.getLookAngle().x, 0, player.getLookAngle().z).normalize().scale(0.65);
        player.setDeltaMovement(forward.x, 1.05, forward.z);
        player.hurtMarked = true;
        if (player instanceof ServerPlayer serverPlayer)
            serverPlayer.connection.send(new ClientboundSetEntityMotionPacket(player));
        player.fallDistance=0;
        player.addEffect(new MobEffectInstance(MobEffects.SLOW_FALLING, 100, 0));
        level.sendParticles(ParticleTypes.FLAME, player.getX(), player.getY()+0.1, player.getZ(), 18, .22,.12,.22,.035);
        level.sendParticles(ParticleTypes.SMOKE, player.getX(), player.getY(), player.getZ(), 12, .25,.1,.25,.03);
        level.playSound(null, player.blockPosition(), SoundEvents.FIREWORK_ROCKET_LAUNCH, SoundSource.PLAYERS, .8F, .75F);
        player.displayClientMessage(Component.literal("Реактивный прыжок! Мягкое падение: 5 с. Перезарядка: 3 с."), true);
    }
}
