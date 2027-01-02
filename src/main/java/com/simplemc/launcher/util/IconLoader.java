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


public final class IconLoader {

    private IconLoader() {}

    private static final HttpClient HTTP = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build();

    
    private static final Semaphore NET_SLOTS = new Semaphore(4);

    private static final Map<String, Image> CACHE = new ConcurrentHashMap<>();

    private static void cache(String key, Image img) {
        if (CACHE.size() > 256) CACHE.clear();
        CACHE.put(key, img);
    }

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
                    cache(cacheKey, img);
                    return img;
                }
            }
        } catch (Exception ignored) {
        }

        
        try {
            Image direct = new Image(new ByteArrayInputStream(data), size, size, true, true);
            if (!direct.isError() && direct.getWidth() > 0) {
                cache(cacheKey, direct);
                return direct;
            }
        } catch (Exception ignored) {
        }

        
        if (WebpDecoder.isWebp(data)) {
            Image webp = WebpDecoder.decode(data, size);
            if (webp != null) {
                cache(cacheKey, webp);
                return webp;
            }
        }

        
        
        if (!looksLikeImage(data)) return null;
        byte[] png = PyBridge.decodeWebp(data, size);
        if (png == null || png.length == 0) return null;
        try {
            Image img = new Image(new ByteArrayInputStream(png), size, size, true, true);
            if (img.isError() || img.getWidth() <= 0) return null;
            cache(cacheKey, img);
            try {
                Files.write(pngFile, png);
            } catch (Exception ignored) {
            }
            return img;
        } catch (Exception e) {
            return null;
        }
    }

    
    private static boolean looksLikeImage(byte[] d) {
        if (d == null || d.length < 8) return false;
        if ((d[0] & 0xFF) == 0x89 && d[1] == 'P' && d[2] == 'N' && d[3] == 'G') return true;      
        if ((d[0] & 0xFF) == 0xFF && (d[1] & 0xFF) == 0xD8) return true;                          
        if (d[0] == 'G' && d[1] == 'I' && d[2] == 'F') return true;                                
        if (d[0] == 'B' && d[1] == 'M') return true;                                               
        if (d[0] == 'R' && d[1] == 'I' && d[2] == 'F' && d[3] == 'F') return true;                 
        if ((d[0] == 'I' && d[1] == 'I') || (d[0] == 'M' && d[1] == 'M')) return true;             
        if ((d[0] & 0xFF) == 0x00 && (d[1] & 0xFF) == 0x00) return true;                           
        return false;
    }

    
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

    
    public static Image loadUrl(String url, int size) {
        byte[] data = fetch(url);
        return data == null ? null : decode(url, data, size);
    }

    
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
