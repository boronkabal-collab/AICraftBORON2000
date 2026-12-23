package aicraft.dynamic;

import com.google.gson.*;
import com.watermelon0117.aicraft.dynamic.client.*;
import net.minecraft.client.KeyMapping;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import java.nio.file.*;
import java.util.*;

/** Canonical real-key fixture driver; inert for humans and outside critical runs. */
public final class QuickInputClient implements DynamicClientMechanic {
 private ClientModuleScope scope;
 private String run="";
 private int tick;
 private final Map<KeyMapping,Integer> releasedAt=new HashMap<>();
 public void onLoad(ClientModuleScope s){scope=s;s.listen(ClientTickEvent.Pre.class,e->input());s.onClose(this::release);}
 private void release(){for(var key:releasedAt.keySet())key.setDown(false);releasedAt.clear();}
 private void input(){
  var mc=scope.minecraft();
  if(mc.player==null||!mc.player.getStringUUID().equals(FixtureContext.ACTOR))return;
  try{
   var p=JsonParser.parseString(Files.readString(Path.of("fixture-plan.json"))).getAsJsonObject();
   if(!p.has("target_key")||!scope.targetKey().equals(p.get("target_key").getAsString())||!p.has("generation")||!scope.generation().equals(p.get("generation").getAsString())){release();return;}
   if(!p.has("test_stage")||!Set.of("critical","full").contains(p.get("test_stage").getAsString())||p.has("idle")&&p.get("idle").getAsBoolean()){
    release();run="";tick=0;return;
   }
   if(!p.has("allow_action")||!p.get("allow_action").getAsBoolean()){release();return;}
   String next=p.get("run_id").getAsString();
   if(!next.equals(run)){release();run=next;tick=0;}
   tick++;
   for(var it=releasedAt.entrySet().iterator();it.hasNext();){var e=it.next();if(tick>=e.getValue()){e.getKey().setDown(false);it.remove();}}
   for(var value:p.getAsJsonArray("quick_inputs")){
    var action=value.getAsJsonObject();if(action.get("tick").getAsInt()!=tick)continue;
    mc.setScreen(null);
    for(var name:action.getAsJsonArray("keys")){
     String key=name.getAsString();KeyMapping mapping=switch(key){
      case "use"->mc.options.keyUse;case "attack"->mc.options.keyAttack;
      case "jump"->mc.options.keyJump;case "sneak"->mc.options.keyShift;
      case "forward"->mc.options.keyUp;default->throw new IllegalArgumentException("Unsupported input "+key);};
     mapping.setDown(true);KeyMapping.click(mapping.getKey());releasedAt.put(mapping,tick+action.get("hold_ticks").getAsInt());
     var row=new JsonObject();row.addProperty("run_id",run);row.addProperty("stage","key_press");row.addProperty("phase","ClientTickEvent.Pre");row.addProperty("key",key);row.addProperty("tick",tick);
     Files.writeString(Path.of("fixture-quick-input.jsonl"),row+"\n",StandardOpenOption.CREATE,StandardOpenOption.APPEND);
    }
   }
  }catch(Exception error){release();throw new IllegalStateException("[fixture] Quick input failed",error);}
 }
}
