package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;


public final class InstanceMeta {

    private static final String KEY_NAMES = "instance_names";
    private static final String KEY_FAVS = "instance_favs";
    
    private static final String KEY_OPTS = "instance_opts";

    private InstanceMeta() {}

    

    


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

    
    public static String option(Config cfg, java.nio.file.Path dir, String id, String name) {
        return options(cfg, dir, id).get(name);
    }

    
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

    
    public static String key(java.nio.file.Path dir, String id) {
        return dir.toAbsolutePath().normalize() + "|" + id;
    }

    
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

    
    public static void setDisplayName(Config cfg, java.nio.file.Path dir, String id,
                                     String name) {
        String k = key(dir, id);
        List<String[]> kept = new ArrayList<>();
        for (String[] row : rows(cfg.getString(KEY_NAMES))) {
            String key = row[0] + "|" + row[1];
            if (!key.equals(k)) kept.add(row);
        }
        if (name != null && !name.isBlank()) {
            
            String safe = name.replace("|", "｜").replace("\n", " ").trim();
            kept.add(new String[]{dir.toAbsolutePath().normalize().toString(), id, safe});
        }
        cfg.set(KEY_NAMES, join(kept)).save();
    }

    
    public static boolean isFavorite(Config cfg, java.nio.file.Path dir, String id) {
        String k = key(dir, id);
        for (String[] row : rows(cfg.getString(KEY_FAVS))) {
            if ((row[0] + "|" + row[1]).equals(k)) return true;
        }
        return false;
    }

    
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

    
    public static Path dirOf(String stored) {
        try {
            return Path.of(stored);
        } catch (Exception e) {
            return null;
        }
    }
}
