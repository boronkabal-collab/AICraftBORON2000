package com.watermelon0117.aicraft.items;

import java.util.HashMap;
import java.util.Locale;
import net.minecraft.core.particles.ParticleTypes;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import com.watermelon0117.aicraft.init.SoundInit;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

/** Built-in behavior for existing and newly crafted rivet guns; no API calls. */
@net.neoforged.fml.common.EventBusSubscriber(modid="aicraft")
public final class RivetGun {
    private static final String COOLDOWN = "aicraft:rivet_ready";
    private static final String READY_SOUND = "aicraft:rivet_ready_sound";
    @net.neoforged.bus.api.SubscribeEvent
    public static void tick(net.neoforged.neoforge.event.tick.PlayerTickEvent.Post event) {
        Player player = event.getEntity();
        if (!(player.level() instanceof ServerLevel level)) return;
        var state = player.getPersistentData();
        if (state.getBoolean(READY_SOUND) && level.getGameTime() >= state.getLong(COOLDOWN)) {
            state.remove(READY_SOUND);
            if (player.isAlive() && (matches(player.getMainHandItem()) || matches(player.getOffhandItem())))
                level.playSound(null, player.blockPosition(), SoundInit.RIVET_READY.get(), SoundSource.PLAYERS, 0.55F, 1F);
        }
    }
    public static boolean matches(ItemStack stack) {
        return MainItem.isMainItem(stack) && MainItem.getAICraftData(stack).getString("name")
            .toLowerCase(Locale.ROOT).replace('ё', 'е').strip().equals("залповый заклепочный пистолет");
    }
    public static InteractionResultHolder<ItemStack> use(Level world, Player player, ItemStack stack) {
        if (!(world instanceof ServerLevel level)) return InteractionResultHolder.success(stack);
        long now = level.getGameTime();
        if (player.getPersistentData().getLong(COOLDOWN) > now) return InteractionResultHolder.fail(stack);
        int ammo = 0;
        for (int i = 0; i < player.getInventory().getContainerSize(); i++) {
            ItemStack slot = player.getInventory().getItem(i);
            if (slot.is(Items.IRON_NUGGET)) ammo += slot.getCount();
        }
        if (!player.getAbilities().instabuild && ammo < 3) {
            player.displayClientMessage(Component.literal("Для залпа нужны 3 железных самородка."), true);
            return InteractionResultHolder.fail(stack);
        }
        if (!player.getAbilities().instabuild) {
            int remaining = 3;
            for (int i = 0; i < player.getInventory().getContainerSize() && remaining > 0; i++) {
                ItemStack slot = player.getInventory().getItem(i);
                if (slot.is(Items.IRON_NUGGET)) {
                    int taken = Math.min(remaining, slot.getCount());
                    slot.shrink(taken); remaining -= taken;
                }
            }
            player.getInventory().setChanged();
        }
        player.getPersistentData().putLong(COOLDOWN, now + 30);
        player.getPersistentData().putBoolean(READY_SOUND, true);
        Vec3 start = player.getEyePosition();
        var hits = new HashMap<LivingEntity, Integer>();
        for (int shot = -1; shot <= 1; shot++) {
            Vec3 direction = player.getLookAngle().yRot(shot * 0.035F);
            Vec3 end = level.clip(new ClipContext(start, start.add(direction.scale(24)),
                ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player)).getLocation();
            LivingEntity nearest = null;
            double distance = start.distanceToSqr(end);
            for (LivingEntity target : level.getEntitiesOfClass(LivingEntity.class, new AABB(start, end).inflate(1),
                    e -> e != player && e.isAlive() && !e.isSpectator() && e.isPickable())) {
                var intersection = target.getBoundingBox().inflate(0.05).clip(start, end);
                if (intersection.isPresent() && start.distanceToSqr(intersection.get()) < distance) {
                    nearest = target; distance = start.distanceToSqr(intersection.get());
                }
            }
            if (nearest != null) {
                end = start.add(direction.scale(Math.sqrt(distance)));
                hits.merge(nearest, 1, Integer::sum);
            }
            Vec3 trail = end.subtract(start);
            for (double d = 0.5; d < trail.length(); d += 0.7) {
                Vec3 point = start.add(trail.normalize().scale(d));
                level.sendParticles(ParticleTypes.CRIT, point.x, point.y, point.z, 1, 0, 0, 0, 0);
            }
        }
        // One damage application per target preserves vanilla invulnerability and armor rules.
        hits.forEach((target, count) -> {
            if (target instanceof Player other && !player.canHarmPlayer(other)) return;
            if (target.hurt(level.damageSources().playerAttack(player), count * 3F)) {
                target.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SLOWDOWN, 40, 0), player);
                level.playSound(null, target.blockPosition(), SoundInit.RIVET_HIT.get(), SoundSource.PLAYERS, 0.65F, 1F);
            }
        });
        level.playSound(null, player.blockPosition(), SoundInit.RIVET_FIRE.get(), SoundSource.PLAYERS, 0.8F, 1F);
        player.displayClientMessage(Component.literal("Залп! Перезарядка: 1,5 с"), true);
        return InteractionResultHolder.consume(stack);
    }
}
