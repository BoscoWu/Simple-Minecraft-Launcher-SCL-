package com.simplemc.launcher.ui;

import javafx.scene.paint.Color;


public final class Theme {

    private Theme() {}

    
    
    public static String PRIMARY = "#3572b0";
    public static String PRIMARY_HOVER = "#2a5d94";
    public static String PRIMARY_LIGHT = "#4a8ad4";

    
    public static String BG = "#f0f4f8";
    public static final String WHITE = "#ffffff";
    public static final String SIDEBAR = "#ffffff";

    
    public static final String TEXT = "#1a202c";
    public static final String TEXT_MUTED = "#6b7684";
    public static final String TEXT_ON_PRIMARY = "#ffffff";
    public static final String TEXT_ON_PRIMARY_DIM = "#dce8f5";

    
    public static final String SUCCESS = "#2FA84F";
    public static final String DANGER = "#c94f4f";
    public static final String DANGER_HOVER = "#a83c3c";
    public static final String WARN = "#d97706";
    public static final String GRAY_BTN = "#9aa0a6";
    public static final String GRAY_HOVER = "#7d8388";

    
    public static final String BORDER = "#d8dee6";
    public static final String BORDER_LIGHT = "#e8edf2";

    
    


    public static final boolean ROUNDED =
            com.simplemc.launcher.util.Constants.useRoundedCorners();
    public static final double RADIUS = ROUNDED ? 8 : 0;
    public static final double RADIUS_SM = ROUNDED ? 6 : 0;

    public static Color color(String hex) {
        return Color.web(hex);
    }

    
    private static final String CSS_TEMPLATE = """
        .root {
            -fx-font-family: "Microsoft YaHei UI", "Segoe UI", "PingFang SC", sans-serif;
            -fx-font-size: 13px;
            -fx-background-color: %BG%;
        }

        /* ---------- 顶部栏 ---------- */
        /* 全平台统一 30px（与 macOS 系统标题栏同高，原生三个点比例协调） */
        .titlebar {
            -fx-background-color: %PRIMARY%;
            -fx-pref-height: 30;
            -fx-min-height: 30;
            -fx-max-height: 30;
        }
        .titlebar-label {
            -fx-text-fill: white;
            -fx-font-size: 14px;
            -fx-font-weight: bold;
        }
        .nav-btn {
            -fx-background-color: transparent;
            -fx-text-fill: %TEXT_ON_PRIMARY_DIM%;
            -fx-font-size: 12.5px;
            -fx-padding: 4 12 4 12;
            -fx-background-radius: %RAD%;
            -fx-cursor: hand;
        }
        .nav-btn:hover {
            -fx-background-color: %PRIMARY_LIGHT%;
            -fx-text-fill: white;
        }
        .nav-btn-active {
            -fx-background-color: %PRIMARY_LIGHT%;
            -fx-text-fill: white;
        }
        .win-btn {
            -fx-background-color: transparent;
            -fx-text-fill: white;
            -fx-font-size: 13.5px;
            -fx-pref-width: 40;
            -fx-pref-height: 30;
            -fx-max-height: 30;
            -fx-background-radius: 0;
            -fx-padding: 0;
            -fx-cursor: hand;
        }
        .win-btn:hover {
            -fx-background-color: %PRIMARY_LIGHT%;
        }
        .win-btn-close:hover {
            -fx-background-color: #e81123;
        }
        /* Windows 原生风格标题栏按钮：46px 宽、全高、悬停半透明高亮 */
        .win-btn-win {
            -fx-pref-width: 46;
            -fx-min-width: 46;
            -fx-max-width: 46;
            -fx-pref-height: 30;
            -fx-min-height: 30;
            -fx-max-height: 30;
        }
        .win-btn-win:hover {
            -fx-background-color: rgba(255, 255, 255, 0.18);
        }
        .win-btn-win:pressed {
            -fx-background-color: rgba(255, 255, 255, 0.28);
        }
        .win-btn-close.win-btn-win:hover {
            -fx-background-color: #e81123;
        }
        .win-btn-close.win-btn-win:pressed {
            -fx-background-color: #c50f1f;
        }

        /* ---------- 侧边栏 ---------- */
        .sidebar {
            -fx-background-color: white;
            -fx-pref-width: 220;
            -fx-min-width: 220;
            -fx-padding: 16;
            -fx-border-color: transparent %BORDER_LIGHT% transparent transparent;
            -fx-border-width: 0 1 0 0;
        }
        .avatar {
            -fx-background-radius: %RAD%;
        }
        .player-name {
            -fx-font-size: 16px;
            -fx-font-weight: bold;
            -fx-text-fill: %TEXT%;
        }
        .player-status {
            -fx-font-size: 12px;
            -fx-text-fill: %TEXT_MUTED%;
        }

        /* ---------- 按钮 ---------- */
        .btn-primary {
            -fx-background-color: %PRIMARY%;
            -fx-text-fill: white;
            -fx-background-radius: %RADIUS%;
            -fx-padding: 7 18 7 18;
            -fx-font-size: 13px;
            -fx-cursor: hand;
        }
        .btn-primary:hover { -fx-background-color: %PRIMARY_HOVER%; }
        .btn-primary:disabled { -fx-opacity: 0.55; }

        .btn-default {
            -fx-background-color: #e8eef6;
            -fx-text-fill: %PRIMARY%;
            -fx-background-radius: %RADIUS%;
            -fx-padding: 7 18 7 18;
            -fx-font-size: 13px;
            -fx-cursor: hand;
        }
        .btn-default:hover { -fx-background-color: #d5e3f3; }

        .btn-danger {
            -fx-background-color: %DANGER%;
            -fx-text-fill: white;
            -fx-background-radius: %RADIUS%;
            -fx-padding: 7 18 7 18;
            -fx-font-size: 13px;
            -fx-cursor: hand;
        }
        .btn-danger:hover { -fx-background-color: %DANGER_HOVER%; }

        .btn-gray {
            -fx-background-color: %GRAY_BTN%;
            -fx-text-fill: white;
            -fx-background-radius: %RADIUS%;
            -fx-padding: 6 14 6 14;
            -fx-font-size: 12px;
            -fx-cursor: hand;
        }
        .btn-gray:hover { -fx-background-color: %GRAY_HOVER%; }

        .btn-launch {
            -fx-background-color: white;
            -fx-border-color: %PRIMARY%;
            -fx-border-radius: %RADIUS%;
            -fx-border-width: 2;
            -fx-text-fill: %PRIMARY%;
            -fx-font-size: 18px;
            -fx-font-weight: bold;
            -fx-background-radius: %RADIUS%;
            -fx-padding: 12 0 12 0;
            -fx-cursor: hand;
            -fx-pref-height: 56;
        }
        .btn-launch:hover { -fx-background-color: #eaf2fb; }

        /* ---------- 下载页左侧分类 ---------- */
        .dl-nav {
            -fx-background-color: white;
            -fx-pref-width: 170;
            -fx-min-width: 170;
            -fx-padding: 12 8 12 8;
        }
        /* 所有分类按钮统一尺寸：高度固定，宽度撑满侧栏 */
        .dl-nav-item {
            -fx-background-color: transparent;
            -fx-text-fill: %TEXT%;
            -fx-font-size: 14px;
            -fx-padding: 0 12 0 12;
            -fx-background-radius: %RAD%;
            -fx-alignment: CENTER_LEFT;
            -fx-cursor: hand;
            -fx-min-width: 0;
            -fx-pref-width: 154;
            -fx-max-width: infinity;
            -fx-min-height: 36;
            -fx-pref-height: 36;
            -fx-max-height: 36;
        }
        .dl-nav-item:hover { -fx-background-color: #eef3f9; }
        .dl-nav-item-active {
            -fx-background-color: #e3eefb;
            -fx-text-fill: %PRIMARY%;
            -fx-font-weight: bold;
        }

        /* ---------- 卡片 ---------- */
        .card {
            -fx-background-color: white;
            -fx-background-radius: %RADIUS%;
            -fx-border-color: %BORDER_LIGHT%;
            -fx-border-radius: %RADIUS%;
            -fx-border-width: 1;
        }
        .card-title {
            -fx-font-size: 14px;
            -fx-font-weight: bold;
            -fx-text-fill: %TEXT%;
        }
        .mod-card {
            -fx-background-color: white;
            -fx-background-radius: %RADIUS%;
            -fx-border-color: %BORDER_LIGHT%;
            -fx-border-radius: %RADIUS%;
            -fx-border-width: 1;
            -fx-padding: 12;
        }
        .mod-card:hover {
            -fx-border-color: #b9d3ef;
            -fx-effect: dropshadow(gaussian, rgba(53,114,176,0.14), 10, 0, 0, 2);
        }
        .mod-title {
            -fx-font-size: 14px;
            -fx-font-weight: bold;
            -fx-text-fill: %TEXT%;
        }
        .mod-desc {
            -fx-font-size: 12px;
            -fx-text-fill: %TEXT_MUTED%;
        }

        /* ---------- 输入框 ---------- */
        .text-field, .combo-box, .text-area {
            -fx-background-radius: %RAD%;
            -fx-border-radius: %RAD%;
            -fx-border-color: %BORDER%;
            -fx-border-width: 1;
            -fx-background-color: white;
            -fx-padding: 6 10 6 10;
        }
        .text-field:focused {
            -fx-border-color: %PRIMARY%;
            -fx-border-width: 1.5;
        }

        /* ---------- 列表 ---------- */
        .server-row {
            -fx-background-color: transparent;
            -fx-padding: 6 8 6 8;
        }
        .server-row:hover { -fx-background-color: #f5f9fd; }

        /* ---------- 滚动条 ---------- */
        .scroll-bar:vertical {
            -fx-background-color: transparent;
            -fx-pref-width: 10;
        }
        .scroll-bar .thumb {
            -fx-background-color: #c6ccd4;
            -fx-background-radius: %RAD%;
        }
        .scroll-bar .thumb:hover { -fx-background-color: #a8b0ba; }
        .scroll-bar .increment-button,
        .scroll-bar .decrement-button {
            -fx-background-color: transparent;
            -fx-pref-height: 0;
        }
        .list-view { -fx-background-color: transparent; -fx-border-color: transparent; }

        /* ---------- 进度 ---------- */
        .progress-bar > .track {
            -fx-background-color: #e4e9ef;
            -fx-background-radius: %RAD%;
        }
        .progress-bar > .bar {
            -fx-background-color: %PRIMARY%;
            -fx-background-radius: %RAD%;
        }

        /* ---------- 分区标题 ---------- */
        .section-title {
            -fx-font-size: 15px;
            -fx-font-weight: bold;
            -fx-text-fill: %PRIMARY%;
        }
        .muted { -fx-text-fill: %TEXT_MUTED%; -fx-font-size: 12px; }
        .hint { -fx-text-fill: #b45309; -fx-font-size: 12px; }

        /* ---------- 下载任务按钮 & 任务管理 ---------- */
        .download-fab {
            -fx-background-color: %PRIMARY%;
            -fx-background-radius: 999;
            -fx-min-width: 48; -fx-min-height: 48;
            -fx-max-width: 48; -fx-max-height: 48;
            -fx-padding: 0;
            -fx-cursor: hand;
            -fx-effect: dropshadow(gaussian, rgba(20,40,80,0.30), 18, 0, 0, 6);
        }
        .download-fab:hover { -fx-background-color: %PRIMARY_HOVER%; }
        .download-fab:pressed { -fx-effect: dropshadow(gaussian, rgba(20,40,80,0.22), 10, 0, 0, 3); }
        .stop-fab { -fx-background-color: %DANGER%; }
        .stop-fab:hover { -fx-background-color: %DANGER_HOVER%; }
        .fab-badge {
            -fx-background-color: %DANGER%;
            -fx-background-radius: 999;
            -fx-text-fill: white;
            -fx-font-size: 10px;
            -fx-font-weight: bold;
            -fx-min-width: 18; -fx-min-height: 18;
            -fx-alignment: center;
            -fx-padding: 0 4 0 4;
        }
        .task-card {
            -fx-background-color: white;
            -fx-background-radius: 10;
            -fx-border-color: %BORDER_LIGHT%;
            -fx-border-radius: 10;
            -fx-padding: 12 14 12 14;
        }
        .task-name { -fx-font-size: 13.5px; -fx-font-weight: bold; -fx-text-fill: %TEXT%; }
        .task-detail { -fx-font-size: 12px; -fx-text-fill: %TEXT_MUTED%; }
        .task-stat-card {
            -fx-background-color: white;
            -fx-background-radius: 10;
            -fx-border-color: %BORDER_LIGHT%;
            -fx-border-radius: 10;
            -fx-padding: 14 16 14 16;
        }
        .task-stat-label { -fx-font-size: 12px; -fx-text-fill: %TEXT_MUTED%; }
        .task-stat-value { -fx-font-size: 18px; -fx-font-weight: bold; -fx-text-fill: %PRIMARY%; }
        .task-big-value { -fx-font-size: 24px; -fx-font-weight: bold; -fx-text-fill: %PRIMARY%; }

        /* loading overlay */
        .overlay-bg { -fx-background-color: rgba(255,255,255,0.92); }
        """;


    
    private static String currentScheme = "blue";

    
    public static final String[][] SCHEMES = {
            {"blue",   "经典蓝", "#3572b0", "#2a5d94", "#4a8ad4", "#f0f4f8"},
            {"green",  "森林绿", "#2f7d4f", "#256340", "#49a06a", "#eff6f1"},
            {"orange", "落日橙", "#c26320", "#9e4f19", "#e07c39", "#fdf4ec"},
            {"purple", "紫罗兰", "#6b46c1", "#553aa0", "#8a6ad6", "#f4f1fb"},
            {"pink",   "少女粉", "#c2557f", "#9e4166", "#e07ba0", "#fdf1f5"},
            {"dark",   "暗夜蓝", "#3b6fb5", "#2d5590", "#5c8fd0", "#101722"},
    };

    


    public static void applyScheme(String id) {
        String[] picked = SCHEMES[0];
        if (id != null) {
            for (String[] s : SCHEMES) {
                if (s[0].equalsIgnoreCase(id.trim())) { picked = s; break; }
            }
        }
        currentScheme = picked[0];
        PRIMARY = picked[2];
        PRIMARY_HOVER = picked[3];
        PRIMARY_LIGHT = picked[4];
        BG = picked[5];
    }

    


    public static final String[] PALETTE = {
            "#000000 黑色", "#FFFFFF 白色", "#6b7684 灰色",
            "#3572b0 经典蓝", "#3b6fb5 暗夜蓝", "#1e88e5 天蓝",
            "#00897b 青绿", "#2f7d4f 森林绿", "#43a047 绿色",
            "#7cb342 草绿", "#c0ca33 黄绿", "#fdd835 黄色",
            "#fb8c00 橙色", "#c26320 落日橙", "#e53935 红色",
            "#c2557f 少女粉", "#d81b60 玫红", "#8e24aa 紫色",
            "#6b46c1 紫罗兰", "#3949ab 靛蓝", "#6d4c41 棕色",
    };

    
    public static String hexOf(String paletteEntry) {
        if (paletteEntry == null) return "#000000";
        int sp = paletteEntry.indexOf(' ');
        String hex = sp > 0 ? paletteEntry.substring(0, sp) : paletteEntry;
        hex = hex.trim();
        if (!hex.startsWith("#")) hex = "#" + hex;
        return normalizeHex(hex) ? hex : "#000000";
    }

    
    public static String nameOf(String paletteEntry) {
        if (paletteEntry == null) return "";
        int sp = paletteEntry.indexOf(' ');
        return sp > 0 ? paletteEntry.substring(sp + 1).trim() : "";
    }

    
    public static boolean normalizeHex(String hex) {
        return hex != null && hex.matches("#[0-9a-fA-F]{6}");
    }

    
    public static String paletteName(String hex) {
        if (hex == null) return "";
        for (String p : PALETTE) {
            if (hexOf(p).equalsIgnoreCase(hex)) return nameOf(p);
        }
        return "";
    }

    


    public static void applyPrimary(String hex) {
        if (!normalizeHex(hex)) return;
        PRIMARY = hex;
        PRIMARY_HOVER = shade(hex, -0.18);
        PRIMARY_LIGHT = shade(hex, 0.22);
        BG = tint(hex, 0.94);
        currentScheme = hex;
    }

    
    public static String entryOf(String hex) {
        if (!normalizeHex(hex)) return "#000000 黑色";
        String name = paletteName(hex);
        return hex + (name.isEmpty() ? "" : " " + name);
    }

    
    private static String shade(String hex, double factor) {
        int r = Integer.parseInt(hex.substring(1, 3), 16);
        int g = Integer.parseInt(hex.substring(3, 5), 16);
        int b = Integer.parseInt(hex.substring(5, 7), 16);
        r = clamp255(factor >= 0 ? r + (int) ((255 - r) * factor) : r + (int) (r * factor));
        g = clamp255(factor >= 0 ? g + (int) ((255 - g) * factor) : g + (int) (g * factor));
        b = clamp255(factor >= 0 ? b + (int) ((255 - b) * factor) : b + (int) (b * factor));
        return String.format("#%02x%02x%02x", r, g, b);
    }

    
    private static String tint(String hex, double white) {
        int r = Integer.parseInt(hex.substring(1, 3), 16);
        int g = Integer.parseInt(hex.substring(3, 5), 16);
        int b = Integer.parseInt(hex.substring(5, 7), 16);
        r = clamp255((int) (r + (255 - r) * white));
        g = clamp255((int) (g + (255 - g) * white));
        b = clamp255((int) (b + (255 - b) * white));
        return String.format("#%02x%02x%02x", r, g, b);
    }

    private static int clamp255(int v) {
        return Math.max(0, Math.min(255, v));
    }

    public static String schemeId() {
        return currentScheme;
    }

    
    public static String schemeName(String id) {
        for (String[] s : SCHEMES) {
            if (s[0].equalsIgnoreCase(id)) return s[1];
        }
        return SCHEMES[0][1];
    }

    
    public static String schemeIdOf(String displayName) {
        for (String[] s : SCHEMES) {
            if (s[1].equals(displayName)) return s[0];
        }
        return "blue";
    }

    


    public static String css() {
        return CSS_TEMPLATE
                .replace("%BG%", BG)
                .replace("%PRIMARY%", PRIMARY)
                .replace("%PRIMARY_HOVER%", PRIMARY_HOVER)
                .replace("%PRIMARY_LIGHT%", PRIMARY_LIGHT)
                .replace("%TEXT%", TEXT)
                .replace("%TEXT_MUTED%", TEXT_MUTED)
                .replace("%TEXT_ON_PRIMARY_DIM%", TEXT_ON_PRIMARY_DIM)
                .replace("%DANGER%", DANGER)
                .replace("%DANGER_HOVER%", DANGER_HOVER)
                .replace("%GRAY_BTN%", GRAY_BTN)
                .replace("%GRAY_HOVER%", GRAY_HOVER)
                .replace("%BORDER%", BORDER)
                .replace("%BORDER_LIGHT%", BORDER_LIGHT)
                .replace("%RAD%", String.valueOf((int) RADIUS_SM))
                .replace("%RADIUS%", String.valueOf((int) RADIUS));
    }
}
