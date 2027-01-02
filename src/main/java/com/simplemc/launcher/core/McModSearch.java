package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public final class McModSearch {

    private McModSearch() {}

    private static final String SITE = "https://www.mcmod.cn";
    private static final Pattern RESULT_LINK = Pattern.compile(
            "<a[^>]*href=\"(?:https?:)?//www\\.mcmod\\.cn/class/(\\d+)\\.html\"[^>]*>(.*?)</a>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    private static final Pattern MODRINTH_LINK = Pattern.compile(
            "modrinth\\.com/(mod|modpack|resourcepack|shader|datapack)/([A-Za-z0-9_.-]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern TARGET_LINK = Pattern.compile(
            "link\\.mcmod\\.cn/target/([A-Za-z0-9_+/=-]+)");

    private static final Map<String, String> BUILTIN = new LinkedHashMap<>();
    private static final Map<String, String> CACHE = new ConcurrentHashMap<>();
    private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "mcmod-chinese");
        t.setDaemon(true);
        return t;
    });

    private static void put(String original, String chinese) {
        BUILTIN.put(norm(original), chinese);
    }

    private static boolean hasCjk(String s) {
        if (s == null) return false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if ((c >= 0x4E00 && c <= 0x9FFF) || (c >= 0x3400 && c <= 0x4DBF)) return true;
        }
        return false;
    }

    static {
        put("Sodium", "钠");
        put("Lithium", "锂");
        put("FerriteCore", "铁氧体磁芯");
        put("Mod Menu", "模组菜单");
        put("Sodium Extra", "钠 · 扩展");
        put("Indium", "铟");
        put("Krypton", "氪");
        put("Phosphor", "磷");
        put("Rubidium", "铷");
        put("Starlight", "星光");
        put("Create", "机械动力");
        put("ModernFix", "现代化修复");
        put("AppleSkin", "苹果皮");
        put("Just Enough Items", "JEI物品管理器");
        put("Roughly Enough Items", "REI物品管理器");
        put("Jade", "玉");
        put("Mouse Tweaks", "鼠标手势");
        put("EntityCulling", "实体渲染机制优化");
        put("CullLeaves", "树叶渲染优化");
        put("LambDynamicLights", "Lambd的动态光源");
        put("Xaero's Minimap", "Xaero的小地图");
        put("Xaero's World Map", "Xaero的世界地图");
        put("Simple Voice Chat", "简单的语音聊天");
        put("Inventory Profiles Next", "一键背包整理Next");
    }

    public record Result(String id, String chinese, String original, String slug) {}

    
    public static List<Modrinth.Hit> searchMods(String query, int limit) {
        return searchMods(query, limit, null, null, null, null);
    }

    public static List<Modrinth.Hit> searchMods(String query, int limit,
                                                String gameVersion, String loader,
                                                String tag, String sort) {
        List<Modrinth.Hit> hits = new ArrayList<>();
        if (query == null || query.isBlank() || limit <= 0) return hits;
        try {
            List<Result> results = lookup(query, limit * 2);
            Set<String> seen = new LinkedHashSet<>();
            List<Result> need = new ArrayList<>();
            for (Result r : results) {
                if (r.slug() == null || r.slug().isBlank() || !seen.add(r.slug())) continue;
                need.add(r);
            }
            List<java.util.concurrent.CompletableFuture<Modrinth.Hit>> futures = new ArrayList<>();
            for (Result r : need) {
                futures.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                    try {
                        return Modrinth.fetchProject(r.slug(), gameVersion, loader, tag);
                    } catch (Exception e) {
                        Log.warn("MC百科结果转 Modrinth 失败 " + r.slug() + ": " + e.getMessage());
                        return null;
                    }
                }));
            }
            int want = limit * 2;
            for (int i = 0; i < need.size() && hits.size() < want; i++) {
                try {
                    Modrinth.Hit h = futures.get(i).get(30, java.util.concurrent.TimeUnit.SECONDS);
                    if (h == null) continue;
                    register(h.slug(), h.title(), need.get(i).chinese());
                    hits.add(h);
                } catch (Exception ignored) {
                }
            }
            if ("downloads".equalsIgnoreCase(sort)) {
                hits.sort((a, b) -> Long.compare(b.downloads(), a.downloads()));
            }
        } catch (Exception e) {
            Log.warn("MC百科搜索失败: " + e.getMessage());
        }
        return hits.size() > limit ? new ArrayList<>(hits.subList(0, limit)) : hits;
    }

    public static List<Result> lookup(String query, int maxResults) throws Exception {
        String html = fetch(SITE + "/s?key=" + URLEncoder.encode(query.trim(), StandardCharsets.UTF_8));
        List<String[]> candidates = new ArrayList<>();
        Set<String> ids = new LinkedHashSet<>();
        Matcher m = RESULT_LINK.matcher(html);
        while (m.find() && candidates.size() < Math.max(maxResults * 2, 8)) {
            String id = m.group(1);
            String title = cleanText(m.group(2));
            if (title.isBlank() || title.contains("www.mcmod.cn") || title.contains("/class/")) continue;
            if (!ids.add(id)) continue;
            String[] parts = splitTitle(title);
            candidates.add(new String[]{id, parts[0], parts[1]});
        }
        List<java.util.concurrent.CompletableFuture<Result>> futures = new ArrayList<>();
        for (String[] c : candidates) {
            futures.add(java.util.concurrent.CompletableFuture.supplyAsync(() -> {
                try {
                    String page = fetch(SITE + "/class/" + c[0] + ".html");
                    String slug = findModrinthSlug(page, "mod");
                    if (slug == null || slug.isBlank()) return null;
                    return new Result(c[0], c[1], c[2], slug);
                } catch (Exception e) {
                    Log.warn("读取 MC百科页面失败 " + c[0] + ": " + e.getMessage());
                    return null;
                }
            }));
        }
        List<Result> out = new ArrayList<>();
        for (java.util.concurrent.CompletableFuture<Result> f : futures) {
            if (out.size() >= maxResults) break;
            try {
                Result r = f.get(20, java.util.concurrent.TimeUnit.SECONDS);
                if (r != null) out.add(r);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static String fetch(String url) throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Referer", SITE + "/");
        headers.put("Accept-Language", "zh-CN,zh;q=0.9");
        var resp = Http.get(url, Duration.ofSeconds(15), headers);
        if (resp.statusCode() != 200) throw new RuntimeException("HTTP " + resp.statusCode());
        return new String(resp.body(), StandardCharsets.UTF_8);
    }

    private static String findModrinthSlug(String html, String wantedType) throws Exception {
        String direct = findSlug(html, wantedType);
        if (direct != null) return direct;
        Matcher m = TARGET_LINK.matcher(html);
        int n = 0;
        while (m.find() && n++ < 30) {
            String code = m.group(1);
            try {
                String url = decodeTarget(code);
                String slug = findSlug(url, wantedType);
                if (slug != null) return slug;
            } catch (Exception ignored) {
            }
        }
        return null;
    }

    private static String findSlug(String text, String wantedType) {
        if (text == null) return null;
        Matcher m = MODRINTH_LINK.matcher(text);
        while (m.find()) {
            if (m.group(1).equalsIgnoreCase(wantedType)) return m.group(2);
        }
        return null;
    }

    private static String decodeTarget(String code) {
        String c = code.replace('-', '+').replace('_', '/');
        while (c.length() % 4 != 0) c += "=";
        byte[] b;
        try {
            b = Base64.getDecoder().decode(c);
        } catch (Exception e) {
            b = Base64.getUrlDecoder().decode(c);
        }
        return new String(b, StandardCharsets.UTF_8);
    }

    private static String[] splitTitle(String title) {
        String s = title.trim();
        int open = s.lastIndexOf(" (");
        if (open > 0 && s.endsWith(")")) {
            String cn = s.substring(0, open).trim();
            String en = s.substring(open + 2, s.length() - 1).trim();
            if (!en.isBlank()) return new String[]{cn, en};
        }
        return new String[]{s, s};
    }

    private static String cleanText(String raw) {
        String s = raw.replaceAll("<[^>]+>", "");
        s = s.replace("&amp;", "&").replace("&lt;", "<").replace("&gt;", ">")
                .replace("&quot;", "\"").replace("&#39;", "'").replace("&#x27;", "'")
                .replace("&nbsp;", " ");
        Matcher m = Pattern.compile("&#(\\d+);").matcher(s);
        StringBuilder sb = new StringBuilder();
        while (m.find()) {
            try {
                m.appendReplacement(sb, Matcher.quoteReplacement(
                        String.valueOf((char) Integer.parseInt(m.group(1)))));
            } catch (Exception e) {
                m.appendReplacement(sb, "");
            }
        }
        m.appendTail(sb);
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    private static String stripTag(String cn) {
        if (cn == null) return "";
        return cn.replaceFirst("^\\[[^\\]]+\\]\\s*", "").trim();
    }

    private static String norm(String s) {
        if (s == null) return "";
        String n = s.trim().toLowerCase();
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n.length(); i++) {
            char c = n.charAt(i);
            if (Character.isLetterOrDigit(c) || (c >= 0x4E00 && c <= 0x9FFF)) sb.append(c);
        }
        return sb.toString();
    }

    public static void register(String slug, String title, String chinese) {
        String cn = stripTag(chinese);
        if (cn == null || cn.isBlank() || !hasCjk(cn)) return;
        if (slug != null && !slug.isBlank()) CACHE.put(norm(slug), cn);
        if (title != null && !title.isBlank()) {
            if (CACHE.size() > 1200) CACHE.clear();
            if (!cn.equalsIgnoreCase(title.trim())) CACHE.put(norm(title), cn);
        }
    }

    public static String localChinese(String slug, String title) {
        String cn = null;
        if (slug != null) cn = CACHE.get(norm(slug));
        if (cn == null && title != null) {
            cn = CACHE.get(norm(title));
            if (cn == null) cn = BUILTIN.get(norm(title));
        }
        if (cn != null && title != null && cn.equalsIgnoreCase(title.trim())) return null;
        return cn;
    }

    public static String displayTitle(String slug, String title) {
        String t = title == null ? "" : title;
        String cn = localChinese(slug, t);
        if (cn == null || cn.isBlank() || cn.equalsIgnoreCase(t)) return t;
        return cn + "|" + t;
    }

    public static void enrichAsync(String slug, String title, Consumer<String> callback) {
        if (title == null || title.isBlank()) return;
        if (localChinese(slug, title) != null) return;
        String key = norm(title);
        if (key.isEmpty() || PENDING.size() >= 12 || !PENDING.add(key)) return;
        WORKER.submit(() -> {
            try {
                String cn = lookupChineseName(title);
                if (cn != null) {
                    register(slug, title, cn);
                    if (callback != null) callback.accept(stripTag(cn));
                }
            } catch (Exception ignored) {
            } finally {
                PENDING.remove(key);
            }
        });
    }

    private static String lookupChineseName(String title) throws Exception {
        String html = fetch(SITE + "/s?key=" + URLEncoder.encode(title.trim(), StandardCharsets.UTF_8));
        Matcher m = RESULT_LINK.matcher(html);
        int n = 0;
        while (m.find() && n++ < 20) {
            String text = cleanText(m.group(2));
            if (text.isBlank() || text.contains("www.mcmod.cn")) continue;
            String[] parts = splitTitle(text);
            if (parts[1].equalsIgnoreCase(parts[0])) continue;
            if (norm(parts[1]).equals(norm(title))) {
                String cn = stripTag(parts[0]);
                if (!cn.isBlank() && !cn.equalsIgnoreCase(title.trim()) && hasCjk(cn)) return cn;
            }
        }
        return null;
    }
}
