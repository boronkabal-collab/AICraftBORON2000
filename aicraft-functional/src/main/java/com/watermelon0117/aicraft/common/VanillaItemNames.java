package com.watermelon0117.aicraft.common;
import com.google.gson.*;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.item.*;
import java.util.*;
public final class VanillaItemNames {
 private static Map<String,Item> names;
 private static String normalize(String s){return s.strip().toLowerCase(Locale.ROOT).replaceAll("\\s+"," ");}
 public static ItemStack find(String name) {
  if(names==null) {
   Map<String,Item> map=new HashMap<>();Set<String> ambiguous=new HashSet<>();
   try(var stream=VanillaItemNames.class.getResourceAsStream("/data/aicraft/vanilla_item_names.json")) {
    var translations=JsonParser.parseReader(new java.io.InputStreamReader(stream,java.nio.charset.StandardCharsets.UTF_8)).getAsJsonObject();
    for(var item:BuiltInRegistries.ITEM) {
     if(item==Items.AIR||!BuiltInRegistries.ITEM.getKey(item).getNamespace().equals("minecraft"))continue;
     var translated=translations.getAsJsonArray(item.getDescriptionId());if(translated==null)continue;
     for(var text:translated) {String key=normalize(text.getAsString());Item old=map.putIfAbsent(key,item);if(old!=null&&old!=item)ambiguous.add(key);}
    }
    ambiguous.forEach(map::remove);names=Map.copyOf(map);
   }catch(Exception e){throw new IllegalStateException("Cannot load vanilla item names",e);}
  }
  Item item=names.get(normalize(name));return item==null?ItemStack.EMPTY:new ItemStack(item);
 }
}
