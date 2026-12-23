package com.watermelon0117.aicraft.dynamic.client;

import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.sound.PlaySoundEvent;

/** Scoped synchronous preview execution; never mutes normal game audio. */
@EventBusSubscriber(modid="aicraft", value=Dist.CLIENT)
public final class PreviewIsolation {
 private static final ThreadLocal<Integer> depth=ThreadLocal.withInitial(()->0);
 private PreviewIsolation(){}
 public static boolean active(){return depth.get()>0;}
 public static void run(Runnable action){
  int previous=depth.get();depth.set(previous+1);
  try{action.run();}finally{if(previous==0)depth.remove();else depth.set(previous);}
 }
 public static void requireLive(String operation){
  if(active())throw new IllegalStateException("Preview isolation forbids "+operation);
 }
 @SubscribeEvent public static void sound(PlaySoundEvent event){
  if(active())event.setSound(null);
 }
}
