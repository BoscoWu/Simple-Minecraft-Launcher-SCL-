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

    /** 应用配置：Azure 客户端 ID + 消费者端点 + 离线访问 scope */
    private static MsaApplicationConfig appConfig() {
        return new MsaApplicationConfig(
                Constants.MS_CLIENT_ID,
                MsaConstants.SCOPE_OFFLINE_ACCESS)
                .withEnvironment(MsaEnvironment.MICROSOFT_ONLINE_CONSUMERS);
    }

    /**
     * 设备代码登录。
     *
     * <p>本方法会阻塞到用户完成登录、超时或线程被中断。</p>
     *
     * @param onCode 拿到设备码后回调（在调用线程执行，界面更新请自行切到 FX 线程）
     */
    public static Session login(Consumer<DeviceLogin> onCode) throws Exception {
        HttpClient http = MinecraftAuth.createHttpClient();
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
     * <p>库返回的 verificationUri 是 {@code www.microsoft.com/link}，
     * 会跳到 login.live.com —— 那里不接受 Azure 注册的应用。
     * 统一改写成 Entra 的消费者设备页。</p>
     */
    private static String verificationPage(MsaDeviceCode dc) {
        return "https://login.microsoftonline.com/consumers/oauth2/deviceauth?otc="
                + dc.getUserCode();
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
