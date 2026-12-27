package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

/**
 * Modrinth 内容搜索与下载。
 */
public final class Modrinth {

    private static final String API = "https://api.modrinth.com/v2";

    /** 内容类别 */
    /** MCIM：Modrinth / CurseForge 文件镜像（见 https://www.mcimirror.top/） */
    public static final String MCIM_BASE = "https://mod.mcimirror.top";

    /**
     * 给 Modrinth 文件地址补上镜像候选。
     *
     * <p>cdn.modrinth.com 在国内被限速得很厉害，MCIM 把同一个路径
     * 挂在 mod.mcimirror.top 下。返回顺序：镜像在前、官方在后，
     * 前面失败会自动落到官方。</p>
     */
    public static java.util.List<String> withMirrors(String url) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (url == null || url.isBlank()) return out;
        if (url.startsWith("https://cdn.modrinth.com/")) {
            out.add(MCIM_BASE + "/" + url.substring("https://cdn.modrinth.com/".length()));
        } else if (url.startsWith("https://edge.forgecdn.net/")) {
            out.add(MCIM_BASE + "/" + url.substring("https://edge.forgecdn.net/".length()));
        }
        if (!out.contains(url)) out.add(url);
        return out;
    }

    public enum Category {
        MOD("模组", "mod"),
        MODPACK("整合包", "modpack"),
        DATAPACK("数据包", "datapack"),
        RESOURCEPACK("资源包", "resourcepack"),
        SHADER("光影包", "shader"),
        PLUGIN("插件", "plugin"),
        WORLD("世界", null);

        public final String display;
        public final String projectType;
        Category(String d, String t) { display = d; projectType = t; }

        /**
         * 搜索用的 facet 条件。
         *
         * <p>数据包特殊：Modrinth 里它的 {@code project_type} 仍然是
         * {@code mod}，只能靠 {@code categories:datapack} 区分；
         * 用 {@code project_type:datapack} 会把普通模组也带出来。</p>
         */
        public String facetFilter() {
            if (this == DATAPACK) return "categories:datapack";
            return projectType == null ? null : "project_type:" + projectType;
        }

        /** 该分类是否应该带加载器（fabric/forge…）过滤 */
        public boolean usesLoader() {
            return this == MOD || this == MODPACK || this == PLUGIN;
        }
    }

    /** 搜索结果条目 */
    public record Hit(String id, String slug, String title, String description,
                      String iconUrl, long downloads, String author) {}

    /** 文件条目 */
    public record FileEntry(String url, String filename, String sha1, long size) {}

    /** 项目的一个版本（附带主文件） */
    public record ProjectVersion(String id, String name, String versionNumber,
                                 String versionType, String datePublished, long downloads,
                                 List<String> gameVersions, List<String> loaders,
                                 FileEntry file) {}

    private Modrinth() {}

    /**
     * 搜索内容。
     *
     * @param category      类别
     * @param query         关键词（可为空）
     * @param gameVersion   游戏版本过滤（可为 null）
     * @param loader        加载器过滤（可为 null）
     * @param limit         返回条数
     */
    /**
     * 搜索项目。
     *
     * <p>中文查询会先翻成英文再搜：Modrinth 只匹配项目标题，
     * 而绝大多数模组标题是英文，直接搜「苹果皮」「旅行地图」会 0 条。
     * 翻译结果排在前面，原文结果接在后面（去重），
     * 这样搜「钠」既能看到 Sodium 本体，也能看到中文汉化包。</p>
     */
    public static List<Hit> search(Category category, String query,
                                   String gameVersion, String loader, int limit)
            throws Exception {
        return search(category, query, gameVersion, loader, null, "downloads", limit);
    }

    /**
     * 带标签和排序的搜索。
     *
     * @param tag  分类标签（如 optimization / technology），null 表示不限
     * @param sort 排序：relevance / downloads / updated / newest / follows
     */
    public static List<Hit> search(Category category, String query,
                                   String gameVersion, String loader,
                                   String tag, String sort, int limit)
            throws Exception {
        String alias = ChineseAlias.hasCjk(query)
                ? ChineseAlias.resolve(query) : null;
        if (alias == null) {
            return searchOnce(category, query, gameVersion, loader, tag, sort, limit);
        }

        Log.info("中文搜索「" + query.trim() + "」→ 英文「" + alias + "」");
        List<Hit> primary = searchOnce(category, alias, gameVersion, loader, tag, sort, limit);

        // 原文也搜一次，结果接在后面（避免把汉化包之类的漏掉）
        List<Hit> merged = new ArrayList<>(primary);
        try {
            List<Hit> original = searchOnce(category, query, gameVersion, loader, tag, sort, limit);
            java.util.Set<String> seen = new java.util.HashSet<>();
            for (Hit h : merged) seen.add(h.id());
            for (Hit h : original) {
                if (merged.size() >= limit) break;
                if (seen.add(h.id())) merged.add(h);
            }
        } catch (Exception e) {
            Log.warn("原文搜索失败（忽略）: " + e.getMessage());
        }
        return merged.size() > limit ? merged.subList(0, limit) : merged;
    }

    private static List<Hit> searchOnce(Category category, String query,
                                        String gameVersion, String loader,
                                        String tag, String sort, int limit)
            throws Exception {
        String index = (sort == null || sort.isBlank()) ? "downloads" : sort;
        StringBuilder url = new StringBuilder(API)
                .append("/search?limit=").append(limit)
                .append("&index=").append(index);

        // ---- facets：按分类分组，同组内 OR、组间 AND ----
        List<String> groups = new ArrayList<>();

        // 分类过滤。数据包在 Modrinth 里 project_type 是 mod，
        // 必须用 categories:datapack 才能准确筛出数据包。
        String filter = category.facetFilter();
        if (filter != null) {
            groups.add("[\"" + filter + "\"]");
        }

        if (gameVersion != null && !gameVersion.isBlank()) {
            groups.add("[\"versions:" + gameVersion + "\"]");
        }
        if (tag != null && !tag.isBlank()) {
            groups.add("[\"categories:" + tag.toLowerCase() + "\"]");
        }
        // 加载器只对模组 / 整合包有意义：
        // 光影包、资源包、数据包挂 fabric 之类的分类会直接搜不到东西
        if (loader != null && !loader.isBlank() && category.usesLoader()) {
            groups.add("[\"categories:" + loader.toLowerCase() + "\"]");
        }
        if (!groups.isEmpty()) {
            url.append("&facets=")
                    .append(URLEncoder.encode("[" + String.join(",", groups) + "]",
                            StandardCharsets.UTF_8));
        }

        if (query != null && !query.isBlank()) {
            url.append("&query=").append(URLEncoder.encode(query.trim(), StandardCharsets.UTF_8));
        } else if (category == Category.WORLD) {
            url.append("&query=").append(URLEncoder.encode("world", StandardCharsets.UTF_8));
        }

        JsonNode resp = Http.fetchJson(url.toString(), Duration.ofSeconds(25), null);
        List<Hit> hits = new ArrayList<>();
        JsonNode arr = resp.path("hits");
        if (arr.isArray()) {
            for (JsonNode h : arr) {
                hits.add(new Hit(
                        h.path("project_id").asText(""),
                        h.path("slug").asText(""),
                        h.path("title").asText("?"),
                        h.path("description").asText(""),
                        h.path("icon_url").asText(""),
                        h.path("downloads").asLong(0),
                        h.path("author").asText("")
                ));
            }
        }
        return hits;
    }

    /**
     * 获取某个项目最新可用的文件。
     */
    public static FileEntry latestFile(String slugOrId, String gameVersion, String loader)
            throws Exception {
        StringBuilder url = new StringBuilder(API)
                .append("/project/").append(slugOrId).append("/version");
        List<String> q = new ArrayList<>();
        if (gameVersion != null && !gameVersion.isBlank()) {
            q.add("game_versions=" + URLEncoder.encode("[\"" + gameVersion + "\"]",
                    StandardCharsets.UTF_8));
        }
        if (loader != null && !loader.isBlank()) {
            q.add("loaders=" + URLEncoder.encode("[\"" + loader.toLowerCase() + "\"]",
                    StandardCharsets.UTF_8));
        }
        if (!q.isEmpty()) url.append('?').append(String.join("&", q));

        JsonNode arr = Http.fetchJson(url.toString(), Duration.ofSeconds(25), null);
        if (!arr.isArray() || arr.isEmpty()) {
            return null;
        }
        JsonNode first = arr.get(0);
        JsonNode files = first.path("files");
        if (!files.isArray() || files.isEmpty()) return null;

        // 优先选 primary 文件
        JsonNode chosen = files.get(0);
        for (JsonNode f : files) {
            if (f.path("primary").asBoolean(false)) {
                chosen = f;
                break;
            }
        }
        return new FileEntry(
                chosen.path("url").asText(""),
                chosen.path("filename").asText(""),
                chosen.path("hashes").path("sha1").asText(""),
                chosen.path("size").asLong(0)
        );
    }

    /**
     * 获取项目的全部版本（含主文件），按 Modrinth 返回顺序（最新在前）。
     *
     * <p>用于资源下载页：列出项目支持的所有游戏版本/加载器，而不是本地已安装的版本。</p>
     */
    public static List<ProjectVersion> allVersions(String slugOrId) throws Exception {
        JsonNode arr = versions(slugOrId);
        List<ProjectVersion> out = new ArrayList<>();
        if (arr == null || !arr.isArray()) return out;
        for (JsonNode v : arr) {
            JsonNode files = v.path("files");
            if (!files.isArray() || files.isEmpty()) continue;
            JsonNode chosen = files.get(0);
            for (JsonNode f : files) {
                if (f.path("primary").asBoolean(false)) {
                    chosen = f;
                    break;
                }
            }
            FileEntry file = new FileEntry(
                    chosen.path("url").asText(""),
                    chosen.path("filename").asText(""),
                    chosen.path("hashes").path("sha1").asText(""),
                    chosen.path("size").asLong(0));
            if (file.url().isBlank() || file.filename().isBlank()) continue;
            List<String> gv = new ArrayList<>();
            JsonNode garr = v.path("game_versions");
            if (garr.isArray()) {
                for (JsonNode g : garr) {
                    String s = g.asText("");
                    if (!s.isBlank()) gv.add(s);
                }
            }
            List<String> ld = new ArrayList<>();
            JsonNode larr = v.path("loaders");
            if (larr.isArray()) {
                for (JsonNode l : larr) {
                    String s = l.asText("");
                    if (!s.isBlank()) ld.add(s);
                }
            }
            out.add(new ProjectVersion(
                    v.path("id").asText(""),
                    v.path("name").asText(""),
                    v.path("version_number").asText(""),
                    v.path("version_type").asText(""),
                    v.path("date_published").asText(""),
                    v.path("downloads").asLong(0),
                    gv, ld, file));
        }
        return out;
    }

    /** 获取项目详情 */
    public static JsonNode project(String slugOrId) throws Exception {
        return Http.fetchJson(API + "/project/" + slugOrId, Duration.ofSeconds(20), null);
    }

    /** 获取所有版本 */
    public static JsonNode versions(String slugOrId) throws Exception {
        return Http.fetchJson(API + "/project/" + slugOrId + "/version",
                Duration.ofSeconds(20), null);
    }

    /**
     * 获取某个项目支持的所有游戏版本（按 Modrinth 返回顺序，最新在前）。
     *
     * <p>用于「版本选择页」：把项目支持的版本与本地已安装版本求交集，
     * 得到「当前适配的版本」。</p>
     */
    public static List<String> supportedGameVersions(String slugOrId) throws Exception {
        JsonNode arr = versions(slugOrId);
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (arr.isArray()) {
            for (JsonNode v : arr) {
                JsonNode gv = v.path("game_versions");
                if (gv.isArray()) {
                    for (JsonNode g : gv) {
                        String s = g.asText("");
                        if (!s.isBlank()) set.add(s);
                    }
                }
            }
        }
        return new ArrayList<>(set);
    }

    /**
     * 获取某个项目支持的所有加载器（小写）。
     */
    public static List<String> supportedLoaders(String slugOrId) throws Exception {
        JsonNode arr = versions(slugOrId);
        java.util.LinkedHashSet<String> set = new java.util.LinkedHashSet<>();
        if (arr.isArray()) {
            for (JsonNode v : arr) {
                JsonNode ls = v.path("loaders");
                if (ls.isArray()) {
                    for (JsonNode l : ls) {
                        String s = l.asText("").toLowerCase();
                        if (!s.isBlank()) set.add(s);
                    }
                }
            }
        }
        return new ArrayList<>(set);
    }

    /**
     * 按指定游戏版本 + 加载器取文件。
     *
     * @return 找不到返回 null
     */
    public static FileEntry fileFor(String slugOrId, String gameVersion, String loader)
            throws Exception {
        return latestFile(slugOrId, gameVersion, loader);
    }

    /** 下载量格式化 */
    public static String formatDownloads(long n) {
        if (n >= 100_000_000L) return String.format("%.1f亿", n / 100_000_000.0);
        if (n >= 10_000L) return String.format("%.1f万", n / 10_000.0);
        return String.valueOf(n);
    }
}
