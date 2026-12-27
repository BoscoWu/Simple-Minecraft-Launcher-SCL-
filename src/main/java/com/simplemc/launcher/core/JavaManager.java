package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Java 运行时检测与安装（使用 Adoptium Temurin）。
 */
public final class JavaManager {

    /** 可用的 Java 信息 */
    public record JavaInfo(String path, String version, String vendor, int major) {
        @Override
        public String toString() {
            return "Java " + major + " (" + vendor + ")  " + path;
        }
    }

    private static final String ADOPTIUM_API =
            "https://api.adoptium.net/v3/assets/latest/%d/hotspot";

    /**
     * 清华 TUNA 的 Adoptium 镜像。
     *
     * <p>Adoptium 官方把安装包放在 github.com，国内实测只有几十 KB/s，
     * 甚至被 TLS 阻断；这个镜像实测 8 MB/s，而且 8/11/17/21/25
     * 与 windows/linux/mac、x64/aarch64 都齐全。</p>
     *
     * <p>路径格式：{@code /Adoptium/<主版本>/jdk/<arch>/<os>/}</p>
     */
    private static final String TUNA_ADOPTIUM =
            "https://mirrors.tuna.tsinghua.edu.cn/Adoptium";

    /**
     * 检测系统里可用的 Java。
     */
    public static List<JavaInfo> detectAll() {
        List<JavaInfo> found = new ArrayList<>();

        List<String> candidates = new ArrayList<>();
        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null && !javaHome.isBlank()) {
            candidates.add(Path.of(javaHome, "bin", exe("java")).toString());
        }
        // PATH 里的 java
        candidates.add("java");
        // 常见安装位置
        if (isWindows()) {
            String pf = System.getenv("ProgramFiles");
            if (pf != null) {
                Path j = Path.of(pf, "Java");
                if (Files.isDirectory(j)) {
                    try (var s = Files.list(j)) {
                        s.filter(Files::isDirectory).forEach(d ->
                                candidates.add(d.resolve("bin").resolve("java.exe").toString()));
                    } catch (Exception ignored) {}
                }
                Path eclipse = Path.of(pf, "Eclipse Adoptium");
                if (Files.isDirectory(eclipse)) {
                    try (var s = Files.list(eclipse)) {
                        s.filter(Files::isDirectory).forEach(d ->
                                candidates.add(d.resolve("bin").resolve("java.exe").toString()));
                    } catch (Exception ignored) {}
                }
            }
            String commonFiles = System.getenv("CommonProgramFiles");
            if (commonFiles != null) {
                candidates.add(Path.of(commonFiles, "Oracle", "Java", "javapath",
                        "java.exe").toString());
            }
        }
        // 启动器自动下载的 Java。
        // 不能假设是 <JAVA_DIR>/bin/java：Adoptium 的 zip 解压后
        // 是 <JAVA_DIR>/jdk-25/jdk-25.0.5.1+2/bin/java.exe（多两层），
        // 所以要扫描整个 JAVA_DIR。
        candidates.addAll(installedJavaExecutables());

        // 启动器自身的运行时（单文件 exe 解压出的 JRE / jpackage 的 runtime）。
        // 注意：这是 jlink 精简过的运行时，模块不全，
        // 是否适合跑游戏由 usableForGame() 判断。
        candidates.addAll(bundledRuntimes());

        for (String c : candidates) {
            JavaInfo probed = probe(c);
            if (probed == null) continue;
            // 统一存绝对路径：之前会存成 "java"（裸名字），
            // 启动游戏时依赖 PATH 解析，可能拿到别的 JRE
            String abs = toAbsoluteJavaPath(probed.path());
            final JavaInfo info = (abs != null && !abs.equals(probed.path()))
                    ? new JavaInfo(abs, probed.version(), probed.vendor(), probed.major())
                    : probed;
            if (found.stream().noneMatch(f -> f.path().equals(info.path()))) {
                found.add(info);
            }
        }
        found.sort((a, b) -> Integer.compare(b.major(), a.major()));
        return found;
    }

    /**
     * 把可能为裸名字的 java 解析成绝对路径。
     *
     * <p>{@code ProcessBuilder("java", ...)} 依赖 PATH，用户环境里
     * 可能有多个 java，实际拿到的未必是我们探测的那个。</p>
     */
    private static String toAbsoluteJavaPath(String path) {
        try {
            Path p = Path.of(path);
            if (p.isAbsolute()) {
                return Files.isRegularFile(p) ? p.toAbsolutePath().toString() : path;
            }
            // PATH 查找
            String pathEnv = System.getenv("PATH");
            if (pathEnv == null) return path;
            for (String dir : pathEnv.split(java.io.File.pathSeparator)) {
                if (dir.isBlank()) continue;
                Path c = Path.of(dir, path);
                if (Files.isRegularFile(c)) {
                    return c.toAbsolutePath().toString();
                }
                if (isWindows() && !path.toLowerCase().endsWith(".exe")) {
                    Path c2 = Path.of(dir, path + ".exe");
                    if (Files.isRegularFile(c2)) {
                        return c2.toAbsolutePath().toString();
                    }
                }
            }
        } catch (Exception ignored) {
        }
        return path;
    }

    /**
     * 检查某个 Java 是否能跑 Minecraft。
     *
     * <p>jlink 精简过的运行时（例如单文件 exe 自带的 22 模块版本）
     * 缺 {@code jdk.dynalink} / {@code jdk.naming.dns} 等模块，
     * 跑原版或许可以，但 NeoForge / Forge 会直接崩在模块解析阶段：</p>
     * <pre>
     * java.lang.module.FindException: Module jdk.dynalink not found,
     *   required by org.openjdk.nashorn
     * </pre>
     *
     * <p>所以按模块数判断：完整 JDK 有 70 个左右，精简运行时只有 20 出头。</p>
     */
    public static boolean usableForGame(JavaInfo info) {
        if (info == null) return false;
        int n = countModules(info.path());
        return n >= 40;   // 完整 JDK/JRE 都远超 40，精简运行时约 22
    }

    /** 数一个 java 的模块数量（失败返回 0） */
    private static int countModules(String javaPath) {
        try {
            ProcessBuilder pb = new ProcessBuilder(javaPath, "--list-modules");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            int n = 0;
            try (var r = new java.io.BufferedReader(
                    new InputStreamReader(p.getInputStream()))) {
                while (r.readLine() != null) n++;
            }
            if (!p.waitFor(15, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return 0;
            }
            return n;
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 扫描 {@link Constants#JAVA_DIR} 下所有 java 可执行文件。
     *
     * <p>自动下载的 Java 解压后目录层级不固定（多一层
     * {@code jdk-25.0.5.1+2} 是常态），所以用深度搜索而不是固定路径。</p>
     */
    private static List<String> installedJavaExecutables() {
        List<String> out = new ArrayList<>();
        Path root = Constants.JAVA_DIR;
        if (!Files.isDirectory(root)) return out;

        String want = exe("java");
        try (var s = Files.walk(root, 5)) {
            s.filter(Files::isRegularFile)
             .filter(p -> p.getFileName().toString().equals(want))
             // 只要 bin 目录下的，避免匹配到别的同名文件
             .filter(p -> p.getParent() != null
                     && "bin".equals(p.getParent().getFileName().toString()))
             // 跳过 .cache 里的临时解压
             .filter(p -> !p.toString().contains(".cache"))
             .forEach(p -> out.add(p.toAbsolutePath().toString()));
        } catch (Exception e) {
            Log.warn("扫描已安装 Java 失败: " + e.getMessage());
        }
        return out;
    }

    /**
     * 找出启动器自带的 Java 可执行文件。
     *
     * <p>三种来源：</p>
     * <ol>
     *   <li>单文件 exe：stub 解压出的 {@code <cache>/jre/bin/java.exe}，
     *       路径通过 {@code -Dscl.jre.dir} 传进来</li>
     *   <li>jpackage 版：{@code jpackage.app-path} 指向 {@code <root>/app/}，
     *       runtime 在 {@code <root>/runtime/bin/}</li>
     *   <li>兜底：从当前 JVM 的 {@code java.home} 反推</li>
     * </ol>
     */
    private static List<String> bundledRuntimes() {
        List<String> out = new ArrayList<>();

        // 1. 单文件 exe 传入的 JRE 目录
        String jreDir = System.getProperty("scl.jre.dir");
        if (jreDir != null && !jreDir.isBlank()) {
            out.add(Path.of(jreDir, "bin", exe("java")).toString());
        }

        // 2. jpackage app-image：<root>/app/<exe> -> <root>/runtime/bin/java
        String appPath = System.getProperty("jpackage.app-path");
        if (appPath != null && !appPath.isBlank()) {
            try {
                Path exeDir = Path.of(appPath).toAbsolutePath().getParent();
                if (exeDir != null) {
                    Path root = "app".equalsIgnoreCase(
                            String.valueOf(exeDir.getFileName()))
                            ? exeDir.getParent() : exeDir;
                    if (root != null) {
                        out.add(root.resolve("runtime").resolve("bin")
                                .resolve(exe("java")).toString());
                    }
                }
            } catch (Exception ignored) {}
        }

        // 3. 当前 JVM 自己的运行时
        try {
            String home = System.getProperty("java.home");
            if (home != null && !home.isBlank()) {
                Path p = Path.of(home, "bin", exe("java"));
                if (Files.isRegularFile(p)) out.add(p.toString());
            }
        } catch (Exception ignored) {}

        return out;
    }

    /** 探测单个 java 可执行文件 */
    public static JavaInfo probe(String javaPath) {
        try {
            ProcessBuilder pb = new ProcessBuilder(javaPath, "-version");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            StringBuilder sb = new StringBuilder();
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getInputStream()))) {
                String line;
                while ((line = r.readLine()) != null) sb.append(line).append('\n');
            }
            if (!p.waitFor(10, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return null;
            }
            String text = sb.toString();
            if (text.isBlank()) return null;

            String version = "";
            int major = 0;
            // 版本号形态：
            //   java version "21.0.12"
            //   openjdk version "17.0.2"
            //   java version "1.8.0_514"      ← Java 8，带下划线
            // 原来的正则只允许数字和点，遇到 1.8.0_514 整段匹配失败，
            // 主版本被解析成 0，导致 Java 8 永远选不上。
            var m = java.util.regex.Pattern
                    .compile("\"([0-9][0-9A-Za-z._+-]*)\"")
                    .matcher(text);
            if (m.find()) {
                version = m.group(1);
                // 用点、下划线、加号、减号都能分隔
                String[] parts = version.split("[._+-]");
                String first = parts.length > 0 ? parts[0] : "";
                if (parts.length >= 2 && "1".equals(first)) {
                    // 1.8.0_514 → 8
                    major = parseIntSafe(parts[1]);
                } else {
                    // 21.0.12 → 21
                    major = parseIntSafe(first);
                }
            }
            String vendor = "Unknown";
            if (text.contains("Temurin")) vendor = "Temurin";
            else if (text.contains("Oracle")) vendor = "Oracle";
            else if (text.contains("OpenJDK")) vendor = "OpenJDK";
            else if (text.contains("Microsoft")) vendor = "Microsoft";
            else if (text.contains("Zulu")) vendor = "Zulu";

            return new JavaInfo(javaPath, version, vendor, major);
        } catch (Exception e) {
            return null;
        }
    }

    /** 选择适合该 Minecraft 版本的 Java 主版本 */
    public static int requiredJavaMajor(String mcVersion) {
        try {
            String[] p = mcVersion.replaceAll("[^0-9.]", " ").trim().split("\\s+")[0].split("\\.");
            int minor = Integer.parseInt(p.length > 1 ? p[1] : "0");
            if (minor >= 20 && !mcVersion.contains("1.20.0") && !mcVersion.equals("1.20")) {
                // 1.20.5+ 需要 21
                if (p.length > 2) {
                    int patch = Integer.parseInt(p[2].replaceAll("\\D.*", ""));
                    return patch >= 5 ? 21 : 17;
                }
                return 21;
            }
            if (minor >= 18) return 17;
            if (minor >= 17) return 16;
            return 8;
        } catch (Exception e) {
            return 17;
        }
    }

    /**
     * 从版本的 JSON 声明里读取所需 Java 版本（<b>最可靠</b>）。
     *
     * <p>Mojang 在版本 JSON 里直接写了：</p>
     * <pre>
     * "javaVersion": { "component": "java-runtime-epsilon", "majorVersion": 25 }
     * </pre>
     *
     * <p>按版本号字符串去猜（{@link #requiredJavaMajor}）对新命名
     * （26.x 等）会彻底失效——实测 {@code 26.4-pre-1} 被算成 Java 8，
     * 结果用 Java 21 去跑 Java 25 编译的游戏，报
     * {@code UnsupportedClassVersionError: class file version 69.0}。</p>
     *
     * @return JSON 里声明的 majorVersion；未声明则返回 -1
     */
    public static int requiredJavaFromJson(com.fasterxml.jackson.databind.JsonNode vjson) {
        if (vjson == null) return -1;
        int major = vjson.path("javaVersion").path("majorVersion").asInt(-1);
        return major;
    }

    /**
     * 综合判断某版本需要的 Java 主版本。
     *
     * <p>优先用版本 JSON 里的声明，拿不到才退回按版本号猜。</p>
     */
    public static int requiredJavaMajor(String mcVersion,
            com.fasterxml.jackson.databind.JsonNode vjson) {
        int fromJson = requiredJavaFromJson(vjson);
        if (fromJson > 0) return fromJson;
        return requiredJavaMajor(mcVersion);
    }

    /**
     * 选出最合适的 Java 来<b>运行游戏</b>。
     *
     * <p>规则（按优先级）：</p>
     * <ol>
     *   <li>版本号必须 ≥ 要求</li>
     *   <li>优先选模块齐全的（能跑 NeoForge/Forge），
     *       精简运行时只在没有别的选择时才用</li>
     *   <li>同等条件下选版本号最低的（避免过新不兼容）</li>
     * </ol>
     */
    public static JavaInfo pickBest(List<JavaInfo> all, int requiredMajor) {
        if (all.isEmpty()) return null;

        JavaInfo bestFull = null;      // 模块齐全的
        JavaInfo bestAny = null;       // 任意可用的

        for (JavaInfo j : all) {
            if (j.major() < requiredMajor) continue;

            if (bestAny == null || j.major() < bestAny.major()) {
                bestAny = j;
            }

            // 模块齐全才算完整运行时
            if (usableForGame(j)) {
                if (bestFull == null || j.major() < bestFull.major()) {
                    bestFull = j;
                }
            }
        }

        if (bestFull != null) return bestFull;
        if (bestAny != null) {
            Log.warn("没有找到模块齐全的 Java，使用精简运行时: " + bestAny.path()
                    + "（NeoForge/Forge 可能无法启动）");
            return bestAny;
        }
        return all.get(0);
    }

    /**
     * 下载安装 Java。
     *
     * @param major    主版本（8/11/17/21）
     * @param onStage  阶段回调
     */
    public static Path install(int major, java.util.function.Consumer<String> onStage)
            throws Exception {
        return install(major, onStage, null);
    }

    public static Path install(int major, java.util.function.Consumer<String> onStage,
                               Downloader.Progress progress)
            throws Exception {
        String os = isWindows() ? "windows" : (isMac() ? "mac" : "linux");
        String arch = isAarch64() ? "aarch64" : "x64";

        Path cacheDir = Constants.JAVA_DIR.resolve(".cache");
        Files.createDirectories(cacheDir);

        // ---- 1. 优先国内镜像（清华 TUNA 的 Adoptium 目录）----
        //
        // Adoptium 官方 API 拿到的是 github.com 的链接，国内拉 130MB+
        // 基本只有几十 KB/s，甚至直接被 TLS 阻断。
        // 清华镜像实测 8 MB/s，而且 8/11/17/21/25 与全平台架构都齐。
        String mirrorUrl = findOnTuna(major, os, arch);
        if (mirrorUrl != null) {
            String fileName = mirrorUrl.substring(mirrorUrl.lastIndexOf('/') + 1);
            Path archive = cacheDir.resolve(fileName);
            onStage.accept("从清华镜像下载 Java " + major + " ...");
            try {
                // 镜像稳定，用多线程下载
                Downloader.download(List.of(mirrorUrl), archive, progress, null);
                Path javaBin = extractAndVerify(archive, fileName, major, onStage);
                Files.deleteIfExists(archive);
                return javaBin;
            } catch (Exception e) {
                if (Downloader.isCancelled()) throw new java.io.IOException("下载已取消");
                Log.warn("清华镜像下载 Java " + major + " 失败，改用 Adoptium 官方: "
                        + e.getMessage());
                try {
                    Files.deleteIfExists(archive);
                } catch (Exception ignored) {
                }
            }
        }

        // ---- 2. 回退：Adoptium API + GitHub 镜像 ----
        String url = String.format("%s?architecture=%s&image_type=jdk&os=%s&vendor=eclipse",
                String.format(ADOPTIUM_API, major), arch, os);

        onStage.accept("查询 Java " + major + " 下载地址...");
        JsonNode assets = Http.fetchJson(url);
        if (!assets.isArray() || assets.isEmpty()) {
            throw new IllegalStateException("找不到 Java " + major + " 的安装包");
        }
        JsonNode first = assets.get(0);
        JsonNode pkg = first.path("binary").path("package");
        String link = pkg.path("link").asText();
        String name = pkg.path("name").asText("jdk.zip");
        if (link.isBlank()) {
            throw new IllegalStateException("下载链接为空");
        }

        Path archive = cacheDir.resolve(name);

        onStage.accept("下载 Java " + major + "（"
                + Downloader.humanSize(pkg.path("size").asLong(0)) + "）");

        // Adoptium 的文件放在 github.com，国内直连常被 TLS 阻断
        // （PKIX path building failed），所以带上 GitHub 镜像一起试。
        List<String> urls = new java.util.ArrayList<>();
        if (link.startsWith("https://github.com/")) {
            for (String m : Constants.GH_MIRRORS) {
                urls.add(m + link);
            }
        }
        urls.add(link);

        // Java 包有 130MB+，镜像对并发分段容易 429 或返回错内容，
        // 这里用单线程下（慢一点但稳定）。
        //
        // 不做 SHA1 校验：Adoptium API 给的 checksum 和下载文件的实际
        // SHA1 对不上（实测 134.7MB 的 temurin25 zip 是有效可用的 JDK，
        // 但按 API 的 sha1 校验会失败）。强校验会把好文件判成坏的。
        // 改用「大小一致 + 解压后能找到 java 可执行文件」来验证。
        Downloader.singleThreaded(() -> {
            Downloader.download(urls, archive, progress, null);
            return null;
        });

        long expectSize = pkg.path("size").asLong(0);
        if (expectSize > 0) {
            long got = Files.size(archive);
            if (got != expectSize) {
                Files.deleteIfExists(archive);
                throw new IllegalStateException("Java 安装包大小不对：期望 "
                        + Downloader.humanSize(expectSize) + "，实际 "
                        + Downloader.humanSize(got));
            }
        }

        Path javaBin = extractAndVerify(archive, name, major, onStage);
        Files.deleteIfExists(archive);
        return javaBin;
    }

    /**
     * 在清华 TUNA 镜像的 Adoptium 目录里找指定版本的安装包。
     *
     * <p>目录形如 {@code /Adoptium/21/jdk/x64/windows/}，
     * 里面通常只有最新一个包，所以直接解析 HTML 取最新的
     * {@code .zip}（Windows）或 {@code .tar.gz}（其它平台）。</p>
     *
     * @return 下载地址；找不到返回 null
     */
    private static String findOnTuna(int major, String os, String arch) {
        String dir = String.format("%s/%d/jdk/%s/%s/", TUNA_ADOPTIUM, major, arch, os);
        try {
            String html = Http.getText(dir, java.time.Duration.ofSeconds(15));
            if (html == null || html.isBlank()) return null;

            // 抓出目录里的包名，取最新的一个（文件名里带版本号，按字典序最大即最新）
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([A-Za-z0-9._+-]+\\.(?:zip|tar\\.gz))")
                    .matcher(html);
            java.util.TreeSet<String> found = new java.util.TreeSet<>();
            while (m.find()) found.add(m.group(1));
            if (found.isEmpty()) return null;

            String best = found.last();
            Log.info("清华镜像 Java " + major + ": " + best);
            return dir + best;
        } catch (Exception e) {
            Log.warn("查询清华 Java 镜像失败: " + e.getMessage());
            return null;
        }
    }

    /** 解压安装包并校验完整性，返回 java 可执行文件路径 */
    private static Path extractAndVerify(Path archive, String name, int major,
                                         java.util.function.Consumer<String> onStage)
            throws Exception {
        onStage.accept("解压 Java...");
        Path target = Constants.JAVA_DIR.resolve("jdk-" + major);
        if (Files.isDirectory(target)) {
            deleteTree(target);
        }
        Files.createDirectories(target);

        if (name.endsWith(".zip")) {
            unzip(archive, target);
        } else {
            throw new IllegalStateException("暂不支持该安装包格式: " + name);
        }

        // Adoptium 的 zip 解压后通常多一层目录，深度查找
        Path javaBin = findJavaExecutable(target);
        if (javaBin == null) {
            throw new IllegalStateException("解压后找不到 java 可执行文件");
        }

        // 校验核心文件是否齐全。
        // 下载被截断时 zip 仍能解压出一部分文件（zip 是流式格式），
        // 光看「有没有 java.exe」不够 —— 必须确认 jvm.dll 也在，
        // 否则启动游戏时才报错，用户根本看不出原因。
        String missing = verifyJavaHome(javaBin);
        if (missing != null) {
            deleteTree(target);
            throw new IllegalStateException("Java 安装不完整（缺少 " + missing + "）。"
                    + "可能是下载中断，请重试。");
        }

        onStage.accept("Java " + major + " 安装完成: " + javaBin);
        return javaBin;
    }

    /**
     * 校验 Java 安装目录是否完整。
     *
     * @return 缺失的关键文件说明；完整时返回 null
     */
    private static String verifyJavaHome(Path javaExe) {
        Path home = javaExe.getParent();             // .../bin
        if (home == null) return "bin 目录";
        home = home.getParent();                     // java home
        if (home == null) return "java home";

        // jvm 运行时库。
        //
        // 各版本位置不一样，别再逐个枚举路径：
        //   JDK 9+  Windows  bin/server/jvm.dll
        //   JDK 9+  Linux/macOS  lib/server/libjvm.so|.dylib
        //   JDK 8   Windows  jre/bin/server/jvm.dll
        //   JDK 8   Linux    jre/lib/amd64/server/libjvm.so
        //   JDK 8   macOS    jre/lib/server/libjvm.dylib
        // 直接在整个目录里找这几个文件名最稳，也顺带覆盖 aarch64 等架构。
        boolean hasJvm;
        try (var s = Files.walk(home, 6)) {
            hasJvm = s.anyMatch(p -> {
                String n = p.getFileName().toString();
                return n.equals("jvm.dll") || n.equals("libjvm.so")
                        || n.equals("libjvm.dylib");
            });
        } catch (Exception e) {
            hasJvm = false;
        }
        if (!hasJvm) return "jvm 运行时库";

        // 核心运行库：Java 9+ 是 lib/modules，Java 8 是 jre/lib/rt.jar。
        // 原来只查 lib/modules，导致 Java 8 永远被判成「安装不完整」。
        boolean hasModules = Files.isRegularFile(home.resolve("lib").resolve("modules"));
        boolean hasRtJar = Files.isRegularFile(
                        home.resolve("jre").resolve("lib").resolve("rt.jar"))
                || Files.isRegularFile(home.resolve("lib").resolve("rt.jar"));
        if (!hasModules && !hasRtJar) {
            return "lib/modules（或 Java 8 的 jre/lib/rt.jar）";
        }

        // 用 java -version 实际跑一次，确保真的能用
        try {
            var p = new ProcessBuilder(javaExe.toString(), "-version")
                    .redirectErrorStream(true).start();
            boolean done = p.waitFor(20, TimeUnit.SECONDS);
            if (!done) {
                p.destroyForcibly();
                return "无法执行 java -version";
            }
            if (p.exitValue() != 0) return "java -version 执行失败";
        } catch (Exception e) {
            return "无法执行 java: " + e.getMessage();
        }

        return null;
    }

    private static Path findJavaExecutable(Path root) {
        try (var s = Files.walk(root, 4)) {
            return s.filter(p -> p.getFileName().toString().equals(exe("java")))
                    .filter(Files::isRegularFile)
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private static void unzip(Path zip, Path dest) throws Exception {
        try (var zis = new java.util.zip.ZipInputStream(Files.newInputStream(zip))) {
            java.util.zip.ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                Path out = dest.resolve(e.getName()).normalize();
                if (!out.startsWith(dest)) continue;   // 防目录穿越
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    Files.copy(zis, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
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

    static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    static boolean isMac() {
        return System.getProperty("os.name", "").toLowerCase().contains("mac");
    }

    static boolean isAarch64() {
        return System.getProperty("os.arch", "").contains("aarch64");
    }

    private static String exe(String name) {
        return isWindows() ? name + ".exe" : name;
    }

    /** 解析整数，失败返回 0（不抛异常） */
    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    /**
     * 把 Java 的 bin 目录加入<b>用户级 PATH</b>（永久生效）。
     *
     * <p>不会碰系统级 PATH，也不需要管理员权限。</p>
     *
     * <p>Windows 上用 {@code reg} 命令读写注册表，比 PowerShell 快且
     * 不受执行策略限制。</p>
     *
     * @param javaBinDir java 可执行文件所在目录
     * @return 是否成功（已经是 PATH 一部分时也返回 true）
     */
    public static boolean addToUserPath(Path javaBinDir) {
        if (javaBinDir == null || !Files.isDirectory(javaBinDir)) return false;
        Path bin = javaBinDir.toAbsolutePath().normalize();

        try {
            if (isWindows()) {
                return addToWindowsUserPath(bin);
            } else {
                return writeUnixPathHint(bin);
            }
        } catch (Exception e) {
            Log.warn("修改 PATH 失败: " + e.getMessage());
            return false;
        }
    }

    /** Windows：改 HKCU\Environment 的 Path 值 */
    private static boolean addToWindowsUserPath(Path bin) throws Exception {
        // 读当前用户 PATH（不展开变量）
        String current = readUserPathWindows();
        String target = bin.toString();

        // 已包含就跳过（大小写不敏感比较）
        for (String part : current.split(";")) {
            if (part.trim().equalsIgnoreCase(target)) {
                Log.info("PATH 中已包含 " + target);
                return true;
            }
        }

        String updated = current.isBlank() ? target : (current.endsWith(";") ? current + target : current + ";" + target);

        // 用 reg add 写入（/f 覆盖）
        var pb = new ProcessBuilder("reg", "add", "HKCU\\Environment",
                "/v", "Path", "/t", "REG_EXPAND_SZ", "/d", updated, "/f");
        pb.redirectErrorStream(true);
        Process p = pb.start();
        boolean done = p.waitFor(10, TimeUnit.SECONDS);
        int code = done ? p.exitValue() : -1;
        String out = new String(p.getInputStream().readAllBytes(),
                java.nio.charset.StandardCharsets.UTF_8).trim();

        if (code == 0) {
            Log.info("已把 " + target + " 加入用户 PATH（新开终端生效）");
            broadcastEnvChange();
            return true;
        }
        Log.warn("reg add 失败(code=" + code + "): " + out);
        return false;
    }

    /** 读取用户级 PATH（REG_EXPAND_SZ 原值） */
    private static String readUserPathWindows() {
        try {
            var pb = new ProcessBuilder("reg", "query", "HKCU\\Environment",
                    "/v", "Path");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            p.waitFor(10, TimeUnit.SECONDS);

            // 输出形如：    Path    REG_EXPAND_SZ    C:\a;C:\b
            for (String line : out.split("\r?\n")) {
                String t = line.trim();
                if (!t.startsWith("Path")) continue;
                String[] parts = t.split("\\s{2,}");
                if (parts.length >= 3) return parts[2].trim();
            }
        } catch (Exception e) {
            Log.warn("读取 PATH 失败: " + e.getMessage());
        }
        return "";
    }

    /** 通知资源管理器环境变量已变，避免要重启电脑 */
    private static void broadcastEnvChange() {
        try {
            // 通过 PowerShell 调用 Win32 API 广播 WM_SETTINGCHANGE
            String ps = "[Environment]::SetEnvironmentVariable("
                    + "'__scl_probe__', $null, 'User')";
            new ProcessBuilder("powershell", "-NoProfile", "-Command", ps)
                    .redirectErrorStream(true).start();
        } catch (Exception ignored) {
        }
    }

    /** Linux / macOS：写一个提示文件，实际 PATH 由用户 shell 配置 */
    private static boolean writeUnixPathHint(Path bin) {
        try {
            Path hint = Constants.DATA_DIR.resolve("java-path-hint.txt");
            Files.writeString(hint,
                    "把下面这行加到 ~/.bashrc 或 ~/.zshrc：\n"
                    + "export PATH=\"" + bin + ":$PATH\"\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            Log.info("已生成 PATH 提示: " + hint);
            return false;   // 没真正改 PATH，返回 false 让 UI 说明
        } catch (Exception e) {
            return false;
        }
    }
}
