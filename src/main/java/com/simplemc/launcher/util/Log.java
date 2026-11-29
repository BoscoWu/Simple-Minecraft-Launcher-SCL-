package com.simplemc.launcher.util;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;

/**
 * 简洁日志：同时输出到控制台、文件，并可转发给界面。
 */
public final class Log {

    private static final DateTimeFormatter FMT =
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static volatile Consumer<String> uiSink;
    private static volatile boolean fileReady;

    private Log() {}

    public static void setUiSink(Consumer<String> sink) {
        uiSink = sink;
    }

    public static void info(String msg) { write("INFO", msg, null); }
    public static void warn(String msg) { write("WARN", msg, null); }
    public static void error(String msg) { write("ERROR", msg, null); }
    public static void error(String msg, Throwable t) { write("ERROR", msg, t); }

    /**
     * 游戏进程的一行输出。
     *
     * <p>写进同一个日志文件并加 {@code [GAME]} 前缀，这样排查问题时
     * 只读 {@code launcher.log} 就能看到全部过程：启动器做了什么、
     * 游戏输出了什么、崩在哪里。</p>
     *
     * <p>不重复打印到控制台（游戏输出可能很多，避免刷屏）。</p>
     */
    public static void game(String line) {
        if (line == null) return;
        String time = LocalDateTime.now().format(FMT);
        String text = time + " [GAME] " + line;
        appendToFile(text);
        Consumer<String> sink = uiSink;
        if (sink != null) {
            try { sink.accept(text); } catch (Exception ignored) {}
        }
    }

    /** 日志文件大小上限：超过就轮转成 .1 */
    private static final long MAX_SIZE = 8L * 1024 * 1024;

    /** 只写文件，不输出到控制台 */
    private static synchronized void appendToFile(String text) {
        try {
            if (!fileReady) {
                Files.createDirectories(Constants.DATA_DIR);
                fileReady = true;
            }
            // 超过 8MB 就换成 .1，避免日志无限增长
            try {
                if (Files.exists(Constants.LOG_FILE)
                        && Files.size(Constants.LOG_FILE) > MAX_SIZE) {
                    Files.move(Constants.LOG_FILE,
                            Constants.LOG_FILE.resolveSibling("launcher.log.1"),
                            java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                }
            } catch (Exception ignored) {
            }
            Files.writeString(Constants.LOG_FILE,
                    text + System.lineSeparator(), StandardCharsets.UTF_8,
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (Exception ignored) {
        }
    }

    private static synchronized void write(String level, String msg, Throwable t) {
        String time = LocalDateTime.now().format(FMT);
        String line = time + " [" + level + "] " + msg;

        // 异常堆栈也要写进文件，否则日志里看不到失败原因
        String trace = "";
        if (t != null) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            trace = sw.toString();
        }

        // 控制台
        if ("ERROR".equals(level)) {
            System.err.println(line);
        } else {
            System.out.println(line);
        }
        if (!trace.isEmpty()) {
            System.err.println(trace);
        }

        // 文件
        StringBuilder sb = new StringBuilder(line);
        if (!trace.isEmpty()) {
            sb.append(System.lineSeparator()).append(trace);
            if (!trace.endsWith(System.lineSeparator())) {
                sb.append(System.lineSeparator());
            }
        }
        appendToFile(sb.toString());

        // 界面
        Consumer<String> sink = uiSink;
        if (sink != null) {
            try {
                sink.accept(line);
            } catch (Exception ignored) {
            }
        }
    }
}
