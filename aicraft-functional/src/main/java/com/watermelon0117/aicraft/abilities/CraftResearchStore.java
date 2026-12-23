package com.watermelon0117.aicraft.abilities;

import java.util.*;
import net.minecraft.core.HolderLookup;
import net.minecraft.nbt.*;
import net.minecraft.world.level.saveddata.SavedData;

/** Bounded world-local research and exclusion history survive a full game restart. */
public final class CraftResearchStore extends SavedData {
    final Map<String,String> reports=new LinkedHashMap<>();
    final Map<String,LinkedHashSet<String>> names=new LinkedHashMap<>();
    static CraftResearchStore load(CompoundTag tag,HolderLookup.Provider registries) {
        var data=new CraftResearchStore();
        var reports=tag.getCompound("Reports");
        for(String key:reports.getAllKeys()) if(data.reports.size()<64) {
            String text=reports.getString(key);if(text.length()<=20000)data.reports.put(key,text);
        }
        var names=tag.getCompound("Names");
        for(String key:names.getAllKeys()) if(data.names.size()<512) {
            var list=names.getList(key,Tag.TAG_STRING);var seen=new LinkedHashSet<String>();
            for(int i=0;i<list.size()&&i<120;i++) seen.add(list.getString(i));
            data.names.put(key,seen);
        }
        return data;
    }
    @Override public synchronized CompoundTag save(CompoundTag tag,HolderLookup.Provider registries) {
        var reportsTag=new CompoundTag();reports.forEach(reportsTag::putString);tag.put("Reports",reportsTag);
        var namesTag=new CompoundTag();names.forEach((key,seen)->{
            var list=new ListTag();seen.forEach(name->list.add(StringTag.valueOf(name)));namesTag.put(key,list);
        });tag.put("Names",namesTag);return tag;
    }
}
