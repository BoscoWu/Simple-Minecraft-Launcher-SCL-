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


public final class JavaManager {

    
    public record JavaInfo(String path, String version, String vendor, int major) {
        @Override
        public String toString() {
            return "Java " + major + " (" + vendor + ")  " + path;
        }
    }

    private static final String ADOPTIUM_API =
            "https://api.adoptium.net/v3/assets/latest/%d/hotspot";

    


    private static final String TUNA_ADOPTIUM =
            "https://mirrors.tuna.tsinghua.edu.cn/Adoptium";

    


    public static List<JavaInfo> detectAll() {
        List<JavaInfo> found = new ArrayList<>();

        List<String> candidates = new ArrayList<>();
        String javaHome = System.getenv("JAVA_HOME");
        if (javaHome != null && !javaHome.isBlank()) {
            candidates.add(Path.of(javaHome, "bin", exe("java")).toString());
        }
        
        candidates.add("java");
        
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
        
        
        
        
        candidates.addAll(installedJavaExecutables());

        
        
        
        candidates.addAll(bundledRuntimes());

        for (String c : candidates) {
            JavaInfo probed = probe(c);
            if (probed == null) continue;
            
            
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

    


    private static String toAbsoluteJavaPath(String path) {
        try {
            Path p = Path.of(path);
            if (p.isAbsolute()) {
                return Files.isRegularFile(p) ? p.toAbsolutePath().toString() : path;
            }
            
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

    


    public static boolean usableForGame(JavaInfo info) {
        if (info == null) return false;
        int n = countModules(info.path());
        return n >= 40;   
    }

    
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

    


    private static List<String> installedJavaExecutables() {
        List<String> out = new ArrayList<>();
        Path root = Constants.JAVA_DIR;
        if (!Files.isDirectory(root)) return out;

        String want = exe("java");
        try (var s = Files.walk(root, 5)) {
            s.filter(Files::isRegularFile)
             .filter(p -> p.getFileName().toString().equals(want))
             
             .filter(p -> p.getParent() != null
                     && "bin".equals(p.getParent().getFileName().toString()))
             
             .filter(p -> !p.toString().contains(".cache"))
             .forEach(p -> out.add(p.toAbsolutePath().toString()));
        } catch (Exception e) {
            Log.warn("扫描已安装 Java 失败: " + e.getMessage());
        }
        return out;
    }

    


    private static List<String> bundledRuntimes() {
        List<String> out = new ArrayList<>();

        
        String jreDir = System.getProperty("scl.jre.dir");
        if (jreDir != null && !jreDir.isBlank()) {
            out.add(Path.of(jreDir, "bin", exe("java")).toString());
        }

        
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

        
        try {
            String home = System.getProperty("java.home");
            if (home != null && !home.isBlank()) {
                Path p = Path.of(home, "bin", exe("java"));
                if (Files.isRegularFile(p)) out.add(p.toString());
            }
        } catch (Exception ignored) {}

        return out;
    }

    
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
            
            
            
            
            
            
            var m = java.util.regex.Pattern
                    .compile("\"([0-9][0-9A-Za-z._+-]*)\"")
                    .matcher(text);
            if (m.find()) {
                version = m.group(1);
                
                String[] parts = version.split("[._+-]");
                String first = parts.length > 0 ? parts[0] : "";
                if (parts.length >= 2 && "1".equals(first)) {
                    
                    major = parseIntSafe(parts[1]);
                } else {
                    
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

    
    public static int requiredJavaMajor(String mcVersion) {
        try {
            String[] p = mcVersion.replaceAll("[^0-9.]", " ").trim().split("\\s+")[0].split("\\.");
            int minor = Integer.parseInt(p.length > 1 ? p[1] : "0");
            if (minor >= 20 && !mcVersion.contains("1.20.0") && !mcVersion.equals("1.20")) {
                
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

    


    public static int requiredJavaFromJson(com.fasterxml.jackson.databind.JsonNode vjson) {
        if (vjson == null) return -1;
        int major = vjson.path("javaVersion").path("majorVersion").asInt(-1);
        return major;
    }

    


    public static int requiredJavaMajor(String mcVersion,
            com.fasterxml.jackson.databind.JsonNode vjson) {
        int fromJson = requiredJavaFromJson(vjson);
        if (fromJson > 0) return fromJson;
        return requiredJavaMajor(mcVersion);
    }

    


    public static JavaInfo pickBest(List<JavaInfo> all, int requiredMajor) {
        if (all.isEmpty()) return null;

        JavaInfo bestFull = null;      
        JavaInfo bestAny = null;       

        for (JavaInfo j : all) {
            if (j.major() < requiredMajor) continue;

            if (bestAny == null || j.major() < bestAny.major()) {
                bestAny = j;
            }

            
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

        
        
        
        
        
        String mirrorUrl = findOnTuna(major, os, arch);
        if (mirrorUrl != null) {
            String fileName = mirrorUrl.substring(mirrorUrl.lastIndexOf('/') + 1);
            Path archive = cacheDir.resolve(fileName);
            onStage.accept("从清华镜像下载 Java " + major + " ...");
            try {
                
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

        
        
        List<String> urls = new java.util.ArrayList<>();
        if (link.startsWith("https://github.com/")) {
            for (String m : Constants.GH_MIRRORS) {
                urls.add(m + link);
            }
        }
        urls.add(link);

        
        
        
        
        
        
        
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

    


    private static String findOnTuna(int major, String os, String arch) {
        String dir = String.format("%s/%d/jdk/%s/%s/", TUNA_ADOPTIUM, major, arch, os);
        try {
            String html = Http.getText(dir, java.time.Duration.ofSeconds(15));
            if (html == null || html.isBlank()) return null;

            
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

        
        Path javaBin = findJavaExecutable(target);
        if (javaBin == null) {
            throw new IllegalStateException("解压后找不到 java 可执行文件");
        }

        
        
        
        
        String missing = verifyJavaHome(javaBin);
        if (missing != null) {
            deleteTree(target);
            throw new IllegalStateException("Java 安装不完整（缺少 " + missing + "）。"
                    + "可能是下载中断，请重试。");
        }

        onStage.accept("Java " + major + " 安装完成: " + javaBin);
        return javaBin;
    }

    


    private static String verifyJavaHome(Path javaExe) {
        Path home = javaExe.getParent();             
        if (home == null) return "bin 目录";
        home = home.getParent();                     
        if (home == null) return "java home";

        
        
        
        
        
        
        
        
        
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

        
        
        boolean hasModules = Files.isRegularFile(home.resolve("lib").resolve("modules"));
        boolean hasRtJar = Files.isRegularFile(
                        home.resolve("jre").resolve("lib").resolve("rt.jar"))
                || Files.isRegularFile(home.resolve("lib").resolve("rt.jar"));
        if (!hasModules && !hasRtJar) {
            return "lib/modules（或 Java 8 的 jre/lib/rt.jar）";
        }

        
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
                if (!out.startsWith(dest)) continue;   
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

    
    private static int parseIntSafe(String s) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return 0;
        }
    }

    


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

    
    private static boolean addToWindowsUserPath(Path bin) throws Exception {
        
        String current = readUserPathWindows();
        String target = bin.toString();

        
        for (String part : current.split(";")) {
            if (part.trim().equalsIgnoreCase(target)) {
                Log.info("PATH 中已包含 " + target);
                return true;
            }
        }

        String updated = current.isBlank() ? target : (current.endsWith(";") ? current + target : current + ";" + target);

        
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

    
    private static String readUserPathWindows() {
        try {
            var pb = new ProcessBuilder("reg", "query", "HKCU\\Environment",
                    "/v", "Path");
            pb.redirectErrorStream(true);
            Process p = pb.start();
            String out = new String(p.getInputStream().readAllBytes(),
                    java.nio.charset.StandardCharsets.UTF_8);
            p.waitFor(10, TimeUnit.SECONDS);

            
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

    
    private static void broadcastEnvChange() {
        try {
            
            String ps = "[Environment]::SetEnvironmentVariable("
                    + "'__scl_probe__', $null, 'User')";
            new ProcessBuilder("powershell", "-NoProfile", "-Command", ps)
                    .redirectErrorStream(true).start();
        } catch (Exception ignored) {
        }
    }

    
    private static boolean writeUnixPathHint(Path bin) {
        try {
            Path hint = Constants.DATA_DIR.resolve("java-path-hint.txt");
            Files.writeString(hint,
                    "把下面这行加到 ~/.bashrc 或 ~/.zshrc：\n"
                    + "export PATH=\"" + bin + ":$PATH\"\n",
                    java.nio.charset.StandardCharsets.UTF_8);
            Log.info("已生成 PATH 提示: " + hint);
            return false;   
        } catch (Exception e) {
            return false;
        }
    }
}
