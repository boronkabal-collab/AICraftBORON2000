package com.watermelon0117.aicraft.abilities;

import com.google.gson.*;
import com.watermelon0117.aicraft.common.ItemStackArray;
import com.watermelon0117.aicraft.items.MainItem;
import net.minecraft.core.component.DataComponents;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.item.*;
import net.minecraft.world.item.component.CustomData;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Bounded geometry and stateful event programs generated as data, never executable JVM code. */
public final class GeneratedDesign {
    public String kind = "item";
    public List<Part> parts = new ArrayList<>();
    public List<Rule> rules = new ArrayList<>();
    public Rule activation;
    public int revision;
    public boolean surfaceAtlas;
    public int foodNutrition, foodServings;
    public float foodSaturation;
    public String summary;
    public static String shortDescription(String text) {
        if(text==null)return "";
        return text.strip(); // Preserve complete instructions; the client wraps by pixel width.
    }
    public static final Set<String> MATERIALS = Set.of("wood", "stone", "metal", "glass", "obsidian", "food", "picture");
    public static class Part {
        public double x0,y0,z0,x1=1,y1=1,z1=1;
        public String material = "wood";
        public boolean moving;
    }
    public static class Rule {
        public String event="use", condition="always", variable="charge", operation="add", action="heal", target="nearby", effect, destination="impact", summary;
        public List<String> commands;
        public double threshold=0, value=1, power=1, radius=3;
        public int interval=20, cooldown=20, duration=100;
    }
    public static final Set<String> EVENTS=Set.of("place","use","timer","nearby","redstone","melee_hit","projectile_hit","mine","consume");
    public static boolean blockEligible(ItemStackArray recipe) {
        boolean block=false;
        for (ItemStack s:recipe.items) { if(s.getItem() instanceof BowItem || s.getItem() instanceof TieredItem) return false; block |= s.getItem() instanceof BlockItem || isBlock(s); }
        return block && !MaterialProfile.of(recipe).capabilities.contains("bow");
    }
    public static GeneratedDesign read(ItemStack stack) {
        try { String json=MainItem.getAICraftData(stack).getString("generatedDesign");
            var design=json.isBlank()?null:AbilityProgram.JSON.fromJson(json,GeneratedDesign.class);
            var canonical=com.watermelon0117.aicraft.common.SpecialItemManager.findCanonical(MainItem.getID(stack));
            if(canonical!=null){String updated=MainItem.getAICraftData(canonical).getString("generatedDesign");
                if(!updated.isBlank()&&!updated.equals(json)){var candidate=AbilityProgram.JSON.fromJson(updated,GeneratedDesign.class);if(design==null||candidate.revision>design.revision)design=candidate;}}
            return design; }
        catch(RuntimeException e) { return null; }
    }
    /** Correct a known legacy mismatch; do not reinterpret unrelated generated items. */
    public static void repairLegacyMoltDescription(GeneratedDesign design) {
        if (design == null || design.rules == null) return;
        for (Rule r : design.rules) if (r.commands != null && r.commands.size() == 3
                && r.commands.get(0).contains("type=#minecraft:raiders,distance=..6")
                && r.commands.get(1).contains("effect give @e[tag=aicraft_victim] minecraft:weakness 5 0")
                && r.commands.get(2).equals("execute as @e[tag=aicraft_victim,tag=!aicraft_molt_mark] run tag @s add aicraft_molt_mark")) {
            r.summary = "Первый удар помечает цель; повторный ослабляет её и налётчиков в 6 м на 5 с (Слабость I).";
            design.summary = r.summary;
        }
    }
    public static boolean isBlock(ItemStack stack) { var d=read(stack); return d!=null && "block".equals(d.kind); }
    public void apply(ItemStack stack) {
        summary=shortDescription(summary);
        CompoundTag root=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();
        CompoundTag data=root.getCompound("aicraft"); data.putString("generatedDesign",AbilityProgram.JSON.toJson(this)); root.put("aicraft",data);
        stack.set(DataComponents.CUSTOM_DATA,CustomData.of(root));
    }
    public GeneratedDesign validate(MaterialProfile p, boolean canBlock) {
        if(activation != null && rules != null && activation.operation != null && Set.of("action","teleport_link","signal","door","feed_food").contains(activation.operation)) {
            rules=new ArrayList<>(rules);int index=rules.size();
            for(int i=0;i<rules.size();i++) if(rules.get(i)!=null&&java.util.Objects.equals(activation.event,rules.get(i).event)&&"set".equals(rules.get(i).operation)) {index=i;break;}
            rules.add(index,activation);
        }
        activation=null;
        if(!"item".equals(kind) && !"block".equals(kind)) kind = canBlock ? "block" : "item";
        if("block".equals(kind) && !canBlock) { kind="item"; parts=new ArrayList<>(); }
        if(parts != null) { var unique = new ArrayList<Part>(); var seen = new HashSet<String>(); for (Part part : parts) if (part!=null && seen.add(AbilityProgram.JSON.toJson(part))) unique.add(part); parts=unique; }
        if(parts==null) parts=new ArrayList<>();
        if("item".equals(kind)) parts=new ArrayList<>();
        if(parts.size()>8) parts=new ArrayList<>(parts.subList(0,8));
        for(Part b:parts) repairPart(b);
        if("block".equals(kind) && parts.isEmpty()) parts.add(new Part());
        if(rules==null) rules=new ArrayList<>();
        var kept=new ArrayList<Rule>();
        for(Rule r:rules) {
            if(r==null) continue;
            if(r.event==null || !EVENTS.contains(r.event)) r.event="use";
            if(r.condition==null || !Set.of("always","standing","sneaking","powered","unpowered","state_min","state_max").contains(r.condition)) r.condition="always";
            if(r.commands!=null && !r.commands.isEmpty()) {
                if("item".equals(kind) && Set.of("place","timer","nearby","redstone").contains(r.event)) r.event="use";
                if("projectile_hit".equals(r.event) && !p.capabilities.contains("bow")) r.event="use";
                var cleaned=com.watermelon0117.aicraft.generated.MinecraftCommands.keep(r.commands);
                if(!cleaned.isEmpty()) { r.commands=cleaned; r.operation="commands"; r.cooldown=Math.clamp(r.cooldown,0,200);  kept.add(r); }
                continue;
            }
            if(r.operation==null || !Set.of("add","set","action","teleport_link","signal","door","feed_food").contains(r.operation)) continue;
            if(r.variable==null || !r.variable.matches("[a-z]{1,16}")) r.variable="state";
            if("item".equals(kind) && Set.of("place","timer","nearby","redstone").contains(r.event)) r.event="use";
            if("projectile_hit".equals(r.event) && !p.capabilities.contains("bow")) r.event="use";
            if(!Double.isFinite(r.threshold)) r.threshold=0; if(!Double.isFinite(r.value)) r.value=1; if(!Double.isFinite(r.power)) r.power=1; if(!Double.isFinite(r.radius)) r.radius=3;
            r.threshold=Math.clamp(r.threshold,0,1000);r.value=Math.clamp(r.value,-100,100);r.interval=Math.clamp(r.interval,10,1200);r.cooldown=Math.clamp(r.cooldown,10,1200);
            r.radius=Math.clamp(r.radius,0,8);r.power=Math.clamp(r.power,.25,8);r.duration=Math.clamp(r.duration,20,1200);
            if("teleport_link".equals(r.operation) && !"block".equals(kind)) { r.operation="action"; r.action="teleport"; r.target="owner"; r.destination="impact"; }
            if("signal".equals(r.operation) && !"block".equals(kind)) continue;
            if("door".equals(r.operation) && !"block".equals(kind)) continue;
            if("door".equals(r.operation) && !Set.of("use","redstone").contains(r.event)) r.event="use";
            if("feed_food".equals(r.operation) && (!"block".equals(kind) || p.foodServings<=0)) continue;
            if("feed_food".equals(r.operation)) r.event="use";
            if("action".equals(r.operation)) {
                if(r.action==null || !AbilityProgram.ACTIONS.contains(r.action)) continue;
                if("effect".equals(r.action) && !usableEffect(r)) continue;
                if(r.target==null || !AbilityProgram.TARGETS.contains(r.target)) r.target="nearby";
                if(r.destination==null || !Set.of("impact","owner").contains(r.destination)) r.destination="impact";
                if("teleport".equals(r.action) && "owner".equals(r.target) && "owner".equals(r.destination)) r.destination="impact";
            }
            kept.add(r);
        }
        rules=kept;
        if("block".equals(kind) && p.door && rules.stream().noneMatch(r -> "door".equals(r.operation))) { var door=new Rule(); door.operation="door"; door.event="use"; door.condition="always"; rules.add(0,door); }
        if("block".equals(kind) && p.foodServings>0 && rules.stream().noneMatch(r -> "feed_food".equals(r.operation))) { var eat=new Rule(); eat.operation="feed_food"; eat.event="use"; eat.condition="sneaking"; rules.add(eat); }
        boolean hasWorld = rules.stream().anyMatch(r -> r.operation!=null && Set.of("action","teleport_link","door","feed_food","commands").contains(r.operation));
        if(!hasWorld) for(String capability:p.capabilities) if(AbilityProgram.ACTIONS.contains(capability)) { var action=new Rule(); action.operation="action"; action.action=capability; action.event=p.capabilities.contains("bow")?"projectile_hit":"use"; action.condition="always"; action.target=capability.equals("heal")||capability.equals("teleport")||capability.equals("effect")?"owner":"nearby"; rules.add(action); break; }
        if(rules.stream().anyMatch(r -> "door".equals(r.operation))) { if(parts.stream().noneMatch(b -> b.moving) && !parts.isEmpty()) parts.getFirst().moving=true; for(Part b:parts) if(b.moving && (b.z0<0 || b.z1>.1875)) { b.z0=0; b.z1=.125; } }
        foodNutrition = Math.clamp(p.foodNutrition, 0, 20); foodSaturation = Math.clamp(p.foodSaturation, 0, 20); foodServings = p.foodServings;
        if ("item".equals(kind)) for (Rule r : rules) if ("use".equals(r.event) && "target".equals(r.target) && "action".equals(r.operation))
            r.target = r.action != null && (r.action.equals("heal") || r.action.equals("effect") || r.action.equals("teleport")) ? "owner" : "nearby";
        return this;
    }
    private static void repairPart(Part b) {
        if(b.material==null || !MATERIALS.contains(b.material)) b.material="wood";
        if(!Double.isFinite(b.x0)) b.x0=0; if(!Double.isFinite(b.y0)) b.y0=0; if(!Double.isFinite(b.z0)) b.z0=0;
        if(!Double.isFinite(b.x1)) b.x1=1; if(!Double.isFinite(b.y1)) b.y1=1; if(!Double.isFinite(b.z1)) b.z1=1;
        if(b.x1<b.x0){double t=b.x0;b.x0=b.x1;b.x1=t;} if(b.y1<b.y0){double t=b.y0;b.y0=b.y1;b.y1=t;} if(b.z1<b.z0){double t=b.z0;b.z0=b.z1;b.z1=t;}
        b.x0=Math.clamp(b.x0,0,1);b.y0=Math.clamp(b.y0,0,1);b.z0=Math.clamp(b.z0,0,1);b.x1=Math.clamp(b.x1,0,1);b.y1=Math.clamp(b.y1,0,1);b.z1=Math.clamp(b.z1,0,1);
        thicken(b);
    }
    private static void thicken(Part b) {
        double[] x=thickenAxis(b.x0,b.x1); b.x0=x[0]; b.x1=x[1];
        double[] y=thickenAxis(b.y0,b.y1); b.y0=y[0]; b.y1=y[1];
        double[] z=thickenAxis(b.z0,b.z1); b.z0=z[0]; b.z1=z[1];
    }
    private static double[] thickenAxis(double start,double end) {
        if(end-start>=.0625) return new double[]{start,end};
        double low=(start+end)/2-.03125, high=low+.0625;
        if(low<0){high-=low;low=0;} if(high>1){low-=high-1;high=1;}
        if(high-low<.0625){low=0;high=.0625;}
        return new double[]{low,high};
    }
    private static boolean usableEffect(Rule r) {
        String effect=r.effect==null?"":r.effect;
        if(!effect.contains(":")) effect="minecraft:"+effect;
        var key=net.minecraft.resources.ResourceLocation.tryParse(effect);
        if(key==null || net.minecraft.core.registries.BuiltInRegistries.MOB_EFFECT.getHolder(key).isEmpty()) return false;
        r.effect=effect; return true;
    }
    public static AbilityProgram.Step step(Rule r) { var s=new AbilityProgram.Step("use",r.action,r.target);s.effect=r.effect;s.power=r.power;s.radius=r.radius;s.duration=r.duration;s.cooldown=r.cooldown;s.destination=r.destination;return s; }
    public java.util.List<String> descriptions() {
        var lines = new ArrayList<String>();
        for (Rule r : rules) {
            String when = switch(r.event) {case "place" -> "При установке";case "timer" -> "Каждые " + Math.max(r.interval,r.cooldown)/20.0 + " с";case "nearby" -> "Когда рядом существо";case "redstone" -> "При сигнале редстоуна";case "melee_hit" -> "При ударе";case "projectile_hit" -> "При попадании стрелы";case "mine" -> "При добыче";case "consume" -> "После еды";default -> "ПКМ";};
            if("commands".equals(r.operation)) { lines.add(when + ": " + (r.summary==null||r.summary.isBlank()?summary==null||summary.isBlank()?"особая механика":summary:r.summary) + "."); continue; }
            String variable = r.variable==null ? "состояние" : r.variable.equals("charge") ? "заряд" : r.variable;
            String action = switch(r.operation) {case "add" -> variable + (r.value >= 0 ? " +" : " ") + r.value;case "set" -> variable + " = " + r.value;case "signal" -> "выдать сигнал " + (int)r.value;case "teleport_link" -> "перенести " + (r.target.equals("nearby") ? "существ рядом" : r.target.equals("target") ? "цель" : "игрока") + " к связанному блоку";default -> switch(r.action) {case "teleport" -> "телепортация";case "heal" -> "лечение";case "ignite" -> "поджигание";case "pull" -> "притяжение предметов";case "effect" -> "эффект " + r.effect;case "explode" -> "взрыв";case "lightning" -> "молния";default -> "отбрасывание";};};
            if(r.operation.equals("door")) action = r.event.equals("redstone") ? "открыть при сигнале, закрыть без сигнала" : "открыть / закрыть дверь";
            if(r.operation.equals("feed_food")) action = "съесть порцию: восстановить " + foodNutrition + " ед. голода (запас " + foodServings + ")";
            String condition = switch(r.condition) {case "state_min" -> ", если " + variable + " ≥ " + r.threshold;case "state_max" -> ", если " + variable + " ≤ " + r.threshold;case "powered" -> ", при включённом редстоуне";case "unpowered" -> ", без редстоуна";case "sneaking" -> ", при приседании";default -> "";};
            if(r.condition.equals("standing")) condition = ", без приседания";
            lines.add(when + condition + ": " + action + ".");
        }
        if (rules.stream().anyMatch(r -> r.operation.equals("teleport_link"))) lines.add("Поставь два блока этого вида — они свяжутся (до 128 м).");
        return lines;
    }
    public static CompletableFuture<GeneratedDesign> plan(String name,ItemStackArray recipe,MaterialProfile p) {
        return plan(name, recipe, p, "");
    }
    public static CompletableFuture<GeneratedDesign> plan(String name,ItemStackArray recipe,MaterialProfile p,String concept) {
        boolean block=blockEligible(recipe);
        JsonObject schema=JsonParser.parseString("""
        {"type":"object","properties":{"kind":{"type":"string"},"parts":{"type":"array","maxItems":24,"items":{"type":"object","properties":{"x0":{"type":"number"},"y0":{"type":"number"},"z0":{"type":"number"},"x1":{"type":"number"},"y1":{"type":"number"},"z1":{"type":"number"}},"required":["x0","y0","z0","x1","y1","z1"],"additionalProperties":false}},"rules":{"type":"array","maxItems":16,"items":{"type":"object","properties":{"event":{"type":"string"},"condition":{"type":"string"},"variable":{"type":"string"},"threshold":{"type":"number"},"operation":{"type":"string"},"value":{"type":"number"},"action":{"type":"string"},"target":{"type":"string"},"effect":{"type":"string"},"destination":{"type":"string"},"interval":{"type":"integer"},"cooldown":{"type":"integer"},"duration":{"type":"integer"},"power":{"type":"number"},"radius":{"type":"number"}},"required":["event","condition","variable","threshold","operation","value","interval","cooldown","action","target","duration","power","radius"],"additionalProperties":false}}},"required":["kind","parts","rules"],"additionalProperties":false}
        """).getAsJsonObject();
        var geometry=schema.getAsJsonObject("properties").getAsJsonObject("parts").getAsJsonObject("items").getAsJsonObject("properties");
        geometry.add("material", JsonParser.parseString("{\"type\":\"string\",\"enum\":[\"wood\",\"stone\",\"metal\",\"glass\",\"obsidian\",\"food\",\"picture\"]}"));
        geometry.add("moving", JsonParser.parseString("{\"type\":\"boolean\"}"));
        var partRequired=schema.getAsJsonObject("properties").getAsJsonObject("parts").getAsJsonObject("items").getAsJsonArray("required");partRequired.add("material");partRequired.add("moving");
        for (String key : List.of("x0","y0","z0","x1","y1","z1")) { geometry.getAsJsonObject(key).addProperty("minimum",0);geometry.getAsJsonObject(key).addProperty("maximum",1); }
        JsonArray kinds=new JsonArray();kinds.add("item");if(block)kinds.add("block");schema.getAsJsonObject("properties").getAsJsonObject("kind").add("enum",kinds);
        schema.getAsJsonObject("properties").add("summary", JsonParser.parseString("{\"type\":\"string\"}").getAsJsonObject());
        var rules=JsonParser.parseString("{\"type\":\"object\",\"properties\":{\"event\":{\"type\":\"string\"},\"summary\":{\"type\":\"string\"},\"commands\":{\"type\":\"array\",\"minItems\":1,\"items\":{\"type\":\"string\"}}},\"required\":[\"event\",\"summary\",\"commands\"],\"additionalProperties\":false}").getAsJsonObject();
        enumField(rules.getAsJsonObject("properties"),"event",block?List.of("place","use","timer","nearby","redstone"):p.capabilities.contains("bow")?List.of("use","melee_hit","projectile_hit","mine"):List.of("use","melee_hit","mine"));
        var ruleArray=new JsonObject(); ruleArray.addProperty("type","array"); ruleArray.add("items",rules);
        schema.getAsJsonObject("properties").add("rules", ruleArray);
        schema.getAsJsonObject("properties").getAsJsonObject("parts").addProperty("maxItems",8);
        String prompt="Stage 2: implement the SELECTED item, named \""+name+"\". "
          +"The name defines the item identity. Preserve this stage-1 concept and its ingredient contributions: "+concept+". "
          +AbilityPlanner.ITEM_IDENTITY_INSTRUCTIONS+IngredientContext.describe(recipe)+"\n"+p.describe()+". "
          +"Implement that name with Minecraft Java Edition 1.21.1 commands. There is no menu of effects and no allowed-spell list. Decide the mechanic yourself from the name and from how Minecraft works, then write the commands that make it happen. "
          +"A tool, bow, or food ingredient may keep its ordinary use, but the name must add its own behavior. Returning only the ingredient tool is a failure. "
          +"Implement the selected idea with as many commands and events as required. @s is the player. Commands run once per event. Flame particles and clouds do not burn or attract mobs by themselves; implement each promised gameplay effect explicitly. In Minecraft 1.21.1 cloud Particle NBT must be {type:\"minecraft:flame\"}, not a string. Shield ingredients inherit normal held blocking. On melee_hit and projectile_hit the struck entity is tagged aicraft_victim during the commands. Use real namespaced ids. "
          +(block?"Choose kind from the selected concept: seeds, bottled oil and egg components are handheld products even if their input was a block. Only actual placeable mechanisms are blocks. Handheld parts=[]. Item events: use, melee_hit, mine; block events: place, use, timer, nearby, redstone. ":"This is a handheld item. Events: use, melee_hit, mine"+(p.capabilities.contains("bow")?", projectile_hit":"")+". parts=[]. ")
          +(p.door&&block?"A door ingredient still opens and closes. ":"")+(p.foodServings>0&&block?"Food in a block is still eaten by sneaking, one finite portion. ":"")
          +"Write summary and each rule summary in Russian. You are free to use imaginative, atmospheric descriptions, lore and your own style; the player-facing summary must be at most 80 characters including spaces. kind="+(block?"item or block, matching the selected concept":"item")+". Geometry, if a block, is a few solid cuboids inside one block, each axis at least 0.0625, with at most one nearly square front illustration.";
        return attempt(prompt,schema,p,block,0);
    }
    private static void enumField(JsonObject props,String field,List<String> values){JsonArray a=new JsonArray();values.forEach(a::add);props.getAsJsonObject(field).add("enum",a);}
    /** Keep one illustration and shrink a banner into a front panel instead of failing the craft. */
    private static void normalizeIllustrations(List<Part> parts){
        var panels=new ArrayList<Part>();
        for(var b:parts) if(b.material!=null&&(b.material.equals("picture")||b.material.equals("food"))) panels.add(b);
        if(panels.isEmpty()) return;
        Part keep=panels.getFirst();double best=Double.MAX_VALUE;
        for(var b:panels){double w=Math.max(b.x1-b.x0,1e-6),h=Math.max(b.y1-b.y0,1e-6);double score=Math.abs(Math.log(w/h));if(score<best){best=score;keep=b;}}
        for(var b:panels) if(b!=keep) b.material="wood";
        double w=keep.x1-keep.x0,h=keep.y1-keep.y0;if(w<=0||h<=0||(w/h>=.5&&w/h<=2)) return;
        double side=Math.max(.0625,Math.round(Math.min(w,h)*16)/16.0);
        double x0=(keep.x0+keep.x1)/2-side/2,x1=x0+side,y0=(keep.y0+keep.y1)/2-side/2,y1=y0+side;
        if(x0<0){x1-=x0;x0=0;} if(x1>1){x0-=x1-1;x1=1;}
        if(y0<0){y1-=y0;y0=0;} if(y1>1){y0-=y1-1;y1=1;}
        keep.x0=x0;keep.x1=Math.max(x1,x0+.0625);keep.y0=y0;keep.y1=Math.max(y1,y0+.0625);
        if(keep.x1>1){keep.x0=Math.max(0,1-side);keep.x1=1;} if(keep.y1>1){keep.y0=Math.max(0,1-side);keep.y1=1;}
    }
    private static CompletableFuture<GeneratedDesign> attempt(String prompt,JsonObject schema,MaterialProfile p,boolean block,int tries) {
        return AbilityPlanner.request(prompt,schema).thenCompose(json->{try{var design=AbilityProgram.JSON.fromJson(json,GeneratedDesign.class);
            design.revision=3;
            if(design.parts!=null) normalizeIllustrations(design.parts);
            if(design.rules!=null){var gated=new HashSet<String>();for(var r:design.rules) if(r!=null&&r.condition!=null&&r.condition.startsWith("state_")&&r.variable!=null) gated.add(r.variable);
                var kept=new ArrayList<Rule>();for(var r:design.rules) if(r!=null&&((r.commands!=null&&!r.commands.isEmpty())||!(("add".equals(r.operation)||"set".equals(r.operation))&&(r.variable==null||!gated.contains(r.variable))))) kept.add(r);design.rules=kept;}
            var ready=design.validate(p,block);
            if(ready.rules.stream().noneMatch(r->"commands".equals(r.operation))) {
                if(tries<1) return attempt(prompt+" The previous design did not contain Minecraft commands. Implement the selected concept with commands; do not return only the ingredient.",schema,p,block,tries+1);
                if(com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs.useOpenAI)
                    return CompletableFuture.failedFuture(new IllegalStateException("The model did not implement the selected item mechanic"));
            }
            return reviewImplementation(ready,schema,p,block);}
        catch(RuntimeException e){System.err.println("Generated design adjusted: "+e.getMessage());if(tries<1)return attempt(prompt+" The previous response was unreadable. Return one simple JSON object. "+e.getMessage(),schema,p,block,tries+1);if(com.watermelon0117.aicraft.common.AICraftingTableCommonConfigs.useOpenAI)return CompletableFuture.failedFuture(e);return CompletableFuture.completedFuture(fallback(p,block));}});
    }
    /** Repair the implementation, never replace the user's creative descriptions with weaker promises. */
    private static CompletableFuture<GeneratedDesign> reviewImplementation(GeneratedDesign design,JsonObject schema,MaterialProfile profile,boolean block) {
        return reviewImplementation(design,schema,profile,block,0,"");
    }
    private static CompletableFuture<GeneratedDesign> reviewImplementation(GeneratedDesign design,JsonObject schema,MaterialProfile profile,boolean block,int attempt,String feedback) {
        String prompt="Review and REPAIR this Minecraft Java 1.21.1 implementation against EVERY gameplay claim in its original summaries. "
            +"Return the repaired design in the supplied schema. Preserve the name/theme and expressive Russian descriptions; implement them, do not weaken or rewrite them to excuse missing behavior. "
            +"Read each verb: attracting living mobs needs actual movement; burning needs Fire or damage, not a particle; stopping arrows needs an actual shield or projectile handling. "
            +"area_effect_cloud with flame particles is purely cosmetic unless effects or separate gameplay commands are added. Its 1.21.1 Particle field is a COMPOUND {type:\"minecraft:flame\"}, never a string. "
            +"A potion resistance effect is damage reduction, not ordinary shield blocking. Shield ingredients inherit real held shield blocking automatically. "
            +"@s is player, origin is player feet (victim position for hits), rotation is player rotation. Use anchored eyes for eye-relative local coordinates. "
            +"Commands run ONCE per event, not continuously for the life of a spawned cloud. Do not promise ongoing behavior without implementing it. "
            +"The legacy abilityProgram is NOT run for an event already implemented by this design. Dummy action/variable/target fields do not execute for commands. "
            +"Command length, command count and command names are unrestricted by the mod. Preserve original geometry. "
            +"If an original claim cannot be implemented under these constraints, return rules=[] so crafting fails instead of producing a falsely functional item. "
            +"Distinguish atmospheric lore from concrete gameplay promises: metaphors do not require new engine features. Implement the concrete player-visible behavior. "
            +"Previous implementation failure (repair it rather than repeating it): "+feedback+". "
            +"Actual ingredient profile: "+profile.describe()+". Original design: "+AbilityProgram.JSON.toJson(design);
        return AbilityPlanner.request(prompt,schema).thenCompose(json->{
            var repaired=AbilityProgram.JSON.fromJson(json,GeneratedDesign.class);repaired.revision=4;
            if(repaired.rules==null||repaired.rules.isEmpty())return CompletableFuture.failedFuture(new IllegalStateException("Model could not implement the promised mechanic; item was not created"));
            for(var rule:repaired.rules)if(rule.commands!=null&&com.watermelon0117.aicraft.generated.MinecraftCommands.keep(rule.commands).size()!=rule.commands.size())
                return CompletableFuture.failedFuture(new IllegalStateException("Implementation review produced rejected/truncated commands"));
            repaired.validate(profile,block);
            if(repaired.rules.stream().noneMatch(r->"commands".equals(r.operation)))return CompletableFuture.failedFuture(new IllegalStateException("Implementation review omitted executable commands"));
            // Preserve creative text verbatim. This pass repairs code, not descriptions.
            repaired.summary=design.summary;
            if(repaired.rules.size()==design.rules.size())for(int i=0;i<design.rules.size();i++)repaired.rules.get(i).summary=design.rules.get(i).summary;
            return checkCommandSyntax(repaired);
        }).exceptionallyCompose(failure->{
            Throwable cause=failure;
            while(cause.getCause()!=null)cause=cause.getCause();
            String reason=cause.getMessage()==null?cause.getClass().getSimpleName():cause.getMessage();
            System.err.println("AICRAFT_IMPLEMENTATION_REVIEW attempt="+(attempt+1)+" reason="+reason+" design="+AbilityProgram.JSON.toJson(design));
            boolean implementationFailure=cause instanceof IllegalStateException || cause instanceof com.google.gson.JsonParseException;
            if(implementationFailure&&attempt<2)
                return reviewImplementation(design,schema,profile,block,attempt+1,reason);
            return CompletableFuture.failedFuture(failure);
        });
    }
    public static CompletableFuture<GeneratedDesign> checkCommandSyntax(GeneratedDesign design) {
        var server=net.neoforged.neoforge.server.ServerLifecycleHooks.getCurrentServer();
        if(server==null)return CompletableFuture.failedFuture(new IllegalStateException("Cannot validate gameplay commands without running server"));
        var future=new CompletableFuture<GeneratedDesign>();
        server.execute(()->{try {
            var source=server.createCommandSourceStack().withLevel(server.overworld()).withPermission(4);
            for(var rule:design.rules)if("commands".equals(rule.operation))for(String command:rule.commands){
                var parsed=server.getCommands().getDispatcher().parse(command,source);
                if(parsed.getReader().canRead()||!parsed.getExceptions().isEmpty())throw new IllegalStateException("Invalid generated command: "+command);
            }
            future.complete(design);
        }catch(Exception failure){future.completeExceptionally(failure);}});
        return future;
    }
    /** A separate description pass sees only the validated executable design, never its promised story. */
    public static CompletableFuture<GeneratedDesign> describeImplemented(GeneratedDesign design) {
        var evidence = AbilityProgram.JSON.toJsonTree(design).getAsJsonObject();
        evidence.remove("summary"); evidence.remove("parts"); evidence.remove("activation");
        if(design.rules.stream().noneMatch(r->"feed_food".equals(r.operation))) {
            evidence.remove("foodNutrition"); evidence.remove("foodServings"); evidence.remove("foodSaturation");
        }
        for (var rule : evidence.getAsJsonArray("rules")) {
            var fact=rule.getAsJsonObject();fact.remove("summary");
            if("commands".equals(fact.get("operation").getAsString())) {
                for(var key : new ArrayList<>(fact.keySet()))
                    if(!Set.of("event","operation","condition","cooldown","commands").contains(key)) fact.remove(key);
            }
        }
        var schema = JsonParser.parseString("{\"type\":\"object\",\"properties\":{\"summary\":{\"type\":\"string\"},\"rules\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}},\"required\":[\"summary\",\"rules\"],\"additionalProperties\":false}").getAsJsonObject();
        String prompt = "You are an independent Minecraft Java 1.21.1 code reviewer writing Russian player instructions. "
            + "Describe ONLY what this executable design actually implements, not what its name or theme might imply. "
            + "Return one concise summary and one description per rule in the same order. Include real conditions, selectors, radius, duration, level and cooldown where relevant. "
            + "A tag only marks an entity: it NEVER scares it or changes AI. Weakness only reduces melee attack damage: it NEVER causes retreat. "
            + "Walk through command order; a condition checked before adding a tag applies only on a later hit. Do not claim movement unless executable movement is present. "
            + "Do not describe dummy action/target/power/variable fields for operation=commands: only commands and event/cooldown/condition matter. "
            + "The runtime adds visible particles, a short sound and a success indicator only for successful commands, and potion particles are enabled. "
            + "Write only short Russian player instructions, no code or command quotes. Summary: one sentence. Rule: one or two sentences. Aim for at most 180 characters each. Design: " + evidence;
        return AbilityPlanner.request(prompt,schema).thenApply(json -> {
            var response=json;
            var descriptions=response.getAsJsonArray("rules");
            if(descriptions.size()!=design.rules.size()) throw new IllegalStateException("Mechanic description count does not match executable rules");
            String summary=response.get("summary").getAsString().trim();
            if(summary.isEmpty()||summary.length()>2000) throw new IllegalStateException("Invalid mechanic summary");
            for(int i=0;i<descriptions.size();i++) {
                String text=descriptions.get(i).getAsString().trim();
                if(text.isEmpty()||text.length()>2000) throw new IllegalStateException("Invalid mechanic description");
                design.rules.get(i).summary=text;
            }
            design.summary=summary;
            return design;
        });
    }
    private static GeneratedDesign fallback(MaterialProfile p,boolean block){
        var design=new GeneratedDesign();design.kind=block?"block":"item";design.revision=2;design.parts=new ArrayList<>();design.rules=new ArrayList<>();
        if(block){var body=new Part();body.material="wood";if(p.door){body.z1=.125;body.moving=true;}design.parts.add(body);}
        return design.validate(p,block);
    }
}
