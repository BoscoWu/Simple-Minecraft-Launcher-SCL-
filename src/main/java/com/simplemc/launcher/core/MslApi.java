package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Http;

import java.io.IOException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * MSL 开服器的服务端镜像 API（v4）。
 *
 * <p>文档：<a href="https://www.mslmc.net/docs/msl/msl-mirrors/">MSL 服务端镜像源</a></p>
 *
 * <p>使用须知：</p>
 * <ul>
 *   <li>请求要带含应用名字的 User-Agent</li>
 *   <li>使用方需要在界面上注明「本服务由MSL开服器提供」并带上官网地址</li>
 *   <li>{@code /download/server/...} 接口限制 1 小时 30 次 / 1 天 60 次，
 *       所以下载地址拿到后要缓存，不要每次刷新页面都重新请求</li>
 * </ul>
 */
public final class MslApi {

    private MslApi() {}

    public static final String BASE = "https://api.mslmc.cn/v4";
    public static final String SITE = "https://www.mslmc.net";
    public static final String CREDIT = "本服务由 MSL 开服器提供";

    /** 下载地址 + 可选校验值 */
    public record DownloadInfo(String url, String sha256) {}

    /** 某个服务端的信息 */
    public record MirrorInfo(String name, String description, List<String> versions) {}

    private static Map<String, String> headers() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json");
        h.put("User-Agent", Constants.USER_AGENT
                + " (SimpleMCLauncher; https://github.com/BoscoWu/Simple-Minecraft-Launcher-SCL-)");
        return h;
    }

    /** 取 data 字段；code 不是 200 时抛出带 message 的异常 */
    private static JsonNode get(String path) throws Exception {
        JsonNode root = Http.fetchJson(BASE + path, Duration.ofSeconds(20), headers());
        int code = root.path("code").asInt(-1);
        if (code != 200) {
            String msg = root.path("message").asText("");
            throw new IOException("MSL 接口错误（" + code + "）"
                    + (msg.isBlank() ? "" : ": " + msg));
        }
        return root.path("data");
    }

    /** 支持的服务端列表（无分类） */
    public static List<String> servers() throws Exception {
        JsonNode data = get("/mirrors?view=list");
        List<String> out = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode n : data) out.add(n.asText());
        }
        return out;
    }

    /** 某个服务端的简介和可用 MC 版本 */
    public static MirrorInfo info(String server) throws Exception {
        JsonNode data = get("/mirrors/" + server);
        List<String> versions = new ArrayList<>();
        for (JsonNode v : data.path("versions")) {
            versions.add(v.asText());
        }
        return new MirrorInfo(server, data.path("description").asText(""), versions);
    }

    /** 取某个服务端某个 MC 版本的下载地址 */
    public static DownloadInfo download(String server, String version) throws Exception {
        JsonNode data = get("/download/server/" + server + "/" + version);
        String url = data.path("url").asText("");
        if (url.isBlank()) {
            throw new IOException("MSL 没有返回下载地址（" + server + " " + version + "）");
        }
        String sha256 = data.path("sha256").asText("");
        return new DownloadInfo(url, sha256.isBlank() ? null : sha256);
    }
}
