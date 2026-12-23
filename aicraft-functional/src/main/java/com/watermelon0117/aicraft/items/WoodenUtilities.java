package com.watermelon0117.aicraft.items;

import com.watermelon0117.aicraft.init.ItemInit;
import java.util.Locale;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.EquipmentSlotGroup;
import net.minecraft.world.entity.ai.attributes.AttributeModifier;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.item.component.ItemAttributeModifiers;

public final class WoodenUtilities {
    public static String kind(ItemStack stack) {
        if (!MainItem.isMainItem(stack)) return "";
        var data=MainItem.getAICraftData(stack);
        String name=data.getString("name").toLowerCase(Locale.ROOT).strip();
        String id=data.getString("id");
        if(id.equals("Wooden Stilts__17e78e2e65fed42d") || name.equals("деревянные ходули") || name.equals("ходули")) return "stilts";
        if(id.equals("Wooden Helmet__814b93b54c178e70") || name.equals("деревянный шлем")) return "helmet";
        if(id.equals("Wooden Apple Press__470649cf30e526e9") || name.equals("деревянный яблочный пресс") || name.equals("яблочный пресс")) return "press";
        return "";
    }
    public static EquipmentSlot slot(ItemStack stack) {
        return switch(kind(stack)) {case "stilts" -> EquipmentSlot.FEET; case "helmet" -> EquipmentSlot.HEAD; default -> null;};
    }
    public static ItemAttributeModifiers attributes(ItemStack stack) {
        boolean stilts=kind(stack).equals("stilts");
        return ItemAttributeModifiers.builder().add(stilts?Attributes.STEP_HEIGHT:Attributes.ARMOR,
            new AttributeModifier(ResourceLocation.fromNamespaceAndPath("aicraft",stilts?"stilts_step":"wooden_helmet"),
                stilts?0.5:2,AttributeModifier.Operation.ADD_VALUE),
            stilts?EquipmentSlotGroup.FEET:EquipmentSlotGroup.HEAD).build();
    }
    public static InteractionResultHolder<ItemStack> use(Player player, ItemStack stack) {
        EquipmentSlot slot=slot(stack);
        if(slot!=null) {
            if(!player.getItemBySlot(slot).isEmpty()) {
                player.displayClientMessage(Component.literal("Сначала освободи соответствующий слот брони."),true);
                return InteractionResultHolder.fail(stack);
            }
            if(!player.level().isClientSide) player.setItemSlot(slot,stack.split(1));
            return InteractionResultHolder.sidedSuccess(stack,player.level().isClientSide);
        }
        if(player.level().isClientSide) return InteractionResultHolder.success(stack);
        if(player.getPersistentData().getLong("aicraft:press_ready")>player.level().getGameTime()) return InteractionResultHolder.fail(stack);
        int apples=0,bottles=0;
        for(int i=0;i<player.getInventory().getContainerSize();i++) {
            var s=player.getInventory().getItem(i);
            if(s.is(Items.APPLE)) apples+=s.getCount();
            if(s.is(Items.GLASS_BOTTLE)) bottles+=s.getCount();
        }
        if(apples<2 || bottles<1) {
            player.displayClientMessage(Component.literal("Нужны 2 яблока и 1 пустая бутылочка в инвентаре."),true);
            return InteractionResultHolder.fail(stack);
        }
        int neededApples=2,neededBottles=1;
        for(int i=0;i<player.getInventory().getContainerSize();i++) {
            var s=player.getInventory().getItem(i);
            if(s.is(Items.APPLE)) {int n=Math.min(neededApples,s.getCount());s.shrink(n);neededApples-=n;}
            else if(s.is(Items.GLASS_BOTTLE)) {int n=Math.min(neededBottles,s.getCount());s.shrink(n);neededBottles-=n;}
        }
        ItemStack juice=new ItemStack(ItemInit.APPLE_JUICE.get());
        if(!player.getInventory().add(juice)) player.drop(juice,false);
        player.getInventory().setChanged();
        player.getPersistentData().putLong("aicraft:press_ready",player.level().getGameTime()+20);
        player.level().playSound(null,player.blockPosition(),SoundEvents.SLIME_SQUISH,SoundSource.PLAYERS,.7F,.8F);
        player.displayClientMessage(Component.literal("Яблочный сок готов!"),true);
        return InteractionResultHolder.consume(stack);
    }
}

