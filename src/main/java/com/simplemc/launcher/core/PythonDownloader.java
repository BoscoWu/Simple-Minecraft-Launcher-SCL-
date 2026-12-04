package com.simplemc.launcher.core;

import com.fasterxml.jackson.databind.JsonNode;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import com.simplemc.launcher.util.PyBridge;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 下载器：委托给 Python（minecraft-launcher-lib）执行。
 *
 * <p><b>为什么改成 Python</b>：</p>
 * <ul>
 *   <li>minecraft-launcher-lib 已经处理好原版安装的全部细节
 *       （资源索引、natives 解压、libraries、Java 运行时）</li>
 *   <li>线程池并发下载比原来快：实测 1.20.1 全量 135 秒 / 5.9 MB/s</li>
 *   <li>下载跑在独立进程，启动器本身的内存不涨</li>
 * </ul>
 *
 * <p>通信协议是「流式 JSON 行」：Python 每完成一步就往 stdout 写一行
 * JSON，这里实时读出来转成进度回调。</p>
 */
public final class PythonDownloader {

    private PythonDownloader() {}

    /** 进度回调：消息 + 当前/总数（总数为 0 表示不确定） */
    public interface Progress {
        void onProgress(String message, long current, long total);
    }

    private static volatile Path scriptPath;

    /**
     * 确保脚本已释放到磁盘。
     */
    private static Path ensureScript() throws Exception {
        Path p = scriptPath;
        if (p != null && Files.isRegularFile(p)) return p;

        synchronized (PythonDownloader.class) {
            if (scriptPath != null && Files.isRegularFile(scriptPath)) return scriptPath;
            Path dir = Constants.DATA_DIR.resolve("py");
            Files.createDirectories(dir);
            Path target = dir.resolve("scl_downloader.py");
            try (InputStream in = PythonDownloader.class
                    .getResourceAsStream("/py/scl_downloader.py")) {
                if (in == null) {
                    throw new IllegalStateException("jar 里找不到 scl_downloader.py");
                }
                Files.write(target, in.readAllBytes());
            }
            scriptPath = target;
            return target;
        }
    }

    /** Python 是否可用于下载（需要 minecraft-launcher-lib） */
    public static boolean isAvailable() {
        if (!PyBridge.isAvailable()) return false;
        return PyBridge.call("{\"action\":\"check_mll\"}") != null
                || hasLauncherLib();
    }

    private static volatile Boolean mllOk;

    /** 检测 minecraft-launcher-lib 是否已安装 */
    public static boolean hasLauncherLib() {
        if (mllOk != null) return mllOk;
        synchronized (PythonDownloader.class) {
            if (mllOk != null) return mllOk;
            try {
                String exe = PyBridge.pythonExecutable();
                if (exe == null) {
                    mllOk = false;
                    return false;
                }
                Process p = new ProcessBuilder(exe, "-c",
                        "import minecraft_launcher_lib; print('OK')")
                        .redirectErrorStream(true).start();
                String out = new String(p.getInputStream().readAllBytes(),
                        StandardCharsets.UTF_8);
                boolean done = p.waitFor(15, TimeUnit.SECONDS);
                mllOk = done && p.exitValue() == 0 && out.contains("OK");
                Log.info("minecraft-launcher-lib: " + (mllOk ? "可用" : "不可用"));
            } catch (Exception e) {
                Log.warn("检测 minecraft-launcher-lib 失败: " + e.getMessage());
                mllOk = false;
            }
            return mllOk;
        }
    }

    /**
     * 执行一次下载任务。
     *
     * @param request  请求（action / mc_version / ...）
     * @param progress 进度回调
     * @throws Exception 失败时抛出，异常信息里带 Python 的报错
     */
    public static void run(com.fasterxml.jackson.databind.node.ObjectNode request,
                           Progress progress) throws Exception {
        Path script = ensureScript();
        String exe = PyBridge.pythonExecutable();
        if (exe == null) throw new IllegalStateException("没有可用的 Python");

        request.put("mc_dir", Constants.MC_DIR.toAbsolutePath().toString());
        String json = request.toString();
        Log.info("Python 下载: " + shorten(json, 300));

        ProcessBuilder pb = new ProcessBuilder(exe, "-E", script.toString());
        pb.redirectErrorStream(false);
        pb.environment().put("PYTHONIOENCODING", "utf-8");
        pb.environment().put("PYTHONUTF8", "1");

        Process p = pb.start();

        // 异步读 stdout（流式），同时写 stdin 防止管道阻塞
        final StringBuilder errBuf = new StringBuilder();
        final String[] error = {null};
        final long[] lastEmit = {0};

        Thread errReader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(
                    new InputStreamReader(p.getErrorStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) {
                    errBuf.append(line).append('\n');
                }
            } catch (Exception ignored) {}
        }, "py-dl-stderr");
        errReader.setDaemon(true);
        errReader.start();

        Thread writer = new Thread(() -> {
            try (OutputStream os = p.getOutputStream()) {
                os.write(json.getBytes(StandardCharsets.UTF_8));
                os.flush();
            } catch (Exception ignored) {}
        }, "py-dl-stdin");
        writer.setDaemon(true);
        writer.start();

        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                if (line.isBlank()) continue;
                JsonNode ev;
                try {
                    ev = com.simplemc.launcher.util.Http.MAPPER.readTree(line);
                } catch (Exception e) {
                    continue;
                }
                String kind = ev.path("event").asText("");
                switch (kind) {
                    case "progress" -> {
                        String msg = ev.path("message").asText("");
                        long cur = ev.path("current").asLong(0);
                        long total = ev.path("total").asLong(0);
                        if (progress != null) progress.onProgress(msg, cur, total);
                    }
                    case "done" -> Log.info("Python 下载完成，耗时 "
                            + ev.path("elapsed").asText("?") + " 秒");
                    case "error" -> {
                        error[0] = ev.path("error").asText("未知错误");
                        String trace = ev.path("trace").asText("");
                        if (!trace.isBlank()) Log.error("Python 下载出错", 
                                new RuntimeException(trace));
                    }
                    default -> {}
                }
            }
        }

        // 等进程结束，最长 30 分钟
        if (!p.waitFor(30, TimeUnit.MINUTES)) {
            p.destroyForcibly();
            throw new IllegalStateException("下载超时（超过 30 分钟）");
        }
        errReader.join(2000);

        if (error[0] != null) {
            throw new IllegalStateException(error[0]);
        }
        if (p.exitValue() != 0) {
            String err = errBuf.toString().trim();
            if (err.length() > 1500) err = err.substring(err.length() - 1500);
            throw new IllegalStateException("下载失败 (exit " + p.exitValue() + ")"
                    + (err.isEmpty() ? "" : ":\n" + err));
        }
    }

    // ---------------- 便捷方法 ----------------

    /** 安装原版 */
    public static void installVanilla(String mcVersion, Progress progress)
            throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_vanilla");
        req.put("mc_version", mcVersion);
        fillSource(req);
        run(req, progress);
    }

    /** 安装加载器（fabric / quilt / forge） */
    public static void installLoader(String loader, String mcVersion,
                                     String loaderVersion, String javaPath,
                                     Progress progress) throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_loader");
        req.put("loader", loader);
        req.put("mc_version", mcVersion);
        req.put("loader_version", loaderVersion == null ? "" : loaderVersion);
        req.put("java", javaPath == null ? "" : javaPath);
        fillSource(req);
        run(req, progress);
    }

    /** 安装 NeoForge */
    public static void installNeoForge(String mcVersion, String loaderVersion,
                                       String javaPath, Progress progress) throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_neoforge");
        req.put("mc_version", mcVersion);
        req.put("loader_version", loaderVersion == null ? "" : loaderVersion);
        req.put("java", javaPath == null ? "" : javaPath);
        fillSource(req);
        run(req, progress);
    }

    /** 安装 Modrinth 整合包 */
    public static void installMrpack(Path mrpack, Progress progress) throws Exception {
        var req = com.simplemc.launcher.util.Http.MAPPER.createObjectNode();
        req.put("action", "install_mrpack");
        req.put("mrpack", mrpack.toAbsolutePath().toString());
        fillSource(req);
        run(req, progress);
    }

    private static void fillSource(com.fasterxml.jackson.databind.node.ObjectNode req) {
        req.put("source", downloadSource());
        req.put("workers", downloadWorkers());
    }

    /** 当前的下载源：official / bmclapi */
    public static String downloadSource() {
        try {
            String v = new com.simplemc.launcher.util.Config()
                    .getString("download_source");
            // 兼容旧值：中文或 "自动" 都按官方处理
            if (v == null || v.isBlank() || v.contains("自动")
                    || v.contains("官方")) {
                return "official";
            }
            if (v.toLowerCase().contains("bmcl")) return "bmclapi";
            return "official";
        } catch (Exception e) {
            return "official";
        }
    }

    /** 并发线程数 */
    public static int downloadWorkers() {
        try {
            String v = new com.simplemc.launcher.util.Config()
                    .getString("download_threads");
            int n = Integer.parseInt(v.replaceAll("\\D", ""));
            return Math.max(4, Math.min(64, n == 0 ? 32 : n));
        } catch (Exception e) {
            return 32;
        }
    }

    private static String shorten(String s, int n) {
        return s.length() <= n ? s : s.substring(0, n) + "...";
    }
}
