package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.util.UUID;

/**
 * 账户：离线账户 + Microsoft 正版登录（设备代码流）。
 */
public final class AccountManager {

    /** 登录后的账户信息 */
    public static final class Account {
        public String username = "";
        public String uuid = "";
        public String accessToken = "";
        public String kind = "离线";      // 离线 / 正版
        public String refreshToken = "";
        public long expiresAt = 0;

        public boolean isPremium() {
            return "正版".equals(kind) && accessToken != null && !accessToken.isBlank();
        }

        public boolean isValid() {
            if (!isPremium()) return !username.isBlank();
            return System.currentTimeMillis() < expiresAt - 60_000;
        }
    }

    /** 设备码登录的中间状态 */
    public record DeviceCode(String userCode, String deviceCode,
                             String verificationUri, int expiresIn, int interval,
                             String tenant) {}

    private AccountManager() {}

    // ---------------- 离线账户 ----------------

    /** 由用户名生成稳定的离线 UUID（与官方离线模式一致） */
    public static Account offline(String username) {
        Account a = new Account();
        a.username = username == null || username.isBlank() ? "Steve" : username.trim();
        a.kind = "离线";
        a.uuid = offlineUuid(a.username);
        a.accessToken = "0";
        return a;
    }

    /** 生成离线 UUID（基于 "OfflinePlayer:<name>" 的 MD5，设置 version/variant 位） */
    public static String offlineUuid(String username) {
        try {
            MessageDigest md = MessageDigest.getInstance("MD5");
            byte[] digest = md.digest(("OfflinePlayer:" + username)
                    .getBytes(StandardCharsets.UTF_8));
            digest[6] = (byte) ((digest[6] & 0x0f) | 0x30);   // version 3
            digest[8] = (byte) ((digest[8] & 0x3f) | 0x80);   // variant
            UUID u = uuidFromBytes(digest);
            return u.toString().replace("-", "");
        } catch (Exception e) {
            return UUID.nameUUIDFromBytes(username.getBytes(StandardCharsets.UTF_8))
                    .toString().replace("-", "");
        }
    }

    private static UUID uuidFromBytes(byte[] b) {
        long msb = 0, lsb = 0;
        for (int i = 0; i < 8; i++) msb = (msb << 8) | (b[i] & 0xff);
        for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (b[i] & 0xff);
        return new UUID(msb, lsb);
    }

    // ---------------- Microsoft 登录（设备代码流） ----------------

    /**
     * 第一步：申请设备码。用户需要在浏览器打开 verificationUri 并输入 userCode。
     *
     * <p>端点选择很关键：</p>
     * <ul>
     *   <li>{@code common} → 登录页是 login.microsoft.com/device，
     *       会显示应用名，工作/学校账户和个人账户都能用。
     *       <b>Azure（Entra）注册的应用要用这个。</b></li>
     *   <li>{@code consumers} → 登录页会跳到 login.live.com/oauth20_remoteconnect.srf，
     *       那是给纯 MSA 客户端 ID 用的老页面，看起来「不是自己的应用」。</li>
     * </ul>
     *
     * <p>所以先试 common，不行再退 organizations，最后退 consumers。
     * 选中的端点会记在 DeviceCode 里，轮询令牌时必须用同一个。</p>
     */
    public static DeviceCode requestDeviceCode() throws Exception {
        Exception last = null;
        for (String tenant : new String[]{"common", "organizations", "consumers"}) {
            try {
                return requestDeviceCode(tenant);
            } catch (Exception e) {
                last = e;
            }
        }
        throw last != null ? last : new IllegalStateException("申请设备码失败");
    }

    /** 指定端点申请设备码 */
    public static DeviceCode requestDeviceCode(String tenant) throws Exception {
        try {
            HttpResponse<String> resp = postForm(
                    "https://login.microsoftonline.com/" + tenant
                            + "/oauth2/v2.0/devicecode",
                    java.util.Map.of(
                            "client_id", Constants.MS_CLIENT_ID,
                            "scope", Constants.MS_SCOPE));
            JsonNode j = Http.MAPPER.readTree(resp.body());
            if (resp.statusCode() != 200) {
                String err = j.path("error").asText("HTTP " + resp.statusCode());
                String desc = j.path("error_description").asText("");
                throw new IllegalStateException("申请设备码失败(" + tenant + "): "
                        + err + (desc.isBlank() ? "" : " - " + desc));
            }
            Log.info("设备码端点: " + tenant + "，登录页: "
                    + j.path("verification_uri").asText(""));
            return new DeviceCode(
                    j.path("user_code").asText(),
                    j.path("device_code").asText(),
                    j.path("verification_uri").asText(""),
                    j.path("expires_in").asInt(900),
                    j.path("interval").asInt(5),
                    tenant);
        } catch (IllegalStateException e) {
            throw e;
        } catch (Exception e) {
            throw new IllegalStateException("申请设备码失败(" + tenant + "): " + e.getMessage());
        }
    }

    /**
     * 判断是不是「应用没配置 Xbox Live 权限」导致的失败。
     *
     * <p>AADSTS70011 / invalid_scope 表示这个 Azure 应用没有把
     * {@code XboxLive.signin} 配进 API 权限，令牌签发不了。
     * 这种时候改用 consumers（MSA 通道）通常还能登录。</p>
     */
    public static boolean isScopeProblem(Throwable t) {
        String msg = t == null ? "" : String.valueOf(t.getMessage());
        return msg.contains("invalid_scope")
                || msg.contains("AADSTS70011")
                || msg.contains("is not configured for this tenant");
    }

    /**
     * 第二步：轮询获取令牌，然后换取 Xbox → Minecraft 令牌。
     *
     * <p>此方法会阻塞直到成功、超时或用户取消。</p>
     */
    public static Account loginWithDeviceCode(DeviceCode dc,
                                              java.util.function.BooleanSupplier cancelled)
            throws Exception {
        return loginWithDeviceCode(dc, cancelled, null);
    }

    /**
     * 带状态回调的轮询登录。
     *
     * @param status 每有进展就回调一次（显示在界面上），可为 null
     */
    public static Account loginWithDeviceCode(DeviceCode dc,
                                              java.util.function.BooleanSupplier cancelled,
                                              java.util.function.Consumer<String> status)
            throws Exception {
        long deadline = System.currentTimeMillis() + dc.expiresIn() * 1000L;
        String msAccessToken = null;
        long lastReport = 0;

        while (System.currentTimeMillis() < deadline) {
            if (cancelled != null && cancelled.getAsBoolean()) {
                throw new IllegalStateException("已取消登录");
            }
            // 每 15 秒报一次剩余时间，让界面有反馈
            if (status != null && System.currentTimeMillis() - lastReport > 15000) {
                lastReport = System.currentTimeMillis();
                long left = Math.max(0, (deadline - System.currentTimeMillis()) / 1000);
                status.accept("等待你在浏览器中完成登录…（剩余 "
                        + (left / 60) + " 分 " + (left % 60) + " 秒）");
            }
            Thread.sleep(dc.interval() * 1000L);
            String tenant = dc.tenant() == null || dc.tenant().isBlank()
                    ? "common" : dc.tenant();
            HttpResponse<String> resp = postForm(
                    "https://login.microsoftonline.com/" + tenant + "/oauth2/v2.0/token",
                    java.util.Map.of(
                            "client_id", Constants.MS_CLIENT_ID,
                            "grant_type", "urn:ietf:params:oauth:grant-type:device_code",
                            "device_code", dc.deviceCode()));
            JsonNode j = Http.MAPPER.readTree(resp.body());
            String error = j.path("error").asText("");
            if ("authorization_pending".equals(error)) {
                continue;
            }
            if ("slow_down".equals(error)) {
                Thread.sleep(2000);
                continue;
            }
            if (!error.isBlank()) {
                throw new IllegalStateException("登录失败: " + error
                        + " " + j.path("error_description").asText(""));
            }
            msAccessToken = j.path("access_token").asText("");
            String refresh = j.path("refresh_token").asText("");
            if (msAccessToken.isBlank()) {
                throw new IllegalStateException("未获得 access_token");
            }
            if (status != null) status.accept("已授权，正在兑换 Minecraft 令牌…");
            return completeMicrosoftLogin(msAccessToken, refresh);
        }
        throw new IllegalStateException("登录超时，请重试");
    }

    /**
     * 用 refresh_token 续期，换回一套新的 Minecraft 令牌。
     *
     * <p>正版登录拿到的 access_token 只有 24 小时有效，
     * 之后必须靠 refresh_token 续期，否则启动游戏会 401。</p>
     */
    public static Account refreshSession(Account old) throws Exception {
        if (old == null || old.refreshToken == null || old.refreshToken.isBlank()) {
            throw new IllegalStateException("没有 refresh_token，需要重新登录");
        }
        HttpResponse<String> resp = postForm(
                "https://login.microsoftonline.com/common/oauth2/v2.0/token",
                java.util.Map.of(
                        "client_id", Constants.MS_CLIENT_ID,
                        "grant_type", "refresh_token",
                        "refresh_token", old.refreshToken,
                        "scope", Constants.MS_SCOPE));
        JsonNode j = Http.MAPPER.readTree(resp.body());
        if (resp.statusCode() != 200) {
            String err = j.path("error").asText("");
            throw new IllegalStateException("续期失败: "
                    + (err.isBlank() ? ("HTTP " + resp.statusCode()) : err));
        }
        String msToken = j.path("access_token").asText("");
        String newRefresh = j.path("refresh_token").asText(old.refreshToken);
        if (msToken.isBlank()) {
            throw new IllegalStateException("续期未返回 access_token");
        }
        Account fresh = completeMicrosoftLogin(msToken, newRefresh);
        Log.info("正版会话已续期: " + fresh.username
                + "（" + (fresh.expiresAt - System.currentTimeMillis()) / 60000 + " 分钟后过期）");
        return fresh;
    }

    /**
     * 校验当前令牌是否还能用（GET profile）。
     *
     * @return true 表示登录状态仍然有效
     */
    public static boolean validateSession(Account a) {
        if (a == null || !a.isPremium()) return false;
        try {
            JsonNode p = getJson(
                    "https://api.minecraftservices.com/minecraft/profile", a.accessToken);
            String name = p.path("name").asText("");
            return !name.isBlank();
        } catch (Exception e) {
            Log.warn("会话校验失败: " + e.getMessage());
            return false;
        }
    }

    /** Xbox Live → XSTS → Minecraft */
    private static Account completeMicrosoftLogin(String msToken, String refresh)
            throws Exception {
        // 1. Xbox Live 认证
        String xblBody = Http.MAPPER.writeValueAsString(java.util.Map.of(
                "Properties", java.util.Map.of(
                        "AuthMethod", "RPS",
                        "SiteName", "user.auth.xboxlive.com",
                        "RpsTicket", "d=" + msToken),
                "RelyingParty", "http://auth.xboxlive.com",
                "TokenType", "JWT"
        ));
        JsonNode xbl = postJson("https://user.auth.xboxlive.com/user/authenticate", xblBody);
        String xblToken = xbl.path("Token").asText("");
        String uhs = xbl.path("DisplayClaims").path("xui").path(0)
                .path("uhs").asText("");
        if (xblToken.isBlank() || uhs.isBlank()) {
            throw new IllegalStateException("Xbox Live 认证失败");
        }

        // 2. XSTS 授权
        String xstsBody = Http.MAPPER.writeValueAsString(java.util.Map.of(
                "Properties", java.util.Map.of(
                        "SandboxId", "RETAIL",
                        "UserTokens", java.util.List.of(xblToken)),
                "RelyingParty", "rp://api.minecraftservices.com/",
                "TokenType", "JWT"
        ));
        JsonNode xsts = postJson("https://xsts.auth.xboxlive.com/xsts/authorize", xstsBody);
        String xstsToken = xsts.path("Token").asText("");
        if (xstsToken.isBlank()) {
            String xerr = xsts.path("XErr").asText("");
            String hint = switch (xerr) {
                case "2148916233" -> "该 Microsoft 账户尚未创建 Xbox 档案";
                case "2148916238" -> "该账户是未成年人账户，需要家长同意";
                default -> "XSTS 授权失败 (XErr=" + xerr + ")";
            };
            throw new IllegalStateException(hint);
        }

        // 3. 换取 Minecraft 令牌
        String mcBody = Http.MAPPER.writeValueAsString(java.util.Map.of(
                "identityToken", "XBL3.0 x=" + uhs + ";" + xstsToken
        ));
        JsonNode mc = postJson(
                "https://api.minecraftservices.com/authentication/login_with_xbox", mcBody);
        String mcToken = mc.path("access_token").asText("");
        if (mcToken.isBlank()) {
            throw new IllegalStateException("获取 Minecraft 令牌失败");
        }
        long expiresIn = mc.path("expires_in").asLong(86400);

        // 4. 获取档案
        JsonNode profile = getJson(
                "https://api.minecraftservices.com/minecraft/profile", mcToken);
        String name = profile.path("name").asText("");
        String uuid = profile.path("id").asText("");
        if (name.isBlank()) {
            throw new IllegalStateException("该账户未拥有 Minecraft Java 版");
        }

        Account a = new Account();
        a.username = name;
        a.uuid = uuid;
        a.accessToken = mcToken;
        a.kind = "正版";
        a.refreshToken = refresh;
        a.expiresAt = System.currentTimeMillis() + expiresIn * 1000L;
        Log.info("正版登录成功: " + name);
        return a;
    }

    // ---------------- HTTP 辅助 ----------------

    /**
     * 向微软 OAuth 端点提交表单。
     *
     * <p>微软的 devicecode / token 端点<b>只认 application/x-www-form-urlencoded</b>，
     * 用 application/json 会被拒并返回
     * {@code AADSTS900144: The request body must contain the following parameter: 'client_id'}。</p>
     */
    private static HttpResponse<String> postForm(String url, java.util.Map<String, String> form)
            throws Exception {
        StringBuilder sb = new StringBuilder();
        for (var e : form.entrySet()) {
            if (sb.length() > 0) sb.append('&');
            sb.append(java.net.URLEncoder.encode(e.getKey(), StandardCharsets.UTF_8))
              .append('=')
              .append(java.net.URLEncoder.encode(
                      e.getValue() == null ? "" : e.getValue(), StandardCharsets.UTF_8));
        }
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/x-www-form-urlencoded")
                .header("Accept", "application/json")
                .header("User-Agent", Constants.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(sb.toString(), StandardCharsets.UTF_8))
                .build();
        return HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .build()
                .send(req, HttpResponse.BodyHandlers.ofString());
    }

    /** 向 Xbox / Minecraft 端点提交 JSON（这些端点才需要 JSON） */
    private static JsonNode postJson(String url, String body) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .header("User-Agent", Constants.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8))
                .build();
        HttpResponse<String> r = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .build()
                .send(req, HttpResponse.BodyHandlers.ofString());
        if (r.body() == null || r.body().isBlank()) {
            throw new IllegalStateException("空响应: HTTP " + r.statusCode());
        }
        return Http.MAPPER.readTree(r.body());
    }

    private static JsonNode getJson(String url, String bearer) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofSeconds(30))
                .header("Authorization", "Bearer " + bearer)
                .header("Accept", "application/json")
                .header("User-Agent", Constants.USER_AGENT)
                .GET().build();
        HttpResponse<String> r = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.ALWAYS)
                .build()
                .send(req, HttpResponse.BodyHandlers.ofString());
        return Http.MAPPER.readTree(r.body());
    }
}
