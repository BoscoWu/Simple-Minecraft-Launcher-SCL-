package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * 实例管理与整合包导入。
 *
 * <p>每个整合包都创建为独立实例目录（versions/&lt;id&gt;），
 * 通过 inheritsFrom 继承原版，模组配置互不干扰。</p>
 */
public final class InstanceManager {

    private final Path mcDir;

    public InstanceManager(Path mcDir) {
        this.mcDir = mcDir;
    }

    /** 创建一个实例 */
    public String createInstance(String baseVersion, String displayName, String loaderType)
            throws Exception {
        // 直接用 mcDir 读版本 JSON，不要 new VersionManager(null)：
        // 后者走 Constants.MC_DIR，如果 InstanceManager 被指定了
        // 别的目录（测试 / 多实例场景）就会读错地方，
        // 报「版本 xxx 未安装」。
        Path baseJson = mcDir.resolve("versions").resolve(baseVersion)
                .resolve(baseVersion + ".json");
        if (!Files.isRegularFile(baseJson)) {
            throw new IllegalStateException("基础版本 " + baseVersion + " 未安装");
        }
        JsonNode base = Http.MAPPER.readTree(Files.readAllBytes(baseJson));

        String id = makeInstanceId(displayName);
        Path dir = mcDir.resolve("versions").resolve(id);
        Files.createDirectories(dir);

        ObjectNode obj = Http.MAPPER.createObjectNode();
        obj.put("id", id);
        obj.put("inheritsFrom", baseVersion);
        obj.put("type", "release");

        ObjectNode meta = obj.putObject("sclModpack");
        meta.put("name", displayName);
        meta.put("loader", loaderType == null ? "" : loaderType);
        meta.put("createdAt", System.currentTimeMillis());

        obj.set("libraries", Http.MAPPER.createArrayNode());
        obj.set("arguments", Http.MAPPER.createObjectNode());

        Files.writeString(dir.resolve(id + ".json"),
                Http.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(obj),
                StandardCharsets.UTF_8);
        Log.info("创建实例 " + id + "（基于 " + baseVersion + "）");
        return id;
    }

    private String makeInstanceId(String name) {
        String safe = name == null ? "instance"
                : name.replaceAll("[^\\p{L}\\p{N}_\\-]", "_");
        if (safe.length() > 40) safe = safe.substring(0, 40);
        String id = safe + "-" + UUID.randomUUID().toString().substring(0, 6);
        return id;
    }

    /** 实例显示名（没有 sclModpack 就用目录名） */
    public String displayName(String versionId) {
        try {
            VersionManager vm = new VersionManager(null);
            JsonNode j = vm.readVersionJson(versionId);
            String n = j.path("sclModpack").path("name").asText("");
            return n.isBlank() ? versionId : n;
        } catch (Exception e) {
            return versionId;
        }
    }

    /** 解析实例的真实原版版本 */
    public String resolveBaseVersion(String versionId) {
        if (versionId == null || versionId.isBlank()) return "";
        try {
            // 直接用 mcDir 读，别走 Constants.MC_DIR：
            // InstanceManager 可能被指定了别的目录，走全局常量会读错地方，
            // 结果 fallback 到 stripLoaderSuffix 猜出错误的版本号。
            String current = versionId;
            java.util.Set<String> seen = new java.util.LinkedHashSet<>();
            while (current != null && !current.isBlank() && seen.add(current)) {
                Path json = mcDir.resolve("versions").resolve(current)
                        .resolve(current + ".json");
                if (!Files.isRegularFile(json)) break;
                JsonNode j = Http.MAPPER.readTree(Files.readAllBytes(json));
                String parent = j.path("inheritsFrom").asText("");
                if (parent.isBlank()) return current;
                current = parent;
            }
            if (current != null && !current.isBlank() && !current.equals(versionId)) {
                return current;
            }
        } catch (Exception e) {
            Log.warn("解析基版本失败 " + versionId + ": " + e.getMessage());
        }
        return VersionManager.stripLoaderSuffix(versionId);
    }

    // ---------------- 整合包导入 ----------------

    /**
     * 导入整合包（.mrpack / .zip）。
     *
     * @return 新建的实例 ID
     */
    public String importModpack(Path archive, java.util.function.Consumer<String> stage)
            throws Exception {
        String name = archive.getFileName().toString().toLowerCase();
        if (name.endsWith(".mrpack")) {
            return importMrpack(archive, stage);
        }
        return importZip(archive, stage);
    }

    /** 导入 Modrinth 整合包（.mrpack） */
    private String importMrpack(Path mrpack, java.util.function.Consumer<String> stage)
            throws Exception {
        stage.accept("读取整合包清单...");
        Path tempDir = Files.createTempDirectory("scl-mrpack-");
        try {
            unzipAll(mrpack, tempDir);
            Path indexFile = tempDir.resolve("modrinth.index.json");
            if (!Files.isRegularFile(indexFile)) {
                throw new IllegalStateException("不是有效的 .mrpack（缺少 modrinth.index.json）");
            }
            return importMrpackIndex(tempDir, indexFile, mrpack, stage);
        } finally {
            deleteTree(tempDir);
        }
    }

    /**
     * 按 modrinth.index.json 导入（.mrpack 与含该清单的 zip 共用）。
     *
     * @param tempDir   已解压的目录
     * @param indexFile modrinth.index.json
     */
    private String importMrpackIndex(Path tempDir, Path indexFile,
                                     Path sourceArchive,
                                     java.util.function.Consumer<String> stage)
            throws Exception {
        JsonNode index = Http.MAPPER.readTree(Files.readAllBytes(indexFile));

        String packName = index.path("name").asText("整合包");
        String mcVersion = index.path("dependencies").path("minecraft").asText("");
        String loaderVersion = "";
        String loaderType = "";
        JsonNode deps = index.path("dependencies");
        if (deps.has("fabric-loader")) {
            loaderType = "fabric";
            loaderVersion = deps.get("fabric-loader").asText();
        } else if (deps.has("quilt-loader")) {
            loaderType = "quilt";
            loaderVersion = deps.get("quilt-loader").asText();
        } else if (deps.has("forge")) {
            loaderType = "forge";
            loaderVersion = deps.get("forge").asText();
        } else if (deps.has("neoforge")) {
            loaderType = "neoforge";
            loaderVersion = deps.get("neoforge").asText();
        }

        if (mcVersion.isBlank()) {
            throw new IllegalStateException("整合包没有指定 Minecraft 版本");
        }
        stage.accept("整合包: " + packName + "（MC " + mcVersion
                + (loaderType.isBlank() ? "" : " / " + loaderType) + "）");

        // 安装基础版本 + 加载器
        String baseId = installBase(mcVersion, loaderType, loaderVersion, stage);

        // 创建实例
        String instanceId = createInstance(baseId, packName, loaderType);
        Path versionDir = mcDir.resolve("versions").resolve(instanceId);
        // 版本隔离后，游戏读的是 versions/<id>/game，
        // 所以 mods / config / overrides 都必须放进 game 里，
        // 放外层游戏根本看不到（之前整合包装完没模组就是这个原因）。
        Path instanceDir = versionDir.resolve("game");
        Files.createDirectories(instanceDir);

        // 下载 files，然后解压 overrides
        //
        // 分工：下载交给 Python（线程池并发，98 个文件 89 秒；
        //       Java 的 8 线程要 180 秒）；
        //       overrides 解压留在 Java（从已解压的临时目录复制只要几秒，
        //       而 Python 从 zip 里逐个解压 6000+ 个小文件要 40 分钟 ——
        //       Windows 下每个新建文件都会被 Defender 扫一遍）。
        int ov = 0;
        boolean pythonOk = false;
        if (PythonDownloader.hasLauncherLib() && sourceArchive != null
                && isZipLike(sourceArchive)) {
            try {
                stage.accept("（Python 下载器）下载整合包内容");
                PythonDownloader.installMrpack(sourceArchive, instanceDir,
                        (msg, cur, tot) -> {
                            if (msg != null && !msg.isBlank()) stage.accept(msg);
                        });
                pythonOk = true;
                Log.info("Python 整合包内容下载完成");
            } catch (Exception e) {
                Log.warn("Python 整合包下载失败，回退 Java 实现: " + e.getMessage());
                stage.accept("Python 下载失败，改用内置下载器重试...");
            }
        }

        if (!pythonOk) {
            JsonNode files = index.path("files");
            List<JsonNode> toDownload = new ArrayList<>();
            if (files.isArray()) {
                for (JsonNode f : files) {
                    String envClient = f.path("env").path("client").asText("required");
                    if ("unsupported".equals(envClient)) continue;
                    toDownload.add(f);
                }
            }
            stage.accept("下载整合包内容（" + toDownload.size() + " 个文件）...");
            downloadPackFiles(toDownload, instanceDir, stage);
        }

        // overrides 两种下载方式都要复制
        int ov1 = copyOverrides(tempDir, instanceDir, "overrides", stage);
        int ov2 = copyOverrides(tempDir, instanceDir, "client-overrides", stage);
        ov = ov1 + ov2;

        // 记录实例元信息
        updateInstanceMeta(instanceId, packName, loaderType, mcVersion);

        // 统计实际落地了多少模组
        long modCount = 0;
        Path modsDir = instanceDir.resolve("mods");
        if (Files.isDirectory(modsDir)) {
            try (var s = Files.list(modsDir)) {
                modCount = s.filter(p -> p.toString().endsWith(".jar")).count();
            }
        }
        stage.accept("整合包导入完成: " + packName
                + "（" + modCount + " 个模组）");
        Log.info("整合包 " + packName + " 安装到 " + instanceDir
                + "：mods " + modCount + " 个"
                + (pythonOk ? "（Python 下载）" : "（Java 下载，overrides " + ov + "）"));
        return instanceId;
    }

    /** 判断是不是 zip 系格式（Python 侧用 zipfile 直接读） */
    private static boolean isZipLike(Path p) {
        String n = p.getFileName().toString().toLowerCase();
        return n.endsWith(".mrpack") || n.endsWith(".zip");
    }

    /**
     * 下载整合包里的文件。
     *
     * <p>之前失败只打个 warn 就过去了，用户看到「导入完成」但模组不全。
     * 现在统计成功/失败数量并汇报，同时带进度。</p>
     *
     * @return 成功下载的文件数
     */
    private int downloadPackFiles(List<JsonNode> files, Path instanceDir,
                                  java.util.function.Consumer<String> stage) {
        if (files.isEmpty()) return 0;

        int total = files.size();
        java.util.concurrent.atomic.AtomicInteger done =
                new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger ok =
                new java.util.concurrent.atomic.AtomicInteger();
        List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        try {
            for (JsonNode f : files) {
                String path = f.path("path").asText("");
                JsonNode downloads = f.path("downloads");
                if (path.isBlank() || !downloads.isArray() || downloads.isEmpty()) {
                    done.incrementAndGet();
                    continue;
                }
                String sha1 = f.path("hashes").asText("");
                if (sha1.isBlank()) sha1 = f.path("hashes").path("sha1").asText("");
                List<String> urls = new ArrayList<>();
                for (JsonNode u : downloads) urls.add(u.asText());
                Path dest = instanceDir.resolve(path).normalize();
                if (!dest.startsWith(instanceDir)) {
                    done.incrementAndGet();
                    continue;   // 防穿越
                }
                final String fName = dest.getFileName().toString();
                final String fSha = sha1;

                futures.add(pool.submit(() -> {
                    try {
                        Files.createDirectories(dest.getParent());
                        Downloader.download(urls, dest, null, fSha.isBlank() ? null : fSha);
                        ok.incrementAndGet();
                    } catch (Exception e) {
                        synchronized (failures) {
                            failures.add(fName + ": " + e.getMessage());
                        }
                        Log.warn("整合包文件下载失败 " + dest + ": " + e.getMessage());
                    } finally {
                        int n = done.incrementAndGet();
                        if (stage != null && (n % 5 == 0 || n == total)) {
                            stage.accept("下载整合包内容 " + n + "/" + total);
                        }
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    Log.warn("整合包下载任务异常: " + e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        long sec = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
        Log.info("整合包文件下载完毕：" + ok.get() + "/" + total
                + " 成功，耗时 " + sec + " 秒");
        if (!failures.isEmpty()) {
            Log.warn("失败文件（" + failures.size() + " 个）:");
            for (String s : failures) {
                Log.warn("  " + s);
            }
        }
        return ok.get();
    }

    /**
     * 把整合包里的 overrides 目录复制进实例。
     *
     * @return 复制了多少个文件
     */
    private int copyOverrides(Path tempDir, Path instanceDir, String sub,
                              java.util.function.Consumer<String> stage) throws Exception {
        Path src = tempDir.resolve(sub);
        if (!Files.isDirectory(src)) return 0;
        stage.accept("复制 " + sub + " 目录...");
        java.util.concurrent.atomic.AtomicInteger count =
                new java.util.concurrent.atomic.AtomicInteger();
        try (var s = Files.walk(src)) {
            s.forEach(p -> {
                try {
                    Path rel = src.relativize(p);
                    if (rel.toString().isEmpty()) return;
                    Path dst = instanceDir.resolve(rel);
                    if (Files.isDirectory(p)) {
                        Files.createDirectories(dst);
                    } else {
                        Files.createDirectories(dst.getParent());
                        Files.copy(p, dst, StandardCopyOption.REPLACE_EXISTING);
                        count.incrementAndGet();
                    }
                } catch (Exception e) {
                    Log.warn("复制 " + sub + " 失败: " + e.getMessage());
                }
            });
        }
        Log.info("已复制 " + sub + "：" + count.get() + " 个文件");
        return count.get();
    }

    /** 导入普通 zip（CurseForge 或通用） */
    private String importZip(Path zip, java.util.function.Consumer<String> stage)
            throws Exception {
        stage.accept("分析压缩包结构...");
        Path tempDir = Files.createTempDirectory("scl-zip-");
        try {
            unzipAll(zip, tempDir);

            // 1. CurseForge / Modrinth 清单
            Path cfManifest = tempDir.resolve("manifest.json");
            if (Files.isRegularFile(cfManifest)) {
                return importCurseForge(zip, tempDir, cfManifest, stage);
            }
            Path mrIndex = tempDir.resolve("modrinth.index.json");
            if (Files.isRegularFile(mrIndex)) {
                stage.accept("检测到 Modrinth 清单");
                return importMrpackIndex(tempDir, mrIndex, zip, stage);
            }

            // 2. 包内的 Forge / NeoForge 安装器（很多整合包直接附带安装器）
            Path installer = findLoaderInstaller(tempDir);
            String baseId;
            if (installer != null) {
                String jarName = installer.getFileName().toString();
                stage.accept("检测到加载器安装器: " + jarName);
                baseId = runBundledInstaller(installer, jarName, stage);
            } else {
                // 3. 通用：猜测 MC 版本，装原版
                String mcVersion = guessMcVersion(tempDir);
                stage.accept("未找到整合包清单，按通用压缩包处理（MC " + mcVersion + "）");
                baseId = installBase(mcVersion, "", "", stage);
            }

            String instanceId = createInstance(baseId,
                    zip.getFileName().toString().replaceAll("\\.[^.]+$", ""), "");
            // 同样要放进 game 子目录，否则游戏读不到模组
            Path instanceDir = mcDir.resolve("versions").resolve(instanceId).resolve("game");
            Files.createDirectories(instanceDir);

            stage.accept("解压内容到实例目录...");
            // 跳过安装器本身和清单，避免把 jar 塞进实例根目录
            String installerName = installer == null ? null : installer.getFileName().toString();
            java.util.concurrent.atomic.AtomicInteger copied =
                    new java.util.concurrent.atomic.AtomicInteger();
            try (var s = Files.walk(tempDir)) {
                s.forEach(p -> {
                    try {
                        Path rel = tempDir.relativize(p);
                        if (rel.toString().isEmpty()) return;
                        String first = rel.getName(0).toString();
                        if ("manifest.json".equals(first)
                                || "modrinth.index.json".equals(first)) return;
                        if (installerName != null
                                && rel.toString().equals(installerName)) return;
                        Path dst = instanceDir.resolve(rel);
                        if (Files.isDirectory(p)) Files.createDirectories(dst);
                        else {
                            Files.createDirectories(dst.getParent());
                            Files.copy(p, dst, StandardCopyOption.REPLACE_EXISTING);
                            copied.incrementAndGet();
                        }
                    } catch (Exception e) {
                        Log.warn("解压文件失败: " + e.getMessage());
                    }
                });
            }
            Log.info("整合包解压 " + copied.get() + " 个文件到 " + instanceDir);
            stage.accept("导入完成（" + copied.get() + " 个文件）");
            return instanceId;
        } finally {
            deleteTree(tempDir);
        }
    }

    /**
     * 在解压目录里找 Forge / NeoForge 的安装器 jar。
     *
     * <p>识别规则：文件名同时含加载器名与 installer / `universal` / 典型版本号。</p>
     */
    private Path findLoaderInstaller(Path dir) {
        try (var s = Files.walk(dir, 3)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.toString().toLowerCase().endsWith(".jar"))
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        boolean isLoader = n.contains("forge") || n.contains("neoforge");
                        boolean isInstaller = n.contains("installer") || n.contains("universal");
                        // 排除普通的 mod jar（比如 mods/ 目录下的）
                        String path = p.toString().replace('\\', '/').toLowerCase();
                        boolean inMods = path.contains("/mods/");
                        return isLoader && isInstaller && !inMods;
                    })
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 运行整合包自带的加载器安装器。
     *
     * @return 安装后的版本 ID
     */
    private String runBundledInstaller(Path installer, String jarName,
                                       java.util.function.Consumer<String> stage)
            throws Exception {
        ensureLauncherProfiles();

        var javas = JavaManager.detectAll();
        var chosen = JavaManager.pickBest(javas, 17);
        String javaBin = chosen != null ? chosen.path() : "java";

        stage.accept("运行加载器安装器（可能需要几分钟）...");
        ProcessBuilder pb = new ProcessBuilder(javaBin, "-jar",
                installer.toAbsolutePath().toString(),
                "--installClient",
                mcDir.toAbsolutePath().toString());
        pb.directory(mcDir.toFile());
        pb.redirectErrorStream(true);
        Path log = mcDir.resolve("logs").resolve("bundled-installer.log");
        Files.createDirectories(log.getParent());
        pb.redirectOutput(ProcessBuilder.Redirect.to(log.toFile()));

        Process p = pb.start();
        if (!p.waitFor(15, java.util.concurrent.TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IllegalStateException("整合包加载器安装超时");
        }
        if (p.exitValue() != 0) {
            String tail = tailOf(log, 25);
            throw new IllegalStateException("整合包加载器安装失败 (exit "
                    + p.exitValue() + ")\n" + tail);
        }

        // 找最新生成的版本目录
        String fromName = jarName.replaceAll("(?i)[-_]?(installer|universal)?\\.jar$", "");
        String id = findNewestLoaderVersion();
        stage.accept("加载器安装完成: " + (id != null ? id : fromName));
        if (id != null) return id;
        throw new IllegalStateException("安装器已运行但找不到生成的版本目录");
    }

    /** 在 versions/ 下找最近修改的 forge/neoforge 版本目录 */
    private String findNewestLoaderVersion() {
        Path vdir = mcDir.resolve("versions");
        if (!Files.isDirectory(vdir)) return null;
        try (var s = Files.list(vdir)) {
            return s.filter(Files::isDirectory)
                    .filter(p -> {
                        String n = p.getFileName().toString().toLowerCase();
                        return n.contains("forge") || n.contains("neoforge");
                    })
                    .filter(p -> Files.isRegularFile(
                            p.resolve(p.getFileName() + ".json")))
                    .max(java.util.Comparator.comparingLong(p -> {
                        try {
                            return Files.getLastModifiedTime(p).toMillis();
                        } catch (Exception e) {
                            return 0L;
                        }
                    }))
                    .map(p -> p.getFileName().toString())
                    .orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * 确保 launcher_profiles.json 存在（Forge/NeoForge 安装器需要）。
     */
    private void ensureLauncherProfiles() {
        try {
            Files.createDirectories(mcDir);
            Path file = mcDir.resolve("launcher_profiles.json");
            if (Files.isRegularFile(file) && Files.size(file) > 10) {
                try {
                    Http.MAPPER.readTree(Files.readAllBytes(file));
                    return;
                } catch (Exception ignored) {
                    // 损坏，重建
                }
            }
            Files.writeString(file, "{\n"
                    + "  \"profiles\": {},\n"
                    + "  \"settings\": {\"enableSnapshots\": false,"
                    + "\"enableAdvanced\": true, \"showMenu\": false},\n"
                    + "  \"version\": 3\n}\n", StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.warn("创建 launcher_profiles.json 失败: " + e.getMessage());
        }
    }

    private static String tailOf(Path log, int lines) {
        try {
            var all = Files.readAllLines(log, StandardCharsets.UTF_8);
            int from = Math.max(0, all.size() - lines);
            return String.join("\n", all.subList(from, all.size()));
        } catch (Exception e) {
            return "(无法读取日志)";
        }
    }

    private String importCurseForge(Path zip, Path tempDir, Path manifestFile,
                                    java.util.function.Consumer<String> stage) throws Exception {
        JsonNode manifest = Http.MAPPER.readTree(Files.readAllBytes(manifestFile));
        String name = manifest.path("name").asText("整合包");
        JsonNode mc = manifest.path("minecraft");
        String mcVersion = mc.path("version").asText("");
        String loaderType = "";
        String loaderVersion = "";
        JsonNode modLoaders = mc.path("modLoaders");
        String primaryId = "";
        if (modLoaders.isArray()) {
            for (JsonNode l : modLoaders) {
                if (l.path("primary").asBoolean(false)) {
                    primaryId = l.path("id").asText("");
                    break;
                }
            }
            if (primaryId.isBlank() && !modLoaders.isEmpty()) {
                primaryId = modLoaders.get(0).path("id").asText("");
            }
        }
        if (primaryId.startsWith("forge-")) {
            loaderType = "forge";
            loaderVersion = primaryId.substring("forge-".length());
        } else if (primaryId.startsWith("fabric-")) {
            loaderType = "fabric";
            loaderVersion = primaryId.substring("fabric-".length());
        } else if (primaryId.startsWith("neoforge-")) {
            loaderType = "neoforge";
            loaderVersion = primaryId.substring("neoforge-".length());
        }

        stage.accept("CurseForge 整合包: " + name + "（MC " + mcVersion + "）");
        String baseId = installBase(mcVersion, loaderType, loaderVersion, stage);
        String instanceId = createInstance(baseId, name, loaderType);
        // 版本隔离后游戏读 versions/<id>/game，内容必须放这里
        Path instanceDir = mcDir.resolve("versions").resolve(instanceId).resolve("game");
        Files.createDirectories(instanceDir);

        // overrides 目录
        copyOverrides(tempDir, instanceDir, "overrides", stage);

        // 按 manifest 的文件列表自动下载模组
        JsonNode files = manifest.path("files");
        int total = 0, ok = 0;
        if (files.isArray() && !files.isEmpty()) {
            total = files.size();
            stage.accept("下载整合包内容（" + total + " 个文件）...");
            ok = downloadCurseForgeFiles(files, instanceDir, stage);
        }

        int failed = total - ok;
        if (failed > 0) {
            // 下不下来的才留清单，方便用户手动补
            writeCurseForgeList(instanceDir, files);
            stage.accept("整合包导入完成，" + failed + " 个文件未能下载（已生成清单）");
            Log.warn("CurseForge 整合包 " + name + "：" + failed + "/" + total
                    + " 个文件下载失败，清单见 curseforge-downloads.txt");
        } else {
            stage.accept("整合包导入完成: " + name + "（" + ok + " 个文件）");
        }
        Log.info("CurseForge 整合包 " + name + " 安装到 " + instanceDir
                + "：下载 " + ok + "/" + total);
        return instanceId;
    }

    /**
     * 按 CurseForge 的 CDN 规则下载整合包文件。
     *
     * <p>manifest 里只给了 {@code projectID} / {@code fileID}，不直接给下载地址。
     * CurseForge 的文件 CDN 遵循固定规则（不需要 API Key）：</p>
     * <pre>
     * https://edge.forgecdn.net/files/{fileID/1000}/{fileID%1000}/{filename}
     * </pre>
     * <p>例如 fileID=4755384、filename=SpecificSlots-1.0.0.jar →
     * {@code https://edge.forgecdn.net/files/4755/384/SpecificSlots-1.0.0.jar}</p>
     *
     * @return 成功下载的数量
     */
    private int downloadCurseForgeFiles(JsonNode files, Path instanceDir,
                                        java.util.function.Consumer<String> stage) {
        List<JsonNode> list = new ArrayList<>();
        for (JsonNode f : files) list.add(f);

        int total = list.size();
        java.util.concurrent.atomic.AtomicInteger done =
                new java.util.concurrent.atomic.AtomicInteger();
        java.util.concurrent.atomic.AtomicInteger ok =
                new java.util.concurrent.atomic.AtomicInteger();
        List<String> failures = java.util.Collections.synchronizedList(new ArrayList<>());

        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Future<?>> futures = new ArrayList<>();
        long t0 = System.currentTimeMillis();
        try {
            for (JsonNode f : list) {
                long fileId = f.path("fileID").asLong(0);
                String path = f.path("path").asText("");
                if (fileId <= 0 || path.isBlank()) {
                    done.incrementAndGet();
                    continue;
                }

                // path 形如 "mods/xxx.jar"，可能带子目录
                Path dest = instanceDir.resolve(path).normalize();
                if (!dest.startsWith(instanceDir)) {
                    done.incrementAndGet();
                    continue;   // 防穿越
                }
                String fileName = dest.getFileName().toString();

                // 构造 CDN 地址
                long a = fileId / 1000;
                long b = fileId % 1000;
                String encoded = java.net.URLEncoder.encode(fileName,
                        StandardCharsets.UTF_8).replace("+", "%20");
                List<String> urls = List.of(
                        "https://edge.forgecdn.net/files/" + a + "/" + b + "/" + encoded,
                        "https://mediafilez.forgecdn.net/files/" + a + "/" + b + "/" + encoded
                );

                // manifest 里若给了 fileSize 可以校验大小，有 sha1 更好
                String sha1 = f.path("hashes").path("sha1").asText("");

                futures.add(pool.submit(() -> {
                    try {
                        Files.createDirectories(dest.getParent());
                        Downloader.download(urls, dest, null, sha1.isBlank() ? null : sha1);
                        ok.incrementAndGet();
                    } catch (Exception e) {
                        synchronized (failures) {
                            failures.add(fileName + " (fileID=" + fileId + "): " + e.getMessage());
                        }
                        Log.warn("CurseForge 文件下载失败 " + path
                                + " fileID=" + fileId + ": " + e.getMessage());
                    } finally {
                        int n = done.incrementAndGet();
                        if (stage != null && (n % 5 == 0 || n == total)) {
                            stage.accept("下载整合包内容 " + n + "/" + total);
                        }
                    }
                }));
            }
            for (Future<?> f : futures) {
                try {
                    f.get();
                } catch (Exception e) {
                    Log.warn("CurseForge 下载任务异常: " + e.getMessage());
                }
            }
        } finally {
            pool.shutdownNow();
        }

        long sec = Math.max(1, (System.currentTimeMillis() - t0) / 1000);
        Log.info("CurseForge 文件下载完毕：" + ok.get() + "/" + total
                + " 成功，耗时 " + sec + " 秒");
        if (!failures.isEmpty()) {
            Log.warn("失败文件（" + failures.size() + " 个）:");
            for (String s : failures) Log.warn("  " + s);
        }
        return ok.get();
    }

    /** 生成手动下载清单（只在下失败时用） */
    private void writeCurseForgeList(Path instanceDir, JsonNode files) {
        try {
            StringBuilder sb = new StringBuilder();
            sb.append("# 以下文件未能自动下载，可手动获取后放入对应目录\n");
            sb.append("# 直接访问给出的链接即可下载（无需 API Key）\n\n");
            for (JsonNode f : files) {
                long fileId = f.path("fileID").asLong(0);
                String path = f.path("path").asText("");
                if (path.isBlank() || fileId <= 0) continue;
                Path dest = instanceDir.resolve(path).normalize();
                if (Files.isRegularFile(dest)) continue;   // 已下载成功的跳过
                String fileName = dest.getFileName().toString();
                String encoded = java.net.URLEncoder.encode(fileName,
                        StandardCharsets.UTF_8).replace("+", "%20");
                sb.append(path).append("\n  ")
                  .append("https://edge.forgecdn.net/files/")
                  .append(fileId / 1000).append("/").append(fileId % 1000)
                  .append("/").append(encoded).append("\n");
            }
            Files.writeString(instanceDir.resolve("curseforge-downloads.txt"),
                    sb.toString(), StandardCharsets.UTF_8);
        } catch (Exception e) {
            Log.warn("生成下载清单失败: " + e.getMessage());
        }
    }

    /** 安装基础版本 + 加载器，返回可用的版本 ID */
    /**
     * 安装基础版本 + 加载器，返回可用的版本 ID。
     *
     * <p>供整包在线安装等场景复用。加载器类型为空表示只装原版。</p>
     */
    public String installBase(String mcVersion, String loaderType, String loaderVersion,
                               java.util.function.Consumer<String> stage) throws Exception {
        // 优先用 Python（minecraft-launcher-lib）：更快、更省内存，
        // 而且原版安装的细节（natives、资源、Java 运行时）它都处理好了。
        boolean usePython = PythonDownloader.hasLauncherLib();
        if (usePython) {
            try {
                stage.accept("（Python 下载器）安装 Minecraft " + mcVersion);
                PythonDownloader.installVanilla(mcVersion, (msg, cur, total) -> {
                    if (msg != null && !msg.isBlank()) stage.accept(msg);
                });
                Log.info("Python 安装原版完成: " + mcVersion);
            } catch (Exception e) {
                Log.warn("Python 安装原版失败，改用 Java 实现: " + e.getMessage());
                stage.accept("Python 下载失败，改用内置下载器重试...");
                usePython = false;
            }
        }

        if (!usePython) {
            VanillaInstaller vanilla = new VanillaInstaller(mcDir);
            VersionManager vm = new VersionManager(null);
            List<VersionManager.VersionInfo> all = vm.listAllVersions();
            var target = all.stream().filter(v -> v.id().equals(mcVersion)).findFirst()
                    .orElseThrow(() -> new IllegalStateException("找不到 MC 版本 " + mcVersion));
            vanilla.install(mcVersion, Http.fetchJson(target.url()),
                    new VanillaInstaller.Progress() {
                        @Override public void onStage(String s) { stage.accept(s); }
                        @Override public void onProgress(long c, long t) {}
                    });
        }

        if (loaderType == null || loaderType.isBlank()) {
            return mcVersion;
        }

        LoaderInstaller li = new LoaderInstaller(mcDir);
        List<JavaManager.JavaInfo> javas = JavaManager.detectAll();
        JavaManager.JavaInfo java = JavaManager.pickBest(javas,
                JavaManager.requiredJavaMajor(mcVersion));
        String javaBin = java != null ? java.path() : "java";

        // 加载器也优先走 Python（Fabric/Quilt/Forge 库原生支持；
        // NeoForge 我们用 forgecdn 源自己实现）
        if (usePython && !"optifine".equalsIgnoreCase(loaderType)) {
            try {
                stage.accept("（Python 下载器）安装 " + loaderType);
                if ("neoforge".equalsIgnoreCase(loaderType)) {
                    PythonDownloader.installNeoForge(mcVersion, loaderVersion, javaBin,
                            (msg, cur, total) -> {
                                if (msg != null && !msg.isBlank()) stage.accept(msg);
                            });
                } else {
                    PythonDownloader.installLoader(loaderType, mcVersion, loaderVersion,
                            javaBin, (msg, cur, total) -> {
                                if (msg != null && !msg.isBlank()) stage.accept(msg);
                            });
                }
                String id = findInstalledLoaderVersion(loaderType, mcVersion, loaderVersion);
                if (id != null) {
                    Log.info("Python 安装加载器完成: " + id);
                    return id;
                }
                Log.warn("Python 装完但没找到版本目录，改用 Java 实现");
            } catch (Exception e) {
                Log.warn("Python 安装加载器失败，改用 Java 实现: " + e.getMessage());
                stage.accept("Python 下载失败，改用内置下载器重试...");
            }
        }

        return switch (loaderType.toLowerCase()) {
            case "fabric" -> li.installFabricLike(LoaderInstaller.Loader.FABRIC,
                    mcVersion, loaderVersion, stage);
            case "quilt" -> li.installFabricLike(LoaderInstaller.Loader.QUILT,
                    mcVersion, loaderVersion, stage);
            case "forge" -> li.installForgeLike(LoaderInstaller.Loader.FORGE,
                    mcVersion, loaderVersion, javaBin, stage);
            case "neoforge" -> li.installForgeLike(LoaderInstaller.Loader.NEOFORGE,
                    mcVersion, loaderVersion, javaBin, stage);
            default -> mcVersion;
        };
    }

    /**
     * 在 versions 目录里找 Python 刚装好的加载器版本 ID。
     *
     * <p>各加载器的命名规则不同：
     * fabric-loader-x.y.z-MC、neoforge-a.b.c、1.21.1-forge-52.1.21。</p>
     */
    private String findInstalledLoaderVersion(String loaderType, String mcVersion,
                                              String loaderVersion) {
        Path verDir = mcDir.resolve("versions");
        if (!Files.isDirectory(verDir)) return null;
        String lt = loaderType.toLowerCase();
        String lv = loaderVersion == null ? "" : loaderVersion;

        try (var s = Files.list(verDir)) {
            List<Path> dirs = s.filter(Files::isDirectory).toList();
            List<String> matches = new ArrayList<>();
            for (Path d : dirs) {
                String id = d.getFileName().toString();
                String low = id.toLowerCase();
                boolean ok = switch (lt) {
                    case "fabric" -> low.startsWith("fabric-loader-")
                            && (lv.isBlank() || low.contains(lv.toLowerCase()))
                            && low.endsWith("-" + mcVersion.toLowerCase());
                    case "quilt" -> low.startsWith("quilt-loader-")
                            && (lv.isBlank() || low.contains(lv.toLowerCase()))
                            && low.endsWith("-" + mcVersion.toLowerCase());
                    case "neoforge" -> low.startsWith("neoforge-")
                            && (lv.isBlank() || low.contains(lv.toLowerCase()));
                    case "forge" -> low.contains("-forge-")
                            && low.startsWith(mcVersion.toLowerCase());
                    default -> false;
                };
                if (ok && Files.isRegularFile(d.resolve(id + ".json"))) {
                    matches.add(id);
                }
            }
            if (matches.isEmpty()) return null;
            // 多个时取名字最长的（通常带完整版本号）
            matches.sort((a, b) -> Integer.compare(b.length(), a.length()));
            return matches.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    private void updateInstanceMeta(String instanceId, String name, String loaderType,
                                    String mcVersion) throws Exception {
        Path json = mcDir.resolve("versions").resolve(instanceId).resolve(instanceId + ".json");
        JsonNode j = Http.MAPPER.readTree(Files.readAllBytes(json));
        if (j instanceof ObjectNode obj) {
            ObjectNode meta = obj.withObject("/sclModpack");
            meta.put("name", name);
            meta.put("loader", loaderType == null ? "" : loaderType);
            meta.put("mcVersion", mcVersion);
            Files.writeString(json,
                    Http.MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(obj),
                    StandardCharsets.UTF_8);
        }
    }

    /** 从目录结构猜测 MC 版本 */
    private String guessMcVersion(Path dir) {
        // 尝试从 mods 里的 jar 文件名推断
        String latest = "1.21.1";
        try (var s = Files.walk(dir, 4)) {
            var jars = s.filter(p -> p.toString().endsWith(".jar"))
                    .map(p -> p.getFileName().toString()).toList();
            for (String j : jars) {
                var m = java.util.regex.Pattern.compile("1\\.(\\d{1,2})(?:\\.(\\d{1,2}))?")
                        .matcher(j);
                if (m.find()) {
                    return "1." + m.group(1) + (m.group(2) != null ? "." + m.group(2) : "");
                }
            }
        } catch (Exception ignored) {}
        return latest;
    }

    // ---------------- zip 工具 ----------------

    /**
     * 解压整个压缩包。
     *
     * <p><b>编码是个坑</b>：Windows 上打的中文压缩包，条目名通常是 GBK，
     * 而 Java 的 {@code new ZipFile(file)} 默认按 UTF-8 解析，
     * 直接抛</p>
     * <pre>
     * ZipException: invalid CEN header (bad entry name or comment)
     * </pre>
     * <p>{@code ZipInputStream} 也不行（读到第一个中文名就
     * {@code malformed input}）。所以这里用 {@code ZipFile + GBK}，
     * 失败再退回 UTF-8。</p>
     */
    private static void unzipAll(Path zip, Path dest) throws Exception {
        ZipFile zf = null;
        Exception first = null;
        for (String cs : new String[]{"GBK", "UTF-8"}) {
            try {
                java.nio.charset.Charset charset =
                        java.nio.charset.Charset.forName(cs);
                zf = new ZipFile(zip.toFile(), charset);
                Log.info("解压 " + zip.getFileName() + "（编码 " + cs + "，"
                        + zf.size() + " 个条目）");
                break;
            } catch (Exception e) {
                if (first == null) first = e;
                Log.warn("用 " + cs + " 打开压缩包失败: " + e.getMessage());
            }
        }
        if (zf == null) {
            throw first != null ? first
                    : new IllegalStateException("无法打开压缩包: " + zip);
        }

        try (ZipFile z = zf) {
            var entries = z.entries();
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                Path out = dest.resolve(e.getName()).normalize();
                if (!out.startsWith(dest)) continue;   // 防目录穿越
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (InputStream in = z.getInputStream(e)) {
                        Files.copy(in, out, StandardCopyOption.REPLACE_EXISTING);
                    }
                }
            }
        }
    }

    private static void deleteTree(Path dir) {
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try { Files.deleteIfExists(p); } catch (Exception ignored) {}
            });
        } catch (Exception ignored) {}
    }
}
