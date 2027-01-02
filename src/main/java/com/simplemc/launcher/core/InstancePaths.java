package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;

import java.nio.file.Files;
import java.nio.file.Path;


public final class InstancePaths {

    
    public static final String MODS = "mods";
    public static final String RESOURCEPACKS = "resourcepacks";
    public static final String SHADERPACKS = "shaderpacks";
    public static final String DATAPACKS = "datapacks";
    public static final String CONFIG = "config";
    public static final String SAVES = "saves";

    private InstancePaths() {}

    
    public static Path versionDir(String versionId) {
        return Constants.MC_DIR.resolve("versions").resolve(versionId);
    }

    


    public static Path contentDir(String versionId, String sub) {
        if (versionId != null && !versionId.isBlank()) {
            Path vdir = versionDir(versionId);
            if (Files.isDirectory(vdir)) {
                return vdir.resolve(sub);
            }
        }
        return Constants.MC_DIR.resolve(sub);
    }

    


    public static Path ensureContentDir(String versionId, String sub) throws Exception {
        Path dir = contentDir(versionId, sub);
        Files.createDirectories(dir);
        return dir;
    }

    


    public static boolean isIsolated(String versionId) {
        if (versionId == null || versionId.isBlank()) return false;
        Path vdir = versionDir(versionId);
        if (!Files.isDirectory(vdir)) return false;
        for (String sub : new String[]{MODS, RESOURCEPACKS, SHADERPACKS}) {
            if (Files.isDirectory(vdir.resolve(sub))) return true;
        }
        return false;
    }

    


    public static String baseVersionOf(String versionId) {
        try {
            return new InstanceManager(Constants.MC_DIR).resolveBaseVersion(versionId);
        } catch (Exception e) {
            return versionId;
        }
    }

    


    public static String loaderOf(String versionId) {
        try {
            JsonNode j = new VersionManager(null).readVersionJson(versionId);
            String id = j.path("id").asText("").toLowerCase();
            String main = j.path("mainClass").asText("").toLowerCase();
            String all = id + " " + main;
            if (all.contains("quilt")) return "quilt";
            if (all.contains("fabric")) return "fabric";
            if (all.contains("neoforge")) return "neoforge";
            if (all.contains("forge")) return "forge";
        } catch (Exception e) {
            Log.warn("读取加载器失败 " + versionId + ": " + e.getMessage());
        }
        return "";
    }

    
    public static String subDisplayName(String sub) {
        return switch (sub) {
            case MODS -> "mods（模组）";
            case RESOURCEPACKS -> "resourcepacks（资源包）";
            case SHADERPACKS -> "shaderpacks（光影包）";
            case DATAPACKS -> "datapacks（数据包）";
            case SAVES -> "saves（世界存档）";
            default -> sub;
        };
    }
}
