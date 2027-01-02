package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;


public final class GameLauncher {

    
    public static final class LaunchOptions {
        public String versionId = "";
        public String javaPath = "";
        public String username = "";
        public String uuid = "";
        public String accessToken = "0";
        public int maxMemMb = 2048;
        public int minMemMb = 1024;
        public String jvmArgs = "";
        public String gameArgs = "";
        
        public String authlibJar = "";
        public String authlibServer = "";
        public String authlibPrefetched = "";
        
        public boolean thirdParty = false;
        public String windowTitle = "Minecraft";
        public boolean demo = false;
        


        public boolean isolate = true;
    }

    private final Path mcDir;
    private Process process;

    public GameLauncher(Path mcDir) {
        this.mcDir = mcDir;
    }

    
    public Process launch(LaunchOptions opt) throws Exception {
        
        
        
        
        DirRepair.checkAndRepair(mcDir);

        
        Path gameDir = opt.isolate ? prepareIsolatedGameDir(opt.versionId) : mcDir;

        
        ensureChineseLanguage(gameDir);

        
        JsonNode vjson = mergeVersionJson(opt.versionId);

        
        
        
        int need = JavaManager.requiredJavaFromJson(vjson);
        if (need > 0) {
            JavaManager.JavaInfo info = JavaManager.probe(opt.javaPath);
            if (info != null && info.major() > 0 && info.major() < need) {
                throw new IllegalStateException(
                        "该版本需要 Java " + need + "，当前选的是 Java " + info.major()
                        + "\n\n请到「设置 → Java」安装 Java " + need + "，或换一个更低的游戏版本。"
                        + "\n（" + opt.versionId + " 的版本文件声明了 javaVersion.majorVersion="
                        + need + "）");
            }
        }

        
        String classpath = buildClasspath(vjson, opt.versionId);

        
        Path nativesDir = mcDir.resolve("versions").resolve(opt.versionId).resolve("natives");
        Files.createDirectories(nativesDir);

        
        
        String assetsDir = mcDir.resolve("assets").toAbsolutePath().toString();
        String assetIndex = vjson.path("assetIndex").path("id").asText("legacy");
        String libDir = mcDir.resolve("libraries").toAbsolutePath().toString();
        String versionType = vjson.path("type").asText("release");

        Map<String, String> vars = new java.util.LinkedHashMap<>();
        vars.put("auth_player_name", opt.username);
        vars.put("version_name", opt.versionId);
        vars.put("game_directory", gameDir.toAbsolutePath().toString());
        vars.put("assets_root", assetsDir);
        vars.put("game_assets", assetsDir);
        vars.put("assets_index_name", assetIndex);
        vars.put("auth_uuid", opt.uuid);
        vars.put("auth_access_token", opt.accessToken);
        vars.put("auth_session", opt.accessToken);
        vars.put("user_type", opt.thirdParty ? "mojang" : "msa");
        vars.put("version_type", versionType);
        vars.put("user_properties", "{}");
        vars.put("library_directory", libDir);
        vars.put("classpath_separator", File.pathSeparator);
        vars.put("classpath", classpath);
        vars.put("launcher_name", "SimpleMCL");
        vars.put("launcher_version", Constants.VERSION);
        vars.put("natives_directory", nativesDir.toAbsolutePath().toString());
        vars.put("resolution_width", "854");
        vars.put("resolution_height", "480");
        vars.put("clientid", "");
        vars.put("auth_xuid", "");

        
        List<String> cmd = new ArrayList<>();
        cmd.add(opt.javaPath);

        
        cmd.add("-Xmx" + opt.maxMemMb + "m");
        cmd.add("-Xms" + opt.minMemMb + "m");

        
        String vanillaJarName = vanillaJarName(opt.versionId);

        
        String osKey = currentOsName();
        JsonNode argsNode = vjson.path("arguments");
        if (argsNode.has("jvm")) {
            for (JsonNode a : argsNode.get("jvm")) {
                String s = resolveArg(a, vars);
                if (s == null || s.isBlank()) continue;
                
                if (s.startsWith("-Xmx") || s.startsWith("-Xms")) continue;
                
                if (s.equals("-cp") || s.equals("-classpath") || s.startsWith("-cp ")) {
                    continue;
                }
                
                
                
                
                
                if (s.startsWith("-DignoreList=")) {
                    String list = s.substring("-DignoreList=".length());
                    if (vanillaJarName != null
                            && !list.contains(vanillaJarName)) {
                        list = list + "," + vanillaJarName;
                    }
                    s = "-DignoreList=" + list;
                }
                
                
                
                String trimmed = s.trim();
                if (trimmed.startsWith("-D") && trimmed.contains("= ")) {
                    trimmed = trimmed.replace("= ", "=").replace(" =", "=");
                }

                
                
                
                
                if (trimmed.startsWith("-D")) {
                    if (!trimmed.isBlank()) cmd.add(trimmed);
                    continue;
                }

                for (String part : splitArgs(trimmed)) {
                    if (part.isBlank()) continue;
                    if (part.equals("-cp") || part.equals("-classpath")) continue;
                    
                    if (part.equals(classpath) || part.contains("${classpath}")) continue;
                    cmd.add(part);
                }
            }
        } else {
            
            cmd.add("-Djava.library.path=" + vars.get("natives_directory"));
        }

        
        cmd.add("-cp");
        cmd.add(classpath);

        
        if (opt.jvmArgs != null && !opt.jvmArgs.isBlank()) {
            for (String s : splitArgs(opt.jvmArgs)) {
                if (s.startsWith("-Xmx") || s.startsWith("-Xms")) continue;
                cmd.add(s);
            }
        }

        
        if (opt.authlibJar != null && !opt.authlibJar.isBlank()
                && opt.authlibServer != null && !opt.authlibServer.isBlank()) {
            cmd.add("-javaagent:" + opt.authlibJar + "=" + opt.authlibServer);
            String prefetched = opt.authlibPrefetched;
            if (prefetched != null && !prefetched.isBlank()) {
                cmd.add("-Dauthlibinjector.yggdrasil.prefetched=" + prefetched);
            }
            
            cmd.add("-Dauthlibinjector.mojang.disable=true");
        }

        
        String mainClass = vjson.path("mainClass").asText("");
        if (mainClass.isBlank()) {
            throw new IllegalStateException("版本 " + opt.versionId + " 缺少 mainClass");
        }
        cmd.add(mainClass);

        
        if (argsNode.has("game")) {
            for (JsonNode a : argsNode.get("game")) {
                String s = resolveArg(a, vars);
                if (s != null) cmd.add(s);
            }
        } else {
            
            cmd.add("--username"); cmd.add(opt.username);
            cmd.add("--version"); cmd.add(opt.versionId);
            cmd.add("--gameDir"); cmd.add(vars.get("game_directory"));
            cmd.add("--assetsDir"); cmd.add(assetsDir);
            cmd.add("--assetIndex"); cmd.add(assetIndex);
            cmd.add("--uuid"); cmd.add(opt.uuid);
            cmd.add("--accessToken"); cmd.add(opt.accessToken);
            cmd.add("--userType"); cmd.add(opt.thirdParty ? "mojang" : "msa");
            cmd.add("--versionType"); cmd.add(versionType);
        }

        
        if (opt.gameArgs != null && !opt.gameArgs.isBlank()) {
            cmd.addAll(splitArgs(opt.gameArgs));
        }

        
        if (opt.windowTitle != null && !opt.windowTitle.isBlank()) {
            int idx = cmd.indexOf("--title");
            if (idx >= 0 && idx + 1 < cmd.size()) {
                cmd.set(idx + 1, opt.windowTitle);
            }
        }

        
        VanillaInstaller.extractNatives(vjson, nativesDir);

        
        Log.info("启动命令: " + String.join(" ", cmd));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(gameDir.toFile());
        pb.redirectErrorStream(true);
        
        Path logFile = mcDir.resolve("logs").resolve("launcher-latest.log");
        Files.createDirectories(logFile.getParent());
        Files.deleteIfExists(logFile);

        process = pb.start();

        
        
        
        final int pid = (int) process.pid();
        Thread pump = new Thread(() -> {
            try (var reader = new java.io.BufferedReader(
                    new java.io.InputStreamReader(process.getInputStream(),
                            java.nio.charset.StandardCharsets.UTF_8));
                 var out = Files.newOutputStream(logFile,
                         java.nio.file.StandardOpenOption.CREATE,
                         java.nio.file.StandardOpenOption.APPEND)) {
                String line;
                while ((line = reader.readLine()) != null) {
                    out.write((line + System.lineSeparator())
                            .getBytes(java.nio.charset.StandardCharsets.UTF_8));
                    
                    Log.game(line);
                }
            } catch (Exception e) {
                Log.warn("读取游戏输出失败: " + e.getMessage());
            }
        }, "game-log-" + pid);
        pump.setDaemon(true);
        pump.start();

        Log.info("游戏已启动, PID=" + pid);
        return process;
    }

    


    private void ensureChineseLanguage(Path gameDir) {
        try {
            Path options = gameDir.resolve("options.txt");
            String langLine = "lang:zh_cn";
            if (!Files.isRegularFile(options)) {
                
                Files.writeString(options,
                        "version:3465" + System.lineSeparator()
                        + langLine + System.lineSeparator(),
                        java.nio.charset.StandardCharsets.UTF_8);
                Log.info("已创建 options.txt 并设置语言为简体中文");
                return;
            }
            
            java.util.List<String> lines = new java.util.ArrayList<>(
                    Files.readAllLines(options, java.nio.charset.StandardCharsets.UTF_8));
            int langIdx = -1;
            String currentLang = null;
            for (int i = 0; i < lines.size(); i++) {
                String ln = lines.get(i);
                if (ln.startsWith("lang:")) {
                    langIdx = i;
                    currentLang = ln.substring(5).trim();
                    break;
                }
            }
            if (langLine.equals("lang:" + currentLang)) {
                return;   
            }
            if (langIdx >= 0) {
                lines.set(langIdx, langLine);
            } else {
                lines.add(langLine);
            }
            Files.writeString(options, String.join(System.lineSeparator(), lines)
                            + System.lineSeparator(),
                    java.nio.charset.StandardCharsets.UTF_8);
            Log.info("游戏语言已设为简体中文（原: "
                    + (currentLang == null ? "未设置" : currentLang) + "）");
        } catch (Exception e) {
            Log.warn("设置游戏语言失败: " + e.getMessage());
        }
    }

    
    public JsonNode mergeVersionJson(String versionId) throws Exception {
        VersionManager vm = new VersionManager(null, mcDir);
        JsonNode child = vm.readVersionJson(versionId);
        return mergeRecursive(child, 0);
    }

    


    private JsonNode selfContainedVersion(JsonNode version) {
        try {
            String id = version.path("id").asText("");
            if (id.isBlank()) return null;

            
            if (version.path("mainClass").asText("").isBlank()) return null;

            
            Path jar = mcDir.resolve("versions").resolve(id).resolve(id + ".jar");
            if (!Files.isRegularFile(jar)) return null;

            
            JsonNode libs = version.path("libraries");
            if (!libs.isArray() || libs.isEmpty()) return null;

            if (version instanceof com.fasterxml.jackson.databind.node.ObjectNode obj) {
                var copy = obj.deepCopy();
                copy.remove("inheritsFrom");
                return copy;
            }
            return version;
        } catch (Exception e) {
            return null;
        }
    }

    private JsonNode mergeRecursive(JsonNode child, int depth) throws Exception {
        if (depth > 5) return child;
        String parentId = child.path("inheritsFrom").asText("");
        if (parentId.isBlank()) {
            return child;
        }
        VersionManager vm = new VersionManager(null, mcDir);
        JsonNode parent;
        try {
            parent = vm.readVersionJson(parentId);
        } catch (Exception e) {
            
            
            
            parent = null;
            if (!mcDir.equals(Constants.MC_DIR)) {
                try {
                    JsonNode borrowed = new VersionManager(null, Constants.MC_DIR)
                            .readVersionJson(parentId);
                    if (borrowed != null) {
                        parent = borrowed;
                        Log.info("基础版本 " + parentId + " 不在 " + mcDir
                                + "，改用主目录里的: " + Constants.MC_DIR);
                    }
                } catch (Exception ignored) {
                }
            }
            if (parent == null) {
                
                
                
                
                JsonNode selfContained = selfContainedVersion(child);
                if (selfContained != null) {
                    Log.info("版本 " + child.path("id").asText("?")
                            + " 找不到基础版本 " + parentId
                            + "，但目录里自带了客户端 jar，按自带内容启动");
                    return selfContained;
                }
                
                throw new IllegalStateException(
                        "版本 " + child.path("id").asText("?") + " 需要基础版本 " + parentId
                        + "，但目录 " + mcDir + " 里没有它。\n\n"
                        + "缺少文件：" + mcDir.resolve("versions").resolve(parentId)
                            .resolve(parentId + ".json") + "\n\n"
                        + "请先用「下载」页安装 " + parentId
                        + "，或确认这个文件夹是完整的 .minecraft。", e);
            }
        }
        JsonNode resolvedParent = mergeRecursive(parent, depth + 1);

        com.fasterxml.jackson.databind.node.ObjectNode merged =
                ((com.fasterxml.jackson.databind.node.ObjectNode) resolvedParent).deepCopy();

        
        var fields = child.fields();
        while (fields.hasNext()) {
            var e = fields.next();
            String key = e.getKey();
            if ("inheritsFrom".equals(key)) {
                
                continue;
            }
            if ("libraries".equals(key) && e.getValue().isArray()) {
                
                var arr = merged.withArray("libraries");
                for (JsonNode lib : e.getValue()) arr.add(lib);
            } else if ("arguments".equals(key)) {
                
                ObjectNode margs = merged.with("arguments");
                ObjectNode cargs = (ObjectNode) e.getValue();
                var it2 = cargs.fields();
                while (it2.hasNext()) {
                    var ae = it2.next();
                    if (ae.getValue().isArray() && margs.has(ae.getKey())
                            && margs.get(ae.getKey()).isArray()) {
                        var arr = (ArrayNode) margs.get(ae.getKey());
                        for (JsonNode a : ae.getValue()) arr.add(a);
                    } else {
                        margs.set(ae.getKey(), ae.getValue());
                    }
                }
            } else {
                merged.set(key, e.getValue());
            }
        }
        return merged;
    }

    
    public String buildClasspath(JsonNode vjson, String versionId) {
        
        
        
        
        
        
        
        
        
        
        Map<String, String> byCoord = new java.util.LinkedHashMap<>();
        JsonNode libs = vjson.path("libraries");
        if (libs.isArray()) {
            for (JsonNode lib : libs) {
                if (!libAllowed(lib)) continue;

                Path found = null;
                
                JsonNode artifact = lib.path("downloads").path("artifact");
                if (!artifact.isMissingNode()) {
                    String path = artifact.path("path").asText("");
                    if (!path.isBlank()) {
                        Path p = mcDir.resolve("libraries").resolve(path);
                        if (Files.isRegularFile(p)) found = p;
                    }
                }
                
                if (found == null) {
                    String name = lib.path("name").asText("");
                    if (!name.isBlank()) {
                        Path p = mavenToPath(name);
                        if (p != null && Files.isRegularFile(p)) {
                            found = p;
                        } else if (p != null) {
                            Log.warn("缺少库文件: " + name + " -> " + p);
                        }
                    }
                }
                if (found == null) continue;

                String coord = libraryCoord(lib);
                String abs = found.toAbsolutePath().toString();
                String old = byCoord.put(coord, abs);
                if (old != null && !old.equals(abs)) {
                    Log.info("库去重: " + coord + "  保留 " + found.getFileName()
                            + "（忽略 " + Path.of(old).getFileName() + "）");
                }
            }
        }
        Set<String> entries = new LinkedHashSet<>(byCoord.values());

        
        
        
        Path clientJar = findClientJar(versionId);
        if (clientJar != null) {
            entries.add(clientJar.toAbsolutePath().toString());
        } else {
            
            
            Log.info("该版本没有独立的客户端 jar（加载器版本通常不需要）");
        }
        return String.join(File.pathSeparator, entries);
    }

    


    private static String libraryCoord(JsonNode lib) {
        String name = lib.path("name").asText("");
        if (!name.isBlank()) {
            String[] parts = name.split(":");
            if (parts.length >= 2) {
                String classifier = parts.length >= 4 ? parts[3] : "";
                return parts[0] + ":" + parts[1]
                        + (classifier.isBlank() ? "" : ":" + classifier);
            }
            return name;
        }
        
        
        String path = lib.path("downloads").path("artifact").path("path").asText("");
        String[] seg = path.split("/");
        if (seg.length >= 3) {
            
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seg.length - 2; i++) {
                if (i > 0) sb.append('/');
                sb.append(seg[i]);
            }
            
            return sb.toString();
        }
        return path;
    }

    


    private Path prepareIsolatedGameDir(String versionId) {
        Path versionDir = mcDir.resolve("versions").resolve(versionId);
        Path gameDir = versionDir.resolve("game");
        try {
            
            
            
            
            
            
            
            String versionContent = findExistingContent(versionDir);
            String gameContent = Files.isDirectory(gameDir)
                    ? findExistingContent(gameDir) : null;

            if (versionContent != null && gameContent == null) {
                
                
                Log.info("版本 " + versionId + " 自带隔离目录（发现 " + versionContent
                        + "），游戏目录 = " + versionDir);
                for (String sub : CONTENT_SUBS) {
                    Files.createDirectories(versionDir.resolve(sub));
                }
                
                if (Files.isDirectory(gameDir)) {
                    try {
                        deleteEmptyTree(gameDir);
                        Log.info("已清理空的隔离目录: " + gameDir);
                    } catch (Exception ignored) {
                    }
                }
                return versionDir;
            }

            if (gameContent != null) {
                
                for (String sub : CONTENT_SUBS) {
                    Files.createDirectories(gameDir.resolve(sub));
                }
                Log.info("使用隔离目录 " + gameDir + "（发现 " + gameContent + "）");
                return gameDir;
            }

            
            Files.createDirectories(gameDir);
            for (String sub : CONTENT_SUBS) {
                Files.createDirectories(gameDir.resolve(sub));
            }
            long copied = copySharedContent(gameDir);
            Log.info("首次为该版本建立隔离目录 " + gameDir
                    + (copied > 0 ? "（从共享目录复制 " + copied + " 项）" : "（共享目录没有可复制的内容）"));
        } catch (Exception e) {
            Log.warn("准备隔离目录失败，退回共享目录: " + e.getMessage());
            return mcDir;
        }
        return gameDir;
    }

    
    private static void deleteEmptyTree(Path dir) throws Exception {
        try (var s = Files.walk(dir)) {
            boolean hasFile = s.anyMatch(Files::isRegularFile);
            if (hasFile) return;
        }
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        }
    }

    
    private static final String[] CONTENT_SUBS = {
            "saves", "mods", "resourcepacks", "shaderpacks",
            "logs", "screenshots", "config"
    };

    


    private static String findExistingContent(Path versionDir) {
        for (String sub : new String[]{"mods", "config", "saves",
                "resourcepacks", "shaderpacks", "options.txt"}) {
            Path p = versionDir.resolve(sub);
            if (Files.isDirectory(p)) {
                
                try (var s = Files.list(p)) {
                    if (s.findAny().isPresent()) return sub;
                } catch (Exception ignored) {
                }
            } else if (Files.isRegularFile(p)) {
                return sub;
            }
        }
        return null;
    }

    


    private long copySharedContent(Path gameDir) {
        long count = 0;

        
        for (String sub : new String[]{"saves", "mods", "resourcepacks",
                "shaderpacks", "config"}) {
            Path src = mcDir.resolve(sub);
            Path dst = gameDir.resolve(sub);
            if (!Files.isDirectory(src)) continue;
            try (var s = Files.list(src)) {
                for (Path item : s.toList()) {
                    Path target = dst.resolve(item.getFileName());
                    if (Files.exists(target)) continue;
                    try {
                        copyTree(item, target);
                        count++;
                    } catch (Exception e) {
                        Log.warn("复制 " + item.getFileName() + " 失败: " + e.getMessage());
                    }
                }
            } catch (Exception e) {
                Log.warn("读取共享 " + sub + " 失败: " + e.getMessage());
            }
        }

        
        try {
            Path opts = mcDir.resolve("options.txt");
            Path dstOpts = gameDir.resolve("options.txt");
            if (Files.isRegularFile(opts) && !Files.exists(dstOpts)) {
                Files.copy(opts, dstOpts);
                count++;
            }
        } catch (Exception ignored) {
        }

        return count;
    }

    
    private static void copyTree(Path src, Path dst) throws Exception {
        if (Files.isRegularFile(src)) {
            Files.createDirectories(dst.getParent());
            Files.copy(src, dst, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return;
        }
        try (var s = Files.walk(src)) {
            for (Path p : s.toList()) {
                Path target = dst.resolve(src.relativize(p).toString());
                if (Files.isDirectory(p)) {
                    Files.createDirectories(target);
                } else {
                    Files.createDirectories(target.getParent());
                    Files.copy(p, target,
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            }
        }
    }

    


    private String vanillaJarName(String versionId) {
        String current = versionId;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        while (current != null && !current.isBlank() && seen.add(current)) {
            Path jar = mcDir.resolve("versions").resolve(current)
                    .resolve(current + ".jar");
            if (Files.isRegularFile(jar)) {
                return current + ".jar";
            }
            Path json = mcDir.resolve("versions").resolve(current)
                    .resolve(current + ".json");
            if (!Files.isRegularFile(json)) break;
            try {
                JsonNode node = com.simplemc.launcher.util.Http.MAPPER
                        .readTree(Files.readAllBytes(json));
                current = node.path("inheritsFrom").asText("");
            } catch (Exception e) {
                break;
            }
        }
        return null;
    }

    


    private Path findClientJar(String versionId) {
        String current = versionId;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        while (current != null && !current.isBlank() && seen.add(current)) {
            Path jar = mcDir.resolve("versions").resolve(current)
                    .resolve(current + ".jar");
            if (Files.isRegularFile(jar)) return jar;

            
            Path json = mcDir.resolve("versions").resolve(current)
                    .resolve(current + ".json");
            if (!Files.isRegularFile(json)) return null;
            try {
                JsonNode node = com.simplemc.launcher.util.Http.MAPPER.readTree(
                        Files.readAllBytes(json));
                current = node.path("inheritsFrom").asText("");
            } catch (Exception e) {
                return null;
            }
        }
        return null;
    }

    
    private Path mavenToPath(String coord) {
        try {
            String[] parts = coord.split(":");
            if (parts.length < 3) return null;
            String group = parts[0];
            String artifact = parts[1];
            String version = parts[2];
            String classifier = parts.length > 3 ? parts[3] : "";
            String fileName = artifact + "-" + version
                    + (classifier.isBlank() ? "" : "-" + classifier) + ".jar";
            Path p = mcDir.resolve("libraries");
            for (String g : group.split("\\.")) {
                p = p.resolve(g);
            }
            return p.resolve(artifact).resolve(version).resolve(fileName);
        } catch (Exception e) {
            return null;
        }
    }

    
    private boolean libAllowed(JsonNode lib) {
        JsonNode rules = lib.path("rules");
        if (!rules.isArray() || rules.isEmpty()) return true;
        boolean allowed = false;
        for (JsonNode rule : rules) {
            String action = rule.path("action").asText();
            JsonNode os = rule.path("os");
            boolean matches = true;
            if (!os.isMissingNode()) {
                String name = os.path("name").asText("");
                if (!name.isBlank() && !name.equals(currentOsName())) matches = false;
            }
            JsonNode features = rule.path("features");
            if (!features.isMissingNode() && features.size() > 0) {
                matches = false;
            }
            if (matches) allowed = "allow".equals(action);
        }
        return allowed;
    }

    
    private String resolveArg(JsonNode node, Map<String, String> vars) {
        if (node.isTextual()) {
            return substitute(node.asText(), vars);
        }
        if (node.isObject()) {
            JsonNode rules = node.path("rules");
            if (rules.isArray() && !rulesAllows(rules)) {
                return null;
            }
            JsonNode value = node.path("value");
            if (value.isTextual()) {
                return substitute(value.asText(), vars);
            }
            if (value.isArray()) {
                StringBuilder sb = new StringBuilder();
                for (JsonNode v : value) {
                    String s = substitute(v.asText(), vars);
                    if (!s.isBlank()) {
                        if (sb.length() > 0) sb.append(' ');
                        sb.append(s);
                    }
                }
                return sb.toString();
            }
        }
        return null;
    }

    private boolean rulesAllows(JsonNode rules) {
        boolean allowed = false;
        for (JsonNode rule : rules) {
            String action = rule.path("action").asText();
            JsonNode os = rule.path("os");
            boolean matches = true;
            if (!os.isMissingNode()) {
                String name = os.path("name").asText("");
                if (!name.isBlank() && !name.equals(currentOsName())) matches = false;
            }
            
            JsonNode features = rule.path("features");
            if (!features.isMissingNode() && features.size() > 0) {
                matches = false;
            }
            if (matches) allowed = "allow".equals(action);
        }
        return allowed;
    }

    private static String substitute(String s, Map<String, String> vars) {
        String out = s;
        for (var e : vars.entrySet()) {
            out = out.replace("${" + e.getKey() + "}", e.getValue());
        }
        return out;
    }

    static List<String> splitArgs(String raw) {
        List<String> out = new ArrayList<>();
        if (raw == null) return out;
        StringBuilder cur = new StringBuilder();
        boolean inQuote = false;
        for (char c : raw.toCharArray()) {
            if (c == '"') {
                inQuote = !inQuote;
            } else if (Character.isWhitespace(c) && !inQuote) {
                if (cur.length() > 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                }
            } else {
                cur.append(c);
            }
        }
        if (cur.length() > 0) out.add(cur.toString());
        return out;
    }

    private static String currentOsName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        if (os.contains("win")) return "windows";
        if (os.contains("mac")) return "osx";
        return "linux";
    }

    public boolean isRunning() {
        return process != null && process.isAlive();
    }

    public void stop() {
        if (process != null && process.isAlive()) {
            process.destroy();
            try {
                if (!process.waitFor(5, java.util.concurrent.TimeUnit.SECONDS)) {
                    process.destroyForcibly();
                }
            } catch (Exception ignored) {
            }
        }
    }

    public Process process() {
        return process;
    }
}
