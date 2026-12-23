package com.watermelon0117.aicraft.generated;
import com.watermelon0117.aicraft.abilities.*;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.phys.*;
import java.util.*;
public final class ScriptRuntime {
    public static boolean run(GeneratedDesign design,String event,CompoundTag memory,ServerLevel level,Player owner,LivingEntity target,Vec3 center,GeneratedBlockEntity block) {
        if(design==null)return false;
        boolean changed=false;
        for(int i=0;i<design.rules.size();i++) {
            var rule=design.rules.get(i);if(!event.equals(rule.event))continue;
            long now=level.getGameTime();String timer="t"+i;if(memory.getLong(timer)>now)continue;
            double value=memory.getDouble(rule.variable);boolean powered=block!=null&&level.hasNeighborSignal(block.getBlockPos());
            boolean eligible=switch(rule.condition){case "state_min"->value>=rule.threshold;case "state_max"->value<=rule.threshold;case "powered"->powered;case "unpowered"->!powered;case "sneaking"->owner!=null&&owner.isShiftKeyDown();case "standing"->owner!=null&&!owner.isShiftKeyDown();default->true;};
            if(!eligible)continue;
            boolean acted=false;
            switch(rule.operation) {
                case "add"->{memory.putDouble(rule.variable,Math.clamp(value+rule.value,0,1000));acted=true;}
                case "set"->{memory.putDouble(rule.variable,Math.clamp(rule.value,0,1000));acted=true;}
                case "signal"->{if(block!=null){block.setSignal((int)Math.clamp(rule.value,0,15));acted=true;}}
                case "door"->{if(block!=null)acted=block.setOpen(event.equals("redstone")?powered:!block.memory.getBoolean("open"));}
                case "feed_food"->{if(block!=null&&owner!=null)acted=block.serveFood(owner,design);}
                case "teleport_link"->{if(block!=null)acted=block.teleportLinked(owner,target,rule);}
                case "commands"->acted=MinecraftCommands.run(level,owner,target,rule.commands);
                case "action"->{if(owner!=null){var step=GeneratedDesign.step(rule);var targets=rule.target.equals("owner")?List.<LivingEntity>of(owner):rule.target.equals("target")?(target==null?List.<LivingEntity>of():List.of(target)):level.getEntitiesOfClass(LivingEntity.class,new AABB(center,center).inflate(rule.radius),e->e.isAlive()&&(!(e instanceof Player p)||p==owner||owner.canHarmPlayer(p))).stream().limit(16).toList();acted=AbilityRuntime.perform(step,owner,targets,center,level);}}
            }
            if(acted){
                if (!"commands".equals(rule.operation) && memory.getLong("feedbackUntil") <= now) {
                    level.sendParticles(net.minecraft.core.particles.ParticleTypes.END_ROD,center.x,center.y+.7,center.z,8,.3,.3,.3,.02);
                    level.playSound(null,net.minecraft.core.BlockPos.containing(center),net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP,net.minecraft.sounds.SoundSource.BLOCKS,.35f,1.1f);
                    if(owner!=null) owner.displayClientMessage(net.minecraft.network.chat.Component.literal(switch(rule.operation){case "door"->"Дверь "+(block.memory.getBoolean("open")?"открыта":"закрыта");case "feed_food"->"Порция съедена";case "teleport_link"->"Телепортация";case "add","set"->"Состояние изменено";case "signal"->"Сигнал изменён";default->"Механика сработала";}),true);
                    memory.putLong("feedbackUntil",now+10);
                }
                int wait="commands".equals(rule.operation)?Math.max(0,rule.cooldown):Math.max(rule.cooldown,event.equals("timer")?rule.interval:10);memory.putLong(timer,now+wait);changed=true;}
        }
        return changed;
    }
}
