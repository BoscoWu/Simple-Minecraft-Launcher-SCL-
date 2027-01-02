package com.simplemc.launcher.util;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;


public final class PyBridge {

    private static final ObjectMapper MAPPER = new ObjectMapper();
    
    private static final int TIMEOUT_SECONDS = 20;

    
    private static volatile Boolean available;
    private static volatile String pythonExe;
    private static volatile Path scriptPath;
    private static volatile boolean hasPillow;

    private PyBridge() {}

    
    public static boolean isAvailable() {
        if (available == null) {
            synchronized (PyBridge.class) {
                if (available == null) {
                    detect();
                }
            }
        }
        return Boolean.TRUE.equals(available);
    }

    
    public static String pythonVersion() {
        if (!isAvailable()) return null;
        JsonNode r = call("{\"action\":\"ping\"}");
        if (r == null || !r.path("ok").asBoolean(false)) return null;
        return r.path("version").asText();
    }

    private static void detect() {
        
        List<String> candidates = new ArrayList<>();
        String env = System.getenv("SCL_PYTHON");
        if (env != null && !env.isBlank()) candidates.add(env);
        for (String name : new String[]{"python", "python3", "py"}) {
            String found = which(name);
            if (found != null && !candidates.contains(found)) candidates.add(found);
        }

        
        scriptPath = extractScript();
        if (scriptPath == null) {
            available = false;
            Log.warn("Python 桥：脚本释放失败，将只使用 Java 实现");
            return;
        }

        
        String fallback = null;
        for (String exe : candidates) {
            PingResult r = probe(exe);
            if (!r.ok) continue;
            if (r.pillow) {
                pythonExe = exe;
                available = true;
                hasPillow = true;
                Log.info("Python 桥已启用: " + exe + " (含 Pillow，可解码 WebP 图标)");
                return;
            }
            if (fallback == null) fallback = exe;
        }
        if (fallback != null) {
            pythonExe = fallback;
            available = true;
            hasPillow = false;
            Log.info("Python 桥已启用: " + fallback + " (无 Pillow，图标使用占位图)");
            return;
        }
        available = false;
        Log.info("Python 桥：未检测到可用的 Python，使用纯 Java 实现");
    }

    
    public static boolean hasPillow() {
        isAvailable();
        return hasPillow;
    }

    


    public static String pythonExecutable() {
        isAvailable();
        return pythonExe;
    }

    


    public static byte[] decodeWebp(byte[] webpBytes, int size) {
        if (!hasPillow() || webpBytes == null || webpBytes.length == 0) return null;
        if (webpBytes.length > 2_000_000) return null;   
        try {
            String b64 = java.util.Base64.getEncoder().encodeToString(webpBytes);
            var req = new com.fasterxml.jackson.databind.ObjectMapper()
                    .createObjectNode();
            req.put("action", "decode_webp");
            req.put("data", b64);
            req.put("size", size);
            JsonNode r = call(req.toString());
            if (r == null || !r.path("ok").asBoolean(false)) return null;
            String pngB64 = r.path("png").asText();
            if (pngB64.isBlank()) return null;
            return java.util.Base64.getDecoder().decode(pngB64);
        } catch (Exception e) {
            return null;
        }
    }

    private record PingResult(boolean ok, boolean pillow) {}

    private static PingResult probe(String exe) {
        try {
            Process p = new ProcessBuilder(withVendor(exe, scriptPath.toString()))
                    .redirectErrorStream(false)
                    .start();
            final StringBuilder outBuf = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) outBuf.append(line);
                } catch (Exception ignored) {
                }
            });
            reader.setDaemon(true);
            reader.start();
            try (OutputStream os = p.getOutputStream()) {
                os.write("{\"action\":\"ping\"}".getBytes(StandardCharsets.UTF_8));
                os.flush();
            }
            if (!p.waitFor(8, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                return new PingResult(false, false);
            }
            reader.join(1500);
            if (p.exitValue() != 0) return new PingResult(false, false);
            JsonNode n = MAPPER.readTree(outBuf.toString());
            return new PingResult(n.path("ok").asBoolean(false),
                    n.path("pillow").asBoolean(false));
        } catch (Exception e) {
            return new PingResult(false, false);
        }
    }

    
    public static JsonNode call(String requestJson) {
        if (pythonExe == null || scriptPath == null) return null;
        Process p = null;
        try {
            p = new ProcessBuilder(withVendor(pythonExe, scriptPath.toString())).start();

            
            
            
            final Process fp = p;
            final StringBuilder outBuf = new StringBuilder();
            Thread reader = new Thread(() -> {
                try (BufferedReader r = new BufferedReader(
                        new InputStreamReader(fp.getInputStream(), StandardCharsets.UTF_8))) {
                    String line;
                    while ((line = r.readLine()) != null) outBuf.append(line);
                } catch (Exception ignored) {
                }
            }, "py-stdout-reader");
            reader.setDaemon(true);
            reader.start();

            try (OutputStream os = p.getOutputStream()) {
                os.write(requestJson.getBytes(StandardCharsets.UTF_8));
                os.flush();
            }

            if (!p.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                p.destroyForcibly();
                Log.warn("Python 调用超时，降级到 Java 实现");
                return null;
            }
            reader.join(2000);

            if (p.exitValue() != 0) {
                Log.warn("Python 退出码 " + p.exitValue() + "，降级到 Java 实现");
                return null;
            }
            String out = outBuf.toString();
            if (out.isBlank()) {
                Log.warn("Python 无输出，降级到 Java 实现");
                return null;
            }
            JsonNode n = MAPPER.readTree(out);
            if (!n.path("ok").asBoolean(false)) {
                Log.warn("Python 返回错误: " + n.path("error").asText());
                return null;
            }
            return n;
        } catch (Exception e) {
            if (p != null) p.destroyForcibly();
            Log.warn("Python 调用失败: " + e.getMessage());
            return null;
        }
    }

    

    private static String readAll(InputStream in) throws Exception {
        StringBuilder sb = new StringBuilder();
        try (BufferedReader r = new BufferedReader(
                new InputStreamReader(in, StandardCharsets.UTF_8))) {
            String line;
            while ((line = r.readLine()) != null) {
                sb.append(line);
            }
        }
        return sb.toString();
    }

    
    private static String which(String name) {
        String path = System.getenv("PATH");
        if (path == null) return null;
        String[] exts = Constants.isWindows()
                ? new String[]{".exe", ".cmd", ".bat", ""} : new String[]{""};
        for (String dir : path.split(File.pathSeparator)) {
            if (dir.isBlank()) continue;
            for (String ext : exts) {
                File f = new File(dir, name + ext);
                if (f.isFile() && f.canExecute()) return f.getAbsolutePath();
            }
        }
        return null;
    }

    


    public static String[] withVendor(String exe, String script) {
        String vendor = vendorDir();
        if (vendor == null) {
            return new String[]{exe, "-E", script};
        }
        return new String[]{exe, "-E", script, vendor};
    }

    
    private static Path extractScript() {
        try (InputStream in = PyBridge.class.getResourceAsStream("/py/scl_helper.py")) {
            if (in == null) return null;
            Path dir = Constants.DATA_DIR.resolve("py");
            Files.createDirectories(dir);
            Path target = dir.resolve("scl_helper.py");
            Files.write(target, in.readAllBytes());
            return target;
        } catch (Exception e) {
            return null;
        }
    }

    

    private static volatile String vendorDir;

    


    public static String vendorDir() {
        if (vendorDir != null) return vendorDir.isEmpty() ? null : vendorDir;
        synchronized (PyBridge.class) {
            if (vendorDir != null) return vendorDir.isEmpty() ? null : vendorDir;
            try (InputStream in = PyBridge.class.getResourceAsStream("/py/vendor.zip")) {
                if (in == null) {
                    vendorDir = "";
                    return null;
                }
                Path dir = Constants.DATA_DIR.resolve("py").resolve("vendor");
                Path stamp = dir.resolve(".version");
                String want = String.valueOf(in.available());
                boolean ok = Files.isDirectory(dir)
                        && Files.isRegularFile(stamp)
                        && want.equals(Files.readString(stamp).trim());
                if (!ok) {
                    deleteTree(dir);
                    Files.createDirectories(dir);
                    byte[] zip = in.readAllBytes();
                    try (java.util.zip.ZipInputStream zin = new java.util.zip.ZipInputStream(
                            new java.io.ByteArrayInputStream(zip))) {
                        java.util.zip.ZipEntry e;
                        while ((e = zin.getNextEntry()) != null) {
                            Path out = dir.resolve(e.getName()).normalize();
                            if (!out.startsWith(dir)) continue;   
                            if (e.isDirectory()) {
                                Files.createDirectories(out);
                            } else {
                                Files.createDirectories(out.getParent());
                                Files.write(out, zin.readAllBytes());
                            }
                        }
                    }
                    Files.writeString(stamp, want);
                    Log.info("已释放内置 Python 依赖: " + dir);
                }
                vendorDir = dir.toString();
            } catch (Exception e) {
                Log.warn("释放内置 Python 依赖失败: " + e.getMessage());
                vendorDir = "";
            }
        }
        return vendorDir.isEmpty() ? null : vendorDir;
    }

    private static void deleteTree(Path dir) {
        if (dir == null || !Files.exists(dir)) return;
        try (var s = Files.walk(dir)) {
            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                try {
                    Files.deleteIfExists(p);
                } catch (Exception ignored) {
                }
            });
        } catch (Exception ignored) {
        }
    }
}
