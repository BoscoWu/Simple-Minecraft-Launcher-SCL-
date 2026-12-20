package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Log;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.zip.ZipEntry;
import java.util.zip.ZipInputStream;

/**
 * 真正启动内网穿透：下载 frpc 并按提供商给的配置运行。
 */
public final class FrpRunner {

    private FrpRunner() {}

    private static final String FRP_VERSION = "0.61.2";

    /** 正在运行的隧道：key（provider + tunnelId）→ 进程 */
    private static final Map<String, Process> running = new LinkedHashMap<>();

    public static synchronized boolean isRunning(String key) {
        Process p = running.get(key);
        if (p == null) return false;
        if (!p.isAlive()) {
            running.remove(key);
            return false;
        }
        return true;
    }

    /** 停止某条隧道 */
    public static synchronized void stop(String key) {
        Process p = running.remove(key);
        if (p != null) {
            p.destroy();
            try {
                if (!p.waitFor(3, java.util.concurrent.TimeUnit.SECONDS)) {
                    p.destroyForcibly();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            Log.info("已停止隧道进程: " + key);
        }
    }

    /** 停止所有隧道（退出启动器 / 切换提供商时调用） */
    public static synchronized void stopAll() {
        for (String k : new ArrayList<>(running.keySet())) stop(k);
    }

    /**
     * 启动一条隧道。
     *
     * @param key        唯一标识（provider + 隧道 id）
     * @param configText frpc 配置文本（TOML）
     * @param log        日志回调
     */
    public static synchronized void start(String key, String configText,
                                          Consumer<String> log) throws Exception {
        if (isRunning(key)) {
            if (log != null) log.accept("[frpc] 这条隧道已经在运行");
            return;
        }
        if (configText == null || configText.isBlank()) {
            throw new IllegalStateException("配置内容为空");
        }
        Path exe = ensureFrpc();
        Path dir = Constants.DATA_DIR.resolve("frp");
        Files.createDirectories(dir);
        Path cfg = dir.resolve("config-" + key.replaceAll("[^A-Za-z0-9_-]", "_") + ".toml");
        Files.writeString(cfg, configText, StandardCharsets.UTF_8);
        Log.info("启动 frpc: " + exe + " -c " + cfg);

        ProcessBuilder pb = new ProcessBuilder(exe.toAbsolutePath().toString(),
                "-c", cfg.toAbsolutePath().toString());
        pb.directory(dir.toFile());
        pb.redirectErrorStream(true);
        Process p = pb.start();
        running.put(key, p);

        Thread reader = new Thread(() -> {
            try (BufferedReader br = new BufferedReader(
                    new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = br.readLine()) != null) {
                    if (log != null) log.accept("[frpc] " + line);
                }
            } catch (Exception e) {
                if (log != null) log.accept("[frpc] 读取输出失败: " + e.getMessage());
            }
        }, "frpc-log-" + key);
        reader.setDaemon(true);
        reader.start();

        // 等一会看进程是否立刻退出（配置错 / 认证失败时会这样）
        try {
            boolean exited = p.waitFor(1200, java.util.concurrent.TimeUnit.MILLISECONDS);
            if (exited) {
                int code = p.exitValue();
                running.remove(key);
                throw new IllegalStateException("frpc 启动后立即退出（退出码 " + code
                        + "），请看日志");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    // ---------------- frpc 下载 ----------------

    /** 确保 frpc 存在，返回可执行文件路径 */
    public static Path ensureFrpc() throws Exception {
        Path dir = Constants.DATA_DIR.resolve("frp");
        Files.createDirectories(dir);
        String exeName = isWindows() ? "frpc.exe" : "frpc";
        Path exe = dir.resolve(exeName);
        if (Files.isRegularFile(exe) && Files.size(exe) > 1_000_000) {
            return exe;
        }

        String asset = assetName();
        String url = "https://github.com/fatedier/frp/releases/download/v"
                + FRP_VERSION + "/" + asset;
        List<String> urls = new ArrayList<>();
        for (String m : Constants.GH_MIRRORS) {
            urls.add(m + url);
        }
        urls.add(url);

        Path archive = dir.resolve(asset);
        Log.info("下载 frpc: " + asset);
        Downloader.download(urls, archive, null, null);

        // 解压：zip 用 Java 自己解，tar.gz 用系统 tar
        Path extracted;
        if (asset.endsWith(".zip")) {
            extracted = unzip(archive, dir);
        } else {
            Process p = new ProcessBuilder("tar", "-xzf",
                    archive.toAbsolutePath().toString(),
                    "-C", dir.toAbsolutePath().toString())
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            if (!p.waitFor(120, java.util.concurrent.TimeUnit.SECONDS)
                    || p.exitValue() != 0) {
                throw new IllegalStateException("解压 frpc 失败: " + out.trim());
            }
            extracted = findFrpc(dir);
        }
        if (extracted == null || !Files.isRegularFile(extracted)) {
            throw new IllegalStateException("解压后没有找到 frpc 可执行文件");
        }
        if (!extracted.equals(exe)) {
            Files.copy(extracted, exe, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        }
        try { exe.toFile().setExecutable(true, false); } catch (Exception ignored) {}
        Files.deleteIfExists(archive);
        Log.info("frpc 已就绪: " + exe);
        return exe;
    }

    private static Path findFrpc(Path dir) throws Exception {
        String want = isWindows() ? "frpc.exe" : "frpc";
        try (var s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().equals(want))
                    .findFirst().orElse(null);
        }
    }

    private static Path unzip(Path zip, Path dir) throws Exception {
        try (ZipInputStream zis = new ZipInputStream(Files.newInputStream(zip))) {
            ZipEntry e;
            while ((e = zis.getNextEntry()) != null) {
                Path out = dir.resolve(e.getName()).normalize();
                if (!out.startsWith(dir)) continue;
                if (e.isDirectory()) {
                    Files.createDirectories(out);
                } else {
                    Files.createDirectories(out.getParent());
                    try (var os = Files.newOutputStream(out)) {
                        zis.transferTo(os);
                    }
                }
                zis.closeEntry();
            }
        }
        return findFrpc(dir);
    }

    private static String assetName() {
        String os = System.getProperty("os.name", "").toLowerCase();
        String arch = System.getProperty("os.arch", "").toLowerCase();
        String a;
        if (arch.contains("aarch64") || arch.contains("arm64")) {
            a = "arm64";
        } else if (arch.contains("arm")) {
            a = "arm";
        } else if (arch.contains("64")) {
            a = "amd64";
        } else {
            a = "386";
        }
        String plat;
        if (os.contains("win")) {
            plat = "windows";
            return "frp_" + FRP_VERSION + "_" + plat + "_" + a + ".zip";
        } else if (os.contains("mac")) {
            plat = "darwin";
        } else {
            plat = "linux";
        }
        return "frp_" + FRP_VERSION + "_" + plat + "_" + a + ".tar.gz";
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
