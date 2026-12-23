package com.simplemc.launcher.util;

import javafx.scene.image.Image;

import java.io.ByteArrayInputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;

/**
 * 图标加载：本地图片 / Modrinth 网络图标共用。
 *
 * <p>JavaFX 的 Image 不认 WebP，而 Modrinth 的图标基本全是 WebP，
 * 所以解码失败时用 Python + Pillow 转成 PNG（结果落盘缓存）。</p>
 */
public final class IconLoader {

    private IconLoader() {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    /** 同时最多几个网络请求（一次列 30 多个模组时别把连接打满） */
    private static final Semaphore NET_SLOTS = new Semaphore(4);

    private static final Map<String, Image> CACHE = new ConcurrentHashMap<>();

    public static Path cacheDir() {
        Path p = Constants.DATA_DIR.resolve("cache").resolve("icons");
        try {
            Files.createDirectories(p);
        } catch (Exception ignored) {
        }
        return p;
    }

    private static String keyHash(String s) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest((s == null ? "" : s).getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(String.valueOf(s).hashCode());
        }
    }

    /**
     * 把图片字节解码成指定大小的 Image（带内存 + 磁盘缓存）。
     *
     * @param key  缓存键（一般是 URL 或文件路径）
     * @param data 原始图片字节（PNG/JPEG/WebP 等）
     * @param size 目标边长
     * @return Image，解码失败返回 null
     */
    public static Image decode(String key, byte[] data, int size) {
        if (data == null || data.length == 0) return null;
        String cacheKey = key + "@" + size;
        Image cached = CACHE.get(cacheKey);
        if (cached != null) return cached;

        Path pngFile = cacheDir().resolve(keyHash(key) + "-" + size + ".png");
        try {
            if (Files.isRegularFile(pngFile) && Files.size(pngFile) > 0) {
                Image img = new Image(pngFile.toUri().toString(), size, size, true, true);
                if (!img.isError() && img.getWidth() > 0) {
                    CACHE.put(cacheKey, img);
                    return img;
                }
            }
        } catch (Exception ignored) {
        }

        // 1. JavaFX 自己解码（PNG/JPEG 走这条）
        try {
            Image direct = new Image(new ByteArrayInputStream(data), size, size, true, true);
            if (!direct.isError() && direct.getWidth() > 0) {
                CACHE.put(cacheKey, direct);
                return direct;
            }
        } catch (Exception ignored) {
        }

        // 2. WebP：纯 Java 解码（不依赖 Python/Pillow，Linux/macOS 上更可靠）
        if (WebpDecoder.isWebp(data)) {
            Image webp = WebpDecoder.decode(data, size);
            if (webp != null) {
                CACHE.put(cacheKey, webp);
                return webp;
            }
        }

        // 3. 其它 JavaFX 不认的格式：兜底借 Pillow 转 PNG
        byte[] png = PyBridge.decodeWebp(data, size);
        if (png == null || png.length == 0) return null;
        try {
            Image img = new Image(new ByteArrayInputStream(png), size, size, true, true);
            if (img.isError() || img.getWidth() <= 0) return null;
            CACHE.put(cacheKey, img);
            try {
                Files.write(pngFile, png);
            } catch (Exception ignored) {
            }
            return img;
        } catch (Exception e) {
            return null;
        }
    }

    /** 下载图片字节（带 UA、超时、重试一次） */
    public static byte[] fetch(String url) {
        if (url == null || url.isBlank()) return null;
        boolean acquired = false;
        try {
            NET_SLOTS.acquire();
            acquired = true;
            for (int attempt = 0; attempt < 2; attempt++) {
                try {
                    HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                            .header("User-Agent", Constants.USER_AGENT)
                            .timeout(Duration.ofSeconds(12))
                            .GET().build();
                    HttpResponse<byte[]> resp = HTTP.send(req,
                            HttpResponse.BodyHandlers.ofByteArray());
                    if (resp.statusCode() == 200) return resp.body();
                    if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                        Thread.sleep(400L * (attempt + 1));
                        continue;
                    }
                    return null;
                } catch (Exception e) {
                    if (attempt == 1) {
                        Log.warn("图标下载失败 " + url + ": " + e.getMessage());
                    } else {
                        Thread.sleep(300);
                    }
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } finally {
            if (acquired) NET_SLOTS.release();
        }
        return null;
    }

    /** 下载网络图标并解码；失败返回 null */
    public static Image loadUrl(String url, int size) {
        byte[] data = fetch(url);
        return data == null ? null : decode(url, data, size);
    }

    /** 读本地文件并解码（小文件用；截图这类大文件直接走 JavaFX 的本地加载） */
    public static Image loadFile(Path file, int size) {
        if (file == null || !Files.isRegularFile(file)) return null;
        try {
            Image img = new Image(file.toUri().toString(), size, size, true, true);
            if (!img.isError() && img.getWidth() > 0) return img;
        } catch (Exception ignored) {
        }
        try {
            return decode(file.toAbsolutePath().toString(),
                    Files.readAllBytes(file), size);
        } catch (Exception e) {
            return null;
        }
    }
}
