package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.net.URI;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.HttpClient;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 内网穿透（FRP）服务商的开放 API。
 *
 * <p>支持三家：</p>
 * <ul>
 *   <li>OpenFRP (api.openfrp.net) —— 凭证是 OAuth 登录后的 Authorization 字符串</li>
 *   <li>ME Frp (api.mefrp.com/api) —— 凭证是用户 Token（Bearer）</li>
 *   <li>MSL Frp (user.mslmc.net) —— 凭证是用户中心的 Token（Bearer）</li>
 * </ul>
 *
 * <p>三家接口字段各不相同，这里统一成 {@link Tunnel} / {@link Node} 两种结构。</p>
 */
public final class TunnelApi {

    private TunnelApi() {}

    /** 支持的服务商 */
    public enum Provider {
        OPENFRP("OpenFRP", "https://api.openfrp.net", "https://www.openfrp.net"),
        MEFRP("ME Frp", "https://api.mefrp.com/api", "https://www.mefrp.com"),
        MSLFRP("MSL Frp", "https://user.mslmc.net", "https://www.mslmc.net");

        public final String label;
        public final String base;
        public final String site;

        Provider(String label, String base, String site) {
            this.label = label;
            this.base = base;
            this.site = site;
        }
    }

    /** 统一后的隧道信息 */
    public static final class Tunnel {
        public String id = "";
        public String name = "";
        public String type = "tcp";
        public String nodeName = "";
        public String nodeId = "";
        public String connectAddress = "";
        public int localPort;
        public int remotePort;
        public boolean online;
        public boolean disabled;

        @Override
        public String toString() {
            return name + "  [" + type + "]  " + localPort + " → " + remotePort
                    + (nodeName.isBlank() ? "" : "  · " + nodeName)
                    + (online ? "  · 在线" : "");
        }
    }

    /** 统一后的节点信息 */
    public static final class Node {
        public String id = "";
        public String name = "";
        public String comment = "";
        /** 节点连接地址和端口（OpenFRP 拼 frpc 配置用） */
        public String host = "";
        public int port = 0;

        @Override
        public String toString() {
            return name + (comment.isBlank() ? "" : "  (" + comment + ")");
        }
    }

    // ---------------- 请求辅助 ----------------

    private static Map<String, String> authHeader(Provider p, String token) {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json");
        if (token != null && !token.isBlank()) {
            // OpenFRP 的 Authorization 是 OAuth 返回的整串（以 OPENFRP 开头），
            // 另外两家是标准 Bearer
            h.put("Authorization", p == Provider.OPENFRP
                    ? token.trim() : "Bearer " + token.trim());
        }
        return h;
    }

    private static JsonNode get(Provider p, String token, String path) throws Exception {
        return Http.fetchJson(p.base + path, Duration.ofSeconds(20),
                authHeader(p, token));
    }

    private static JsonNode postJson(Provider p, String token, String path, Object body)
            throws Exception {
        return Http.postJson(p.base + path, body, authHeader(p, token),
                Duration.ofSeconds(20));
    }

    private static JsonNode postForm(Provider p, String token, String path,
                                     Map<String, String> form) throws Exception {
        return Http.postForm(p.base + path, form, authHeader(p, token),
                Duration.ofSeconds(20));
    }

    /** 按常见字段名从一个 JSON 对象里取值 */
    private static String text(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.path(k);
            if (!v.isMissingNode() && !v.isNull() && !v.asText("").isBlank()) {
                return v.asText("");
            }
        }
        return "";
    }

    private static int number(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.path(k);
            if (!v.isMissingNode() && !v.isNull()) {
                if (v.isNumber()) return v.asInt();
                try {
                    return Integer.parseInt(v.asText("0"));
                } catch (Exception ignored) {
                }
            }
        }
        return 0;
    }

    private static boolean bool(JsonNode n, String... keys) {
        for (String k : keys) {
            JsonNode v = n.path(k);
            if (!v.isMissingNode() && !v.isNull()) {
                return v.asBoolean(false);
            }
        }
        return false;
    }

    /** 从 data 里找出对象数组（不同接口的包装字段不一样） */
    private static List<JsonNode> arrayOf(JsonNode data) {
        List<JsonNode> out = new ArrayList<>();
        if (data == null || data.isMissingNode() || data.isNull()) return out;
        if (data.isArray()) {
            data.forEach(out::add);
            return out;
        }
        for (String k : new String[]{"list", "data", "items", "records", "proxies",
                "nodes", "tunnels", "rows"}) {
            JsonNode arr = data.path(k);
            if (arr.isArray()) {
                arr.forEach(out::add);
                return out;
            }
        }
        return out;
    }

    private static void checkOk(Provider p, JsonNode resp, String what) {
        if (resp == null) throw new IllegalStateException(p.label + " " + what + " 失败：空响应");
        // OpenFRP / MSL：flag + msg；ME Frp：code + message
        if (resp.has("flag") && !resp.path("flag").asBoolean(false)) {
            throw new IllegalStateException(p.label + " " + what + " 失败："
                    + resp.path("msg").asText("未知错误"));
        }
        if (resp.has("code")) {
            int code = resp.path("code").asInt(0);
            if (code != 0 && code != 200) {
                throw new IllegalStateException(p.label + " " + what + " 失败："
                        + resp.path("message").asText(resp.path("msg").asText("错误 " + code)));
            }
        }
    }

    // ---------------- 账号信息 ----------------

    /** 获取账号概要（显示用），失败抛异常 */
    public static String userInfo(Provider p, String token) throws Exception {
        switch (p) {
            case OPENFRP -> {
                JsonNode r = Http.postJson(p.base + "/frp/api/getUserInfo", "{}",
                        authHeader(p, token), Duration.ofSeconds(20));
                checkOk(p, r, "查询账号");
                JsonNode d = r.path("data");
                return d.path("username").asText("") + "  ·  "
                        + d.path("friendlyGroup").asText("") + "  ·  剩余流量 "
                        + d.path("traffic").asText("?") + " MiB  ·  隧道 "
                        + d.path("used").asText("0") + "/" + d.path("proxies").asText("0");
            }
            case MEFRP -> {
                JsonNode r = get(p, token, "/auth/user/info");
                checkOk(p, r, "查询账号");
                JsonNode d = r.path("data");
                return text(d, "username", "name", "email")
                        + (d.has("group") ? "  ·  " + d.path("group").asText("") : "");
            }
            default -> {
                JsonNode r = get(p, token, "/api/frp/getUserInfo");
                checkOk(p, r, "查询账号");
                JsonNode d = r.path("data");
                return text(d, "username", "name", "email")
                        + (d.has("group") ? "  ·  " + d.path("group").asText("") : "");
            }
        }
    }

    // ---------------- 隧道列表 ----------------

    public static List<Tunnel> list(Provider p, String token) throws Exception {
        List<Tunnel> out = new ArrayList<>();
        switch (p) {
            case OPENFRP -> {
                JsonNode r = Http.postJson(p.base + "/frp/api/getUserProxies", "{}",
                        authHeader(p, token), Duration.ofSeconds(20));
                checkOk(p, r, "获取隧道列表");
                for (JsonNode n : arrayOf(r.path("data"))) {
                    Tunnel t = new Tunnel();
                    t.id = text(n, "id");
                    t.name = text(n, "proxyName", "name");
                    t.type = text(n, "proxyType", "type");
                    t.localPort = number(n, "localPort");
                    t.remotePort = number(n, "remotePort");
                    t.nodeName = text(n, "friendlyNode", "nodeName");
                    t.nodeId = text(n, "nid", "nodeId", "node_id");
                    t.connectAddress = text(n, "connectAddress");
                    t.online = bool(n, "online");
                    t.disabled = !bool(n, "status");
                    out.add(t);
                }
            }
            case MEFRP -> {
                JsonNode r = get(p, token, "/auth/proxy/list");
                checkOk(p, r, "获取隧道列表");
                for (JsonNode n : arrayOf(r.path("data").path("proxies"))) {
                    Tunnel t = new Tunnel();
                    t.id = text(n, "proxyId", "id");
                    t.name = text(n, "proxyName", "name");
                    t.type = text(n, "proxyType", "type");
                    t.localPort = number(n, "localPort");
                    t.remotePort = number(n, "remotePort");
                    t.nodeName = text(n, "nodeName", "friendlyNode");
                    t.connectAddress = text(n, "domain", "connectAddress");
                    t.online = bool(n, "isOnline", "online");
                    t.disabled = bool(n, "isDisabled", "isBanned");
                    out.add(t);
                }
            }
            default -> {
                JsonNode r = get(p, token, "/api/frp/getTunnelList");
                checkOk(p, r, "获取隧道列表");
                for (JsonNode n : arrayOf(r.path("data"))) {
                    Tunnel t = new Tunnel();
                    t.id = text(n, "id", "tunnelId", "tunnel_id");
                    t.name = text(n, "name", "remarks", "tunnelName");
                    t.type = text(n, "type", "protocol", "proxyType");
                    t.localPort = number(n, "local_port", "localPort");
                    t.remotePort = number(n, "remote_port", "remotePort");
                    t.nodeName = text(n, "node_name", "nodeName", "node");
                    t.connectAddress = text(n, "bind_domain", "domain", "connectAddress");
                    t.online = bool(n, "status", "online", "isOnline");
                    t.disabled = bool(n, "disabled", "isDisabled");
                    out.add(t);
                }
            }
        }
        return out;
    }

    // ---------------- 节点列表 ----------------

    public static List<Node> nodes(Provider p, String token) throws Exception {
        List<Node> out = new ArrayList<>();
        switch (p) {
            case OPENFRP -> {
                JsonNode r = Http.postJson(p.base + "/frp/api/getNodeList", "{}",
                        authHeader(p, token), Duration.ofSeconds(20));
                checkOk(p, r, "获取节点列表");
                for (JsonNode n : arrayOf(r.path("data"))) {
                    Node x = new Node();
                    x.id = text(n, "id");
                    x.name = text(n, "name");
                    x.comment = text(n, "comments", "description");
                    x.host = text(n, "hostname", "host");
                    x.port = number(n, "port");
                    out.add(x);
                }
            }
            case MEFRP -> {
                JsonNode r = get(p, token, "/auth/node/list");
                checkOk(p, r, "获取节点列表");
                for (JsonNode n : arrayOf(r.path("data"))) {
                    Node x = new Node();
                    x.id = text(n, "nodeId", "id");
                    x.name = text(n, "name");
                    x.comment = text(n, "comments", "description");
                    x.host = text(n, "hostname", "host", "nodeHost", "ip");
                    x.port = number(n, "port");
                    out.add(x);
                }
            }
            default -> {
                JsonNode r = get(p, token, "/api/frp/nodeList");
                checkOk(p, r, "获取节点列表");
                for (JsonNode n : arrayOf(r.path("data"))) {
                    Node x = new Node();
                    x.id = text(n, "id", "node_id", "nodeId");
                    x.name = text(n, "name", "node_name", "nodeName");
                    x.comment = text(n, "remarks", "description");
                    x.host = text(n, "host", "hostname", "nodeHost", "ip");
                    x.port = number(n, "port");
                    out.add(x);
                }
            }
        }
        return out;
    }

    // ---------------- frpc 配置 ----------------

    /**
     * 取某条隧道的 frpc 配置文本（TOML）。
     *
     * <p>三家获取方式不同：</p>
     * <ul>
     *   <li>MSL Frp：GET /api/frp/getTunnelConfig?id=..&amp;format=toml</li>
     *   <li>ME Frp：POST /auth/proxy/config {proxyId, format:"toml"}</li>
     *   <li>OpenFRP：没有配置接口，按面板字段自行拼一份 TOML</li>
     * </ul>
     */
    public static String config(Provider p, String token, Tunnel t) throws Exception {
        switch (p) {
            case MEFRP -> {
                JsonNode r = Http.postJson(p.base + "/auth/proxy/config",
                        Map.of("proxyId", toInt(t.id), "format", "toml"),
                        authHeader(p, token), Duration.ofSeconds(20));
                checkOk(p, r, "获取隧道配置");
                String cfg = r.path("data").path("config").asText("");
                if (cfg.isBlank()) {
                    throw new IllegalStateException(p.label + " 没有返回配置内容");
                }
                return cfg;
            }
            case MSLFRP -> {
                String url = p.base + "/api/frp/getTunnelConfig?id=" + t.id
                        + "&userToken=" + java.net.URLEncoder.encode(token == null ? "" : token,
                        java.nio.charset.StandardCharsets.UTF_8)
                        + "&format=toml";
                HttpResponse<byte[]> resp = Http.get(url, Duration.ofSeconds(20),
                        authHeader(p, token));
                String body = new String(resp.body(), java.nio.charset.StandardCharsets.UTF_8).trim();
                if (resp.statusCode() != 200) {
                    throw new IllegalStateException("获取隧道配置失败：HTTP " + resp.statusCode());
                }
                if (body.startsWith("{")) {
                    JsonNode r = Http.MAPPER.readTree(body);
                    checkOk(p, r, "获取隧道配置");
                    String cfg = text(r.path("data"), "config", "content", "toml");
                    if (cfg.isBlank()) cfg = r.path("data").isTextual() ? r.path("data").asText() : "";
                    if (cfg.isBlank()) {
                        throw new IllegalStateException(p.label + " 没有返回配置内容");
                    }
                    return cfg;
                }
                if (body.isBlank()) {
                    throw new IllegalStateException(p.label + " 没有返回配置内容");
                }
                return body;
            }
            default -> {
                // OpenFRP：面板没有配置接口，按隧道 + 节点信息拼 TOML
                String host = "";
                int port = 0;
                List<Node> nodes = nodes(p, token);
                for (Node n : nodes) {
                    if (n.name.equals(t.nodeName) || n.id.equals(t.nodeId)) {
                        host = n.host;
                        port = n.port;
                        break;
                    }
                }
                if (host.isBlank() || host.contains("无权")) {
                    throw new IllegalStateException(
                            "OpenFRP 不公开节点连接地址，无法自动启动。\n"
                                    + "请在 OpenFRP 官方面板/客户端里启动这条隧道。");
                }
                StringBuilder sb = new StringBuilder();
                sb.append("serverAddr = \"").append(host).append("\"\n");
                sb.append("serverPort = ").append(port > 0 ? port : 7000).append("\n");
                sb.append("auth.method = \"token\"\n");
                sb.append("auth.token = \"").append(tomlEscape(token)).append("\"\n");
                sb.append("[[proxies]]\n");
                sb.append("name = \"").append(tomlEscape(t.name)).append("\"\n");
                sb.append("type = \"")
                        .append(t.type == null || t.type.isBlank() ? "tcp" : t.type).append("\"\n");
                sb.append("localIP = \"127.0.0.1\"\n");
                sb.append("localPort = ").append(t.localPort).append("\n");
                if (t.remotePort > 0) {
                    sb.append("remotePort = ").append(t.remotePort).append("\n");
                }
                return sb.toString();
            }
        }
    }

    // ---------------- 创建 / 删除 ----------------

    /** 创建一条 TCP 隧道 */
    public static void create(Provider p, String token, String name, String nodeId,
                              int localPort, int remotePort) throws Exception {
        JsonNode r;
        switch (p) {
            case OPENFRP -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("node_id", toInt(nodeId));
                body.put("name", name);
                body.put("type", "tcp");
                body.put("local_addr", "127.0.0.1");
                body.put("local_port", String.valueOf(localPort));
                body.put("remote_port", remotePort);
                body.put("domain_bind", "");
                body.put("dataGzip", false);
                body.put("dataEncrypt", false);
                body.put("url_route", "");
                body.put("host_rewrite", "");
                body.put("request_from", "");
                body.put("request_pass", "");
                body.put("custom", "");
                r = Http.postJson(p.base + "/frp/api/newProxy", body,
                        authHeader(p, token), Duration.ofSeconds(20));
            }
            case MEFRP -> {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("nodeId", toInt(nodeId));
                body.put("proxyName", name);
                body.put("proxyType", "tcp");
                body.put("localIp", "127.0.0.1");
                body.put("localPort", localPort);
                body.put("remotePort", remotePort);
                body.put("domain", "");
                body.put("locations", "");
                body.put("accessKey", "");
                body.put("hostHeaderRewrite", "");
                body.put("useEncryption", false);
                body.put("useCompression", false);
                r = Http.postJson(p.base + "/auth/proxy/create", body,
                        authHeader(p, token), Duration.ofSeconds(20));
            }
            default -> {
                Map<String, String> form = new LinkedHashMap<>();
                form.put("id", nodeId);
                form.put("name", name);
                form.put("type", "tcp");
                form.put("remarks", name);
                form.put("local_ip", "127.0.0.1");
                form.put("local_port", String.valueOf(localPort));
                form.put("remote_port", String.valueOf(remotePort));
                form.put("bind_domain", "");
                form.put("use_kcp", "true");
                form.put("protocol", "tcp");
                form.put("bind_domains", "");
                form.put("auto_tls", "false");
                form.put("extra_config", "");
                r = postForm(p, token, "/api/frp/addTunnel", form);
            }
        }
        checkOk(p, r, "创建隧道");
    }

    /** 删除一条隧道 */
    public static void delete(Provider p, String token, String id) throws Exception {
        JsonNode r;
        switch (p) {
            case OPENFRP -> r = Http.postJson(p.base + "/frp/api/removeProxy",
                    Map.of("proxy_id", toInt(id)), authHeader(p, token),
                    Duration.ofSeconds(20));
            case MEFRP -> r = Http.postJson(p.base + "/auth/proxy/delete",
                    Map.of("proxyId", toInt(id)), authHeader(p, token),
                    Duration.ofSeconds(20));
            default -> r = postForm(p, token, "/api/frp/deleteTunnel",
                    Map.of("id", id));
        }
        checkOk(p, r, "删除隧道");
    }

    private static String tomlEscape(String s) {
        return s == null ? "" : s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static int toInt(String s) {
        try {
            return Integer.parseInt(String.valueOf(s).trim());
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------------- OpenFRP 账号登录 ----------------

    /**
     * OpenFRP 账号密码登录，返回 Authorization 字符串。
     *
     * <p>流程（来自 OpenFrp OPENAPI 文档）：</p>
     * <ol>
     *   <li>POST openid.17a.ink/api/public/login</li>
     *   <li>POST openid.17a.ink/api/oauth2/authorize 拿 code</li>
     *   <li>POST api.openfrp.net/oauth2/callback?code= 拿响应头 Authorization</li>
     * </ol>
     */
    public static String openfrpLogin(String user, String password) throws Exception {
        JsonNode login = Http.postJson("https://openid.17a.ink/api/public/login",
                Map.of("user", user, "password", password),
                Map.of("Content-Type", "application/json"), Duration.ofSeconds(20));
        if (login.has("flag") && !login.path("flag").asBoolean(false)) {
            throw new IllegalStateException("OpenFRP 登录失败：" + login.path("msg").asText(""));
        }

        JsonNode auth = Http.postJson("https://openid.17a.ink/api/oauth2/authorize"
                + "?response_type=code&redirect_uri=https://api.openfrp.net/oauth_callback"
                + "&client_id=openfrp", "{}", Map.of(), Duration.ofSeconds(20));
        String code = auth.path("data").path("code").asText("");
        if (code.isBlank()) {
            throw new IllegalStateException("OpenFRP 授权失败："
                    + auth.path("msg").asText("没有拿到 code"));
        }

        HttpRequest req = HttpRequest.newBuilder(URI.create(
                        "https://api.openfrp.net/oauth2/callback?code=" + code))
                .timeout(Duration.ofSeconds(20))
                .header("Content-Type", "application/json")
                .header("User-Agent", com.simplemc.launcher.util.Constants.USER_AGENT)
                .POST(HttpRequest.BodyPublishers.ofString("{}"))
                .build();
        HttpResponse<byte[]> resp = Http.client().send(req,
                HttpResponse.BodyHandlers.ofByteArray());
        String authorization = resp.headers().firstValue("Authorization").orElse("");
        if (authorization.isBlank()) {
            throw new IllegalStateException("OpenFRP 登录失败：响应里没有 Authorization");
        }
        return authorization;
    }
}
