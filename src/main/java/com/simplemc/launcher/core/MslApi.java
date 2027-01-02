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


public final class MslApi {

    private MslApi() {}

    public static final String BASE = "https://api.mslmc.cn/v4";
    public static final String SITE = "https://www.mslmc.net";
    public static final String CREDIT = "本服务由 MSL 开服器提供";

    
    public record DownloadInfo(String url, String sha256) {}

    
    public record MirrorInfo(String name, String description, List<String> versions) {}

    private static Map<String, String> headers() {
        Map<String, String> h = new LinkedHashMap<>();
        h.put("Accept", "application/json");
        h.put("User-Agent", Constants.USER_AGENT
                + " (SimpleMCLauncher; https://github.com/BoscoWu/Simple-Minecraft-Launcher-SCL-)");
        return h;
    }

    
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

    
    public static List<String> servers() throws Exception {
        JsonNode data = get("/mirrors?view=list");
        List<String> out = new ArrayList<>();
        if (data.isArray()) {
            for (JsonNode n : data) out.add(n.asText());
        }
        return out;
    }

    
    public static MirrorInfo info(String server) throws Exception {
        JsonNode data = get("/mirrors/" + server);
        List<String> versions = new ArrayList<>();
        for (JsonNode v : data.path("versions")) {
            versions.add(v.asText());
        }
        return new MirrorInfo(server, data.path("description").asText(""), versions);
    }

    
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
