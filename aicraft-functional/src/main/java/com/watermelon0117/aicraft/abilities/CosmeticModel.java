package com.watermelon0117.aicraft.abilities;
import com.google.gson.*;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.CustomData;
import java.util.*;
import java.util.concurrent.CompletableFuture;

/** Visual metadata only; never read by gameplay handlers. */
public final class CosmeticModel {
 public boolean volume;
 public String icon="";
 public double[] first={0,0,0}, third={0,0,0}, offset={0,0,0};
 public double scale=1;
 public List<GeneratedDesign.Part> parts=new ArrayList<>();
 public static CompletableFuture<CosmeticModel> plan(String name) {
  return plan(name, "");
 }
 public static CompletableFuture<CosmeticModel> plan(String name, String research) {
  // New items use Minecraft's standard sprite model. No geometry/pose planning API call.
  var model=new CosmeticModel();
  model.icon="Single clear inventory sprite; elongated items point toward the upper right. No text or labels.";
  return CompletableFuture.completedFuture(model);
 }
 public void validate() {
  first=vector(first,180);third=vector(third,180);offset=vector(offset,.3);
  if(!Double.isFinite(scale))scale=1;scale=Math.max(.5,Math.min(1.2,scale));
  if(icon==null)icon="";if(icon.length()>180)icon=icon.substring(0,180);
  if(parts==null)parts=new ArrayList<>();if(parts.size()>6)parts=new ArrayList<>(parts.subList(0,6));
  parts.removeIf(p->p==null||!valid(p));volume=volume&&!parts.isEmpty();
 }
 private static double[] vector(double[] v,double max) {if(v==null||v.length!=3)return new double[3];for(int i=0;i<3;i++)v[i]=Double.isFinite(v[i])?Math.max(-max,Math.min(max,v[i])):0;return v;}
 private static boolean valid(GeneratedDesign.Part p) {
  double[] v={p.x0,p.y0,p.z0,p.x1,p.y1,p.z1};for(double n:v)if(!Double.isFinite(n)||n<0||n>1)return false;
  p.moving=false;if(!Set.of("metal","wood","stone","glass","obsidian").contains(p.material==null?"":p.material))p.material="metal";
  return p.x1>p.x0&&p.y1>p.y0&&p.z1>p.z0;
 }
 public void apply(ItemStack stack) {var root=stack.getOrDefault(DataComponents.CUSTOM_DATA,CustomData.EMPTY).copyTag();root.getCompound("aicraft").putString("cosmeticModel",AbilityProgram.JSON.toJson(this));stack.set(DataComponents.CUSTOM_DATA,CustomData.of(root));}
 public static CosmeticModel read(ItemStack stack) {try {String json=com.watermelon0117.aicraft.items.MainItem.getAICraftData(stack).getString("cosmeticModel");if(json.isBlank())return null;var model=AbilityProgram.JSON.fromJson(json,CosmeticModel.class);model.validate();return model;}catch(RuntimeException e){return null;}}
}
