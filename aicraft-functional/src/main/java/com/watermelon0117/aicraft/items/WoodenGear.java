package com.watermelon0117.aicraft.items;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.ItemAttributeModifiers;
import net.minecraft.world.entity.*;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.ai.attributes.*;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.InteractionResultHolder;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.entity.living.LivingFallEvent;
@EventBusSubscriber(modid="aicraft")
public final class WoodenGear {
 public static boolean stilts(ItemStack s){return MainItem.isMainItem(s)&&MainItem.getAICraftData(s).getString("id").equals("Wooden Stilts__17e78e2e65fed42d");}
 public static boolean helmet(ItemStack s){return MainItem.isMainItem(s)&&MainItem.getAICraftData(s).getString("id").equals("Wooden Helmet__814b93b54c178e70");}
 public static EquipmentSlot slot(ItemStack s){return stilts(s)?EquipmentSlot.FEET:helmet(s)?EquipmentSlot.HEAD:null;}
 public static InteractionResultHolder<ItemStack> equip(Player p,ItemStack s){var slot=slot(s);if(!p.getItemBySlot(slot).isEmpty())return InteractionResultHolder.fail(s);if(!p.level().isClientSide)p.setItemSlot(slot,s.split(1));return InteractionResultHolder.sidedSuccess(s,p.level().isClientSide);}
 public static ItemAttributeModifiers modifiers(ItemStack s){
  if(stilts(s))return ItemAttributeModifiers.builder().add(Attributes.STEP_HEIGHT,new AttributeModifier(ResourceLocation.fromNamespaceAndPath("aicraft","stilts_step"),.8,AttributeModifier.Operation.ADD_VALUE),EquipmentSlotGroup.FEET).build();
  return ItemAttributeModifiers.builder().add(Attributes.ARMOR,new AttributeModifier(ResourceLocation.fromNamespaceAndPath("aicraft","wooden_helmet_armor"),2,AttributeModifier.Operation.ADD_VALUE),EquipmentSlotGroup.HEAD).build();
 }
 @SubscribeEvent public static void fall(LivingFallEvent e){if(stilts(e.getEntity().getItemBySlot(EquipmentSlot.FEET)))e.setDistance(Math.max(0,e.getDistance()-2));}
}
