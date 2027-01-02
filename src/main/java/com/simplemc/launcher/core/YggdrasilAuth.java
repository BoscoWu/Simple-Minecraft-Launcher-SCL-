package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;


public final class YggdrasilAuth {

    private YggdrasilAuth() {}

    
    public static final class Account {
        public String apiRoot = "";
        public String username = "";
        public String uuid = "";
        public String accessToken = "";
        public String clientToken = "";
        public String email = "";

        public Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("apiRoot", apiRoot);
            m.put("username", username);
            m.put("uuid", uuid);
            m.put("accessToken", accessToken);
            m.put("clientToken", clientToken);
            m.put("email", email);
            return m;
        }
    }

    
    public static String normalizeRoot(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        
        if (!s.contains("/api/yggdrasil") && !s.contains("/authserver")
                && !s.contains("/api/")) {
            s = s + "/api/yggdrasil";
        }
        return s;
    }

    
    public static Account authenticate(String apiRoot, String email, String password)
            throws Exception {
        String root = normalizeRoot(apiRoot);
        if (root.isEmpty()) throw new IllegalArgumentException("请填写验证服务器地址");
        if (email == null || email.isBlank() || password == null || password.isEmpty()) {
            throw new IllegalArgumentException("请填写邮箱/用户名和密码");
        }
        Map<String, Object> agent = new LinkedHashMap<>();
        agent.put("name", "Minecraft");
        agent.put("version", 1);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("agent", agent);
        body.put("username", email.trim());
        body.put("password", password);
        body.put("requestUser", true);
        body.put("clientToken", "");

        JsonNode resp = Http.postJson(root + "/authserver/authenticate", body,
                null, Duration.ofSeconds(20));
        String token = resp.path("accessToken").asText("");
        if (token.isBlank()) {
            String err = resp.path("errorMessage").asText(
                    resp.path("error").asText("登录失败"));
            throw new IllegalStateException("第三方登录失败: " + err);
        }

        
        JsonNode profile = resp.path("selectedProfile");
        if (profile.isMissingNode() || profile.isNull()) {
            JsonNode avail = resp.path("availableProfiles");
            if (avail.isArray() && !avail.isEmpty()) profile = avail.get(0);
        }
        if (profile.isMissingNode() || profile.isNull()) {
            throw new IllegalStateException("这个账号还没有创建角色（请先到官网创建）");
        }

        Account acc = new Account();
        acc.apiRoot = root;
        acc.username = profile.path("name").asText("");
        acc.uuid = profile.path("id").asText("");
        acc.accessToken = token;
        acc.clientToken = resp.path("clientToken").asText("");
        acc.email = email.trim();
        save(acc);
        Log.info("第三方登录成功: " + acc.username + " @ " + root);
        return acc;
    }

    
    public static void refresh(Account acc) throws Exception {
        Map<String, Object> body = new LinkedHashMap<>();
        Map<String, Object> agent = new LinkedHashMap<>();
        agent.put("name", "Minecraft");
        agent.put("version", 1);
        body.put("agent", agent);
        body.put("accessToken", acc.accessToken);
        body.put("clientToken", acc.clientToken);
        body.put("requestUser", true);
        JsonNode resp = Http.postJson(acc.apiRoot + "/authserver/refresh", body,
                null, Duration.ofSeconds(20));
        String token = resp.path("accessToken").asText("");
        if (token.isBlank()) {
            String err = resp.path("errorMessage").asText(
                    resp.path("error").asText("刷新失败"));
            throw new IllegalStateException("第三方登录已过期，请重新登录: " + err);
        }
        acc.accessToken = token;
        if (resp.path("clientToken").asText("").length() > 0) {
            acc.clientToken = resp.path("clientToken").asText(acc.clientToken);
        }
        save(acc);
    }

    
    public static String prefetched(Account acc) {
        try {
            JsonNode meta = Http.fetchJson(acc.apiRoot,
                    Duration.ofSeconds(15), null);
            String json = Http.MAPPER.writeValueAsString(meta);
            return Base64.getEncoder().encodeToString(
                    json.getBytes(StandardCharsets.UTF_8));
        } catch (Exception e) {
            Log.warn("获取第三方验证服务器元数据失败: " + e.getMessage());
            return "";
        }
    }

    

    private static Path sessionFile() {
        return Constants.DATA_DIR.resolve("thirdparty_account.json");
    }

    public static void save(Account acc) {
        try {
            Files.createDirectories(Constants.DATA_DIR);
            Files.writeString(sessionFile(),
                    Http.MAPPER.writeValueAsString(acc.toMap()),
                    StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.warn("保存第三方账号失败: " + e.getMessage());
        }
    }

    public static Account load() {
        try {
            Path p = sessionFile();
            if (!Files.isRegularFile(p)) return null;
            JsonNode n = Http.MAPPER.readTree(Files.readString(p, StandardCharsets.UTF_8));
            Account a = new Account();
            a.apiRoot = n.path("apiRoot").asText("");
            a.username = n.path("username").asText("");
            a.uuid = n.path("uuid").asText("");
            a.accessToken = n.path("accessToken").asText("");
            a.clientToken = n.path("clientToken").asText("");
            a.email = n.path("email").asText("");
            if (a.apiRoot.isBlank() || a.accessToken.isBlank() || a.username.isBlank()) {
                return null;
            }
            return a;
        } catch (Exception e) {
            Log.warn("读取第三方账号失败: " + e.getMessage());
            return null;
        }
    }

    public static void clear() {
        try {
            Files.deleteIfExists(sessionFile());
        } catch (Exception ignored) {
        }
    }

    


    public static byte[] fetchAvatarPng(Account acc) {
        byte[] skin = fetchSkinPng(acc);
        if (skin == null) return null;
        try {
            return headPngFromSkin(skin);
        } catch (Exception e) {
            Log.warn("合成第三方头像失败: " + e.getMessage());
            return null;
        }
    }

    


    public static byte[] fetchSkinPng(Account acc) {
        if (acc == null || acc.apiRoot == null || acc.apiRoot.isBlank()
                || acc.uuid == null || acc.uuid.isBlank()) {
            return null;
        }
        try {
            String uuid = acc.uuid.replace("-", "");
            String url = acc.apiRoot + "/sessionserver/session/minecraft/profile/" + uuid;
            JsonNode profile = Http.fetchJson(url, Duration.ofSeconds(15), null);
            String skinUrl = extractSkinUrl(profile);
            if (skinUrl.isBlank()) {
                Log.warn("第三方 API 没有返回皮肤地址: " + url);
                return null;
            }
            return downloadSkin(skinUrl);
        } catch (Exception e) {
            Log.warn("第三方皮肤加载失败: " + e.getMessage());
            return null;
        }
    }

    
    public static byte[] fetchOfficialSkinPng(String uuid) {
        if (uuid == null || uuid.isBlank()) return null;
        try {
            String id = uuid.replace("-", "");
            JsonNode profile = Http.fetchJson(
                    "https://sessionserver.mojang.com/session/minecraft/profile/" + id,
                    Duration.ofSeconds(12), null);
            String skinUrl = extractSkinUrl(profile);
            if (skinUrl.isBlank()) return null;
            return downloadSkin(skinUrl);
        } catch (Exception e) {
            Log.warn("获取正版皮肤失败: " + e.getMessage());
            return null;
        }
    }

    
    public static byte[] fetchSkinByName(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            String url = "https://api.mcheads.org/skin/"
                    + java.net.URLEncoder.encode(name.trim(), StandardCharsets.UTF_8);
            var resp = Http.get(url, Duration.ofSeconds(12), null);
            if (resp.statusCode() == 200 && resp.body() != null && resp.body().length > 32) {
                return resp.body();
            }
        } catch (Exception e) {
            Log.warn("按名字获取皮肤失败: " + e.getMessage());
        }
        return null;
    }

    
    public static byte[] fetchDefaultSkin(String variant) {
        return fetchSkinByName("Alex".equalsIgnoreCase(variant) ? "Alex" : "Steve");
    }

    
    public static byte[] fetchHeadByName(String name) {
        if (name == null || name.isBlank()) return null;
        try {
            String url = "https://api.mcheads.org/head/"
                    + java.net.URLEncoder.encode(name.trim(), StandardCharsets.UTF_8) + "/256";
            var resp = Http.get(url, Duration.ofSeconds(10), null);
            if (resp.statusCode() == 200 && resp.body() != null) return resp.body();
        } catch (Exception e) {
            Log.warn("头像加载失败: " + e.getMessage());
        }
        return null;
    }

    private static String extractSkinUrl(JsonNode profile) throws Exception {
        String skinUrl = "";
        JsonNode props = profile.path("properties");
        if (props.isArray()) {
            for (JsonNode p : props) {
                if ("textures".equals(p.path("name").asText())) {
                    String val = p.path("value").asText("");
                    if (!val.isBlank()) {
                        String json = new String(
                                Base64.getDecoder().decode(val), StandardCharsets.UTF_8);
                        JsonNode tex = Http.MAPPER.readTree(json);
                        skinUrl = tex.path("textures").path("SKIN").path("url").asText("");
                    }
                    break;
                }
            }
        }
        return skinUrl;
    }

    private static byte[] downloadSkin(String skinUrl) throws Exception {
        var resp = Http.get(skinUrl, Duration.ofSeconds(15), null);
        if (resp.statusCode() != 200) {
            Log.warn("下载皮肤失败: HTTP " + resp.statusCode());
            return null;
        }
        return resp.body();
    }

    


    static byte[] headPngFromSkin(byte[] skinBytes) throws Exception {
        return headPngFromSkin(skinBytes, 96);
    }

    public static byte[] headPngFromSkin(byte[] skinBytes, int headSize) throws Exception {
        if (skinBytes == null || skinBytes.length == 0) return null;
        var src = javax.imageio.ImageIO.read(new java.io.ByteArrayInputStream(skinBytes));
        if (src == null || src.getWidth() < 32 || src.getHeight() < 32) return null;
        int scale = Math.max(1, src.getWidth() / 64);
        int unit = 8 * scale;
        if (8 * scale + unit > src.getWidth() || 8 * scale + unit > src.getHeight()) return null;
        var face = src.getSubimage(8 * scale, 8 * scale, unit, unit);
        boolean hasHat = src.getWidth() >= 64 && src.getHeight() >= 32
                && 40 * scale + unit <= src.getWidth();

        var out = new java.awt.image.BufferedImage(headSize, headSize,
                java.awt.image.BufferedImage.TYPE_INT_ARGB);
        var g = out.createGraphics();
        g.setRenderingHint(java.awt.RenderingHints.KEY_INTERPOLATION,
                java.awt.RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR);
        int inner = headSize - headSize / 8;
        int offset = headSize / 16;
        g.drawImage(face, offset, offset, inner, inner, null);
        if (hasHat) {
            var hat = src.getSubimage(40 * scale, 8 * scale, unit, unit);
            g.drawImage(hat, 0, 0, headSize, headSize, null);
        }
        g.dispose();
        var bos = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(out, "png", bos);
        return bos.toByteArray();
    }

    

    


    public static Path ensureInjector() throws Exception {
        Path jar = Constants.DATA_DIR.resolve("authlib-injector.jar");
        if (Files.isRegularFile(jar) && Files.size(jar) > 100_000) {
            return jar;
        }
        
        JsonNode meta = Http.fetchJson(
                "https://authlib-injector.yushi.moe/artifact/latest.json",
                Duration.ofSeconds(20), null);
        String url = meta.path("download_url").asText("");
        String sha256 = meta.path("checksums").path("sha256").asText("");
        if (url.isBlank()) {
            throw new IllegalStateException("拿不到 authlib-injector 下载地址");
        }
        Log.info("下载 authlib-injector: " + url);
        Path tmp = Constants.DATA_DIR.resolve("authlib-injector.jar.part");
        Files.deleteIfExists(tmp);
        Downloader.download(List.of(url), tmp, null, null);
        if (!sha256.isBlank()) {
            String real = sha256(tmp);
            if (!real.equalsIgnoreCase(sha256)) {
                Files.deleteIfExists(tmp);
                throw new IllegalStateException("authlib-injector 校验失败");
            }
        }
        Files.move(tmp, jar, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        return jar;
    }

    private static String sha256(Path file) {
        try (var in = Files.newInputStream(file)) {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}
