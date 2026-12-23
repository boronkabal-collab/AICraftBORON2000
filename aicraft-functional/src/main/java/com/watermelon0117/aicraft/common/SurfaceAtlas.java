package com.watermelon0117.aicraft.common;

import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.*;
import javax.imageio.ImageIO;

/** Fixed 3x2 layout shared by image processing and block UVs. */
public final class SurfaceAtlas {
    private SurfaceAtlas() {}
    public static int tile(String material) { return switch(material) {
        case "stone" -> 1; case "metal" -> 2; case "glass" -> 3;
        case "obsidian" -> 4; case "picture", "food" -> 5; default -> 0;
    }; }
    public static float[] bounds(String material, float width, float height) {
        int tile = tile(material); float u = (tile % 3) / 3f, v = (tile / 3) / 2f;
        return new float[]{u,v,u+Math.min(1,width)/3f,v+Math.min(1,height)/2f};
    }
    public static byte[] normalize(byte[] bytes) throws IOException {
        BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
        if (source == null || source.getWidth() * 2 != source.getHeight() * 3)
            throw new IOException("Surface atlas must have a 3:2 aspect ratio");
        BufferedImage atlas = new BufferedImage(96,64,BufferedImage.TYPE_INT_ARGB);
        var graphics = atlas.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
            graphics.drawImage(source,0,0,96,64,null);
        } finally { graphics.dispose(); }
        var output = new ByteArrayOutputStream(); ImageIO.write(atlas,"png",output);
        return output.toByteArray();
    }
}
