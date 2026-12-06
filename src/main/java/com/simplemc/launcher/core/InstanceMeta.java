package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * 单个实例的附加信息：显示名、收藏状态。
 *
 * <p>不改版本 JSON —— 那些文件可能是 PCL / HMCL 装的，
 * 动它们容易把别人的启动器搞坏。这些都记在启动器自己的配置里。</p>
 *
 * <p>存储格式（一行一条，用 {@code |} 分隔）：</p>
 * <pre>
 * instance_names  = &lt;目录&gt;|&lt;实例ID&gt;|&lt;显示名&gt;
 * instance_favs   = &lt;目录&gt;|&lt;实例ID&gt;
 * </pre>
 */
public final class InstanceMeta {

    private static final String KEY_NAMES = "instance_names";
    private static final String KEY_FAVS = "instance_favs";
    /** 实例级覆盖项（内存 / Java / 隔离 / 窗口标题），一行一条 */
    private static final String KEY_OPTS = "instance_opts";

    private InstanceMeta() {}

    // ---------------- 实例级覆盖设置 ----------------

    /**
     * 读某个实例的覆盖项。
     *
     * <p>只记录用户显式设置过的项，没设置就返回空 Map，
     * 启动时回落到全局设置。存法是
     * {@code 目录|实例ID|key=value;key=value}。</p>
     */
    public static java.util.Map<String, String> options(Config cfg,
                                                       java.nio.file.Path dir, String id) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        String k = key(dir, id);
        for (String[] row : rows(cfg.getString(KEY_OPTS))) {
            if (!(row[0] + "|" + row[1]).equals(k)) continue;
            if (row.length < 3 || row[2].isBlank()) continue;
            for (String pair : row[2].split(";")) {
                int eq = pair.indexOf('=');
                if (eq <= 0) continue;
                out.put(pair.substring(0, eq), pair.substring(eq + 1));
            }
        }
        return out;
    }

    /** 读单个覆盖项；没设置返回 null */
    public static String option(Config cfg, java.nio.file.Path dir, String id, String name) {
        return options(cfg, dir, id).get(name);
    }

    /** 写一个覆盖项；value 传 null 表示清除该项 */
    public static void setOption(Config cfg, java.nio.file.Path dir, String id,
                                 String name, String value) {
        java.util.Map<String, String> cur = options(cfg, dir, id);
        if (value == null) {
            cur.remove(name);
        } else {
            cur.put(name, value.replace(";", "；").replace("=", "＝").replace("\n", " "));
        }
        writeOptions(cfg, dir, id, cur);
    }

    private static void writeOptions(Config cfg, java.nio.file.Path dir, String id,
                                     java.util.Map<String, String> opts) {
        String k = key(dir, id);
        List<String[]> kept = new ArrayList<>();
        for (String[] row : rows(cfg.getString(KEY_OPTS))) {
            if (!(row[0] + "|" + row[1]).equals(k)) kept.add(row);
        }
        if (!opts.isEmpty()) {
            StringBuilder sb = new StringBuilder();
            for (var e : opts.entrySet()) {
                if (sb.length() > 0) sb.append(';');
                sb.append(e.getKey()).append('=').append(e.getValue());
            }
            kept.add(new String[]{dir.toAbsolutePath().normalize().toString(), id, sb.toString()});
        }
        cfg.set(KEY_OPTS, join(kept)).save();
    }

    /** 实例的唯一键：目录 + ID（同一个 ID 在不同 .minecraft 里算不同实例） */
    public static String key(java.nio.file.Path dir, String id) {
        return dir.toAbsolutePath().normalize() + "|" + id;
    }

    /** 自定义显示名；没设置过返回 null */
    public static String displayName(Config cfg, java.nio.file.Path dir, String id) {
        String k = key(dir, id);
        for (String[] row : rows(cfg.getString(KEY_NAMES))) {
            String key = row[0] + "|" + row[1];
            if (key.equals(k) && row.length >= 3 && !row[2].isBlank()) {
                return row[2];
            }
        }
        return null;
    }

    /** 设置自定义显示名；传空则清除 */
    public static void setDisplayName(Config cfg, java.nio.file.Path dir, String id,
                                     String name) {
        String k = key(dir, id);
        List<String[]> kept = new ArrayList<>();
        for (String[] row : rows(cfg.getString(KEY_NAMES))) {
            String key = row[0] + "|" + row[1];
            if (!key.equals(k)) kept.add(row);
        }
        if (name != null && !name.isBlank()) {
            // 名字里不能有分隔符
            String safe = name.replace("|", "｜").replace("\n", " ").trim();
            kept.add(new String[]{dir.toAbsolutePath().normalize().toString(), id, safe});
        }
        cfg.set(KEY_NAMES, join(kept)).save();
    }

    /** 是否收藏 */
    public static boolean isFavorite(Config cfg, java.nio.file.Path dir, String id) {
        String k = key(dir, id);
        for (String[] row : rows(cfg.getString(KEY_FAVS))) {
            if ((row[0] + "|" + row[1]).equals(k)) return true;
        }
        return false;
    }

    /** 切换收藏，返回切换后的状态 */
    public static boolean toggleFavorite(Config cfg, java.nio.file.Path dir, String id) {
        String k = key(dir, id);
        List<String[]> kept = new ArrayList<>();
        boolean nowFav = true;
        boolean found = false;
        for (String[] row : rows(cfg.getString(KEY_FAVS))) {
            if ((row[0] + "|" + row[1]).equals(k)) {
                found = true;
                continue;
            }
            kept.add(row);
        }
        if (found) {
            nowFav = false;
        } else {
            kept.add(new String[]{dir.toAbsolutePath().normalize().toString(), id});
        }
        cfg.set(KEY_FAVS, join(kept)).save();
        return nowFav;
    }

    // ---------------- 内部 ----------------

    private static List<String[]> rows(String raw) {
        List<String[]> out = new ArrayList<>();
        if (raw == null || raw.isBlank()) return out;
        for (String line : raw.split("\\R")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            String[] parts = s.split("\\|", -1);
            if (parts.length >= 2) out.add(parts);
        }
        return out;
    }

    private static String join(List<String[]> rows) {
        StringBuilder sb = new StringBuilder();
        for (String[] r : rows) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(String.join("|", r));
        }
        return sb.toString();
    }

    /** 便于外部读取实例目录 */
    public static Path dirOf(String stored) {
        try {
            return Path.of(stored);
        } catch (Exception e) {
            return null;
        }
    }
}
