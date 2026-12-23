package com.watermelon0117.aicraft.common;

import java.awt.image.BufferedImage;

/** Inventory icons already have alpha; color-based background removal damages them. */
public final class ItemIconNormalizer {
    private ItemIconNormalizer() {}
    public static BufferedImage normalize(BufferedImage source) {
        if (source == null) throw new IllegalArgumentException("Unsupported item image");
        if (source.getWidth() == 16 && source.getHeight() == 16) return source;
        int left=source.getWidth(), top=source.getHeight(), right=-1, bottom=-1;
        for(int y=0;y<source.getHeight();y++)for(int x=0;x<source.getWidth();x++){
            if((source.getRGB(x,y)>>>24)<24)continue;
            left=Math.min(left,x);right=Math.max(right,x);top=Math.min(top,y);bottom=Math.max(bottom,y);
        }
        if(right<left)throw new IllegalArgumentException("Item image contains no visible pixels");
        int width=right-left+1,height=bottom-top+1;
        double scale=Math.min(14.0/width,14.0/height);
        int w=Math.max(1,(int)Math.round(width*scale)),h=Math.max(1,(int)Math.round(height*scale));
        BufferedImage result=new BufferedImage(16,16,BufferedImage.TYPE_INT_ARGB);
        for(int y=0;y<h;y++)for(int x=0;x<w;x++){
            double x0=left+x*(double)width/w,x1=left+(x+1)*(double)width/w;
            double y0=top+y*(double)height/h,y1=top+(y+1)*(double)height/h;
            double alpha=0,red=0,green=0,blue=0;
            for(int sy=(int)y0;sy<Math.ceil(y1);sy++)for(int sx=(int)x0;sx<Math.ceil(x1);sx++){
                double weight=(Math.min(sx+1,x1)-Math.max(sx,x0))*(Math.min(sy+1,y1)-Math.max(sy,y0));
                int argb=source.getRGB(sx,sy);double a=(argb>>>24)*weight;
                alpha+=a;red+=((argb>>>16)&255)*a;green+=((argb>>>8)&255)*a;blue+=(argb&255)*a;
            }
            int a=(int)Math.round(alpha/((x1-x0)*(y1-y0)));
            if(a>0&&alpha>0)result.setRGB(x+(16-w)/2,y+(16-h)/2,
                (a<<24)|((int)Math.round(red/alpha)<<16)|((int)Math.round(green/alpha)<<8)|(int)Math.round(blue/alpha));
        }
        return result;
    }
}
