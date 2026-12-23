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

/**
 * 纯 Java 的 WebP 解码（TwelveMonkeys imageio-webp）。
 *
 * <p>Modrinth 的图标全是 WebP，而 JavaFX 自己解不了；以前靠 Python +
 * Pillow 转换，但用户机器上不一定装了 Pillow（macOS 上常没有），
 * 图标就会全变成占位图。这里改成纯 Java 解码，不再依赖外部环境。</p>
 */
public final class WebpDecoder {

    private WebpDecoder() {}

    /** 是不是 WebP 文件头（RIFF....WEBP） */
    public static boolean isWebp(byte[] data) {
        if (data == null || data.length < 12) return false;
        return data[0] == 'R' && data[1] == 'I' && data[2] == 'F' && data[3] == 'F'
                && data[8] == 'W' && data[9] == 'E' && data[10] == 'B' && data[11] == 'P';
    }

    /**
     * 解码 WebP 并等比缩放到目标边长以内。
     *
     * @param data WebP 字节
     * @param size 目标最大边长（像素）
     * @return JavaFX Image；失败返回 null
     */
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
