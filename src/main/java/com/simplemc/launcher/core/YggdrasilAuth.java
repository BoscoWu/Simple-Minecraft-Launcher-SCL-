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

/**
 * 第三方（外置）登录：Yggdrasil 认证 + authlib-injector 注入。
 *
 * <p>支持任意兼容 Yggdrasil 的皮肤站（LittleSkin、Blessing Skin 等）：
 * 用户填 API 根地址（如 {@code https://littleskin.cn/api/yggdrasil}）、
 * 账号密码，登录拿到 accessToken 和 uuid；启动游戏时把
 * {@code -javaagent:authlib-injector.jar=<API 根地址>} 加进 JVM 参数，
 * 游戏就会去这个皮肤站验证身份。</p>
 */
public final class YggdrasilAuth {

    private YggdrasilAuth() {}

    /** 第三方账号 */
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

    /** 把用户输入的地址规范成 API 根地址 */
    public static String normalizeRoot(String raw) {
        String s = raw == null ? "" : raw.trim();
        if (s.isEmpty()) return "";
        if (!s.startsWith("http://") && !s.startsWith("https://")) {
            s = "https://" + s;
        }
        while (s.endsWith("/")) s = s.substring(0, s.length() - 1);
        // 只填了网站首页时，补上标准路径
        if (!s.contains("/api/yggdrasil") && !s.contains("/authserver")
                && !s.contains("/api/")) {
            s = s + "/api/yggdrasil";
        }
        return s;
    }

    /** 登录 */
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

        // 有选中的角色就用它；没有就用第一个可用角色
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

    /** 刷新 token（过期时用） */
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

    /** 取 API 元数据，转成 base64（给 -Dauthlibinjector.yggdrasil.prefetched 用） */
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

    // ---------------- 会话持久化 ----------------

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

    /**
     * 从第三方皮肤站的 Yggdrasil API 取头像（合成脸部 + 帽子层）。
     */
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

    /**
     * 从第三方皮肤站的 Yggdrasil API 取完整皮肤 PNG 字节。
     *
     * <p>流程：GET {apiRoot}/sessionserver/session/minecraft/profile/{uuid}
     * → 解出 textures 的 base64 JSON → 拿 SKIN 皮肤图地址 → 下载完整皮肤。</p>
     *
     * @return 完整皮肤图 PNG 字节；失败返回 null
     */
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

    /** 官方（Mojang）皮肤：按 UUID 查 sessionserver，公开接口，不需要令牌 */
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

    /** 按玩家名从 mcheads.org 取完整皮肤（离线 / 正版接口失败时兜底） */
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

    /** 默认皮肤（Steve / Alex），与 PCL 一样用于离线/找不到皮肤的玩家 */
    public static byte[] fetchDefaultSkin(String variant) {
        return fetchSkinByName("Alex".equalsIgnoreCase(variant) ? "Alex" : "Steve");
    }

    /** 按玩家名取 2D 头像（只有脸部，最后的兜底） */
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

    /**
     * 从皮肤图裁出头部并合成头像（脸部 + 帽子层），放大成 96x96 PNG。
     *
     * <p>与 PCL / PCL-CE 的做法一致：</p>
     * <ul>
     *   <li>皮肤按 64x64 为基准，高清皮肤按 width/64 取缩放倍数</li>
     *   <li>脸部区域是 (8,8) 起 8x8，画在输出头像中间、大小为 7/8（四周留 1/16 边距）</li>
     *   <li>帽子层区域是 (40,8) 起 8x8，透明叠加、铺满整个头像（比脸大 1/8）</li>
     *   <li>缩放用最近邻，保持像素风；皮肤不足 32x32 直接失败</li>
     * </ul>
     */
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

    // ---------------- authlib-injector ----------------

    /**
     * 确保 authlib-injector 已下载，返回 jar 路径。
     *
     * <p>同一版本只下一次，放在 DATA_DIR/authlib-injector.jar。</p>
     */
    public static Path ensureInjector() throws Exception {
        Path jar = Constants.DATA_DIR.resolve("authlib-injector.jar");
        if (Files.isRegularFile(jar) && Files.size(jar) > 100_000) {
            return jar;
        }
        // 下载地址信息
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
