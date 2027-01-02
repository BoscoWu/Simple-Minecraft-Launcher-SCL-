package com.simplemc.launcher.util;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardOpenOption;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.function.Consumer;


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

    
    private static final long MAX_SIZE = 8L * 1024 * 1024;

    
    private static synchronized void appendToFile(String text) {
        try {
            if (!fileReady) {
                Files.createDirectories(Constants.DATA_DIR);
                fileReady = true;
            }
            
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

        
        String trace = "";
        if (t != null) {
            StringWriter sw = new StringWriter();
            t.printStackTrace(new PrintWriter(sw));
            trace = sw.toString();
        }

        
        if ("ERROR".equals(level)) {
            System.err.println(line);
        } else {
            System.out.println(line);
        }
        if (!trace.isEmpty()) {
            System.err.println(trace);
        }

        
        StringBuilder sb = new StringBuilder(line);
        if (!trace.isEmpty()) {
            sb.append(System.lineSeparator()).append(trace);
            if (!trace.endsWith(System.lineSeparator())) {
                sb.append(System.lineSeparator());
            }
        }
        appendToFile(sb.toString());

        
        Consumer<String> sink = uiSink;
        if (sink != null) {
            try {
                sink.accept(line);
            } catch (Exception ignored) {
            }
        }
    }
}
