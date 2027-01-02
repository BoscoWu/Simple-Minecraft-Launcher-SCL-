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


public final class Modrinth {

    private static final String API = "https://api.modrinth.com/v2";

    
    
    public static final String MCIM_BASE = "https://mod.mcimirror.top";

    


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

        


        public String facetFilter() {
            if (this == DATAPACK) return "categories:datapack";
            return projectType == null ? null : "project_type:" + projectType;
        }

        
        public boolean usesLoader() {
            return this == MOD || this == MODPACK || this == PLUGIN;
        }
    }

    
    public record Hit(String id, String slug, String title, String description,
                      String iconUrl, long downloads, String author) {}

    
    public record FileEntry(String url, String filename, String sha1, long size) {}

    
    public record ProjectVersion(String id, String name, String versionNumber,
                                 String versionType, String datePublished, long downloads,
                                 List<String> gameVersions, List<String> loaders,
                                 FileEntry file) {}

    private Modrinth() {}

    


    


    public static List<Hit> search(Category category, String query,
                                   String gameVersion, String loader, int limit)
            throws Exception {
        return search(category, query, gameVersion, loader, null, "downloads", limit);
    }

    


    public static List<Hit> search(Category category, String query,
                                   String gameVersion, String loader,
                                   String tag, String sort, int limit)
            throws Exception {
        
        
        if (category == Category.MOD && ChineseAlias.hasCjk(query)) {
            List<Hit> wiki = McModSearch.searchMods(query, Math.min(limit, 12),
                    gameVersion, loader, tag, sort);
            if (!wiki.isEmpty()) {
                Log.info("MC百科中文搜索「" + query.trim() + "」→ " + wiki.size() + " 个结果");
                return wiki;
            }
        }
        String alias = ChineseAlias.hasCjk(query)
                ? ChineseAlias.resolve(query) : null;
        if (alias == null) {
            return searchOnce(category, query, gameVersion, loader, tag, sort, limit);
        }

        Log.info("中文搜索「" + query.trim() + "」→ 英文「" + alias + "」");
        List<Hit> primary = searchOnce(category, alias, gameVersion, loader, tag, sort, limit);

        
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

        
        List<String> groups = new ArrayList<>();

        
        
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

    
    public static Hit fetchProject(String slugOrId) throws Exception {
        return fetchProject(slugOrId, null, null, null);
    }

    public static Hit fetchProject(String slugOrId, String gameVersion,
                                   String loader, String tag) throws Exception {
        String enc = URLEncoder.encode(slugOrId, StandardCharsets.UTF_8);
        JsonNode p = Http.fetchJson(API + "/project/" + enc,
                Duration.ofSeconds(20), null);
        if (p == null || !p.has("id")) return null;
        if (tag != null && !tag.isBlank()) {
            boolean hit = false;
            JsonNode cats = p.path("categories");
            if (cats.isArray()) {
                for (JsonNode cat : cats) {
                    if (tag.equalsIgnoreCase(cat.asText(""))) {
                        hit = true;
                        break;
                    }
                }
            }
            if (!hit) return null;
        }
        boolean haveVer = gameVersion != null && !gameVersion.isBlank();
        boolean haveLoader = loader != null && !loader.isBlank();
        if (haveVer || haveLoader) {
            StringBuilder url = new StringBuilder(API).append("/project/")
                    .append(enc).append("/version");
            List<String> q = new ArrayList<>();
            if (haveVer) {
                q.add("game_versions=" + URLEncoder.encode(
                        "[\"" + gameVersion + "\"]", StandardCharsets.UTF_8));
            }
            if (haveLoader) {
                q.add("loaders=" + URLEncoder.encode(
                        "[\"" + loader.toLowerCase() + "\"]", StandardCharsets.UTF_8));
            }
            url.append('?').append(String.join("&", q));
            JsonNode arr = Http.fetchJson(url.toString(), Duration.ofSeconds(20), null);
            if (!arr.isArray() || arr.isEmpty()) return null;
        }
        return new Hit(
                p.path("id").asText(""),
                p.path("slug").asText(slugOrId),
                p.path("title").asText("?"),
                p.path("description").asText(""),
                p.path("icon_url").asText(""),
                p.path("downloads").asLong(0),
                ""
        );
    }

    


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

    
    public static JsonNode project(String slugOrId) throws Exception {
        return Http.fetchJson(API + "/project/" + slugOrId, Duration.ofSeconds(20), null);
    }

    
    public static JsonNode versions(String slugOrId) throws Exception {
        return Http.fetchJson(API + "/project/" + slugOrId + "/version",
                Duration.ofSeconds(20), null);
    }

    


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

    


    public static FileEntry fileFor(String slugOrId, String gameVersion, String loader)
            throws Exception {
        return latestFile(slugOrId, gameVersion, loader);
    }

    
    public static String formatDownloads(long n) {
        if (n >= 100_000_000L) return String.format("%.1f亿", n / 100_000_000.0);
        if (n >= 10_000L) return String.format("%.1f万", n / 10_000.0);
        return String.valueOf(n);
    }
}
