package com.simplemc.launcher.core;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 全局下载任务管理器。
 *
 * <p>游戏版本、模组、整合包、服务端、插件、Java、启动器更新等下载操作
 * 都会在开始前 {@link #start(String)} 一个任务，并持续更新进度；界面右下角的
 * 圆形下载按钮和「任务管理」面板都从这里读取数据。</p>
 *
 * <p>任务进度有两种：已知总大小时按字节计算百分比；不知道总大小时
 * （例如只回报阶段文字）进度条显示为不确定状态。</p>
 */
public final class DownloadTaskManager {

    private DownloadTaskManager() {}

    public enum Status { RUNNING, DONE, FAILED, CANCELLED }

    public static final class Task {
        public final String id = java.util.UUID.randomUUID().toString();
        public volatile String name = "下载";
        /** 当前阶段说明，比如「下载文件」「解压中」「安装加载器」 */
        public volatile String detail = "";
        /** 已下载/已处理字节 */
        public volatile long done;
        /** 总字节；0 表示未知 */
        public volatile long total;
        /** 实时速度（字节/秒） */
        public volatile double speed;
        public volatile Status status = Status.RUNNING;
        public volatile String error = "";

        private volatile long lastBytes = -1;
        private volatile long lastTime = System.currentTimeMillis();
        private final AtomicBoolean cancelFlag = new AtomicBoolean(false);

        public boolean isCancelled() {
            return cancelFlag.get() || status == Status.CANCELLED;
        }

        /** 0~1；未知总大小时返回 -1（不确定进度） */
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

    /** 开始一个任务（状态为 RUNNING） */
    public static Task start(String name) {
        Task t = new Task();
        t.name = (name == null || name.isBlank()) ? "下载" : name;
        TASKS.add(t);
        fire();
        return t;
    }

    /** 更新当前阶段说明 */
    public static void stage(Task t, String detail) {
        if (t == null || t.status != Status.RUNNING) return;
        t.detail = detail == null ? "" : detail;
        fire();
    }

    /**
     * 更新下载进度。
     *
     * @param done  已完成字节
     * @param total 总字节；&lt;=0 表示未知
     */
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

    /** 任务成功完成 */
    public static void done(Task t) {
        if (t == null || t.status != Status.RUNNING) return;
        t.status = Status.DONE;
        t.error = "";
        t.speed = 0;
        if (t.total > 0) t.done = t.total;
        t.detail = "已完成";
        fire();
    }

    /** 任务失败（如果是用户取消的，保持「已取消」状态） */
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

    /** 请求取消任务（下载线程会在下一个检查点中止） */
    public static void cancel(Task t) {
        if (t == null) return;
        t.requestCancel();
        fire();
    }

    /** 取消所有进行中的任务 */
    public static void cancelAll() {
        for (Task t : TASKS) {
            if (t.status == Status.RUNNING) t.requestCancel();
        }
        fire();
    }

    /** 从列表里移除一个任务（取消中的任务也可以移除） */
    public static void remove(Task t) {
        if (t == null) return;
        TASKS.remove(t);
        fire();
    }

    /** 清除所有已结束的任务 */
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

    /** 总进度 0~1；没有任何已知大小的任务时返回 -1 */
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

    /** 所有进行中任务的速度之和（字节/秒） */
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
