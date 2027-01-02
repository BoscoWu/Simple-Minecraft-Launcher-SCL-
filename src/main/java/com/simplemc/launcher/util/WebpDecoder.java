package com.simplemc.launcher.util;

import javafx.scene.image.Image;
import javafx.scene.image.PixelFormat;
import javafx.scene.image.WritableImage;

import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;


public final class WebpDecoder {

    private WebpDecoder() {}

    
    public static boolean isWebp(byte[] data) {
        if (data == null || data.length < 12) return false;
        return data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
    }

    


    public static Image decode(byte[] data, int size) {
        if (data == null || data.length == 0) return null;
        ImageReader reader = null;
        try {
            reader = new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi()
                    .createReaderInstance(null);
            if (reader == null) return null;
            try (ImageInputStream iis = ImageIO.createImageInputStream(
                    new ByteArrayInputStream(data))) {
                if (iis == null) return null;
                reader.setInput(iis, true, true);
                BufferedImage src = reader.read(0);
                if (src == null || src.getWidth() <= 0 || src.getHeight() <= 0) return null;
                int target = Math.max(1, size);
                return scaleToImage(src, target);
            }
        } catch (Throwable t) {
            Log.warn("WebP 解码失败: " + t);
            return null;
        } finally {
            if (reader != null) {
                try {
                    reader.dispose();
                } catch (Exception ignored) {
                }
            }
        }
    }

    private static Image scaleToImage(BufferedImage src, int size) {
        int w = src.getWidth();
        int h = src.getHeight();
        double scale = Math.min((double) size / w, (double) size / h);
        int tw = Math.max(1, (int) Math.round(w * scale));
        int th = Math.max(1, (int) Math.round(h * scale));
        BufferedImage scaled = new BufferedImage(tw, th, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = scaled.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                    RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(src, 0, 0, tw, th, null);
        } finally {
            g.dispose();
        }
        int[] argb = scaled.getRGB(0, 0, tw, th, null, 0, tw);
        WritableImage out = new WritableImage(tw, th);
        out.getPixelWriter().setPixels(0, 0, tw, th,
                PixelFormat.getIntArgbInstance(), argb, 0, tw);
        return out;
    }
}
