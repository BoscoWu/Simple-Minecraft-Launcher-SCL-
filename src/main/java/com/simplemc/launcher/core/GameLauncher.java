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

/**
 * 游戏启动器：构造 JVM 参数、classpath、main class 并启动游戏进程。
 */
public final class GameLauncher {

    /** 启动配置 */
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
        /** 第三方（外置）登录：authlib-injector 路径、验证服务器地址、预取元数据 */
        public String authlibJar = "";
        public String authlibServer = "";
        public String authlibPrefetched = "";
        /** 第三方账号的 userType 用 mojang */
        public boolean thirdParty = false;
        public String windowTitle = "Minecraft";
        public boolean demo = false;
        /**
         * 版本隔离：为 true 时游戏目录用 {@code versions/<id>/game}，
         * 各版本的存档 / 模组 / 设置互不干扰。
         */
        public boolean isolate = true;
    }

    private final Path mcDir;
    private Process process;

    public GameLauncher(Path mcDir) {
        this.mcDir = mcDir;
    }

    /** 启动游戏，返回进程 */
    public Process launch(LaunchOptions opt) throws Exception {
        // 0. 先给这个 .minecraft 补全必要目录。
        //    主目录在启动器启动时查过一次，但通过「添加已有文件夹」进来的
        //    别的 .minecraft 没人管，缺 mods/resourcepacks 会让模组和资源包
        //    加载不出来，所以每次启动都顺手校一遍（已存在就什么也不做）。
        DirRepair.checkAndRepair(mcDir);

        // 0.1 定下游戏目录（版本隔离），后面 options.txt 也写这里
        Path gameDir = opt.isolate ? prepareIsolatedGameDir(opt.versionId) : mcDir;

        // 0.5 确保游戏语言默认是简体中文
        ensureChineseLanguage(gameDir);

        // 1. 合并继承链，得到最终版本 JSON
        JsonNode vjson = mergeVersionJson(opt.versionId);

        // 1.5 校验 Java 版本：版本 JSON 里声明了 majorVersion 时，
        //     所选 Java 偏低会直接报 UnsupportedClassVersionError，
        //     这里提前拦住并给出可读的提示。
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

        // 2. 构造 classpath
        String classpath = buildClasspath(vjson, opt.versionId);

        // 3. natives 目录
        Path nativesDir = mcDir.resolve("versions").resolve(opt.versionId).resolve("natives");
        Files.createDirectories(nativesDir);

        // 4. 变量替换表（gameDir 已在步骤 0 决定：
        //    开启隔离时是 versions/<id>/game，各版本存档/模组/设置互不干扰）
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

        // 5. 拼 JVM 参数
        List<String> cmd = new ArrayList<>();
        cmd.add(opt.javaPath);

        // 内存
        cmd.add("-Xmx" + opt.maxMemMb + "m");
        cmd.add("-Xms" + opt.minMemMb + "m");

        // 原版 jar 的名字（NeoForge/Forge 的 -DignoreList 需要它）
        String vanillaJarName = vanillaJarName(opt.versionId);

        // 官方自带 JVM 参数
        String osKey = currentOsName();
        JsonNode argsNode = vjson.path("arguments");
        if (argsNode.has("jvm")) {
            for (JsonNode a : argsNode.get("jvm")) {
                String s = resolveArg(a, vars);
                if (s == null || s.isBlank()) continue;
                // 跳过官方内存参数，用我们自己的
                if (s.startsWith("-Xmx") || s.startsWith("-Xms")) continue;
                // 官方会给 -cp ${classpath}，我们统一自己拼
                if (s.equals("-cp") || s.equals("-classpath") || s.startsWith("-cp ")) {
                    continue;
                }
                // -DignoreList：NeoForge 写的是 ${version_name}.jar，
                // 但我们把 version_name 设成了实例 ID，结果变成排除
                // neoforge-21.1.268.jar —— 而真正该排除的是原版
                // 1.21.1.jar（它已经在 classpath 里，又被当成模块加载，
                // 导致 "Module minecraft contains package net.minecraft.server"）。
                if (s.startsWith("-DignoreList=")) {
                    String list = s.substring("-DignoreList=".length());
                    if (vanillaJarName != null
                            && !list.contains(vanillaJarName)) {
                        list = list + "," + vanillaJarName;
                    }
                    s = "-DignoreList=" + list;
                }
                // 有的参数值里带空格（如 Fabric 的 "-DFabricMcEmu= net.minecraft..."），
                // 但 -Dname= value 这种形式必须拼成 -Dname=value，否则 JVM 会把
                // 空格后的内容当成下一个参数（甚至主类），导致 ClassNotFound。
                String trimmed = s.trim();
                if (trimmed.startsWith("-D") && trimmed.contains("= ")) {
                    trimmed = trimmed.replace("= ", "=").replace(" =", "=");
                }

                // -D 系统属性整串当参数，绝对不能按空格拆！
                // 典型例子：1.16 的愚人节版本 20w14infinite 在版本 JSON 里写的是
                //   "-Dos.name=Windows 10"
                // 拆开会把 "10" 当成主类，报「找不到或无法加载主类 10」。
                if (trimmed.startsWith("-D")) {
                    if (!trimmed.isBlank()) cmd.add(trimmed);
                    continue;
                }

                for (String part : splitArgs(trimmed)) {
                    if (part.isBlank()) continue;
                    if (part.equals("-cp") || part.equals("-classpath")) continue;
                    // 官方模板里的裸 ${classpath}（classpath 已由我们自己添加）
                    if (part.equals(classpath) || part.contains("${classpath}")) continue;
                    cmd.add(part);
                }
            }
        } else {
            // 老版本：没有 arguments，用固定参数
            cmd.add("-Djava.library.path=" + vars.get("natives_directory"));
        }

        // 统一由这里加 classpath
        cmd.add("-cp");
        cmd.add(classpath);

        // 自定义 JVM 参数
        if (opt.jvmArgs != null && !opt.jvmArgs.isBlank()) {
            for (String s : splitArgs(opt.jvmArgs)) {
                if (s.startsWith("-Xmx") || s.startsWith("-Xms")) continue;
                cmd.add(s);
            }
        }

        // 第三方（外置）登录：注入 authlib-injector
        if (opt.authlibJar != null && !opt.authlibJar.isBlank()
                && opt.authlibServer != null && !opt.authlibServer.isBlank()) {
            cmd.add("-javaagent:" + opt.authlibJar + "=" + opt.authlibServer);
            String prefetched = opt.authlibPrefetched;
            if (prefetched != null && !prefetched.isBlank()) {
                cmd.add("-Dauthlibinjector.yggdrasil.prefetched=" + prefetched);
            }
            // 不要用官方验证服务器，否则外置登录会被踢掉
            cmd.add("-Dauthlibinjector.mojang.disable=true");
        }

        // 6. main class
        String mainClass = vjson.path("mainClass").asText("");
        if (mainClass.isBlank()) {
            throw new IllegalStateException("版本 " + opt.versionId + " 缺少 mainClass");
        }
        cmd.add(mainClass);

        // 7. 游戏参数
        if (argsNode.has("game")) {
            for (JsonNode a : argsNode.get("game")) {
                String s = resolveArg(a, vars);
                if (s != null) cmd.add(s);
            }
        } else {
            // 老版本固定参数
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

        // 自定义游戏参数
        if (opt.gameArgs != null && !opt.gameArgs.isBlank()) {
            cmd.addAll(splitArgs(opt.gameArgs));
        }

        // 窗口标题
        if (opt.windowTitle != null && !opt.windowTitle.isBlank()) {
            int idx = cmd.indexOf("--title");
            if (idx >= 0 && idx + 1 < cmd.size()) {
                cmd.set(idx + 1, opt.windowTitle);
            }
        }

        // 8. 解压 natives（老版本需要）
        VanillaInstaller.extractNatives(vjson, nativesDir);

        // 9. 启动
        Log.info("启动命令: " + String.join(" ", cmd));
        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(gameDir.toFile());
        pb.redirectErrorStream(true);
        // 记录日志到文件（每次启动覆盖），同时供界面读取
        Path logFile = mcDir.resolve("logs").resolve("launcher-latest.log");
        Files.createDirectories(logFile.getParent());
        Files.deleteIfExists(logFile);

        process = pb.start();

        // 把游戏进程的 stdout/stderr 同时写到：
        //   1) logs/launcher-latest.log（单独的游戏输出）
        //   2) 主日志 launcher.log（带 [GAME] 前缀，方便一处看全）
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
                    // 关键输出转进主日志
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

    /**
     * 确保游戏语言为简体中文。
     *
     * <p>Minecraft 首次启动时 options.txt 里的 lang 默认是 en_us，
     * 这里在启动前写入 zh_cn，让游戏界面默认就是中文。</p>
     *
     * <p>已存在 options.txt 时只补写 lang 字段，不改动用户其他设置。</p>
     */
    private void ensureChineseLanguage(Path gameDir) {
        try {
            Path options = gameDir.resolve("options.txt");
            String langLine = "lang:zh_cn";
            if (!Files.isRegularFile(options)) {
                // 新配置文件：写入必要的默认项
                Files.writeString(options,
                        "version:3465" + System.lineSeparator()
                        + langLine + System.lineSeparator(),
                        java.nio.charset.StandardCharsets.UTF_8);
                Log.info("已创建 options.txt 并设置语言为简体中文");
                return;
            }
            // 已有文件：检查 lang 行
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
                return;   // 已是中文，不动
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

    /** 递归合并 inheritsFrom 链 */
    public JsonNode mergeVersionJson(String versionId) throws Exception {
        VersionManager vm = new VersionManager(null, mcDir);
        JsonNode child = vm.readVersionJson(versionId);
        return mergeRecursive(child, 0);
    }

    /**
     * 判断一个版本是不是「原版+加载器已经缝好」的自包含版本。
     *
     * <p>PCL / HMCL 装完加载器后会把原版客户端整个并进版本目录，
     * 版本 JSON 里有 mainClass 和完整的 libraries，目录里也有
     * {@code <id>.jar}，只是 {@code inheritsFrom} 字段还留着而父版本已被删掉。
     * 这种版本完全可以直接启动，不该因为找不到父版本而报错。</p>
     *
     * @return 去掉 inheritsFrom 的 JSON 副本；不满足条件返回 null
     */
    private JsonNode selfContainedVersion(JsonNode version) {
        try {
            String id = version.path("id").asText("");
            if (id.isBlank()) return null;

            // 主类必须有，否则合并后也不知道该启动什么
            if (version.path("mainClass").asText("").isBlank()) return null;

            // 必须自带客户端 jar（PCL 会放在 versions/<id>/<id>.jar）
            Path jar = mcDir.resolve("versions").resolve(id).resolve(id + ".jar");
            if (!Files.isRegularFile(jar)) return null;

            // 库必须有，且不能是空数组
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
            // 常见情况：这个目录只装了加载器版本，没装它依赖的原版
            // （用其它启动器装的整合包经常这样）。
            // 先试着从主目录借这个基础版本 —— 比直接报错有用得多。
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
                // PCL / HMCL 这类启动器会把原版和加载器「缝」在一起：
                // 版本目录里自带 <id>.jar，JSON 里也有完整的主类和库，
                // 只是还留着 inheritsFrom 字段，而父版本已经不单独存在了。
                // 这种情况不该报错 —— 直接按自带的 JSON 启动即可。
                JsonNode selfContained = selfContainedVersion(child);
                if (selfContained != null) {
                    Log.info("版本 " + child.path("id").asText("?")
                            + " 找不到基础版本 " + parentId
                            + "，但目录里自带了客户端 jar，按自带内容启动");
                    return selfContained;
                }
                // 确实缺东西，把「缺哪个基础版本」讲清楚，别只丢一句「未安装」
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

        // 子版本覆盖父版本
        var fields = child.fields();
        while (fields.hasNext()) {
            var e = fields.next();
            String key = e.getKey();
            if ("inheritsFrom".equals(key)) {
                // 保留父链关系，不要被子版本覆盖
                continue;
            }
            if ("libraries".equals(key) && e.getValue().isArray()) {
                // 合并 libraries
                var arr = merged.withArray("libraries");
                for (JsonNode lib : e.getValue()) arr.add(lib);
            } else if ("arguments".equals(key)) {
                // arguments 的 jvm/game 各自合并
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

    /** 构造 classpath：所有可用的 libraries + client jar */
    public String buildClasspath(JsonNode vjson, String versionId) {
        // 按 Maven 坐标去重，而不是按文件路径去重。
        //
        // 合并 inheritsFrom 之后，父版本和子版本可能各带一份同一个库的
        // 不同版本（典型就是 ASM：原版 1.21 带 asm-9.6，
        // Fabric loader 又带一份别的版本）。两份都塞进 classpath 时，
        // Fabric 的 LoaderUtil.verifyClasspath 会直接报
        // 「duplicate ASM classes found on classpath」并拒绝启动。
        //
        // 这里用 LinkedHashMap：同一个坐标只保留最后一次出现的那个
        // （子版本在父版本之后追加，所以子版本覆盖父版本）。
        Map<String, String> byCoord = new java.util.LinkedHashMap<>();
        JsonNode libs = vjson.path("libraries");
        if (libs.isArray()) {
            for (JsonNode lib : libs) {
                if (!libAllowed(lib)) continue;

                Path found = null;
                // 方式一：downloads.artifact（官方原版库）
                JsonNode artifact = lib.path("downloads").path("artifact");
                if (!artifact.isMissingNode()) {
                    String path = artifact.path("path").asText("");
                    if (!path.isBlank()) {
                        Path p = mcDir.resolve("libraries").resolve(path);
                        if (Files.isRegularFile(p)) found = p;
                    }
                }
                // 方式二：name 是 maven 坐标（Fabric/Quilt 的库这样写）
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

        // client jar：优先用版本自己的，没有就沿 inheritsFrom 链向上找父版本的 jar。
        // 注意：vjson 是合并后的结果，里面的 inheritsFrom 已被清掉，
        // 所以父链要从磁盘上的原始 JSON 重新读。
        Path clientJar = findClientJar(versionId);
        if (clientJar != null) {
            entries.add(clientJar.toAbsolutePath().toString());
        } else {
            // Forge / NeoForge 用自己的 BootstrapLauncher，不需要原版 jar，
            // 这种情况不算错误，只在完全找不到任何 jar 时提示。
            Log.info("该版本没有独立的客户端 jar（加载器版本通常不需要）");
        }
        return String.join(File.pathSeparator, entries);
    }

    /**
     * 取一个库的去重键：{@code group:artifact[:classifier]}。
     *
     * <p>不带版本号，这样同名的不同版本会被认成同一个库。</p>
     */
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
        // 只有 downloads.artifact.path 的情况：
        // 形如 com/mojang/brigadier/1.0.18/brigadier-1.0.18.jar
        String path = lib.path("downloads").path("artifact").path("path").asText("");
        String[] seg = path.split("/");
        if (seg.length >= 3) {
            // 去掉最后两段（版本目录 + 文件名）
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < seg.length - 2; i++) {
                if (i > 0) sb.append('/');
                sb.append(seg[i]);
            }
            // 再把 artifact 名本身算进去，避免同 group 下不同 artifact 冲突
            return sb.toString();
        }
        return path;
    }

    /**
     * 准备版本隔离的游戏目录 {@code versions/<id>/game}。
     *
     * <p>首次为某个版本启用隔离时，如果共享 {@code .minecraft} 里已有
     * 数据（存档、模组、设置），会把它们<b>复制</b>一份过来，
     * 避免用户升级后觉得「存档没了」。原数据保留不动。</p>
     *
     * <p>目录结构：</p>
     * <pre>
     * versions/&lt;id&gt;/game/
     * ├── saves/           世界存档
     * ├── mods/            模组
     * ├── resourcepacks/   资源包
     * ├── shaderpacks/     光影包
     * ├── config/          Forge/NeoForge 配置
     * └── options.txt      游戏设置
     * </pre>
     */
    private Path prepareIsolatedGameDir(String versionId) {
        Path versionDir = mcDir.resolve("versions").resolve(versionId);
        Path gameDir = versionDir.resolve("game");
        try {
            // 先判断两边谁真有内容。
            //
            // 之前一上来就「有 game 目录就用它」，结果踩坑：
            // 旧版本启动器给 PCL 版本建过一个空的 game/，
            // 之后启动就一直用这个空目录，而 PCL 的模组在
            // versions/<id>/mods 里，看起来就是「模组没加载」。
            // 所以必须先看内容，而不是只看目录存不存在。
            String versionContent = findExistingContent(versionDir);
            String gameContent = Files.isDirectory(gameDir)
                    ? findExistingContent(gameDir) : null;

            if (versionContent != null && gameContent == null) {
                // 版本目录有真内容、我们的 game/ 是空的（或不存在）：
                // 这就是 PCL / HMCL 的隔离实例，直接用版本目录本身。
                Log.info("版本 " + versionId + " 自带隔离目录（发现 " + versionContent
                        + "），游戏目录 = " + versionDir);
                for (String sub : CONTENT_SUBS) {
                    Files.createDirectories(versionDir.resolve(sub));
                }
                // 空的 game/ 留着只会让人误会，删掉（里面没东西）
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
                // 我们自己的隔离目录里有内容，继续用它
                for (String sub : CONTENT_SUBS) {
                    Files.createDirectories(gameDir.resolve(sub));
                }
                Log.info("使用隔离目录 " + gameDir + "（发现 " + gameContent + "）");
                return gameDir;
            }

            // 两边都没内容：建 game/ 并从共享目录复制一份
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

    /** 只在目录（含子目录）里没有任何文件时才删除 */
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

    /** 隔离目录里要保证存在的子目录 */
    private static final String[] CONTENT_SUBS = {
            "saves", "mods", "resourcepacks", "shaderpacks",
            "logs", "screenshots", "config"
    };

    /**
     * 检查版本目录里是不是已经有隔离后的游戏内容。
     *
     * @return 命中的子目录名；没有返回 null
     */
    private static String findExistingContent(Path versionDir) {
        for (String sub : new String[]{"mods", "config", "saves",
                "resourcepacks", "shaderpacks", "options.txt"}) {
            Path p = versionDir.resolve(sub);
            if (Files.isDirectory(p)) {
                // 空目录不算（可能是别的东西顺手建的）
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

    /**
     * 把共享 {@code .minecraft} 里的用户数据复制到隔离目录。
     *
     * @return 复制了多少项
     */
    private long copySharedContent(Path gameDir) {
        long count = 0;

        // 1. 目录类（存档最重要，一定要搬）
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

        // 2. 设置文件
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

    /** 递归复制单个文件或目录 */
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

    /**
     * 找原版客户端 jar 的文件名（如 {@code 1.21.1.jar}）。
     *
     * <p>NeoForge / Forge 的 {@code -DignoreList} 需要它：原版 jar 已经在
     * classpath 上，如果不在 ignoreList 里，会被 modlauncher 再当模块加载一次，
     * 导致两边导出同一个包而崩溃：</p>
     * <pre>
     * ResolutionException: Module minecraft contains package net.minecraft.server,
     *   module _1._21._1 exports package net.minecraft.server to minecraft
     * </pre>
     *
     * <p>沿 inheritsFrom 链找那个真正有 jar 文件的版本。</p>
     */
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

    /**
     * 沿 inheritsFrom 链找客户端 jar。
     *
     * @return 找到的 jar 路径；整条链都没有返回 null
     */
    private Path findClientJar(String versionId) {
        String current = versionId;
        java.util.Set<String> seen = new java.util.LinkedHashSet<>();
        while (current != null && !current.isBlank() && seen.add(current)) {
            Path jar = mcDir.resolve("versions").resolve(current)
                    .resolve(current + ".jar");
            if (Files.isRegularFile(jar)) return jar;

            // 读原始 JSON 拿下一级父版本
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

    /** 把 maven 坐标 group:artifact:version[:classifier] 转成 libraries 下的路径 */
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

    /** library 的规则是否允许当前平台（classpath 用） */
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

    /** 解析一个参数节点（可能是字符串或带 rules 的对象） */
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
            // features 规则（如 has_custom_resolution）默认不满足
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
