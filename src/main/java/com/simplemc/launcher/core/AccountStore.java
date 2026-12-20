package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * 档案（账户）列表。
 *
 * <p>一个档案就是一组「身份」：{@code 正版 / 离线 / 第三方}。
 * 存在 {@code DATA_DIR/accounts.json}，同时记录当前选中了哪一个。</p>
 */
public final class AccountStore {

    private AccountStore() {}

    public static final class Entry {
        public String id = "";
        public String name = "";
        public String uuid = "";
        /** 正版 / 离线 / 第三方 */
        public String kind = "离线";
        public String email = "";
        public String apiRoot = "";
        public String accessToken = "";
        public String clientToken = "";
        /** 正版会话：MinecraftAuth 的 JSON 字符串 */
        public String sessionJson = "";

        public boolean isOffline() { return "离线".equals(kind); }
        public boolean isPremium() { return "正版".equals(kind); }
        public boolean isThirdParty() { return "第三方".equals(kind); }

        /** 显示在档案列表里的验证方式 */
        public String kindLabel() {
            return switch (kind) {
                case "正版" -> "正版验证";
                case "第三方" -> "第三方验证";
                default -> "离线验证";
            };
        }

        Map<String, Object> toMap() {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("id", id);
            m.put("name", name);
            m.put("uuid", uuid);
            m.put("kind", kind);
            m.put("email", email);
            m.put("apiRoot", apiRoot);
            m.put("accessToken", accessToken);
            m.put("clientToken", clientToken);
            m.put("sessionJson", sessionJson);
            return m;
        }

        static Entry from(JsonNode n) {
            Entry e = new Entry();
            e.id = n.path("id").asText("");
            e.name = n.path("name").asText("");
            e.uuid = n.path("uuid").asText("");
            e.kind = n.path("kind").asText("离线");
            e.email = n.path("email").asText("");
            e.apiRoot = n.path("apiRoot").asText("");
            e.accessToken = n.path("accessToken").asText("");
            e.clientToken = n.path("clientToken").asText("");
            e.sessionJson = n.path("sessionJson").asText("");
            if (e.id.isBlank()) e.id = UUID.randomUUID().toString();
            return e;
        }
    }

    private static Path file() {
        return Constants.DATA_DIR.resolve("accounts.json");
    }

    private static List<Entry> cache;
    private static String selectedId = "";

    private static void load() {
        if (cache != null) return;
        cache = new ArrayList<>();
        selectedId = "";
        try {
            Path f = file();
            if (Files.isRegularFile(f)) {
                JsonNode root = Http.MAPPER.readTree(
                        Files.readString(f, StandardCharsets.UTF_8));
                selectedId = root.path("selected").asText("");
                for (JsonNode n : root.path("accounts")) {
                    cache.add(Entry.from(n));
                }
            }
        } catch (Exception e) {
            Log.warn("读取档案列表失败: " + e.getMessage());
        }
    }

    private static void save() {
        try {
            Files.createDirectories(Constants.DATA_DIR);
            Map<String, Object> root = new LinkedHashMap<>();
            root.put("selected", selectedId);
            List<Object> arr = new ArrayList<>();
            for (Entry e : cache) arr.add(e.toMap());
            root.put("accounts", arr);
            Files.writeString(file(), Http.MAPPER.writerWithDefaultPrettyPrinter()
                    .writeValueAsString(root), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.warn("保存档案列表失败: " + e.getMessage());
        }
    }

    /** 所有档案（按添加顺序） */
    public static List<Entry> all() {
        load();
        return cache;
    }

    public static Entry byId(String id) {
        load();
        for (Entry e : cache) {
            if (e.id.equals(id)) return e;
        }
        return null;
    }

    public static Entry selected() {
        load();
        if (!selectedId.isBlank()) {
            Entry e = byId(selectedId);
            if (e != null) return e;
        }
        return cache.isEmpty() ? null : cache.get(0);
    }

    public static String selectedId() {
        load();
        Entry e = selected();
        return e == null ? "" : e.id;
    }

    public static void select(String id) {
        load();
        selectedId = id == null ? "" : id;
        save();
    }

    /** 新增或更新；返回档案 id */
    public static String upsert(Entry e) {
        load();
        if (e.id == null || e.id.isBlank()) e.id = UUID.randomUUID().toString();
        boolean found = false;
        for (int i = 0; i < cache.size(); i++) {
            if (cache.get(i).id.equals(e.id)) {
                cache.set(i, e);
                found = true;
                break;
            }
        }
        if (!found) cache.add(e);
        save();
        return e.id;
    }

    public static void remove(String id) {
        load();
        cache.removeIf(e -> e.id.equals(id));
        if (id.equals(selectedId)) {
            selectedId = cache.isEmpty() ? "" : cache.get(0).id;
        }
        save();
    }

    /**
     * 旧版本只有一个账号（config.username + microsoft_session.json /
     * thirdparty_account.json）。第一次运行新版本时把它迁移成一条档案。
     */
    public static void migrateIfNeeded(Config config) {
        load();
        if (!cache.isEmpty()) return;

        String mode = config.getString("auth_mode");
        String name = config.getString("username");
        if (name == null || name.isBlank()) name = "Steve";

        AccountStore.Entry e = new Entry();
        if ("正版".equals(mode)) {
            AccountManager.Session s = AccountManager.loadSession();
            if (s != null) {
                e.kind = "正版";
                try {
                    AccountManager.Account acc = AccountManager.toAccount(s);
                    e.name = acc.username;
                    e.uuid = acc.uuid;
                    e.id = acc.uuid.isBlank() ? UUID.randomUUID().toString() : acc.uuid;
                    e.sessionJson = AccountManager.sessionToJson(s);
                } catch (Exception ex) {
                    e.kind = "离线";
                    e.name = name;
                }
            }
        } else if ("第三方".equals(mode)) {
            YggdrasilAuth.Account tp = YggdrasilAuth.load();
            if (tp != null) {
                e.kind = "第三方";
                e.name = tp.username;
                e.uuid = tp.uuid;
                e.id = tp.uuid.isBlank() ? UUID.randomUUID().toString() : tp.uuid;
                e.email = tp.email;
                e.apiRoot = tp.apiRoot;
                e.accessToken = tp.accessToken;
                e.clientToken = tp.clientToken;
            }
        }
        if (e.kind.equals("离线")) {
            e.kind = "离线";
            e.name = name;
            e.uuid = AccountManager.offlineUuid(name);
            e.id = e.uuid;
        }
        upsert(e);
        select(e.id);
        Log.info("已把旧账号迁移为档案: " + e.name + "（" + e.kindLabel() + "）");
    }

    /** 把档案转成 Yggdrasil 账号对象（第三方用） */
    public static YggdrasilAuth.Account toThirdParty(Entry e) {
        YggdrasilAuth.Account a = new YggdrasilAuth.Account();
        a.apiRoot = e.apiRoot;
        a.username = e.name;
        a.uuid = e.uuid;
        a.accessToken = e.accessToken;
        a.clientToken = e.clientToken;
        a.email = e.email;
        return a;
    }
}
