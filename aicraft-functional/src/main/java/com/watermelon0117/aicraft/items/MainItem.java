package com.watermelon0117.aicraft.items;

import com.mojang.datafixers.util.Pair;
import com.watermelon0117.aicraft.client.renderer.MyBlockEntityWithoutLevelRenderer;
import com.watermelon0117.aicraft.init.ItemInit;
import net.minecraft.ChatFormatting;
import net.minecraft.advancements.CriteriaTriggers;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.gameevent.GameEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.common.ItemAbilities;
import net.neoforged.neoforge.common.ItemAbility;

import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Predicate;

public class MainItem extends Item {
    public static MyBlockEntityWithoutLevelRenderer renderer;
    @Override public void inventoryTick(ItemStack stack, Level level, net.minecraft.world.entity.Entity entity, int slot, boolean selected) {
        if (!level.isClientSide) WorkshopItems.prepare(stack);
        super.inventoryTick(stack,level,entity,slot,selected);
    }
    @Override
    public EquipmentSlot getEquipmentSlot(ItemStack stack) {
        if (WoodenUtilities.slot(stack) != null) return WoodenUtilities.slot(stack);
        return JetBoots.matches(stack) ? EquipmentSlot.FEET : super.getEquipmentSlot(stack);
    }
    public MainItem(Properties p_41383_) {
        super(p_41383_);
    }

    public static boolean isShield(ItemStack stack) {
        if(getAICraftData(stack).getBoolean("isShield")) return true;
        String shieldId=getID(stack);if(shieldId==null)return false;
        var canonical=com.watermelon0117.aicraft.common.SpecialItemManager.findCanonical(shieldId);
        return canonical!=null&&getAICraftData(canonical).getBoolean("isShield");
    }
    @Override
    public InteractionResultHolder<ItemStack> use(Level level, Player player, InteractionHand hand) {
        ItemStack stack = player.getItemInHand(hand);
        if(com.watermelon0117.aicraft.dynamic.DynamicModules.has(stack)) {
            if(level.isClientSide)return InteractionResultHolder.success(stack);
            boolean acted=com.watermelon0117.aicraft.nativecode.NativeRuntime.run("use",stack,(net.minecraft.server.level.ServerLevel)level,player,null,player.pick(32,1,false).getLocation());
            return acted?InteractionResultHolder.consume(stack):InteractionResultHolder.pass(stack);
        }
        // On a remote client the server-side DynamicModules map is empty, so generated
        // items would return PASS and the use packet would never reach the dedicated
        // server. Predict success for generated stacks (excluding items with their own
        // held-item flows) and let the server decide authoritatively.
        if (level.isClientSide && getID(stack) != null
                && !isShield(stack)
                && !com.watermelon0117.aicraft.abilities.AbilityRuntime.isBow(stack)) {
            return InteractionResultHolder.success(stack);
        }
        if (EngineeringHydrogenBomb.matches(stack)) {
            if(!level.isClientSide)player.displayClientMessage(Component.literal(EngineeringHydrogenBomb.usage()),true);
            return InteractionResultHolder.fail(stack);
        }
        if (!ReworkedFiveItems.kind(stack).isEmpty()) return ReworkedFiveItems.use(level,player,hand,stack);
        if (!WorkshopItems.kind(stack).isEmpty()) return WorkshopItems.use(player,stack,hand);
        if (!WoodenUtilities.kind(stack).isEmpty()) return WoodenUtilities.use(player, stack);
        if (JetBoots.matches(stack)) return JetBoots.equip(player, stack);
        if (RivetGun.matches(stack)) return RivetGun.use(level, player, stack);
        if (com.watermelon0117.aicraft.abilities.AbilityRuntime.isBow(stack)) {
            if (com.watermelon0117.aicraft.abilities.AbilityRuntime.ammunition(player).isEmpty()) return InteractionResultHolder.fail(stack);
            com.watermelon0117.aicraft.abilities.AbilityRuntime.trigger(stack, "use", player, null, player.pick(32, 0, false).getLocation());
            player.startUsingItem(hand); return InteractionResultHolder.consume(stack);
        }
        if (isShield(stack)) {
            com.watermelon0117.aicraft.abilities.AbilityRuntime.trigger(stack,"use",player,null,player.position());
            player.startUsingItem(hand);return InteractionResultHolder.consume(stack);
        }
        if (com.watermelon0117.aicraft.abilities.AbilityRuntime.hasTrigger(stack, "use")) {
            var hit = player.pick(32, 0, false);
            com.watermelon0117.aicraft.abilities.AbilityRuntime.trigger(stack, "use", player, null, hit.getLocation());
            return InteractionResultHolder.sidedSuccess(stack, level.isClientSide);
        }
        return super.use(level, player, hand);
    }
    @Override
    public UseAnim getUseAnimation(ItemStack stack) {
        return com.watermelon0117.aicraft.abilities.AbilityRuntime.isBow(stack) ? UseAnim.BOW : isShield(stack) ? UseAnim.BLOCK : super.getUseAnimation(stack);
    }
    @Override
    public int getUseDuration(ItemStack stack, LivingEntity entity) {
        return com.watermelon0117.aicraft.abilities.AbilityRuntime.isBow(stack) || isShield(stack) ? 72000 : super.getUseDuration(stack, entity);
    }
    @Override
    public void releaseUsing(ItemStack stack, Level level, LivingEntity entity, int timeLeft) {
        if (com.watermelon0117.aicraft.abilities.AbilityRuntime.isBow(stack))
            com.watermelon0117.aicraft.abilities.AbilityRuntime.shoot(stack, level, entity, getUseDuration(stack, entity) - timeLeft);
        else super.releaseUsing(stack, level, entity, timeLeft);
    }
    @Override
    public InteractionResult useOn(UseOnContext context) {
        if (EngineeringHydrogenBomb.matches(context.getItemInHand())) return EngineeringHydrogenBomb.place(context);
        if (!ReworkedFiveItems.kind(context.getItemInHand()).isEmpty() && context.getPlayer()!=null)
            return ReworkedFiveItems.use(context.getLevel(),context.getPlayer(),context.getHand(),context.getItemInHand()).getResult();
        if (WorkshopItems.kind(context.getItemInHand()).equals("wick")) return Items.CANDLE.useOn(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("tinder")) {
            WorkshopItems.prepare(context.getItemInHand());
            return Items.FLINT_AND_STEEL.useOn(context);
        }
        if (WorkshopItems.kind(context.getItemInHand()).equals("campfire")) return WorkshopItems.placeCampfire(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("trap")) return WorkshopItems.placeTrap(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("snare")) return WorkshopItems.placeSnare(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("wire")) return Items.TRIPWIRE_HOOK.useOn(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("flag")) return WorkshopItems.placeFlag(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("plainflag")) return WorkshopItems.placePlainFlag(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("blueyellow")) return WorkshopItems.placeBlueYellowFlag(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("collage")) return WorkshopItems.placeCollage(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("rug")) return WorkshopItems.placeRug(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("quarry")) return WorkshopItems.placeQuarry(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("reinforced")) return WorkshopItems.placeReinforcedQuarry(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("ironcharge")) return WorkshopItems.placeIronCharge(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("dynamite")) return WorkshopItems.placeDynamite(context);
        if (WorkshopItems.kind(context.getItemInHand()).equals("abrasive")) {
            InteractionResult ground=WorkshopItems.grind(context);
            if(ground!=InteractionResult.PASS) return ground;
            return context.getPlayer()==null?InteractionResult.PASS:WorkshopItems.use(context.getPlayer(),context.getItemInHand(),context.getHand()).getResult();
        }
        if (!WorkshopItems.kind(context.getItemInHand()).isEmpty() && context.getPlayer()!=null)
            return WorkshopItems.use(context.getPlayer(),context.getItemInHand(),context.getHand()).getResult();
        if (!WoodenUtilities.kind(context.getItemInHand()).isEmpty() && context.getPlayer() != null)
            return WoodenUtilities.use(context.getPlayer(), context.getItemInHand()).getResult();
        if (JetBoots.matches(context.getItemInHand()) && context.getPlayer() != null)
            return JetBoots.equip(context.getPlayer(), context.getItemInHand()).getResult();
        if (RivetGun.matches(context.getItemInHand()) && context.getPlayer() != null)
            return RivetGun.use(context.getLevel(), context.getPlayer(), context.getItemInHand()).getResult();
        if (com.watermelon0117.aicraft.abilities.GeneratedDesign.isBlock(context.getItemInHand())) return com.watermelon0117.aicraft.generated.GeneratedBlock.place(context);
        CompoundTag tag = getAICraftData(context.getItemInHand());
        if (tag.getBoolean("isAxe"))
            return axeUseOn(context);
        if (tag.getBoolean("isShovel"))
            return shovelUseOn(context);
        if (tag.getBoolean("isHoe"))
            return hoeUseOn(context);
        return InteractionResult.PASS;
    }
    @Override
    public boolean canPerformAction(ItemStack stack, ItemAbility itemAbility) {
        if (WorkshopItems.kind(stack).equals("pickaxe") && ItemAbilities.DEFAULT_PICKAXE_ACTIONS.contains(itemAbility)) return true;
        if (WorkshopItems.tinder(stack) && ItemAbilities.DEFAULT_FLINT_ACTIONS.contains(itemAbility)) return true;
        if(itemAbility==ItemAbilities.SHIELD_BLOCK)return isShield(stack);
        CompoundTag data=getAICraftData(stack);
        if(data.getBoolean("isAxe")&&ItemAbilities.DEFAULT_AXE_ACTIONS.contains(itemAbility))return true;
        if(data.getBoolean("isPickaxe")&&ItemAbilities.DEFAULT_PICKAXE_ACTIONS.contains(itemAbility))return true;
        if(data.getBoolean("isShovel")&&ItemAbilities.DEFAULT_SHOVEL_ACTIONS.contains(itemAbility))return true;
        if(data.getBoolean("isHoe")&&ItemAbilities.DEFAULT_HOE_ACTIONS.contains(itemAbility))return true;
        String id=getID(stack);
        boolean sword=(data.getBoolean("isMelee")&&!data.getBoolean("isAxe")&&!data.getBoolean("isPickaxe")&&!data.getBoolean("isShovel")&&!data.getBoolean("isHoe"))||(id!=null&&id.contains("Sword"));
        return sword&&ItemAbilities.DEFAULT_SWORD_ACTIONS.contains(itemAbility);
    }
    private static boolean isCorrectTool(ItemStack stack, BlockState state){
        CompoundTag tag = getAICraftData(stack);
        boolean ret = false;
        if (tag.getBoolean("isPickaxe"))
            ret = ret || state.is(BlockTags.MINEABLE_WITH_PICKAXE);
        if (tag.getBoolean("isAxe"))
            ret = ret || state.is(BlockTags.MINEABLE_WITH_AXE);
        if (tag.getBoolean("isShovel"))
            ret = ret || state.is(BlockTags.MINEABLE_WITH_SHOVEL);
        if (tag.getBoolean("isHoe"))
            ret = ret || state.is(BlockTags.MINEABLE_WITH_HOE);
        return ret;
    }
    // TOOL is synchronized with the stack. Do not depend on the server's loaded-module map
    // here: the client also needs the same mining speed, harvest tier and stack properties.
    @Override
    public boolean isCorrectToolForDrops(ItemStack stack, BlockState state) {
        if (WorkshopItems.kind(stack).equals("pickaxe")) return state.is(BlockTags.MINEABLE_WITH_PICKAXE) && !state.is(Tiers.WOOD.getIncorrectBlocksForDrops());
        if (stack.has(DataComponents.TOOL)) return super.isCorrectToolForDrops(stack, state);
        CompoundTag tag = getAICraftData(stack);
        return isCorrectTool(stack, state) && !state.is(getTier(tag).getIncorrectBlocksForDrops());
    }
    @Override
    public float getDestroySpeed(ItemStack itemStack, BlockState state) {
        if (WorkshopItems.kind(itemStack).equals("pickaxe")) return state.is(BlockTags.MINEABLE_WITH_PICKAXE)?2F:1F;
        if (itemStack.has(DataComponents.TOOL)) return super.getDestroySpeed(itemStack, state);
        CompoundTag tag = getAICraftData(itemStack);
        return isCorrectTool(itemStack, state) ? getTier(tag).getSpeed() : 1.0F;
    }
    @Override
    public boolean hurtEnemy(ItemStack p_40994_, LivingEntity p_40995_, LivingEntity p_40996_) {
        com.watermelon0117.aicraft.abilities.AbilityRuntime.trigger(p_40994_, "melee_hit", p_40996_, p_40995_, p_40995_.position());
        p_40994_.hurtAndBreak(2, p_40996_, EquipmentSlot.MAINHAND);
        return true;
    }
    @Override
    public boolean mineBlock(ItemStack p_40998_, Level p_40999_, BlockState p_41000_, BlockPos p_41001_, LivingEntity p_41002_) {
        WorkshopItems.prepare(p_40998_);
        com.watermelon0117.aicraft.abilities.AbilityRuntime.trigger(p_40998_, "mine", p_41002_, null, p_41001_.getCenter());
        // MainItem owns mining wear for both component and legacy tools. Unlike Item.mineBlock,
        // this always charges one point, not TOOL.damagePerBlock. Modules must not charge again.
        if (!p_40999_.isClientSide && p_41000_.getDestroySpeed(p_40999_, p_41001_) != 0.0F) {
            p_40998_.hurtAndBreak(1, p_41002_, EquipmentSlot.MAINHAND);
        }
        return true;
    }
    @Override
    public boolean isDamageable(ItemStack stack) {
        if (WorkshopItems.tool(stack) || WorkshopItems.tinder(stack)) return !stack.has(DataComponents.UNBREAKABLE);
        if (stack.has(DataComponents.TOOL)) return stack.isDamageableItem();
        if (com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack)) return stack.getOrDefault(DataComponents.MAX_DAMAGE,0)>0 && !stack.has(DataComponents.UNBREAKABLE);
        CompoundTag tag = getAICraftData(stack);
        return !tag.getBoolean("invincible") && (isToolMelee(stack) || tag.getInt("functionalDurability") > 0);
    }
    private static boolean isToolMelee(ItemStack stack) {
        CompoundTag tag = getAICraftData(stack);
        return tag.getBoolean("isPickaxe") ||
                tag.getBoolean("isAxe") ||
                tag.getBoolean("isShovel") ||
                tag.getBoolean("isHoe") ||
                tag.getBoolean("isMelee");
    }
    @Override
    public int getMaxStackSize(ItemStack stack) {
        if (WorkshopItems.tool(stack) || WorkshopItems.tinder(stack)) return 1;
        if (stack.has(DataComponents.TOOL) || com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack)) return stack.getOrDefault(DataComponents.MAX_STACK_SIZE,64);
        return isToolMelee(stack) || getAICraftData(stack).getInt("functionalDurability") > 0 ? 1 : 64;
    }
    @Override
    public int getMaxDamage(ItemStack stack) {
        if (WorkshopItems.tinder(stack)) return 64;
        if (WorkshopItems.tool(stack)) return 96;
        if (stack.has(DataComponents.TOOL) || com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack)) return stack.getOrDefault(DataComponents.MAX_DAMAGE,0);
        CompoundTag tag = getAICraftData(stack);
        return tag.getInt("functionalDurability") > 0 ? tag.getInt("functionalDurability") : getTier(tag).getUses();
    }
    @Override
    public ItemAttributeModifiers getDefaultAttributeModifiers(ItemStack stack) {
        if (WoodenUtilities.slot(stack) != null) return WoodenUtilities.attributes(stack);
        if (com.watermelon0117.aicraft.nativecode.NativeRuntime.has(stack)) return stack.getOrDefault(DataComponents.ATTRIBUTE_MODIFIERS,ItemAttributeModifiers.EMPTY);
        if(!isToolMelee(stack))
            return ItemAttributeModifiers.EMPTY;
        CompoundTag tag = getAICraftData(stack);
        double num1=tag.getDouble("attackDamage");
        double num2=tag.getDouble("attackSpeed");
        double attackDamage=num1 + getTier(tag).getAttackDamageBonus();
        return ItemAttributeModifiers.builder()
                .add(Attributes.ATTACK_DAMAGE,
                        new AttributeModifier(BASE_ATTACK_DAMAGE_ID, attackDamage, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .add(Attributes.ATTACK_SPEED,
                        new AttributeModifier(BASE_ATTACK_SPEED_ID, num2, AttributeModifier.Operation.ADD_VALUE),
                        EquipmentSlotGroup.MAINHAND)
                .build();
    }
    /*@Override
    public boolean isRepairable(ItemStack stack) {
        return isToolMelee(stack);
    }
    @Override
    public boolean isValidRepairItem(ItemStack stack, ItemStack material) {
        CompoundTag tag = stack.getOrCreateTag();
        return tag.getString("repairMaterial").contentEquals(strip(material.getDisplayName().getString()));
    }*/

    @Override
    public void appendHoverText(ItemStack stack, TooltipContext context, List<Component> tooltip, TooltipFlag tooltipFlag) {
        if(EngineeringHydrogenBomb.matches(stack)) {tooltip.add(Component.literal(EngineeringHydrogenBomb.usage()).withStyle(ChatFormatting.YELLOW));return;}
        String reworkedUsage=ReworkedFiveItems.usage(stack);
        if(!reworkedUsage.isEmpty()) {tooltip.add(Component.literal(reworkedUsage).withStyle(ChatFormatting.YELLOW));return;}
        if (!getAICraftData(stack).getString("craftResearch").isBlank())
            tooltip.add(Component.literal("Исследование и источники: /craftresearch с предметом в руке.").withStyle(ChatFormatting.DARK_AQUA));
        String usage = MechanicNotices.usage(stack);
        if (!usage.isEmpty()) {
            tooltip.add(Component.literal(usage).withStyle(ChatFormatting.YELLOW));
            if (JetBoots.matches(stack)) {
                tooltip.add(Component.literal("Shift + прыжок: рывок вверх и вперёд за 1 порох.").withStyle(ChatFormatting.GRAY));
                tooltip.add(Component.literal("Перезарядка 3 с; медленное падение 5 с.").withStyle(ChatFormatting.GRAY));
            } else if (RivetGun.matches(stack)) {
                tooltip.add(Component.literal("По 3 урона; дальность 24 блока; перезарядка 1,5 с.").withStyle(ChatFormatting.GRAY));
                tooltip.add(Component.literal("Попадание замедляет цель на 2 с. Броня снижает урон.").withStyle(ChatFormatting.GRAY));
            }
            return;
        }
        CompoundTag properties = getAICraftData(stack);
        var design = com.watermelon0117.aicraft.abilities.GeneratedDesign.read(stack);
        String description=properties.getString("nativeDescription");
        if(description.isBlank()&&design!=null)description=java.util.Objects.requireNonNullElse(design.summary, "");
        if(description!=null&&!description.isBlank())
            tooltip.add(Component.literal(com.watermelon0117.aicraft.abilities.GeneratedDesign.shortDescription(description)).withStyle(ChatFormatting.YELLOW));
        if (design != null) {
            tooltip.add(Component.literal(design.kind.equals("block") ? "Объёмный блок: ПКМ по поверхности — установить." : "Предмет со своей механикой.").withStyle(ChatFormatting.AQUA));
            for (String line : design.descriptions()) tooltip.add(Component.literal(line).withStyle(ChatFormatting.GRAY));
            if (design.kind.equals("block")) return;
        }
        if (properties.getBoolean("isPickaxe")) {
            tooltip.add(Component.literal("Кирка: добывает камень и руду.").withStyle(ChatFormatting.GRAY));
        }
        if (properties.getBoolean("isAxe")) {
            tooltip.add(Component.literal("Топор: рубит древесину; ПКМ снимает кору и очищает медь.").withStyle(ChatFormatting.GRAY));
        }
        if (properties.getBoolean("isShovel")) {
            tooltip.add(Component.literal("Лопата: копает землю; ПКМ делает тропинки и тушит костры.").withStyle(ChatFormatting.GRAY));
        }
        if (properties.getBoolean("isHoe")) {
            tooltip.add(Component.literal("Мотыга: ПКМ вспахивает землю.").withStyle(ChatFormatting.GRAY));
        }
        if (isToolMelee(stack)) {
            if (properties.getBoolean("isMelee")) {
                tooltip.add(Component.literal("Оружие для ближнего боя.").withStyle(ChatFormatting.GRAY));
            }
            String tierName = switch ((Tiers) getTier(properties)) {
                case WOOD -> "деревянный";
                case STONE -> "каменный";
                case IRON -> "железный";
                case DIAMOND -> "алмазный";
                case GOLD -> "золотой";
                case NETHERITE -> "незеритовый";
                default -> "обычный";
            };
            tooltip.add(Component.literal("Уровень инструмента: " + tierName).withStyle(ChatFormatting.DARK_GRAY));
            if (properties.getBoolean("invincible")) {
                tooltip.add(Component.literal("Не изнашивается.").withStyle(ChatFormatting.GRAY));
            } else {
                tooltip.add(Component.literal("Прочность: " + Math.max(0, getMaxDamage(stack) - stack.getDamageValue()) + "/" + getMaxDamage(stack)).withStyle(ChatFormatting.DARK_GRAY));
            }
        }
        if (stack.is(ItemInit.MAIN_FOOD_ITEM.get())) {
            tooltip.add(Component.literal((properties.getBoolean("isDrink") ? "Напиток" : "Еда") + ": восстанавливает " + properties.getByte("nutrition") + " ед. сытости.").withStyle(ChatFormatting.GRAY));
        } else if (description.isBlank() && design == null && !isToolMelee(stack) && !properties.getBoolean("isBow") && com.watermelon0117.aicraft.abilities.AbilityRuntime.program(stack).isEmpty()) {
            tooltip.add(Component.literal("Обычный предмет без особого действия при использовании.").withStyle(ChatFormatting.GRAY));
        }
        com.watermelon0117.aicraft.abilities.AbilityDesign.tooltip(stack, tooltip);
        if (tooltipFlag.isAdvanced()) {
            CompoundTag tag = getAICraftData(stack);
            tooltip.add(Component.literal(tag.toString()).withStyle(ChatFormatting.DARK_GRAY));
        }
    }

    @Override
    public Component getName(ItemStack itemStack) {
        CompoundTag tag = getAICraftData(itemStack);
        String name = tag.getString("name");
        if (name.contentEquals("")) {
            name = "Main Item";
        }
        return Component.literal(name);
    }
    public static String getID(ItemStack stack) {
        if (stack == null || stack.isEmpty() || !MainItem.isMainItem(stack))
            return null;
        CompoundTag tag = getAICraftData(stack);
        return tag.contains("id", Tag.TAG_STRING) ? tag.getString("id") : null;
    }
    public static boolean isMainItem(ItemStack a) {
        if (a == null) return false;
        return (a.is(ItemInit.MAIN_ITEM.get()) || a.is(ItemInit.MAIN_FOOD_ITEM.get()));
    }
    private static Tier getTier(CompoundTag tag){
        int index = Math.max(0, Math.min(Tiers.values().length - 1, tag.getByte("tier")));
        return Tiers.values()[index];
    }

    public static CompoundTag getAICraftData(ItemStack stack) {
        if (stack == null || stack.isEmpty()) {
            return new CompoundTag();
        }
        return stack.getOrDefault(DataComponents.CUSTOM_DATA, CustomData.EMPTY)
                .copyTag()
                .getCompound("aicraft");
    }

    @Override
    public void initializeClient(Consumer<IClientItemExtensions> consumer) {
        if (renderer == null) {
            renderer = new MyBlockEntityWithoutLevelRenderer();
        }
        consumer.accept(new IClientItemExtensions() {
            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                return renderer;
            }
        });
    }
    private InteractionResult axeUseOn(UseOnContext p_40529_){
        Level level = p_40529_.getLevel();
        BlockPos blockpos = p_40529_.getClickedPos();
        Player player = p_40529_.getPlayer();
        BlockState blockstate = level.getBlockState(blockpos);
        Optional<BlockState> optional = Optional.ofNullable(blockstate.getToolModifiedState(p_40529_, ItemAbilities.AXE_STRIP, false));
        Optional<BlockState> optional1 = optional.isPresent() ? Optional.empty() : Optional.ofNullable(blockstate.getToolModifiedState(p_40529_, ItemAbilities.AXE_SCRAPE, false));
        Optional<BlockState> optional2 = optional.isPresent() || optional1.isPresent() ? Optional.empty() : Optional.ofNullable(blockstate.getToolModifiedState(p_40529_, ItemAbilities.AXE_WAX_OFF, false));
        ItemStack itemstack = p_40529_.getItemInHand();
        Optional<BlockState> optional3 = Optional.empty();
        if (optional.isPresent()) {
            level.playSound(player, blockpos, SoundEvents.AXE_STRIP, SoundSource.BLOCKS, 1.0F, 1.0F);
            optional3 = optional;
        } else if (optional1.isPresent()) {
            level.playSound(player, blockpos, SoundEvents.AXE_SCRAPE, SoundSource.BLOCKS, 1.0F, 1.0F);
            level.levelEvent(player, 3005, blockpos, 0);
            optional3 = optional1;
        } else if (optional2.isPresent()) {
            level.playSound(player, blockpos, SoundEvents.AXE_WAX_OFF, SoundSource.BLOCKS, 1.0F, 1.0F);
            level.levelEvent(player, 3004, blockpos, 0);
            optional3 = optional2;
        }

        if (optional3.isPresent()) {
            if (player instanceof ServerPlayer) {
                CriteriaTriggers.ITEM_USED_ON_BLOCK.trigger((ServerPlayer)player, blockpos, itemstack);
            }

            level.setBlock(blockpos, optional3.get(), 11);
            level.gameEvent(GameEvent.BLOCK_CHANGE, blockpos, GameEvent.Context.of(player, optional3.get()));
            if (player != null) {
                itemstack.hurtAndBreak(1, player, LivingEntity.getSlotForHand(p_40529_.getHand()));
            }

            return InteractionResult.sidedSuccess(level.isClientSide);
        } else {
            return InteractionResult.PASS;
        }
    }
    private InteractionResult shovelUseOn(UseOnContext p_43119_) {
        Level level = p_43119_.getLevel();
        BlockPos blockpos = p_43119_.getClickedPos();
        BlockState blockstate = level.getBlockState(blockpos);
        if (p_43119_.getClickedFace() == Direction.DOWN) {
            return InteractionResult.PASS;
        } else {
            Player player = p_43119_.getPlayer();
            BlockState blockstate1 = blockstate.getToolModifiedState(p_43119_, ItemAbilities.SHOVEL_FLATTEN, false);
            BlockState blockstate2 = null;
            if (blockstate1 != null && level.isEmptyBlock(blockpos.above())) {
                level.playSound(player, blockpos, SoundEvents.SHOVEL_FLATTEN, SoundSource.BLOCKS, 1.0F, 1.0F);
                blockstate2 = blockstate1;
            } else if ((blockstate2 = blockstate.getToolModifiedState(p_43119_, ItemAbilities.SHOVEL_DOUSE, false)) != null) {
                if (!level.isClientSide) {
                    level.levelEvent((Player)null, 1009, blockpos, 0);
                }
            }

            if (blockstate2 != null) {
                if (!level.isClientSide) {
                    level.setBlock(blockpos, blockstate2, 11);
                    level.gameEvent(GameEvent.BLOCK_CHANGE, blockpos, GameEvent.Context.of(player, blockstate2));
                    if (player != null) {
                        p_43119_.getItemInHand().hurtAndBreak(
                                1, player, LivingEntity.getSlotForHand(p_43119_.getHand()));
                    }
                }

                return InteractionResult.sidedSuccess(level.isClientSide);
            } else {
                return InteractionResult.PASS;
            }
        }
    }
    private InteractionResult hoeUseOn(UseOnContext p_41341_) {
        Level level = p_41341_.getLevel();
        BlockPos blockpos = p_41341_.getClickedPos();
        BlockState toolModifiedState = level.getBlockState(blockpos).getToolModifiedState(p_41341_, ItemAbilities.HOE_TILL, false);
        Pair<Predicate<UseOnContext>, Consumer<UseOnContext>> pair = toolModifiedState == null ? null : Pair.of(ctx -> true, HoeItem.changeIntoState(toolModifiedState));
        if (pair == null) {
            return InteractionResult.PASS;
        } else {
            Predicate<UseOnContext> predicate = pair.getFirst();
            Consumer<UseOnContext> consumer = pair.getSecond();
            if (predicate.test(p_41341_)) {
                Player player = p_41341_.getPlayer();
                level.playSound(player, blockpos, SoundEvents.HOE_TILL, SoundSource.BLOCKS, 1.0F, 1.0F);
                if (!level.isClientSide) {
                    consumer.accept(p_41341_);
                    if (player != null) {
                        p_41341_.getItemInHand().hurtAndBreak(
                                1, player, LivingEntity.getSlotForHand(p_41341_.getHand()));
                    }
                }

                return InteractionResult.sidedSuccess(level.isClientSide);
            } else {
                return InteractionResult.PASS;
            }
        }
    }
}
