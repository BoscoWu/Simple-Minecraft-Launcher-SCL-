package com.simplemc.launcher.core;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 不依赖 AI 的本地错误日志规则分析。
 *
 * <p>根据常见崩溃特征（Java 版本、内存、模组冲突、显卡驱动、网络、登录、
 * 文件占用/损坏等）给出可能原因、关键日志行与解决建议；不需要 API 密钥
 * 和网络。分析结果会与 AI 分析一起显示在「错误日志分析」窗口里。</p>
 */
public final class LocalLogAnalyzer {

    private LocalLogAnalyzer() {}

    private static final class Finding {
        final String title;
        final String cause;
        final String advice;
        final List<String> evidence;

        Finding(String title, String cause, String advice, List<String> evidence) {
            this.title = title;
            this.cause = cause;
            this.advice = advice;
            this.evidence = evidence;
        }
    }

    private static final Pattern CLASS_FILE_VERSION =
            Pattern.compile("class file version (\\d+)(?:\\.(\\d+))?",
                    Pattern.CASE_INSENSITIVE);

    /** 分析错误日志文本，返回中文分析报告 */
    public static String analyze(String logText, String reason) {
        String log = logText == null ? "" : logText;
        String low = log.toLowerCase(Locale.ROOT);
        List<Finding> findings = new ArrayList<>();

        // 1. Java 版本不匹配
        Matcher cm = CLASS_FILE_VERSION.matcher(log);
        Integer classMajor = null;
        if (cm.find()) {
            try {
                classMajor = Integer.parseInt(cm.group(1));
            } catch (Exception ignored) {
            }
        }
        boolean javaMismatch = low.contains("unsupportedclassversionerror")
                || classMajor != null || low.contains("requires java")
                || low.contains("需要 java");
        if (javaMismatch) {
            String cause;
            if (classMajor != null) {
                int needJava = classMajor - 44;
                cause = "游戏或模组是用 Java " + needJava + " 或更高版本编译的（class file version "
                        + classMajor + "），当前启动使用的 Java 版本过低。";
            } else {
                cause = "日志显示当前 Java 版本不满足游戏或模组的要求。";
            }
            add(findings, "Java 版本不匹配", cause,
                    "到「设置 → Java 选择」安装或选择更高版本的 Java（17 / 21 等），"
                            + "在实例设置里也可以单独指定 Java；换好后重新启动。",
                    log, "unsupportedclassversionerror", "class file version",
                    "requires java", "需要 java");
        }

        // 2. JVM 参数 / 启动配置错误
        rule(findings, log, "JVM 参数或 Java 启动配置错误",
                "JVM 参数无效、内存参数超出限制、Java 路径不对，或版本核心文件缺失。",
                "到「设置」检查 JVM 参数 / 游戏参数与内存设置，先清空 JVM 参数或把内存调小；"
                        + "确认 Java 路径正确；如果是找不到主类 / 无法访问 jar，重新下载安装该版本。",
                "unrecognized vm option", "could not create the java virtual machine",
                "error occurred during initialization of vm", "invalid maximum heap size",
                "initial heap size set to a larger value", "could not reserve enough space for object heap",
                "could not find or load main class", "unable to access jarfile");

        // 3. 内存不足
        rule(findings, log, "内存不足（OutOfMemoryError）",
                "分配给游戏的堆内存不够，或 32 位 Java 无法使用足够内存。",
                "在「设置 → 游戏内存」把最大内存调大（但不要超过电脑可用内存），关闭其他占内存的程序，"
                        + "使用 64 位 Java；模组/光影较多时适当降低渲染距离与内存占用。",
                "outofmemoryerror", "java heap space", "gc overhead limit exceeded",
                "direct buffer memory", "metaspace");

        // 3b. 系统资源 / 线程不足
        rule(findings, log, "系统资源或线程不足",
                "系统内存、线程数或文件句柄耗尽，常见于开启太多程序或游戏内存/模组过多。",
                "关闭后台程序后重试，减少模组与并发加载，重启电脑释放资源。",
                "unable to create native thread", "too many open files",
                "cannot allocate memory", "pthread_create failed");

        // 4. 模组冲突 / 缺少依赖 / Mixin 失败
        rule(findings, log, "模组冲突、缺少依赖或 Mixin 注入失败",
                "模组与当前 MC 版本 / 加载器不匹配、两个模组互相冲突、缺少前置模组，"
                        + "或 Mixin 注入被其他模组/优化模组影响。",
                "查看日志或崩溃报告里「Incompatible mods found / Missing dependency」的具体模组名："
                        + "下载对应 MC 版本与加载器的模组版本，补齐前置（如 Fabric API），"
                        + "移除最近添加或冲突的模组后逐个排查。",
                "incompatible mods found", "modresolutionexception", "modloadingexception",
                "mod loading has failed", "missing or unsupported mandatory dependencies",
                "mixinapplyerror", "mixin apply failed", "invalidinjectionexception",
                "incompatiblemodsetexception", "earlyloadingexception", "failed to create mod",
                "requires mod", "mod requires");

        // 5. 类/本地库缺失（NoClassDefFound / UnsatisfiedLink）
        List<String> classEv = evidence(log, "noclassdeffounderror", "classnotfoundexception",
                "nosuchmethoderror", "nosuchfielderror", "abstractmethoderror",
                "linkageerror", "unsatisfiedlinkerror", "wrong elf class",
                "incompatible architecture");
        if (!classEv.isEmpty()) {
            boolean nativeIssue = containsAny(low, "unsatisfiedlinkerror", "wrong elf class",
                    "incompatible architecture");
            add(findings, nativeIssue ? "本地库 / Java 架构不匹配" : "类或依赖库缺失（NoClassDefFoundError）",
                    nativeIssue
                            ? "启动使用的 Java 架构（32/64 位）与游戏/本地库不匹配，或本地库文件缺失/损坏。"
                            : "游戏依赖库、模组或 Java 版本不完整/不匹配，常见于版本文件损坏或混用模组。",
                    nativeIssue
                            ? "确认系统与 Java 都是 64 位（下载 64 位 Java），重新安装显卡驱动，"
                                    + "移除带本地库的模组后测试。"
                            : "在下载页重新安装该游戏版本，检查 Java 版本是否满足要求，"
                                    + "移除最近添加的模组后再试。",
                    log, "noclassdeffounderror", "classnotfoundexception", "nosuchmethoderror",
                    "nosuchfielderror", "abstractmethoderror", "linkageerror",
                    "unsatisfiedlinkerror", "wrong elf class", "incompatible architecture");
        }

        // 6. 显卡驱动 / OpenGL / 原生崩溃
        rule(findings, log, "显卡驱动、OpenGL 或原生层崩溃",
                "显卡驱动不兼容、OpenGL 上下文创建失败、光影/渲染优化模组与驱动冲突，"
                        + "或 JVM 原生层崩溃（hs_err_pid）。",
                "更新显卡驱动；暂时关闭光影、移除 Sodium/Iris/OptiFine 等渲染模组测试；"
                        + "不要远程桌面/超频下运行；确认 Java 为 64 位；查看 crash-reports 与 hs_err_pid 日志。",
                "failed to create gl", "glfw error", "glfw initialization failed",
                "pixel format not accelerated", "wglcreatecontext", "opengl error",
                "exception_access_violation", "hs_err_pid", "unable to initialize glfw",
                "render thread", "amdwddmg", "nvoglv", "ati.dll");

        // 7. 网络 / 下载失败
        rule(findings, log, "网络或下载失败",
                "DNS/网络连接失败、TLS/证书问题、代理设置异常，或下载源访问受限。",
                "检查网络与系统代理；在「设置 → 下载设置」切换官方 CDN / BMCLAPI；"
                        + "GitHub 资源可关注镜像是否可用；必要时关闭代理或换网络后重试。",
                "unknownhostexception", "connectexception", "sockettimeoutexception",
                "sslhandshakeexception", "pkix path building failed", "connection timed out",
                "failed to download", "download failed", "could not resolve host",
                "network is unreachable", "connection reset");

        // 8. 登录 / 正版验证失败
        rule(findings, log, "登录或正版验证失败",
                "登录令牌过期/无效、会话服务器无法访问、系统时间不对，或第三方皮肤站配置有误。",
                "重新登录正版/第三方账号；检查系统时间是否准确；第三方账号确认 API 地址正确；"
                        + "检查网络或代理是否能访问登录服务器。",
                "invalid token", "invalid session", "failed to login", "authenticationexception",
                "unauthorized", "session server", "failed to verify username", "invalid credentials",
                "authlib");

        // 9. 文件被占用 / 权限不足
        rule(findings, log, "文件被占用或权限不足",
                "游戏目录文件被其他进程占用、杀毒软件拦截，或当前用户没有写入权限。",
                "关闭重复打开的启动器/游戏进程，把游戏目录加入杀毒软件白名单；"
                        + "把启动器/游戏目录移到有写入权限的简单路径（如 D:\\Games），不要放在系统目录。",
                "accessdeniedexception", "permission denied", "read-only file system",
                "being used by another process", "sharing violation", "cannot access the file",
                "failed to delete", "failed to move");

        // 10. 游戏 / 模组文件损坏
        rule(findings, log, "游戏或模组文件损坏",
                "jar/zip 压缩包下载不完整或磁盘文件损坏，导致读取失败。",
                "在下载页重新下载/安装该游戏版本；重新下载报错的模组或资源包；"
                        + "检查磁盘空间与磁盘错误。",
                "zipexception", "invalid loc header", "zip end header not found",
                "invalid distance too far back", "unexpected end of zlib input stream",
                "invalid entry crc");

        // 11. 服务器端口占用
        rule(findings, log, "服务器端口被占用",
                "已有服务器或其他程序占用了相同的端口。",
                "先停止其他正在运行的服务器；在服务器配置里换一个端口（server-port），"
                        + "或结束占用端口的进程后重试。",
                "address already in use", "failed to bind to port",
                "perhaps a server is already running");

        // 12. 缺少文件
        rule(findings, log, "缺少必要的文件",
                "版本 JSON、游戏 jar、依赖库或配置文件缺失，通常是安装不完整或被误删。",
                "重新下载安装该版本；检查游戏目录是否被移动/删除；检查本启动器的目录修复提示。",
                "filenotfoundexception", "no such file or directory",
                "the system cannot find the file", "could not find required");

        StringBuilder sb = new StringBuilder();
        sb.append("【本地规则分析】");
        if (reason != null && !reason.isBlank()) sb.append("  ").append(reason);
        sb.append('\n');

        if (findings.isEmpty()) {
            sb.append("未匹配到已知的错误特征。下面是日志里最近的可疑行：\n");
            appendRecentErrors(sb, log);
            sb.append("\n可以尝试：\n")
                    .append("- 查看 .minecraft/crash-reports 里最新的崩溃报告\n")
                    .append("- 移除最近安装的模组 / 光影 / 资源包后再试\n")
                    .append("- 确认游戏使用的 Java 版本与版本要求一致\n")
                    .append("- 在「下载」页重新安装该游戏版本\n");
        } else {
            sb.append("检测到 ").append(findings.size()).append(" 类可能的问题（按可能性排序）：\n");
            int idx = 1;
            for (Finding f : findings) {
                if (idx > 6) break;
                sb.append('\n').append(idx++).append(". ").append(f.title).append('\n');
                sb.append("   可能原因：").append(f.cause).append('\n');
                if (!f.evidence.isEmpty()) {
                    sb.append("   关键日志：\n");
                    for (String e : f.evidence) {
                        sb.append("     · ").append(e).append('\n');
                    }
                }
                sb.append("   解决建议：").append(f.advice).append('\n');
            }
            sb.append("\n提示：本地规则分析根据日志关键字判断，可能不覆盖所有情况；")
                    .append("如果仍未解决，可查看最新崩溃报告，或填写 API 密钥补充 AI 分析。\n");
        }
        return sb.toString();
    }

    // ---------------- 辅助 ----------------

    private static void rule(List<Finding> out, String log, String title, String cause,
                             String advice, String... needles) {
        List<String> ev = evidence(log, needles);
        if (!ev.isEmpty()) out.add(new Finding(title, cause, advice, ev));
    }

    private static void add(List<Finding> out, String title, String cause, String advice,
                            String log, String... needles) {
        out.add(new Finding(title, cause, advice, evidence(log, needles)));
    }

    private static boolean containsAny(String low, String... needles) {
        for (String n : needles) {
            if (low.contains(n)) return true;
        }
        return false;
    }

    /** 从日志中找出最多 3 条包含关键字的行作为证据 */
    private static List<String> evidence(String log, String... needles) {
        List<String> out = new ArrayList<>();
        for (String line : log.split("\n")) {
            String ll = line.toLowerCase(Locale.ROOT);
            boolean hit = false;
            for (String n : needles) {
                if (n != null && !n.isEmpty() && ll.contains(n.toLowerCase(Locale.ROOT))) {
                    hit = true;
                    break;
                }
            }
            if (!hit) continue;
            String t = line.trim();
            if (t.isEmpty()) continue;
            if (t.length() > 220) t = t.substring(0, 220) + "...";
            if (!out.contains(t)) out.add(t);
            if (out.size() >= 3) break;
        }
        return out;
    }

    private static void appendRecentErrors(StringBuilder sb, String log) {
        String[] lines = log.split("\n");
        List<String> picked = new ArrayList<>();
        for (int i = lines.length - 1; i >= 0 && picked.size() < 8; i--) {
            String raw = lines[i].trim();
            if (raw.isEmpty()) continue;
            String ll = raw.toLowerCase(Locale.ROOT);
            if (ll.startsWith("启动器版本") || ll.startsWith("系统:") || ll.startsWith("启动器 java")) continue;
            if (containsAny(ll, "exception", "error", "caused by", "fatal", "failed",
                    "crash", "unable to", "not found", "timed out", "denied", "invalid",
                    "unsupported", "cannot")) {
                String t = raw.length() > 220 ? raw.substring(0, 220) + "..." : raw;
                picked.add(0, t);
            }
        }
        if (picked.isEmpty()) {
            for (int i = lines.length - 1; i >= 0 && picked.size() < 6; i--) {
                String raw = lines[i].trim();
                if (raw.isEmpty()) continue;
                String ll = raw.toLowerCase(Locale.ROOT);
                if (ll.startsWith("启动器版本") || ll.startsWith("系统:") || ll.startsWith("启动器 java")) continue;
                String t = raw.length() > 220 ? raw.substring(0, 220) + "..." : raw;
                picked.add(0, t);
            }
        }
        for (String p : picked) sb.append("  · ").append(p).append('\n');
    }
}
