package com.watermelon0117.aicraft.nativecode;

import com.watermelon0117.aicraft.items.MainItem;
import com.watermelon0117.aicraft.AICraftingTable;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.Vec3;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.event.tick.PlayerTickEvent;

@EventBusSubscriber(modid=AICraftingTable.MODID)
public final class NativeRuntime {
    private static final ConcurrentHashMap<String,NativeMechanic> modules=new ConcurrentHashMap<>();
    private static NativeMechanic load(String name) throws ReflectiveOperationException {
        if (name == null || !name.matches("com[.]watermelon0117[.]aicraft[.]compiled[.]Item_[a-f0-9]{32}"))
            throw new ClassNotFoundException("Invalid legacy mechanic");
        var module=modules.get(name);
        if(module==null){module=(NativeMechanic)Class.forName(name).getDeclaredConstructor().newInstance();modules.put(name,module);}
        return module;
    }
    public static String module(ItemStack stack) { return MainItem.getAICraftData(stack).getString("nativeClass"); }
    public static boolean has(ItemStack stack) { return !module(stack).isBlank()||com.watermelon0117.aicraft.dynamic.DynamicModules.has(stack); }
    public static boolean run(String event,ItemStack stack,ServerLevel level,Player player,LivingEntity target,Vec3 position) {
        return run(event,stack,level,player,target,position,null);
    }
    public static boolean run(String event,ItemStack stack,ServerLevel level,Player player,LivingEntity target,Vec3 position,com.watermelon0117.aicraft.generated.GeneratedBlockEntity block) {
        var dynamic=com.watermelon0117.aicraft.dynamic.DynamicModules.find(stack,player);
        String name=module(stack);if(name.isBlank()&&dynamic==null)return false;
        try {
            NativeMechanic mechanic=dynamic!=null?dynamic:load(name);
            String description=com.watermelon0117.aicraft.abilities.GeneratedDesign.shortDescription(mechanic.description());
            if(!description.isBlank()&&!description.equals(MainItem.getAICraftData(stack).getString("nativeDescription"))) {
                var root=stack.getOrDefault(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.EMPTY).copyTag();
                root.getCompound("aicraft").putString("nativeDescription",description);
                stack.set(net.minecraft.core.component.DataComponents.CUSTOM_DATA,net.minecraft.world.item.component.CustomData.of(root));
            }
            boolean acted=mechanic.onEvent(new NativeContext(event,level,player,target,stack,position,block));
            return acted;
        }catch(Exception|LinkageError|AssertionError failure) {
            if(dynamic!=null)com.watermelon0117.aicraft.dynamic.DynamicModules.failFor(com.watermelon0117.aicraft.dynamic.DynamicModules.targetKey(stack),com.watermelon0117.aicraft.dynamic.VirtualTestPlayer.isTestActor(player==null?null:player.getUUID()),failure);
            System.err.println("AICRAFT_NATIVE_FAILURE class="+name+" event="+event+" reason="+failure);
            if(player!=null&&!event.equals("tick"))player.displayClientMessage(net.minecraft.network.chat.Component.literal("Java-механика недоступна: "+failure.getClass().getSimpleName()),true);
            return false;
        }
    }
    @SubscribeEvent public static void attack(net.neoforged.neoforge.event.entity.player.AttackEntityEvent event) {
        Player player=event.getEntity();if(!(player.level() instanceof ServerLevel level))return;
        ItemStack stack=player.getMainHandItem();if(!has(stack))return;
        try {
            var dynamic=com.watermelon0117.aicraft.dynamic.DynamicModules.find(stack,player);
            var mechanic=dynamic!=null?dynamic:load(module(stack));
            if(!mechanic.replacesVanillaAttack())return;
            event.setCanceled(true);
            LivingEntity target=event.getTarget() instanceof LivingEntity living?living:null;
            run("attack",stack,level,player,target,event.getTarget().position());
        }catch(Exception|LinkageError|AssertionError failure){if(com.watermelon0117.aicraft.dynamic.DynamicModules.has(stack))com.watermelon0117.aicraft.dynamic.DynamicModules.failFor(com.watermelon0117.aicraft.dynamic.DynamicModules.targetKey(stack),com.watermelon0117.aicraft.dynamic.VirtualTestPlayer.isTestActor(player==null?null:player.getUUID()),failure);System.err.println("AICRAFT_NATIVE_ATTACK_FAILURE "+failure);}
    }
    @SubscribeEvent public static void tick(PlayerTickEvent.Post event) {
        Player player=event.getEntity();if(!(player.level() instanceof ServerLevel level))return;
        for(ItemStack stack:player.getInventory().items)if(has(stack))run("tick",stack,level,player,null,player.position());
        for(ItemStack stack:player.getInventory().armor)if(has(stack))run("tick",stack,level,player,null,player.position());
        ItemStack offhand=player.getOffhandItem();if(has(offhand))run("tick",offhand,level,player,null,player.position());
    }
}
