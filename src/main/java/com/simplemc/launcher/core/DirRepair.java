package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;


public final class DirRepair {

    


    private static final String[][] REQUIRED = {
            {"versions",        "版本目录（缺失会导致所有已装版本不可见）"},
            {"libraries",       "依赖库（缺失会导致游戏无法启动）"},
            {"assets",          "游戏资源（缺失会导致黑屏、无音效）"},
            {"logs",            "日志目录"},
            {"mods",            "模组目录"},
            {"resourcepacks",   "资源包目录"},
            {"shaderpacks",     "光影包目录"},
            {"saves",           "世界存档目录"},
            {"screenshots",     "截图目录"},
            {"config",          "配置目录"},
    };

    private DirRepair() {}

    
    public record Result(boolean mcDirCreated, List<String> created, List<String> existed,
                         boolean recycleHint) {
        public boolean hasChanges() {
            return mcDirCreated || !created.isEmpty();
        }
    }

    


    public static Result checkAndRepair() {
        return checkAndRepair(Constants.MC_DIR);
    }

    


    public static Result checkAndRepair(Path mcDir) {
        List<String> created = new ArrayList<>();
        List<String> existed = new ArrayList<>();
        boolean mcDirCreated = false;
        boolean recycleHint = false;
        if (mcDir == null) mcDir = Constants.MC_DIR;

        try {
            
            boolean mcMissing = !Files.isDirectory(mcDir);
            if (mcMissing) {
                Files.createDirectories(mcDir);
                mcDirCreated = true;
                Log.warn("检测到 .minecraft 目录缺失，已重新创建: " + mcDir);
                recycleHint = true;
            }

            
            for (String[] item : REQUIRED) {
                String name = item[0];
                Path dir = mcDir.resolve(name);
                if (Files.isDirectory(dir)) {
                    existed.add(name);
                } else {
                    Files.createDirectories(dir);
                    created.add(name);
                    Log.warn("补全缺失目录: " + name + "（" + item[1] + "）");
                    
                    if ("versions".equals(name) || "libraries".equals(name)
                            || "assets".equals(name)) {
                        recycleHint = true;
                    }
                }
            }

            
            ensureLauncherProfiles(mcDir);

            if (!created.isEmpty() || mcDirCreated) {
                Log.info("目录自检完成[" + mcDir.getFileName() + "]：新建 "
                        + created.size() + " 个目录"
                        + (mcDirCreated ? "（含 .minecraft）" : ""));
            } else {
                Log.info("目录自检通过[" + mcDir.getFileName() + "]：所有必要目录均存在");
            }

            if (recycleHint) {
                Log.warn("提示：如果这些目录是被误删的，可打开Windows回收站还原，"
                        + "游戏数据通常能完整找回");
            }
        } catch (Exception e) {
            Log.error("目录自检失败: " + mcDir, e);
        }

        return new Result(mcDirCreated, created, existed, recycleHint);
    }

    
    public static boolean exists(String sub) {
        return Files.isDirectory(Constants.MC_DIR.resolve(sub));
    }

    private static void ensureLauncherProfiles(Path mcDir) {
        try {
            Path file = mcDir.resolve("launcher_profiles.json");
            if (Files.isRegularFile(file) && Files.size(file) > 10) {
                try {
                    com.simplemc.launcher.util.Http.MAPPER.readTree(
                            Files.readAllBytes(file));
                    return;
                } catch (Exception ignored) {
                    
                }
            }
            Files.writeString(file, "{\n"
                    + "  \"profiles\": {},\n"
                    + "  \"settings\": {\"enableSnapshots\": false,"
                    + " \"enableAdvanced\": true, \"showMenu\": false},\n"
                    + "  \"version\": 3\n}\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            Log.info("已补全 launcher_profiles.json");
        } catch (Exception e) {
            Log.warn("补全 launcher_profiles.json 失败: " + e.getMessage());
        }
    }
}
