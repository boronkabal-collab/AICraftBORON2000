package com.watermelon0117.aicraft.client.preview;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

public record Scale(float factor,float x,float y) {
    public static Scale fit(int w,int h){
        double unit=Minecraft.getInstance().getWindow().getGuiScale();
        double maximum=Math.min((w-10)/512.0,(h-10)/334.0);
        // Prefer an integer number of physical pixels per Minecraft glyph pixel.
        double ideal=maximum*unit;
        float k=(float)((ideal>=2&&Math.floor(ideal)/ideal>=.8?Math.floor(ideal):ideal*.95)/unit);
        return new Scale(k,Math.round((w-512*k)/2),Math.round((h-334*k)/2));
    }
    public int mx(double sx){return (int)Math.floor((sx-x)/factor);}
    public int my(double sy){return (int)Math.floor((sy-y)/factor);}
    public void start(GuiGraphics g){
        g.pose().pushPose();g.pose().translate(x,y,0);g.pose().scale(factor,factor,1);
    }
    public void end(GuiGraphics g){g.pose().popPose();}
}
