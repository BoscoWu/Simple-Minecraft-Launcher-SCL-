package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;


public final class VersionManager {

    
    public static final String BMCLAPI_BASE = "https://bmclapi2.bangbang93.com";

    


    public static final String[] MIRROR_BASES = {
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi.bangbang93.com",
            
            "https://mirror.hkmc.online",
            "https://bsmmirror.hkmc.online",
            "https://mirror.zerodream.net",
            "https://mirror.tcotp.cn:4443",
    };

    public static final String MOJANG_MANIFEST =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    public static final String BMCLAPI_MANIFEST = BMCLAPI_BASE + "/mc/game/version_manifest_v2.json";

    


    public static final String NEOFORGE_MAVEN = "https://neoforged.forgecdn.net/releases";

    private final Config config;
    
    private final Path mcDir;
    private List<VersionInfo> cachedAll;
    private long cachedAt;

    public VersionManager(Config config) {
        this(config, Constants.MC_DIR);
    }

    


    public VersionManager(Config config, Path mcDir) {
        this.config = config;
        this.mcDir = mcDir == null ? Constants.MC_DIR : mcDir;
    }

    
    public Path mcDir() {
        return mcDir;
    }

    
    public record VersionInfo(String id, String type, String url, String releaseTime) {
        public String typeName() {
            return switch (type) {
                case "release" -> "正式版";
                case "snapshot" -> "预览版";
                case "old_beta", "old_alpha" -> "远古版";
                default -> type;
            };
        }
    }

    


    public List<VersionInfo> listAllVersions() throws Exception {
        if (cachedAll != null && System.currentTimeMillis() - cachedAt < 10 * 60 * 1000L) {
            return cachedAll;
        }
        JsonNode manifest = null;
        Exception mirrorErr = null;
        
        try {
            manifest = Http.fetchJson(BMCLAPI_MANIFEST);
        } catch (Exception e) {
            mirrorErr = e;
            Log.warn("BMCLAPI 清单失败: " + e.getMessage());
        }
        if (manifest == null) {
            
            try {
                manifest = Http.fetchJson(MOJANG_MANIFEST);
            } catch (Exception e) {
                if (mirrorErr != null) {
                    Log.error("两个清单源都失败", e);
                }
                throw e;
            }
        }

        List<VersionInfo> list = new ArrayList<>();
        JsonNode arr = manifest.get("versions");
        if (arr != null && arr.isArray()) {
            for (JsonNode v : arr) {
                list.add(new VersionInfo(
                        v.path("id").asText(),
                        v.path("type").asText(),
                        v.path("url").asText(),
                        v.path("releaseTime").asText()));
            }
        }
        cachedAll = list;
        cachedAt = System.currentTimeMillis();
        return list;
    }

    
    public String latestRelease() throws Exception {
        for (VersionInfo v : listAllVersions()) {
            if ("release".equals(v.type())) return v.id();
        }
        return listAllVersions().isEmpty() ? "" : listAllVersions().get(0).id();
    }

    
    public List<String> installedVersions() {
        List<String> out = new ArrayList<>();
        Path vdir = mcDir.resolve("versions");
        if (!Files.isDirectory(vdir)) return out;
        try (var stream = Files.list(vdir)) {
            stream.filter(Files::isDirectory)
                    .forEach(p -> {
                        Path json = p.resolve(p.getFileName() + ".json");
                        if (Files.isRegularFile(json)) {
                            out.add(p.getFileName().toString());
                        }
                    });
        } catch (Exception e) {
            Log.warn("枚举版本失败: " + e.getMessage());
        }
        out.sort(Comparator.reverseOrder());
        return out;
    }

    
    public JsonNode readVersionJson(String versionId) throws Exception {
        Path json = mcDir.resolve("versions")
                .resolve(versionId).resolve(versionId + ".json");
        if (!Files.isRegularFile(json)) {
            throw new IllegalStateException("版本 " + versionId + " 未安装");
        }
        return Http.MAPPER.readTree(Files.readAllBytes(json));
    }

    
    public String versionUrl(String versionId) throws Exception {
        for (VersionInfo v : listAllVersions()) {
            if (v.id().equals(versionId)) return v.url();
        }
        return null;
    }

    
    public static boolean isVanilla(JsonNode versionJson) {
        return versionJson.path("inheritsFrom").isMissingNode()
                || versionJson.path("inheritsFrom").asText().isBlank();
    }

    
    


    public static String stripLoaderSuffix(String id) {
        if (id == null || id.isBlank()) return "";

        
        var m = java.util.regex.Pattern
                .compile("^(?:fabric|quilt)-loader-[^-]+-(.+)$").matcher(id);
        if (m.find()) return m.group(1);

        
        
        m = java.util.regex.Pattern.compile("^neoforge-(\\d+)\\.(\\d+)\\..*$")
                .matcher(id);
        if (m.find()) {
            return "1." + m.group(1) + "." + m.group(2);
        }

        
        m = java.util.regex.Pattern.compile("^(\\d+\\.\\d+(?:\\.\\d+)?)-.*$")
                .matcher(id);
        if (m.find()) return m.group(1);

        
        for (String p : new String[]{"forge-", "optifine-", "neoforge-"}) {
            if (id.startsWith(p)) return id.substring(p.length());
        }
        return id;
    }
}
