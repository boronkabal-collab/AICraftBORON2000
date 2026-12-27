package com.watermelon0117.aicraft.client.preview;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/** Native GUI coordinates, local to the panel. Uses the user's Minecraft font and item renderer. */
final class Ui {
    static final int GOLD=0xffecc98a, MINT=0xff78ebd5, MID=0xffaebdcc, CREAM=0xfffff0ce,
            RED=0xffff817d, WHITE=0xffeef3f6, LINE=0xff3e5161, INK=0xff101c29, EDGE=0xff997b51;
    final GuiGraphics g;
    final int mx,my;
    final Font font;
    // The container paints native tooltips after restoring screen coordinates.
    ItemStack tooltipItem;
    String tooltipText;
    private record Target(int x,int y,int w,int h,Runnable action) {}
    private final List<Target> targets=new ArrayList<>();
    Ui(GuiGraphics g,Font font,int mouseX,int mouseY) {
        this.g=g;this.font=font;mx=mouseX;my=mouseY;
    }
    void fill(int x,int y,int w,int h,int color) {
        if(w>0&&h>0&&color!=0)g.fill(x,y,x+w,y+h,color);
    }
    void box(int x,int y,int w,int h,int fill,int border) {
        if(border==0){fill(x,y,w,h,fill);return;}
        fill(x+1,y+1,w-2,h-2,fill);
        fill(x+1,y,w-2,1,border);fill(x+1,y+h-1,w-2,1,border);
        fill(x,y+1,1,h-2,border);fill(x+w-1,y+1,1,h-2,border);
    }
    boolean over(int x,int y,int w,int h){return mx>=x&&my>=y&&mx<x+w&&my<y+h;}
    void hit(int x,int y,int w,int h,Runnable action){targets.add(new Target(x,y,w,h,action));}
    void block(){targets.clear();tooltipItem=null;tooltipText=null;}
    boolean click(double x,double y){
        for(int i=targets.size()-1;i>=0;i--){
            Target t=targets.get(i);
            if(x>=t.x&&y>=t.y&&x<t.x+t.w&&y<t.y+t.h){
                // Ignore double input until hit targets have been rebuilt for the next screen.
                block();t.action.run();return true;
            }
        }
        return false;
    }
    void text(String s,int x,int y,int maxWidth,int color){label(s,x,y,maxWidth,color,1,false);}
    void center(String s,int cx,int y,int maxWidth,int color){label(s,cx,y,maxWidth,color,1,true);}
    void title(String s,int x,int y,int maxWidth,int color){label(s,x,y,maxWidth,color,1.4f,false);}
    void label(String s,int x,int y,int maxWidth,int color,float size,boolean centered){
        if(s==null||s.isEmpty()||maxWidth<=0)return;
        int w=font.width(s);
        float scale=Math.min(size,maxWidth/(float)Math.max(w,1));
        if(scale<.75f){
            s=font.plainSubstrByWidth(s,Math.max(1,(int)(maxWidth/.75f)-font.width("…")))+"…";
            scale=.75f;w=font.width(s);
        }
        var p=g.pose();p.pushPose();p.translate(centered?x-w*scale/2f:x,y,0);
        p.scale(scale,scale,1);
        g.drawString(font,s,0,0,color,color!=0xff072324);p.popPose();
    }
    void button(String label,int x,int y,int w,int h,boolean accent,boolean active,Runnable onClick){
        boolean over=active&&over(x,y,w,h);
        int edge=!active?LINE:accent?0xffa8f3df:over?GOLD:0xff867053;
        box(x,y,w,h,0xff121e2c,edge);
        int top=!active?0xff1a2734:accent?over?0xffb1fff1:0xff80ead5:over?0xff474c4e:0xff293744;
        int bottom=!active?0xff121c28:accent?0xff3abaac:0xff182431;
        g.fillGradient(x+1,y+1,x+w-1,y+h-1,top,bottom);
        if(accent&&active){fill(x+4,y+h/2-1,2,2,0xff155f5c);fill(x+w-6,y+h/2-1,2,2,0xff155f5c);}
        center(label,x+w/2,y+(h-8)/2,w-(accent?16:8),!active?0xff7d8f9e:accent?0xff072324:over?CREAM:GOLD);
        if(active)hit(x,y,w,h,onClick);
    }
    static ResourceLocation texture(String name){return ResourceLocation.fromNamespaceAndPath("aicraft","textures/gui/ui_preview/"+name+".png");}
    void art(String name,int x,int y,int w,int h){
        g.flush();
        com.mojang.blaze3d.systems.RenderSystem.enableBlend();
        com.mojang.blaze3d.systems.RenderSystem.defaultBlendFunc();
        g.blit(texture(name),x,y,0,0,w,h,w,h);
        com.mojang.blaze3d.systems.RenderSystem.disableBlend();
    }
    void sprite(int id,int x,int y,int size){
        if(id>=0&&id<25)art("item_"+id,x,y,size,size);
    }
    void item(ItemStack stack,int x,int y,int size){
        if(stack==null||stack.isEmpty())return;
        var p=g.pose();p.pushPose();p.translate(x,y,0);p.scale(size/16f,size/16f,1);
        g.renderItem(stack,0,0);p.popPose();
    }
}
