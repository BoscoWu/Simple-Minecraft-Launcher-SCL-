package com.simplemc.launcher.core;

import com.google.gson.JsonObject;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import net.lenni0451.commons.httpclient.HttpClient;
import net.raphimc.minecraftauth.MinecraftAuth;
import net.raphimc.minecraftauth.java.JavaAuthManager;
import net.raphimc.minecraftauth.java.model.MinecraftProfile;
import net.raphimc.minecraftauth.java.model.MinecraftToken;
import net.raphimc.minecraftauth.msa.data.MsaConstants;
import net.raphimc.minecraftauth.msa.data.MsaEnvironment;
import net.raphimc.minecraftauth.msa.model.MsaApplicationConfig;
import net.raphimc.minecraftauth.msa.model.MsaDeviceCode;
import net.raphimc.minecraftauth.msa.service.impl.DeviceCodeMsaAuthService;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * 账户：离线账户 + Microsoft 正版登录。
 *
 * <p>正版登录整条链路（设备代码 → MSA 令牌 → Xbox Live → XSTS → Minecraft 令牌）
 * 交给 <a href="https://github.com/RaphiMC/MinecraftAuth">MinecraftAuth</a> 库处理，
 * 自己不再手写 OAuth 请求。</p>
 *
 * <p>用 {@link MsaEnvironment#MICROSOFT_ONLINE_CONSUMERS} 环境：
 * Azure 门户注册的客户端 ID（GUID）只能走消费者端点，
 * 老的 login.live.com 会以「第一方应用不允许用户同意」拒绝。</p>
 */
public final class AccountManager {

    /** 登录后的账户信息 */
    public static final class Account {
        public String username = "";
        public String uuid = "";
        public String accessToken = "";
        public String kind = "离线";      // 离线 / 正版
        public long expiresAt = 0;

        public boolean isPremium() {
            return "正版".equals(kind) && accessToken != null && !accessToken.isBlank();
        }

        public boolean isValid() {
            if (!isPremium()) return !username.isBlank();
            return System.currentTimeMillis() < expiresAt - 60_000;
        }
    }

    /** 设备码信息（给界面显示 / 复制 / 打开浏览器用） */
    public static final class DeviceLogin {
        public final String userCode;
        public final String verificationUri;
        public final long expiresInMs;

        DeviceLogin(String userCode, String verificationUri, long expiresInMs) {
            this.userCode = userCode;
            this.verificationUri = verificationUri;
            this.expiresInMs = expiresInMs;
        }
    }

    /**
     * 一次正版登录会话。
     *
     * <p>内部持有 MinecraftAuth 的 {@link JavaAuthManager}，
     * 令牌过期时它会自动用 refresh_token 续期。</p>
     */
    public static final class Session {
        private final HttpClient http;
        private final JavaAuthManager auth;

        Session(HttpClient http, JavaAuthManager auth) {
            this.http = http;
            this.auth = auth;
        }

        public JavaAuthManager auth() {
            return auth;
        }
    }

    private AccountManager() {}

    // ---------------- 离线账户 ----------------

    public static Account offline(String username) {
        Account a = new Account();
        a.username = username == null || username.isBlank() ? "Steve" : username.trim();
        a.kind = "离线";
        a.uuid = offlineUuid(a.username);
        a.accessToken = "0";
        return a;
    }

    /** 生成离线 UUID（基于 "OfflinePlayer:&lt;name&gt;" 的 MD5，设置 version/variant 位） */
    public static String offlineUuid(String username) {
        try {
            byte[] md5 = java.security.MessageDigest.getInstance("MD5")
                    .digest(("OfflinePlayer:" + username).getBytes(StandardCharsets.UTF_8));
            md5[6] = (byte) ((md5[6] & 0x0f) | 0x30);
            md5[8] = (byte) ((md5[8] & 0x3f) | 0x80);
            long msb = 0;
            long lsb = 0;
            for (int i = 0; i < 8; i++) msb = (msb << 8) | (md5[i] & 0xff);
            for (int i = 8; i < 16; i++) lsb = (lsb << 8) | (md5[i] & 0xff);
            return new UUID(msb, lsb).toString().replace("-", "");
        } catch (Exception e) {
            return UUID.nameUUIDFromBytes(username.getBytes(StandardCharsets.UTF_8))
                    .toString().replace("-", "");
        }
    }

    // ---------------- 正版登录（MinecraftAuth） ----------------

    /**
     * 应用配置：官方 Minecraft Java 版 title ID + LIVE 端点。
     *
     * <p>为什么不用自己的 Azure 客户端 ID：</p>
     * <ul>
     *   <li>Azure 注册的 GUID 应用走 {@code /common} 时，令牌签发要求应用
     *       预先声明 {@code XboxLive.signin} 权限，而门户里搜不到这个 API
     *       （微软第一方资源），配不了 → {@code AADSTS70011}</li>
     *   <li>走 {@code /consumers} 时，设备码在 consumers 设备页上会提示
     *       「该代码无法工作」</li>
     *   <li>走 {@code login.live.com} 时，Azure 应用会被
     *       「第一方应用不允许用户同意」拒绝</li>
     * </ul>
     *
     * <p>而 {@link MsaConstants#JAVA_TITLE_ID} 是官方 Java 版 title，
     * 配合 {@link MsaEnvironment#LIVE} 和 {@code MBI_SSL} scope，
     * 个人 Microsoft 账户可以直接登录，不需要任何 Azure 配置。</p>
     */
    private static MsaApplicationConfig appConfig() {
        return new MsaApplicationConfig(
                MsaConstants.JAVA_TITLE_ID,
                MsaConstants.SCOPE_TITLE_AUTH)
                .withEnvironment(MsaEnvironment.LIVE);
    }

    /**
     * 建 HTTP 客户端。
     *
     * <p>库默认是「连接 5 秒 / 读 30 秒 / 不重试」，国内网络下很容易
     * 在 Xbox Live 或 Minecraft 服务那一步被读超时打断，表现成
     * 「登录超时」。这里把超时放宽并加两次重试。</p>
     */
    private static HttpClient httpClient() {
        HttpClient c = MinecraftAuth.createHttpClient(
                "SimpleMCLauncher/" + Constants.VERSION);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(90_000);
        try {
            c.setRetryConfig(new net.lenni0451.commons.httpclient.retry.RetryConfig(2, 2));
        } catch (Throwable ignored) {
            // 老版本没有这个 API 时忽略，不影响主流程
        }
        return c;
    }

    /**
     * 设备代码登录。
     *
     * <p>本方法会阻塞到用户完成登录、超时或线程被中断。</p>
     *
     * @param onCode 拿到设备码后回调（在调用线程执行，界面更新请自行切到 FX 线程）
     */
    public static Session login(Consumer<DeviceLogin> onCode) throws Exception {
        HttpClient http = httpClient();
        MsaApplicationConfig cfg = appConfig();

        JavaAuthManager auth = JavaAuthManager.create(http)
                .msaApplicationConfig(cfg)
                .login((hc, ac) -> new DeviceCodeMsaAuthService(hc, ac, (MsaDeviceCode dc) -> {
                    if (onCode != null) {
                        onCode.accept(new DeviceLogin(
                                dc.getUserCode(),
                                verificationPage(dc),
                                Math.max(0, dc.getExpireTimeMs() - System.currentTimeMillis())));
                    }
                }));

        Session s = new Session(http, auth);
        Log.info("正版登录完成: " + safeName(s));
        return s;
    }

    /**
     * 登录页地址。
     *
     * <p>直接采用库给的 {@code verificationUri?otc=设备码}
     * （LIVE 环境下是 {@code www.microsoft.com/link}）。
     * 这个页面和签发设备码的 LIVE 端点配套，代码会被自动填入并接受。</p>
     */
    private static String verificationPage(MsaDeviceCode dc) {
        return dc.getDirectVerificationUri();
    }

    /** 资料名（失败时返回空串，不抛异常） */
    private static String safeName(Session s) {
        try {
            return s.auth.getMinecraftProfile().getUpToDate().getName();
        } catch (Exception e) {
            return "";
        }
    }

    // ---------------- 会话使用 ----------------

    /**
     * 把会话转成启动游戏用的账户。
     *
     * <p>令牌过期会自动续期（库内部处理）。</p>
     */
    public static Account toAccount(Session s) throws IOException {
        if (s == null) return null;
        MinecraftToken token = s.auth.getMinecraftToken().getUpToDate();
        MinecraftProfile profile = s.auth.getMinecraftProfile().getUpToDate();

        Account a = new Account();
        a.username = profile.getName();
        a.uuid = profile.getId().toString().replace("-", "");
        a.accessToken = token.getToken();
        a.kind = "正版";
        a.expiresAt = token.getExpireTimeMs();
        return a;
    }

    /**
     * 只用已经缓存的资料拼账户，<b>不触发任何网络刷新</b>。
     *
     * <p>界面线程上刷新账户时用这个：令牌过期了也只是沿用旧值，
     * 真正的刷新交给后台的定时检查 / 启动流程。</p>
     */
    public static Account cachedAccount(Session s) {
        if (s == null) return null;
        try {
            MinecraftToken token = s.auth.getMinecraftToken().getCached();
            MinecraftProfile profile = s.auth.getMinecraftProfile().getCached();
            if (token == null || profile == null) return null;
            Account a = new Account();
            a.username = profile.getName();
            a.uuid = profile.getId().toString().replace("-", "");
            a.accessToken = token.getToken();
            a.kind = "正版";
            a.expiresAt = token.getExpireTimeMs();
            return a;
        } catch (Exception e) {
            return null;
        }
    }

    /** 令牌还剩多少毫秒 */
    public static long remainingMs(Session s) {
        try {
            return s.auth.getMinecraftToken().getCached() == null ? 0
                    : s.auth.getMinecraftToken().getCached().getExpireTimeMs()
                    - System.currentTimeMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    /** 主动刷新（剩不到 10 分钟时调用） */
    public static void refreshIfNeeded(Session s) throws IOException {
        if (s == null) return;
        if (remainingMs(s) < 10 * 60 * 1000L) {
            s.auth.getMinecraftToken().refresh();
            Log.info("正版令牌已刷新");
        }
    }

    // ---------------- 持久化 ----------------

    private static Path sessionFile() {
        return Constants.DATA_DIR.resolve("microsoft_session.json");
    }

    /** 保存登录会话，下次启动可直接恢复（refresh_token 在里面） */
    public static void saveSession(Session s) {
        if (s == null) return;
        try {
            JsonObject obj = JavaAuthManager.toJson(s.auth);
            Files.createDirectories(Constants.DATA_DIR);
            Files.writeString(sessionFile(), obj.toString(), StandardCharsets.UTF_8);
            Log.info("已保存正版登录会话");
        } catch (Exception e) {
            Log.warn("保存登录会话失败: " + e.getMessage());
        }
    }

    /** 会话 → JSON 字符串（多档案存储用） */
    public static String sessionToJson(Session s) {
        if (s == null) return "";
        try {
            return JavaAuthManager.toJson(s.auth).toString();
        } catch (Exception e) {
            Log.warn("序列化登录会话失败: " + e.getMessage());
            return "";
        }
    }

    /** JSON 字符串 → 会话（多档案恢复用）；失败返回 null */
    public static Session sessionFromJson(String json) {
        if (json == null || json.isBlank()) return null;
        try {
            HttpClient http = MinecraftAuth.createHttpClient();
            JsonObject obj = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            JavaAuthManager auth = JavaAuthManager.fromJson(http, obj);
            return new Session(http, auth);
        } catch (Exception e) {
            Log.warn("恢复登录会话失败: " + e.getMessage());
            return null;
        }
    }

    /** 读取上次保存的会话；没有或损坏返回 null */
    public static Session loadSession() {
        try {
            Path f = sessionFile();
            if (!Files.isRegularFile(f)) return null;
            String json = Files.readString(f, StandardCharsets.UTF_8);
            if (json.isBlank()) return null;
            HttpClient http = MinecraftAuth.createHttpClient();
            JsonObject obj = com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            JavaAuthManager auth = JavaAuthManager.fromJson(http, obj);
            return new Session(http, auth);
        } catch (Exception e) {
            Log.warn("读取登录会话失败: " + e.getMessage());
            return null;
        }
    }

    /** 清除保存的会话 */
    public static void clearSession() {
        try {
            Files.deleteIfExists(sessionFile());
        } catch (Exception ignored) {
        }
    }

    /** 会话是否仍然有效（令牌能取到且资料能读到） */
    public static boolean isSessionUsable(Session s) {
        if (s == null) return false;
        try {
            return !toAccount(s).username.isBlank();
        } catch (Exception e) {
            Log.warn("会话校验失败: " + e.getMessage());
            return false;
        }
    }

    /** 兼容旧调用：给一个 Config 时顺便把用户名写进去 */
    public static void remember(Config config, Account acc) {
        if (config == null || acc == null) return;
        config.set("username", acc.username).set("auth_mode", "正版").save();
    }
}
