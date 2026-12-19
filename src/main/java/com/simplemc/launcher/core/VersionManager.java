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

/**
 * Minecraft 版本管理：拉取版本清单、列出已安装版本。
 */
public final class VersionManager {

    /** 国内镜像（BMCLAPI），加速游戏资源下载 */
    public static final String BMCLAPI_BASE = "https://bmclapi2.bangbang93.com";

    /**
     * 所有可用的国内镜像，按优选顺序排列。
     *
     * <p>两个 BMCLAPI 端点互为备份（实测都能提供版本清单、assets、maven），
     * 其中一个被限流或返回 5xx 时可以换另一个。官方地址由调用方接在后面。</p>
     */
    public static final String[] MIRROR_BASES = {
            "https://bmclapi2.bangbang93.com",
            "https://bmclapi.bangbang93.com",
            // 社区兼容镜像（BMCLAPI 协议相同，直接换域名）
            "https://mirror.hkmc.online",
            "https://bsmmirror.hkmc.online",
            "https://mirror.zerodream.net",
            "https://mirror.tcotp.cn:4443",
    };

    public static final String MOJANG_MANIFEST =
            "https://piston-meta.mojang.com/mc/game/version_manifest_v2.json";
    public static final String BMCLAPI_MANIFEST = BMCLAPI_BASE + "/mc/game/version_manifest_v2.json";

    /**
     * NeoForge / Forge 的 Maven 仓库（ForgeCDN）。
     *
     * <p>官方 {@code maven.neoforged.net} 在国内经常连接超时（实测 40s+ 无响应），
     * 而 {@code neoforged.forgecdn.net} 是同一个 CDN 的备用域名，
     * 实测 1 秒内返回。注意它的路径比官方多一段 {@code /releases/}：</p>
     * <pre>
     * 官方:  https://maven.neoforged.net/releases/net/neoforged/neoforge/...
     * 现在:  https://neoforged.forgecdn.net/releases/net/neoforged/neoforge/...
     * </pre>
     */
    public static final String NEOFORGE_MAVEN = "https://neoforged.forgecdn.net/releases";

    private final Config config;
    /** 这个 VersionManager 对应的 .minecraft 目录 */
    private final Path mcDir;
    private List<VersionInfo> cachedAll;
    private long cachedAt;

    public VersionManager(Config config) {
        this(config, Constants.MC_DIR);
    }

    /**
     * 指定 .minecraft 目录。
     *
     * <p>实例选择里支持添加多个已有 .minecraft 目录，
     * 读版本 JSON 时必须用那个目录，不能用写死的主目录 ——
     * 否则外部目录里的版本会报「版本 xxx 未安装」。</p>
     */
    public VersionManager(Config config, Path mcDir) {
        this.config = config;
        this.mcDir = mcDir == null ? Constants.MC_DIR : mcDir;
    }

    /** 当前使用的 .minecraft 目录 */
    public Path mcDir() {
        return mcDir;
    }

    /** 版本信息 */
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

    /**
     * 获取全部版本列表（带缓存）。
     */
    public List<VersionInfo> listAllVersions() throws Exception {
        if (cachedAll != null && System.currentTimeMillis() - cachedAt < 10 * 60 * 1000L) {
            return cachedAll;
        }
        JsonNode manifest = null;
        Exception mirrorErr = null;
        // 镜像优先（国内更快）
        try {
            manifest = Http.fetchJson(BMCLAPI_MANIFEST);
        } catch (Exception e) {
            mirrorErr = e;
            Log.warn("BMCLAPI 清单失败: " + e.getMessage());
        }
        if (manifest == null) {
            // 退回官方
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

    /** 最新正式版 */
    public String latestRelease() throws Exception {
        for (VersionInfo v : listAllVersions()) {
            if ("release".equals(v.type())) return v.id();
        }
        return listAllVersions().isEmpty() ? "" : listAllVersions().get(0).id();
    }

    /** 已安装的版本 ID 列表 */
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

    /** 读取某个版本的 JSON */
    public JsonNode readVersionJson(String versionId) throws Exception {
        Path json = mcDir.resolve("versions")
                .resolve(versionId).resolve(versionId + ".json");
        if (!Files.isRegularFile(json)) {
            throw new IllegalStateException("版本 " + versionId + " 未安装");
        }
        return Http.MAPPER.readTree(Files.readAllBytes(json));
    }

    /** 获取版本清单中某个版本的 URL */
    public String versionUrl(String versionId) throws Exception {
        for (VersionInfo v : listAllVersions()) {
            if (v.id().equals(versionId)) return v.url();
        }
        return null;
    }

    /** 是否为原版（没有 inheritsFrom） */
    public static boolean isVanilla(JsonNode versionJson) {
        return versionJson.path("inheritsFrom").isMissingNode()
                || versionJson.path("inheritsFrom").asText().isBlank();
    }

    /** 从加载器版本名里剥离后缀，得到原版版本号 */
    /**
     * 从加载器版本 ID 里推断出对应的 Minecraft 版本。
     *
     * <p>只在读不到版本 JSON 时作为兜底使用。各加载器的 ID 规则不同：</p>
     * <ul>
     *   <li>Fabric / Quilt：{@code fabric-loader-0.16.9-1.21.1} → {@code 1.21.1}</li>
     *   <li>Forge：{@code 1.21.1-forge-52.1.21} → {@code 1.21.1}</li>
     *   <li>NeoForge：{@code neoforge-21.1.268} → {@code 1.21.1}
     *       （前两段就是 MC 版本，第三段是 NeoForge 自己的补丁号）</li>
     *   <li>OptiFine：{@code 1.21.1-OptiFine_HD_U_I6} → {@code 1.21.1}</li>
     * </ul>
     */
    public static String stripLoaderSuffix(String id) {
        if (id == null || id.isBlank()) return "";

        // Fabric / Quilt: fabric-loader-0.16.9-1.21.1
        var m = java.util.regex.Pattern
                .compile("^(?:fabric|quilt)-loader-[^-]+-(.+)$").matcher(id);
        if (m.find()) return m.group(1);

        // NeoForge: neoforge-21.1.268 -> 1.21.1
        // 版本号前两段就是 MC 版本
        m = java.util.regex.Pattern.compile("^neoforge-(\\d+)\\.(\\d+)\\..*$")
                .matcher(id);
        if (m.find()) {
            return "1." + m.group(1) + "." + m.group(2);
        }

        // Forge / OptiFine: 1.21.1-forge-52.1.21 / 1.21.1-OptiFine_xxx
        m = java.util.regex.Pattern.compile("^(\\d+\\.\\d+(?:\\.\\d+)?)-.*$")
                .matcher(id);
        if (m.find()) return m.group(1);

        // 去掉常见加载器前缀
        for (String p : new String[]{"forge-", "optifine-", "neoforge-"}) {
            if (id.startsWith(p)) return id.substring(p.length());
        }
        return id;
    }
}
