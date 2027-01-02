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


public final class AccountManager {

    
    public static final class Account {
        public String username = "";
        public String uuid = "";
        public String accessToken = "";
        public String kind = "离线";      
        public long expiresAt = 0;

        public boolean isPremium() {
            return "正版".equals(kind) && accessToken != null && !accessToken.isBlank();
        }

        public boolean isValid() {
            if (!isPremium()) return !username.isBlank();
            return System.currentTimeMillis() < expiresAt - 60_000;
        }
    }

    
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

    

    public static Account offline(String username) {
        Account a = new Account();
        a.username = username == null || username.isBlank() ? "Steve" : username.trim();
        a.kind = "离线";
        a.uuid = offlineUuid(a.username);
        a.accessToken = "0";
        return a;
    }

    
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

    

    


    private static MsaApplicationConfig appConfig() {
        return new MsaApplicationConfig(
                MsaConstants.JAVA_TITLE_ID,
                MsaConstants.SCOPE_TITLE_AUTH)
                .withEnvironment(MsaEnvironment.LIVE);
    }

    


    private static HttpClient httpClient() {
        HttpClient c = MinecraftAuth.createHttpClient(
                "SimpleMCLauncher/" + Constants.VERSION);
        c.setConnectTimeout(15_000);
        c.setReadTimeout(90_000);
        try {
            c.setRetryConfig(new net.lenni0451.commons.httpclient.retry.RetryConfig(2, 2));
        } catch (Throwable ignored) {
            
        }
        return c;
    }

    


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

    


    private static String verificationPage(MsaDeviceCode dc) {
        return dc.getDirectVerificationUri();
    }

    
    private static String safeName(Session s) {
        try {
            return s.auth.getMinecraftProfile().getUpToDate().getName();
        } catch (Exception e) {
            return "";
        }
    }

    

    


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

    
    public static long remainingMs(Session s) {
        try {
            return s.auth.getMinecraftToken().getCached() == null ? 0
                    : s.auth.getMinecraftToken().getCached().getExpireTimeMs()
                    - System.currentTimeMillis();
        } catch (Exception e) {
            return 0;
        }
    }

    
    public static void refreshIfNeeded(Session s) throws IOException {
        if (s == null) return;
        if (remainingMs(s) < 10 * 60 * 1000L) {
            s.auth.getMinecraftToken().refresh();
            Log.info("正版令牌已刷新");
        }
    }

    

    private static Path sessionFile() {
        return Constants.DATA_DIR.resolve("microsoft_session.json");
    }

    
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

    
    public static String sessionToJson(Session s) {
        if (s == null) return "";
        try {
            return JavaAuthManager.toJson(s.auth).toString();
        } catch (Exception e) {
            Log.warn("序列化登录会话失败: " + e.getMessage());
            return "";
        }
    }

    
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

    
    public static void clearSession() {
        try {
            Files.deleteIfExists(sessionFile());
        } catch (Exception ignored) {
        }
    }

    
    public static boolean isSessionUsable(Session s) {
        if (s == null) return false;
        try {
            return !toAccount(s).username.isBlank();
        } catch (Exception e) {
            Log.warn("会话校验失败: " + e.getMessage());
            return false;
        }
    }

    
    public static void remember(Config config, Account acc) {
        if (config == null || acc == null) return;
        config.set("username", acc.username).set("auth_mode", "正版").save();
    }
}
