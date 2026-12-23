package com.watermelon0117.aicraft.abilities;

import com.watermelon0117.aicraft.AICraftingTable;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.AbstractArrow;
import net.minecraft.world.entity.projectile.Arrow;
import net.minecraft.world.item.*;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.*;
import net.minecraft.sounds.*;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.ProjectileImpactEvent;
import java.util.*;

@EventBusSubscriber(modid = AICraftingTable.MODID)
public final class AbilityRuntime {
    public static boolean isBow(ItemStack stack) { return MainItem.getAICraftData(stack).getBoolean("isBow"); }
    public static List<AbilityProgram.Step> program(ItemStack stack) { return AbilityProgram.read(MainItem.getAICraftData(stack).getString("abilityProgram")); }
    public static boolean hasTrigger(ItemStack stack, String trigger) { return com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack) || program(stack).stream().anyMatch(s -> trigger.equals(s.trigger)) || (GeneratedDesign.read(stack) != null && GeneratedDesign.read(stack).rules.stream().anyMatch(r -> trigger.equals(r.event))); }
    public static ItemStack ammunition(Player player) {
        if (player.getOffhandItem().getItem() instanceof ArrowItem) return player.getOffhandItem();
        for (ItemStack candidate : player.getInventory().items) if (candidate.getItem() instanceof ArrowItem) return candidate;
        return player.hasInfiniteMaterials() ? new ItemStack(Items.ARROW) : ItemStack.EMPTY;
    }
    public static void shoot(ItemStack weapon, Level level, LivingEntity living, int charge) {
        if (!(living instanceof Player player) || !(level instanceof ServerLevel server)) return;
        float power = BowItem.getPowerForTime(charge);
        ItemStack ammo = ammunition(player);
        if (power < .1 || ammo.isEmpty()) return;
        ArrowItem arrowItem = (ArrowItem) ammo.getItem();
        int ammoCost = player.hasInfiniteMaterials() || arrowItem.isInfinite(ammo, weapon, player) ? 0
                : net.minecraft.world.item.enchantment.EnchantmentHelper.processAmmoUse(server, weapon, ammo, 1);
        if (ammoCost > ammo.getCount()) return;
        AbstractArrow arrow = arrowItem.createArrow(server, ammo.copyWithCount(1), player, weapon);
        arrow.shootFromRotation(player, player.getXRot(), player.getYRot(), 0, power * 3, 1);
        arrow.setCritArrow(power == 1);
        arrow.getPersistentData().putString("aicraftProgram", MainItem.getAICraftData(weapon).getString("abilityProgram"));
        arrow.getPersistentData().putString("aicraftDesign", MainItem.getAICraftData(weapon).getString("generatedDesign"));
        arrow.getPersistentData().putString("aicraftWeapon", Objects.toString(MainItem.getID(weapon), "generated"));
        if (ammoCost == 0) arrow.pickup = AbstractArrow.Pickup.CREATIVE_ONLY;
        if (!server.addFreshEntity(arrow)) return;
        if (ammoCost > 0) ammo.shrink(ammoCost);
        weapon.hurtAndBreak(1, player, LivingEntity.getSlotForHand(player.getUsedItemHand()));
        server.playSound(null, player.blockPosition(), SoundEvents.ARROW_SHOOT, SoundSource.PLAYERS, 1, 1);
    }
    @SubscribeEvent
    public static void impact(ProjectileImpactEvent event) {
        var projectile = event.getProjectile();
        CompoundTag data = projectile.getPersistentData();
        if (!(projectile.level() instanceof ServerLevel level) || !data.contains("aicraftProgram")
                || data.getBoolean("aicraftTriggered") || !(projectile.getOwner() instanceof Player owner)
                || !owner.isAlive() || owner.level() != level || event.getRayTraceResult().getType() == HitResult.Type.MISS) return;
        data.putBoolean("aicraftTriggered", true);
        LivingEntity target = event.getRayTraceResult() instanceof EntityHitResult hit && hit.getEntity() instanceof LivingEntity l ? l : null;
        GeneratedDesign design = null;
        try { design = AbilityProgram.JSON.fromJson(data.getString("aicraftDesign"), GeneratedDesign.class); } catch (RuntimeException ignored) {}
        if (design != null && design.kind.equals("item") && design.rules.stream().anyMatch(r -> r.event.equals("projectile_hit"))) {
            runScript(design, data.getString("aicraftWeapon"), "projectile_hit", owner, target, event.getRayTraceResult().getLocation(), level); return;
        }
        execute(AbilityProgram.read(data.getString("aicraftProgram")), data.getString("aicraftWeapon"), "projectile_hit", owner, target, event.getRayTraceResult().getLocation(), level);
    }
    public static void trigger(ItemStack stack, String trigger, LivingEntity owner, LivingEntity target, Vec3 position) {
        if (!(owner instanceof Player player) || !(owner.level() instanceof ServerLevel level)) return;
        if(com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack)) {
            com.watermelon0117.aicraft.nativecode.NativeRuntime.run(trigger,stack,level,player,target,position);return;
        }
        var design = GeneratedDesign.read(stack);
        boolean scripted = design != null && design.rules.stream().anyMatch(r -> r.event.equals(trigger));
        boolean used = scripted ? runScript(design, Objects.toString(MainItem.getID(stack), "generated"), trigger, player, target, position, level) : execute(program(stack), Objects.toString(MainItem.getID(stack), "generated"), trigger, player, target, position, level);
        if (used && trigger.equals("use")) stack.hurtAndBreak(1, player,
                player.getMainHandItem() == stack ? EquipmentSlot.MAINHAND : EquipmentSlot.OFFHAND);
    }
    private static boolean runScript(GeneratedDesign design, String id, String event, Player player, LivingEntity target, Vec3 position, ServerLevel level) {
        if (design == null || !design.kind.equals("item")) return false;
        String key = "aicraftScript:" + id;
        CompoundTag memory = player.getPersistentData().getCompound(key);
        boolean result = com.watermelon0117.aicraft.generated.ScriptRuntime.run(design, event, memory, level, player, target, position, null);
        if (result) player.getPersistentData().put(key, memory);
        return result;
    }
    public static boolean execute(List<AbilityProgram.Step> steps, String id, String trigger, Player owner, LivingEntity target, Vec3 position, ServerLevel level) {
        boolean acted = false;
        CompoundTag timers = owner.getPersistentData().getCompound("aicraftAbilityCooldowns");
        for (int index = 0; index < steps.size(); index++) {
            AbilityProgram.Step step = steps.get(index);
            if (!trigger.equals(step.trigger) || !AbilityProgram.ACTIONS.contains(step.action) || !AbilityProgram.TARGETS.contains(step.target)) continue;
            String timer = id + ":" + index;
            if (timers.getLong(timer) > level.getGameTime()) continue;
            boolean condition = switch (Objects.toString(step.condition, "always")) {
                case "sneaking" -> owner.isShiftKeyDown();
                case "burning" -> target != null && target.isOnFire();
                case "low_health" -> owner.getHealth() < owner.getMaxHealth() / 2;
                default -> true;
            };
            if (!condition) continue;
            Vec3 center = step.target.equals("owner") && !step.action.equals("teleport") ? owner.position() : position;
            List<LivingEntity> targets = switch (step.target) {
                case "owner" -> List.of(owner);
                case "target" -> target == null ? List.of() : List.of(target);
                default -> level.getEntitiesOfClass(LivingEntity.class, new AABB(center, center).inflate(Math.max(1, step.radius)),
                        e -> e != owner && e.isAlive() && (!(e instanceof Player p) || owner.canHarmPlayer(p))).stream().limit(16).toList();
            };
            boolean applied = perform(step, owner, targets, center, level);
            if (applied) { timers.putLong(timer, level.getGameTime() + Math.max(10, step.cooldown)); acted = true; }
        }
        // Expired entries are unnecessary; avoid an ever-growing player NBT map.
        for (String key : new HashSet<>(timers.getAllKeys())) if (timers.getLong(key) <= level.getGameTime()) timers.remove(key);
        owner.getPersistentData().put("aicraftAbilityCooldowns", timers);
        return acted;
    }
    public static boolean perform(AbilityProgram.Step step, Player owner, List<LivingEntity> targets, Vec3 position, ServerLevel level) {
        double power = Double.isFinite(step.power) ? Math.max(.25, Math.min(8, step.power)) : 1;
        int duration = Math.max(20, Math.min(1200, step.duration));
        if (step.action.equals("explode")) {
            level.explode(owner, position.x, position.y, position.z, (float) Math.min(3, power), Level.ExplosionInteraction.NONE); return true;
        }
        if (step.action.equals("lightning")) {
            LightningBolt bolt = EntityType.LIGHTNING_BOLT.create(level);
            if (bolt == null) return false;
            bolt.moveTo(position); return level.addFreshEntity(bolt);
        }
        if (step.action.equals("pull")) {
            for (ItemEntity item : level.getEntitiesOfClass(ItemEntity.class, new AABB(position, position).inflate(Math.min(8, Math.max(2, step.radius)))).stream().limit(32).toList()) {
                item.setDeltaMovement(owner.position().add(0, .5, 0).subtract(item.position()).normalize().scale(.4 * power));
                item.hurtMarked = true;
            }
            return true;
        }
        boolean result = false;
        for (LivingEntity target : targets) {
            if (target instanceof Player p && target != owner && !owner.canHarmPlayer(p)) continue;
            switch (step.action) {
                case "teleport" -> {
                    // Check a small area beside/above the impact; never place the player inside the struck block.
                    BlockPos origin = BlockPos.containing("owner".equals(step.destination) ? owner.position() : position);
                    boolean moved = false;
                    for (int dy = -2; dy <= 6 && !moved; dy++) for (int dx = -1; dx <= 1 && !moved; dx++) for (int dz = -1; dz <= 1 && !moved; dz++) {
                        BlockPos pos = origin.offset(dx, dy, dz);
                        if (level.hasChunkAt(pos) && level.getWorldBorder().isWithinBounds(pos)
                                && level.getFluidState(pos).isEmpty() && level.getFluidState(pos.below()).isEmpty()
                                && level.getBlockState(pos.below()).isCollisionShapeFullBlock(level, pos.below())
                                && level.noCollision(target, target.getBoundingBox().move(Vec3.atBottomCenterOf(pos).subtract(target.position())))) {
                            moved = target.randomTeleport(pos.getX() + .5, pos.getY(), pos.getZ() + .5, true);
                            if (moved) { target.resetFallDistance(); level.playSound(null, pos, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 1, 1); }
                        }
                    }
                    result |= moved;
                }
                case "ignite" -> { target.igniteForSeconds((float) Math.min(30, power * 3)); result = true; }
                case "heal" -> { target.heal((float) power); result = true; }
                case "knockback" -> {
                    Vec3 direction = target.position().subtract(owner.position());
                    target.knockback(power * .4, -direction.x, -direction.z); target.hurtMarked = true; result = true;
                }
                case "effect" -> {
                    ResourceLocation key = ResourceLocation.tryParse(Objects.toString(step.effect, ""));
                    if (key != null) {
                        var effect = BuiltInRegistries.MOB_EFFECT.getHolder(key);
                        if (effect.isPresent()) { target.addEffect(new MobEffectInstance(effect.get(), duration, (int) Math.min(2, power - 1))); result = true; }
                    }
                }
            }
        }
        return result;
    }
}
