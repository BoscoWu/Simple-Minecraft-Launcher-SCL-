package com.simplemc.launcher.util;

import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BooleanSupplier;

/**
 * 多线程分片下载器。
 *
 * <p>先把文件切成若干段，每段并发下载到独立的 .part 文件，
 * 全部完成后合并。支持 Range 的服务器会自动启用分片，
 * 不支持时退回单流下载。</p>
 */
public final class Downloader {

    private Downloader() {}

    /** 内部构造（供静态方法使用） */
    private static Downloader instance() {
        return new Downloader();
    }

    private static final int CHUNK = 256 * 1024;

    /** 默认并发连接数，可在设置里调整 */
    private static volatile int defaultConnections = 8;

    /** 设置默认并发数（1-64，和设置页的上限保持一致） */
    public static void setDefaultConnections(int n) {
        defaultConnections = Math.max(1, Math.min(64, n));
        Log.info("下载并发数已设为 " + defaultConnections);
    }

    public static int defaultConnections() {
        return defaultConnections;
    }

    /** 低于此大小不分片，避免开销大于收益 */
    private static final long MIN_MULTI_SIZE = 512 * 1024;

    /** 探测专用客户端（短超时，快速跳过挂掉的镜像） */
    private static volatile HttpClient probeClient;

    /**
     * 单线程下载开关（线程本地）。
     *
     * <p>部分 GitHub 镜像对并发分段请求会返回 429 或内容错乱，
     * 这类大文件（如 Java 运行时）改用单线程更可靠。</p>
     */
    private static final ThreadLocal<Boolean> FORCE_SINGLE = new ThreadLocal<>();

    /**
     * 取消令牌（线程本地）。下载前用 {@link #setCancelToken} 绑到当前任务，
     * 下载过程中分片线程会继承它；返回 true 时尽快中止。
     */
    private static final ThreadLocal<BooleanSupplier> CANCEL_TOKEN = new ThreadLocal<>();

    /** 设置取消令牌，返回之前的令牌（调用方在 finally 里恢复） */
    public static BooleanSupplier setCancelToken(BooleanSupplier token) {
        BooleanSupplier old = CANCEL_TOKEN.get();
        if (token == null) CANCEL_TOKEN.remove(); else CANCEL_TOKEN.set(token);
        return old;
    }

    public static BooleanSupplier cancelToken() {
        return CANCEL_TOKEN.get();
    }

    /** 当前线程绑定的下载是否已经被取消 */
    public static boolean isCancelled() {
        BooleanSupplier c = CANCEL_TOKEN.get();
        return c != null && c.getAsBoolean();
    }

    private static void checkCancelled() throws IOException {
        if (isCancelled()) throw new IOException("下载已取消");
    }

    /** 在单线程模式下执行一段下载逻辑 */
    public static <T> T singleThreaded(java.util.concurrent.Callable<T> task)
            throws Exception {
        Boolean old = FORCE_SINGLE.get();
        FORCE_SINGLE.set(Boolean.TRUE);
        try {
            return task.call();
        } finally {
            if (old == null) FORCE_SINGLE.remove();
            else FORCE_SINGLE.set(old);
        }
    }

    private static boolean forceSingle() {
        return Boolean.TRUE.equals(FORCE_SINGLE.get());
    }

    /**
     * 共享的 HttpClient。
     * 每次下载都新建 client 会导致频繁 TLS 握手，
     * 在 BMCLAPI 这类限流站点上极易出现 "Remote host terminated the handshake"。
     * 复用同一个 client 可以用上连接池与 TLS 会话复用。
     */
    private static volatile HttpClient sharedClient;

    private static HttpClient client() {
        if (sharedClient == null) {
            synchronized (Downloader.class) {
                if (sharedClient == null) {
                    sharedClient = HttpClient.newBuilder()
                            .connectTimeout(Duration.ofSeconds(20))
                            .followRedirects(HttpClient.Redirect.ALWAYS)
                            .version(HttpClient.Version.HTTP_1_1)
                            .build();
                }
            }
        }
        return sharedClient;
    }

    /** 进度回调：已下载字节 / 总字节 */
    public interface Progress {
        void onProgress(long current, long total);
    }

    /**
     * 下载文件。
     *
     * @param urls       候选地址（第一个为主，可用于镜像）
     * @param dest       目标文件
     * @param progress   进度回调（可为 null）
     * @param expectedSha1 期望的 SHA1（可为 null，不校验）
     */
    public static Path download(List<String> urls, Path dest, Progress progress,
                                String expectedSha1) throws Exception {
        if (urls == null || urls.isEmpty()) {
            throw new IllegalArgumentException("没有可用下载地址");
        }
        // 过滤黑名单
        List<String> safe = new ArrayList<>();
        for (String u : urls) {
            if (u == null || u.isBlank()) continue;
            boolean bad = false;
            for (String b : Constants.MIRROR_BLACKLIST) {
                if (u.contains(b)) { bad = true; break; }
            }
            if (!bad) safe.add(u);
        }
        if (safe.isEmpty()) {
            throw new IllegalArgumentException("下载地址全部被安全策略拒绝");
        }

        if (dest.getParent() != null) {
            Files.createDirectories(dest.getParent());
        }

        // 清掉上次失败/被中断留下的分片目录。
        // 旧版本只在成功路径清理，用户目录里会残留
        // 「xxx.exe.parts」这种文件夹（Windows 隐藏 .parts 后缀，
        // 看起来就是凭空多个文件同名文件夹）。
        deleteTree(dest.resolveSibling(dest.getFileName() + ".parts"));

        // 归一化空 SHA1：Fabric/Quilt 等库常常不带 hash 字段，
        // 传进来的可能是 null 或空字符串，此时应完全跳过校验。
        if (expectedSha1 != null && expectedSha1.isBlank()) {
            expectedSha1 = null;
        }

        // 已存在且 SHA1 匹配则直接返回
        if (expectedSha1 != null && Files.isRegularFile(dest)) {
            if (expectedSha1.equalsIgnoreCase(sha1(dest))) {
                if (progress != null) {
                    long n = Files.size(dest);
                    progress.onProgress(n, n);
                }
                return dest;
            }
        }

        Downloader d = instance();
        Exception last = null;

        // 1. 先在所有候选源里找一个能分片的（支持 Range 且知道总大小），
        //    所有能分片的源都会作为分片的镜像池 —— 某个源慢/挂掉时
        //    单段可以自动换源，而不是整个文件只能吊死在一个源上。
        long total = -1;
        List<String> rangeUrls = new ArrayList<>();
        checkCancelled();
        for (String url : safe) {
            checkCancelled();
            long size = d.probeSize(url);
            if (size > MIN_MULTI_SIZE) {
                total = size;
                rangeUrls.add(url);
            }
        }

        if (!rangeUrls.isEmpty() && !forceSingle()) {
            try {
                d.multiPart(rangeUrls, dest, total, progress);
                if (expectedSha1 != null) {
                    String got = sha1(dest);
                    if (!got.equalsIgnoreCase(expectedSha1)) {
                        Files.deleteIfExists(dest);
                        throw new IOException("SHA1 不匹配: 期望 " + expectedSha1
                                + " 实际 " + got);
                    }
                }
                return dest;
            } catch (Exception e) {
                if (isCancelled()) {
                    Files.deleteIfExists(dest);
                    throw new IOException("下载已取消");
                }
                last = e;
                Log.warn("分片下载失败，退回单流: " + describe(e));
                Files.deleteIfExists(dest);
            }
        }

        // 2. 单流（不支持分片、或者分片全部失败时）
        for (String url : safe) {
            checkCancelled();
            try {
                d.singleStream(url, dest, progress);
                if (expectedSha1 != null) {
                    String got = sha1(dest);
                    if (!got.equalsIgnoreCase(expectedSha1)) {
                        Files.deleteIfExists(dest);
                        throw new IOException("SHA1 不匹配: 期望 " + expectedSha1 + " 实际 " + got);
                    }
                }
                return dest;
            } catch (Exception e) {
                if (isCancelled()) {
                    Files.deleteIfExists(dest);
                    throw new IOException("下载已取消");
                }
                last = e;
                Log.warn("下载失败 " + shorten(url) + ": " + describe(e));
            }
        }
        throw last != null ? last : new IOException("下载失败");
    }

    /** 把异常转成有意义的描述（getMessage() 为 null 时用类名） */
    public static String describe(Throwable e) {
        if (e == null) return "未知错误";
        String msg = e.getMessage();
        if (msg != null && !msg.isBlank()) return msg;
        // SSL / 网络类异常常常 message 为 null
        String cls = e.getClass().getSimpleName();
        Throwable cause = e.getCause();
        if (cause != null && cause != e) {
            String cm = cause.getMessage();
            if (cm != null && !cm.isBlank()) return cls + " (" + cm + ")";
            return cls + " (" + cause.getClass().getSimpleName() + ")";
        }
        return cls;
    }

    public static Path download(String url, Path dest, Progress progress) throws Exception {
        return download(List.of(url), dest, progress, null);
    }

    /**
     * 探测某个源：支持分片（Range）时返回文件总大小，否则返回 -1。
     *
     * <p>用独立的短超时客户端，避免一个挂掉的镜像拖 20 秒 —— 更新包有 4 个
     * 候选源，逐个撞超时就是白等一分钟。</p>
     */
    private long probeSize(String url) {
        try {
            HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                    .timeout(Duration.ofSeconds(8))
                    .header("User-Agent", Constants.USER_AGENT)
                    .header("Range", "bytes=0-0")
                    .GET().build();
            HttpResponse<byte[]> resp = probeClient().send(req,
                    HttpResponse.BodyHandlers.ofByteArray());
            String ctype = resp.headers().firstValue("content-type").orElse("");
            if (ctype.toLowerCase().contains("text/html")) return -1;
            if (resp.statusCode() == 206) {
                String cr = resp.headers().firstValue("content-range").orElse("");
                int slash = cr.indexOf('/');
                if (slash > 0) return Long.parseLong(cr.substring(slash + 1).trim());
            } else if (resp.statusCode() == 200) {
                String accept = resp.headers().firstValue("accept-ranges").orElse("");
                if (accept.toLowerCase().contains("bytes")) {
                    return resp.headers().firstValue("content-length")
                            .map(Long::parseLong).orElse(-1L);
                }
            }
        } catch (Exception e) {
            Log.warn("探测 " + shorten(url) + " 失败: " + describe(e));
        }
        return -1;
    }

    /** 分片下载的落盘目录：放在缓存目录，不往用户文件夹里丢 .parts */
    private Path partsDir(Path dest) {
        String key = Integer.toHexString(dest.toAbsolutePath().toString().hashCode());
        return Constants.DATA_DIR.resolve("cache").resolve("parts")
                .resolve(dest.getFileName() + "-" + key);
    }

    /**
     * 分片并发下载 + 多源 + 断点续传。
     *
     * <p>要点：</p>
     * <ul>
     *   <li>分片文件放在 {@code cache/parts/} 下，不污染用户目录</li>
     *   <li>每个分片都支持从上次的字节位置继续（Range 请求）</li>
     *   <li>失败时不删分片 —— 下次（甚至下次启动）继续下</li>
     *   <li>每个分片在自己的候选源里轮换，某个镜像慢/挂只影响它那一份</li>
     * </ul>
     */
    private void multiPart(List<String> urls, Path dest, long total, Progress progress)
            throws Exception {
        int segCount = (int) Math.max(1, Math.min(defaultConnections, total / CHUNK));
        long segSize = total / segCount;

        Path partDir = partsDir(dest);
        Path meta = partDir.resolve("meta.txt");

        // 校验能不能续传：分片数 / 总大小必须一致，否则当旧数据作废
        boolean resume = false;
        if (Files.isRegularFile(meta)) {
            try {
                String[] m = Files.readString(meta).trim().split("\\s+");
                if (m.length >= 2 && total == Long.parseLong(m[0])
                        && segCount == Integer.parseInt(m[1])) {
                    resume = true;
                }
            } catch (Exception ignored) {
            }
        }
        if (!resume) {
            deleteTree(partDir);
            Files.createDirectories(partDir);
            Files.writeString(meta, total + " " + segCount + "\n");
        } else {
            Log.info("发现未完成的下载分片，继续续传: " + segCount + " 段");
        }

        // 已下载的字节（续传时进度条要直接显示在正确位置）
        long already = 0;
        for (int i = 0; i < segCount; i++) {
            long start = i * segSize;
            long end = (i == segCount - 1) ? total - 1 : (start + segSize - 1);
            long want = end - start + 1;
            Path p = partDir.resolve(i + ".part");
            if (Files.isRegularFile(p)) {
                already += Math.min(want, Files.size(p));
            }
        }
        if (progress != null) progress.onProgress(already, total);

        AtomicLong done = new AtomicLong(already);
        long[] perSeg = new long[segCount];
        Object lock = new Object();
        checkCancelled();
        final BooleanSupplier inheritedToken = CANCEL_TOKEN.get();

        ExecutorService pool = Executors.newFixedThreadPool(segCount);
        List<Future<Void>> futures = new ArrayList<>();
        try {
            for (int i = 0; i < segCount; i++) {
                final int idx = i;
                final long start = i * segSize;
                final long end = (i == segCount - 1) ? total - 1 : (start + segSize - 1);
                futures.add(pool.submit((Callable<Void>) () -> {
                    BooleanSupplier prevToken = CANCEL_TOKEN.get();
                    if (inheritedToken != null) CANCEL_TOKEN.set(inheritedToken);
                    try {
                        Path p = partDir.resolve(idx + ".part");
                        long initHave = Files.isRegularFile(p) ? Math.min(end - start + 1, Files.size(p)) : 0;
                        perSeg[idx] = initHave;
                        fetchSegment(urls, partDir, idx, start, end,
                                got -> {
                                    synchronized (lock) {
                                        long delta = got - perSeg[idx];
                                        perSeg[idx] = got;
                                        long now = done.addAndGet(delta);
                                        if (progress != null) progress.onProgress(now, total);
                                    }
                                });
                        return null;
                    } finally {
                        if (prevToken != null) CANCEL_TOKEN.set(prevToken); else CANCEL_TOKEN.remove();
                    }
                }));
            }
            for (Future<Void> f : futures) {
                f.get();
            }
        } catch (Exception e) {
            // 注意：这里故意不删分片，留给下次续传
            throw e;
        } finally {
            pool.shutdownNow();
        }

        checkCancelled();
        // 合并：流式追加，别把每个分片整个读进内存
        try (RandomAccessFile out = new RandomAccessFile(dest.toFile(), "rw")) {
            out.setLength(0);
            byte[] buf = new byte[1 << 20];
            for (int i = 0; i < segCount; i++) {
                Path p = partDir.resolve(i + ".part");
                try (java.io.InputStream in = Files.newInputStream(p)) {
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        out.write(buf, 0, n);
                    }
                }
            }
        }

        // 成功才删除分片
        deleteTree(partDir);
    }

    /** 递归删除（失败不抛异常） */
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

    private interface SegProgress {
        void update(long got);
    }

    /**
     * 下载单个分片：支持断点续传 + 多源轮换。
     *
     * @param urls 候选源，每个分片按自己的序号轮换，避免全部挤在一个镜像上
     */
    private void fetchSegment(List<String> urls, Path partDir, int idx,
                              long start, long end, SegProgress cb) throws Exception {
        Path segFile = partDir.resolve(idx + ".part");
        long want = end - start + 1;
        long have = Files.exists(segFile) ? Files.size(segFile) : 0;
        if (have >= want) {
            cb.update(want);
            return;
        }

        int attempts = 0;
        int maxAttempts = 8;
        while (attempts < maxAttempts) {
            checkCancelled();
            attempts++;
            String url = urls.get((idx + attempts - 1) % urls.size());
            try {
                HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                        .timeout(Duration.ofSeconds(60))
                        .header("User-Agent", Constants.USER_AGENT)
                        .header("Range", "bytes=" + (start + have) + "-" + end)
                        .GET().build();
                HttpResponse<InputStream> resp = client().send(req,
                        HttpResponse.BodyHandlers.ofInputStream());

                if (resp.statusCode() != 200 && resp.statusCode() != 206) {
                    throw new IOException("HTTP " + resp.statusCode());
                }
                // 服务器忽略 Range（返回 200）时必须从头读，并丢弃已写入的部分，
                // 否则会把整段内容错位拼进分片里
                boolean ignoreRange = resp.statusCode() == 200 && have > 0;
                if (ignoreRange) {
                    have = 0;
                }
                long cur = have;
                try (RandomAccessFile raf = new RandomAccessFile(segFile.toFile(), "rw");
                     InputStream in = resp.body()) {
                    raf.setLength(have);
                    raf.seek(have);
                    if (ignoreRange) {
                        long skip = start;
                        while (skip > 0) {
                            long s = in.skip(skip);
                            if (s <= 0) break;
                            skip -= s;
                        }
                    }
                    byte[] buf = new byte[64 * 1024];
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        if (isCancelled()) throw new IOException("下载已取消");
                        raf.write(buf, 0, n);
                        cur += n;
                        cb.update(cur);
                        if (cur >= want) break;
                    }
                }
                if (Files.size(segFile) >= want) {
                    return;
                }
                have = Files.size(segFile);
            } catch (Exception e) {
                if (isCancelled()) throw new IOException("下载已取消");
                have = Files.exists(segFile) ? Files.size(segFile) : 0;
                if (attempts >= maxAttempts) throw e;
                Log.warn("分片 " + idx + " 失败（" + shorten(url) + "），换源重试: "
                        + describe(e));
                try {
                    Thread.sleep(600L * attempts);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    throw new IOException("下载已取消");
                }
            }
        }
    }

    /**
     * 清理超过 7 天没动过的分片缓存（用户早就放弃了的下载）。
     * 启动时在后台调一次就行。
     */
    public static void cleanupStaleParts() {
        try {
            Path dir = Constants.DATA_DIR.resolve("cache").resolve("parts");
            if (!Files.isDirectory(dir)) return;
            long cutoff = System.currentTimeMillis() - 7L * 24 * 3600 * 1000;
            int removed = 0;
            try (var s = Files.list(dir)) {
                for (Path p : s.toList()) {
                    try {
                        long modified = Files.getLastModifiedTime(p).toMillis();
                        if (modified < cutoff) {
                            deleteTree(p);
                            removed++;
                        }
                    } catch (Exception ignored) {
                    }
                }
            }
            if (removed > 0) Log.info("已清理 " + removed + " 个过期的分片缓存");
        } catch (Exception e) {
            Log.warn("清理分片缓存失败: " + e.getMessage());
        }
    }

    /** 探测专用的短超时客户端 */
    private static HttpClient probeClient() {
        if (probeClient == null) {
            probeClient = HttpClient.newBuilder()
                    .connectTimeout(Duration.ofSeconds(5))
                    .followRedirects(HttpClient.Redirect.NORMAL)
                    .build();
        }
        return probeClient;
    }

    private void singleStream(String url, Path dest, Progress progress) throws Exception {
        HttpRequest req = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMinutes(10))
                .header("User-Agent", Constants.USER_AGENT)
                .GET().build();
        HttpResponse<InputStream> resp = client().send(req, HttpResponse.BodyHandlers.ofInputStream());
        if (resp.statusCode() != 200) {
            throw new IOException("HTTP " + resp.statusCode());
        }
        String ctype = resp.headers().firstValue("content-type").orElse("").toLowerCase();
        if (ctype.contains("text/html")) {
            throw new IOException("服务器返回网页而非文件（可能被劫持）");
        }
        long total = resp.headers().firstValue("content-length")
                .map(Long::parseLong).orElse(-1L);
        long cur = 0;
        checkCancelled();
        try (InputStream in = resp.body();
             var out = Files.newOutputStream(dest)) {
            byte[] buf = new byte[128 * 1024];
            int n;
            while ((n = in.read(buf)) > 0) {
                if (isCancelled()) throw new IOException("下载已取消");
                out.write(buf, 0, n);
                cur += n;
                if (progress != null) progress.onProgress(cur, total);
            }
        }
        if (total > 0 && cur != total) {
            throw new IOException("下载不完整: " + cur + "/" + total);
        }
    }

    // ---------------- 工具 ----------------

    public static String sha1(Path file) {
        try (InputStream in = Files.newInputStream(file)) {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) md.update(buf, 0, n);
            StringBuilder sb = new StringBuilder();
            for (byte b : md.digest()) sb.append(String.format("%02x", b));
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }

    public static String humanSize(long bytes) {
        if (bytes < 0) return "未知";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format("%.1f KB", bytes / 1024.0);
        if (bytes < 1024L * 1024 * 1024) return String.format("%.1f MB", bytes / 1024.0 / 1024);
        return String.format("%.2f GB", bytes / 1024.0 / 1024 / 1024);
    }

    private static String shorten(String url) {
        return url.length() > 90 ? url.substring(0, 90) + "..." : url;
    }
}
