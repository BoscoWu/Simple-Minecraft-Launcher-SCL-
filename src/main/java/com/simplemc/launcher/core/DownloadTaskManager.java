package com.simplemc.launcher.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;


public final class DownloadTaskManager {

    private DownloadTaskManager() {}

    public enum Status { RUNNING, DONE, FAILED, CANCELLED }

    public static final class Task {
        public final String id = java.util.UUID.randomUUID().toString();
        public volatile String name = "下载";
        
        public volatile String detail = "";
        
        public volatile long done;
        
        public volatile long total;
        
        public volatile double speed;
        public volatile Status status = Status.RUNNING;
        public volatile String error = "";

        private volatile long lastBytes = -1;
        private volatile long lastTime = System.currentTimeMillis();
        private final AtomicBoolean cancelFlag = new AtomicBoolean(false);

        public boolean isCancelled() {
            return cancelFlag.get() || status == Status.CANCELLED;
        }

        
        public double progress() {
            if (status == Status.DONE) return 1.0;
            if (total > 0) {
                return Math.max(0.0, Math.min(1.0, (double) done / total));
            }
            return -1.0;
        }

        void requestCancel() {
            cancelFlag.set(true);
            if (status == Status.RUNNING) {
                status = Status.CANCELLED;
                error = "";
                detail = "已取消";
                speed = 0;
            }
        }
    }

    private static final List<Task> TASKS = new CopyOnWriteArrayList<>();
    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    
    public static Task start(String name) {
        Task t = new Task();
        t.name = (name == null || name.isBlank()) ? "下载" : name;
        TASKS.add(t);
        fire();
        return t;
    }

    
    public static void stage(Task t, String detail) {
        if (t == null || t.status != Status.RUNNING) return;
        t.detail = detail == null ? "" : detail;
        fire();
    }

    


    public static void progress(Task t, long done, long total) {
        if (t == null || t.status != Status.RUNNING) return;
        long now = System.currentTimeMillis();
        long d = Math.max(0, done);
        t.done = d;
        if (total > 0) t.total = total;
        long dt = now - t.lastTime;
        if (t.lastBytes < 0) {
            t.lastBytes = d;
            t.lastTime = now;
        } else if (dt >= 120) {
            if (d >= t.lastBytes) {
                double inst = (d - t.lastBytes) * 1000.0 / dt;
                t.speed = t.speed <= 0 ? inst : t.speed * 0.6 + inst * 0.4;
            }
            t.lastBytes = d;
            t.lastTime = now;
        }
    }

    
    public static void done(Task t) {
        if (t == null || t.status != Status.RUNNING) return;
        t.status = Status.DONE;
        t.error = "";
        t.speed = 0;
        if (t.total > 0) t.done = t.total;
        t.detail = "已完成";
        fire();
    }

    
    public static void fail(Task t, String message) {
        if (t == null || t.status != Status.RUNNING) return;
        if (t.isCancelled()) {
            t.status = Status.CANCELLED;
            t.detail = "已取消";
            t.speed = 0;
        } else {
            t.status = Status.FAILED;
            t.error = message == null ? "" : message;
            t.detail = t.error.isBlank() ? "下载失败" : ("失败：" + shortMessage(t.error));
            t.speed = 0;
        }
        fire();
    }

    
    public static void cancel(Task t) {
        if (t == null) return;
        t.requestCancel();
        fire();
    }

    
    public static void cancelAll() {
        for (Task t : TASKS) {
            if (t.status == Status.RUNNING) t.requestCancel();
        }
        fire();
    }

    
    public static void remove(Task t) {
        if (t == null) return;
        TASKS.remove(t);
        fire();
    }

    
    public static void clearFinished() {
        TASKS.removeIf(t -> t.status != Status.RUNNING);
        fire();
    }

    public static List<Task> snapshot() {
        return new ArrayList<>(TASKS);
    }

    public static int size() {
        return TASKS.size();
    }

    public static int runningCount() {
        int n = 0;
        for (Task t : TASKS) if (t.status == Status.RUNNING) n++;
        return n;
    }

    
    public static double overallProgress() {
        long done = 0, total = 0;
        for (Task t : TASKS) {
            if (t.status == Status.RUNNING && t.total > 0) {
                done += Math.min(t.done, t.total);
                total += t.total;
            }
        }
        return total > 0 ? Math.max(0.0, Math.min(1.0, (double) done / total)) : -1.0;
    }

    
    public static double totalSpeed() {
        double s = 0;
        for (Task t : TASKS) {
            if (t.status == Status.RUNNING) s += Math.max(0, t.speed);
        }
        return s;
    }

    public static void addListener(Runnable r) {
        if (r != null && !LISTENERS.contains(r)) LISTENERS.add(r);
    }

    public static void removeListener(Runnable r) {
        if (r != null) LISTENERS.remove(r);
    }

    private static void fire() {
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Exception ignored) {
            }
        }
    }

    private static String shortMessage(String msg) {
        if (msg == null) return "";
        String s = msg.replace('\n', ' ').trim();
        return s.length() > 80 ? s.substring(0, 80) + "…" : s;
    }
}
