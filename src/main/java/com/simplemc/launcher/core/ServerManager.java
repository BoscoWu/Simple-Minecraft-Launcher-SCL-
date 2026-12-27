package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Http;
import com.simplemc.launcher.util.Log;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 服务器管理：安装、启动、EULA、控制台、停止、删除。
 */
public final class ServerManager {

    public enum ServerType {
        VANILLA("vanilla"), PAPER("paper"), PURPUR("purpur"), SPIGOT("spigot"),
        LEAVES("leaves"), FABRIC("fabric"), QUILT("quilt"), FOLIA("folia"),
        VELOCITY("velocity"), BUNGEECORD("bungeecord");
        public final String id;
        ServerType(String id) { this.id = id; }
        public static ServerType of(String s) {
            for (ServerType t : values()) {
                if (t.id.equalsIgnoreCase(s)) return t;
            }
            return VANILLA;
        }
    }

    private final Path serverRoot;
    private Process process;
    private Path currentJar;
    private String currentServerId;
    private final List<Consumer<String>> logListeners = new ArrayList<>();
    private final List<Runnable> exitListeners = new ArrayList<>();

    public ServerManager(Path serverRoot) {
        this.serverRoot = serverRoot;
    }

    // ---------------- 列表 ----------------

    public List<String> listServers() {
        List<String> out = new ArrayList<>();
        if (!Files.isDirectory(serverRoot)) return out;
        try (var s = Files.list(serverRoot)) {
            s.filter(Files::isDirectory)
                    .map(p -> p.getFileName().toString())
                    .sorted()
                    .forEach(out::add);
        } catch (Exception e) {
            Log.warn("枚举服务器失败: " + e.getMessage());
        }
        return out;
    }

    public Path serverDir(String id) {
        return serverRoot.resolve(id);
    }

    public long serverSize(String id) {
        Path dir = serverDir(id);
        if (!Files.isDirectory(dir)) return 0;
        try (var s = Files.walk(dir)) {
            return s.filter(Files::isRegularFile)
                    .mapToLong(p -> {
                        try { return Files.size(p); } catch (Exception e) { return 0; }
                    }).sum();
        } catch (Exception e) {
            return 0;
        }
    }

    // ---------------- 安装 ----------------

    /**
     * 安装服务端。
     *
     * @return 服务器 ID（目录名）
     */
    public String install(ServerType type, String mcVersion, String maxMem, String minMem,
                          Consumer<String> stage) throws Exception {
        return install(type, mcVersion, maxMem, minMem, stage, null);
    }

    public String install(ServerType type, String mcVersion, String maxMem, String minMem,
                          Consumer<String> stage, Downloader.Progress progress) throws Exception {
        stage.accept("准备安装 " + type.id + " 服务端 " + mcVersion + " ...");

        String id = type.id + "-" + mcVersion;
        Path dir = serverDir(id);
        Files.createDirectories(dir);

        String jarName = type.id + "-" + mcVersion + ".jar";
        Path jarPath = dir.resolve(jarName);

        // 所有服务端都走 MSL 镜像 API（v4）：
        //   GET /download/server/{server}/{version} → { url, sha256? }
        // 拿到的地址带校验值就校验，没有就跳过。
        MslApi.DownloadInfo dl = MslApi.download(type.id, mcVersion);
        Log.info("MSL 服务端下载地址: " + dl.url());
        stage.accept("正在从 MSL 镜像下载 " + type.id + " " + mcVersion + " ...");
        Downloader.download(List.of(dl.url()), jarPath, progress, null);
        if (dl.sha256() != null && !dl.sha256().isBlank()) {
            String got = sha256(jarPath);
            if (!got.equalsIgnoreCase(dl.sha256())) {
                Files.deleteIfExists(jarPath);
                throw new java.io.IOException("SHA256 校验失败: 期望 "
                        + dl.sha256() + " 实际 " + got);
            }
            Log.info("SHA256 校验通过");
        }

        // 写 eula.txt（默认 false，首次启动时由界面询问）
        Path eula = dir.resolve("eula.txt");
        if (!Files.isRegularFile(eula)) {
            Files.writeString(eula,
                    "# By changing the setting below to TRUE you are indicating "
                    + "your agreement to our EULA (https://aka.ms/MinecraftEULA).\n"
                    + "eula=false\n", StandardCharsets.UTF_8);
        }

        // server.properties 基础配置
        Path props = dir.resolve("server.properties");
        if (!Files.isRegularFile(props)) {
            Files.writeString(props,
                    "server-port=25565\nmotd=A Minecraft Server\nmax-players=20\n"
                    + "online-mode=true\ngamemode=survival\ndifficulty=easy\n"
                    + "level-name=world\npvp=true\n", StandardCharsets.UTF_8);
        }

        // server_info.json
        String info = Http.MAPPER.writeValueAsString(java.util.Map.of(
                "type", type.id,
                "mc_version", mcVersion,
                "jar", jarName,
                "max_mem", maxMem,
                "min_mem", minMem));
        Files.writeString(dir.resolve("server_info.json"), info, StandardCharsets.UTF_8);

        // 启动脚本
        writeStartScript(dir, jarName, maxMem, minMem);

        stage.accept("服务端安装完成: " + id);
        Log.info("服务端 " + id + " 安装完成");
        return id;
    }

    private void writeStartScript(Path dir, String jarName, String maxMem, String minMem)
            throws Exception {
        if (isWindows()) {
            String bat = "@echo off\r\n"
                    + "java -Xmx" + maxMem + " -Xms" + minMem + " -jar " + jarName + " nogui\r\n"
                    + "pause\r\n";
            Files.writeString(dir.resolve("start.bat"), bat, StandardCharsets.UTF_8);
        } else {
            String sh = "#!/bin/sh\n"
                    + "java -Xmx" + maxMem + " -Xms" + minMem + " -jar " + jarName + " nogui\n";
            Path p = dir.resolve("start.sh");
            Files.writeString(p, sh, StandardCharsets.UTF_8);
            try { p.toFile().setExecutable(true); } catch (Exception ignored) {}
        }
    }

    private static String sha256(Path file) {
        try (var in = Files.newInputStream(file)) {
            var md = java.security.MessageDigest.getInstance("SHA-256");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte x : md.digest()) sb.append(String.format("%02x", x));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
    // ---------------- EULA ----------------

    public static boolean eulaAccepted(Path serverDir) {
        Path eula = serverDir.resolve("eula.txt");
        if (!Files.isRegularFile(eula)) return false;
        try {
            for (String line : Files.readAllLines(eula, StandardCharsets.UTF_8)) {
                String s = line.trim().toLowerCase();
                if (s.startsWith("#") || !s.contains("=")) continue;
                if (s.replace(" ", "").startsWith("eula=")) {
                    return s.split("=", 2)[1].trim().equals("true");
                }
            }
        } catch (Exception ignored) {}
        return false;
    }

    public static void setEula(Path serverDir, boolean accept) throws Exception {
        Files.createDirectories(serverDir);
        Files.writeString(serverDir.resolve("eula.txt"),
                "# By changing the setting below to TRUE you are indicating "
                + "your agreement to our EULA (https://aka.ms/MinecraftEULA).\n"
                + "eula=" + (accept ? "true" : "false") + "\n",
                StandardCharsets.UTF_8);
    }

    // ---------------- 启动 / 停止 ----------------

    public void addLogListener(Consumer<String> l) { logListeners.add(l); }
    public void addExitListener(Runnable r) { exitListeners.add(r); }

    private void emitLog(String line) {
        for (Consumer<String> l : logListeners) {
            try { l.accept(line); } catch (Exception ignored) {}
        }
    }

    public boolean isRunning() {
        return process != null && process.isAlive();
    }

    public String currentServerId() { return currentServerId; }

    /** 启动服务器 */
    public void start(String serverId, String javaBin, String maxMem, String minMem)
            throws Exception {
        Path dir = serverDir(serverId);
        if (!Files.isDirectory(dir)) {
            throw new IllegalStateException("服务器目录不存在: " + serverId);
        }
        Path jar = findServerJar(dir);
        if (jar == null) {
            throw new IllegalStateException("服务器目录里没有 jar 文件");
        }

        currentJar = jar;
        currentServerId = serverId;

        List<String> cmd = new ArrayList<>();
        cmd.add(javaBin);
        cmd.add("-Xmx" + maxMem);
        cmd.add("-Xms" + minMem);
        cmd.add("-jar");
        cmd.add(jar.toAbsolutePath().toString());
        cmd.add("nogui");

        emitLog("[系统] 启动服务器 " + serverId);
        Log.info("启动服务器: " + String.join(" ", cmd));

        ProcessBuilder pb = new ProcessBuilder(cmd);
        pb.directory(dir.toFile());
        pb.redirectErrorStream(true);
        process = pb.start();

        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(process.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    emitLog(line);
                }
            } catch (Exception ignored) {
            } finally {
                // 服务器关闭后写一行「服务器已关闭」到 logs/latest.log，
                // 这样「日志」页和仪表盘的「日志输出」都能看到（包括重新打开页面时）
                try {
                    long ts = System.currentTimeMillis();
                    String time = java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss")
                            .format(java.time.Instant.ofEpochMilli(ts)
                                    .atZone(java.time.ZoneId.systemDefault()));
                    appendServerLogLine(dir, "[" + time + "] [系统] 服务器已关闭");
                } catch (Exception ignored) {
                }
                emitLog("[系统] 服务器已关闭");
                for (Runnable rr : exitListeners) {
                    try { rr.run(); } catch (Exception ignored) {}
                }
            }
        }, "server-log-reader");
        reader.setDaemon(true);
        reader.start();
    }

    /** 往服务器的 logs/latest.log 追加一行（文件不存在则创建） */
    private static void appendServerLogLine(Path dir, String line) {
        try {
            Path logs = dir.resolve("logs");
            Files.createDirectories(logs);
            Files.writeString(logs.resolve("latest.log"),
                    line + System.lineSeparator(), StandardCharsets.UTF_8,
                    java.nio.file.StandardOpenOption.CREATE,
                    java.nio.file.StandardOpenOption.APPEND);
        } catch (Exception e) {
            Log.warn("写入服务器日志失败: " + e.getMessage());
        }
    }

    private Path findServerJar(Path dir) {
        try (var s = Files.list(dir)) {
            List<Path> jars = s.filter(p -> p.toString().endsWith(".jar"))
                    .sorted().toList();
            // 优先不含 installer 的
            for (Path j : jars) {
                if (!j.getFileName().toString().toLowerCase().contains("installer")) {
                    return j;
                }
            }
            return jars.isEmpty() ? null : jars.get(0);
        } catch (Exception e) {
            return null;
        }
    }

    /** 发送命令到服务器控制台 */
    public void sendCommand(String cmd) {
        if (!isRunning()) {
            emitLog("[系统] 服务器未运行");
            return;
        }
        try {
            OutputStream os = process.getOutputStream();
            os.write((cmd + "\n").getBytes(StandardCharsets.UTF_8));
            os.flush();
            emitLog("> " + cmd);
        } catch (Exception e) {
            emitLog("[系统] 发送命令失败: " + e.getMessage());
        }
    }

    /**
     * 停止服务器：先发 stop 优雅关闭，超时再强制结束进程树。
     */
    public void stop() {
        if (process == null) {
            emitLog("[系统] 没有正在运行的服务器进程");
            return;
        }
        if (!process.isAlive()) {
            process = null;
            return;
        }
        emitLog("[系统] 正在停止服务器...");
        long pid = process.pid();

        boolean graceful = false;
        try {
            sendCommand("stop");
            graceful = process.waitFor(8, TimeUnit.SECONDS);
        } catch (Exception ignored) {
        }

        if (!graceful) {
            killTree(pid);
        }
        // 兜底：按 jar 名清理残留
        killLeftoverJava();
        process = null;
        currentJar = null;
        emitLog("[系统] 服务器已停止");
    }

    /** 强制结束进程树 */
    private void killTree(long pid) {
        try {
            if (isWindows()) {
                new ProcessBuilder("taskkill", "/F", "/T", "/PID", String.valueOf(pid))
                        .redirectErrorStream(true)
                        .start().waitFor(15, TimeUnit.SECONDS);
                Log.info("已强制结束进程树 PID=" + pid);
            } else {
                try {
                    new ProcessBuilder("kill", "-9", "-" + pid).start()
                            .waitFor(10, TimeUnit.SECONDS);
                } catch (Exception e) {
                    new ProcessBuilder("kill", "-9", String.valueOf(pid)).start();
                }
            }
        } catch (Exception e) {
            Log.warn("强制结束进程失败: " + e.getMessage());
            try { process.destroyForcibly(); } catch (Exception ignored) {}
        }
    }

    /** 清理命令行中含该 jar 的残留 java 进程 */
    private void killLeftoverJava() {
        if (!isWindows() || currentJar == null) return;
        String jarName = currentJar.getFileName().toString();
        try {
            Process p = new ProcessBuilder("powershell", "-NoProfile", "-Command",
                    "Get-CimInstance Win32_Process -Filter \"Name='java.exe'\" | "
                    + "Where-Object { $_.CommandLine -and $_.CommandLine.Contains('"
                    + jarName + "') } | ForEach-Object { $_.ProcessId }")
                    .redirectErrorStream(true).start();
            String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
            p.waitFor(20, TimeUnit.SECONDS);
            for (String line : out.split("\\R")) {
                String pid = line.trim();
                if (pid.matches("\\d+")) {
                    new ProcessBuilder("taskkill", "/F", "/T", "/PID", pid)
                            .start().waitFor(10, TimeUnit.SECONDS);
                    Log.info("清理残留 java 进程 PID=" + pid);
                }
            }
        } catch (Exception e) {
            Log.warn("清理残留进程失败: " + e.getMessage());
        }
    }

    // ---------------- 删除 ----------------

    public boolean delete(String serverId) {
        Path dir = serverDir(serverId);
        if (!Files.isDirectory(dir)) return false;

        // 如果正在运行的是这个服务器，先停掉
        if (isRunning() && serverId.equals(currentServerId)) {
            stop();
        }
        if (currentJar != null) {
            killLeftoverJava();
        }

        for (int attempt = 0; attempt < 5; attempt++) {
            try (var s = Files.walk(dir)) {
                s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                    try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                });
                Log.info("已删除服务器 " + serverId);
                return true;
            } catch (Exception e) {
                try { Thread.sleep(400L * (attempt + 1)); } catch (Exception ignored) {}
            }
        }
        return !Files.exists(dir);
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }
}
