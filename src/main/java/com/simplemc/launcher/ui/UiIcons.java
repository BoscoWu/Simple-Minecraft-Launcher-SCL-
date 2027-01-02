package com.simplemc.launcher.ui;

import javafx.scene.Node;
import javafx.scene.layout.StackPane;
import javafx.scene.paint.Color;
import javafx.scene.shape.SVGPath;
import javafx.scene.shape.StrokeLineCap;
import javafx.scene.shape.StrokeLineJoin;

/**
 * 矢量小图标（24x24 线性图标）。
 *
 * <p>之前界面里大量使用 emoji 当图标，macOS 的 JavaFX 对部分 emoji
 * （比如 ✨、🖥、🖼）渲染不出来，会显示成空白或方块。这里统一改用
 * SVGPath 绘制，三个平台表现一致。</p>
 */
public final class UiIcons {

    private UiIcons() {}

    /** 生成一个指定大小、指定颜色的图标节点（24 单位坐标系等比缩放） */
    public static Node icon(String id, double size, String color) {
        SVGPath p = new SVGPath();
        p.setContent(path(id));
        p.setFill(Color.TRANSPARENT);
        p.setStroke(Color.web(color));
        p.setStrokeWidth(1.7);
        p.setStrokeLineCap(StrokeLineCap.ROUND);
        p.setStrokeLineJoin(StrokeLineJoin.ROUND);
        double s = size / 24.0;
        p.setScaleX(s);
        p.setScaleY(s);
        p.setMouseTransparent(true);
        StackPane box = new StackPane(p);
        box.setMinSize(size, size);
        box.setPrefSize(size, size);
        box.setMaxSize(size, size);
        box.setPickOnBounds(false);
        return box;
    }

    public static String path(String id) {
        return switch (id == null ? "" : id) {
            case "overview" -> "M3.5 3.5h7v7h-7z M13.5 3.5h7v7h-7z M3.5 13.5h7v7h-7z M13.5 13.5h7v7h-7z";
            case "settings" -> "M4 6.5h16 M4 12h16 M4 17.5h16 "
                    + "M9.3 6.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0 "
                    + "M18.3 12a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0 "
                    + "M12 17.5a1.5 1.5 0 1 1-3 0 1.5 1.5 0 1 1 3 0";
            case "saves" -> "M12 3l8.5 4.6v8.8L12 21l-8.5-4.6V7.6L12 3z "
                    + "M3.5 7.6L12 12.2l8.5-4.6 M12 12.2V21";
            case "image" -> "M4 4.5h16v15H4z M4 16.5l4.3-4.3 3.4 3.4 2.7-2.7 5.6 5.6 "
                    + "M10.2 9.4a1.3 1.3 0 1 1-2.6 0 1.3 1.3 0 1 1 2.6 0";
            case "mods" -> "M14.7 6.3a4.2 4.2 0 0 0-5.5 5.5L3.6 17.4a1.8 1.8 0 0 0 0 2.6l.4.4a1.8 1.8 0 0 0 2.6 0l5.6-5.6a4.2 4.2 0 0 0 5.5-5.5l-2.5 2.5-2.4-.5-.5-2.4 2.4-2.5z";
            case "resourcepacks" -> "M12 3.2a8.8 8.8 0 1 0 0 17.6h1.2a1.9 1.9 0 0 0 0-3.8h-.8a1.8 1.8 0 0 1 0-3.6h3.6a3.8 3.8 0 0 0 3.8-3.8c0-3.4-3.6-6.4-8-6.4z "
                    + "M8.2 10.1h.01 M10.6 7.5h.01 M14.6 7.6h.01 M7.9 14.1h.01";
            case "shaderpacks" -> "M12 8a4 4 0 1 0 0 8 4 4 0 0 0 0-8z "
                    + "M12 2.6v2.2 M12 19.2v2.2 M2.6 12h2.2 M19.2 12h2.2 "
                    + "M5.3 5.3l1.6 1.6 M17.1 17.1l1.6 1.6 M18.7 5.3l-1.6 1.6 M6.9 17.1l-1.6 1.6";
            case "servers" -> "M4 4h16v6H4z M4 14h16v6H4z "
                    + "M7 7h.01 M7 17h.01 M11 7h5 M11 17h5";
            case "globe" -> "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z "
                    + "M3 12h18 M12 3c2.8 2.8 2.8 15.2 0 18 M12 3c-2.8 2.8-2.8 15.2 0 18";
            case "back" -> "M14.5 5L7.5 12l7 7";
            case "download" -> "M12 3.5V15 M7.5 10.5L12 15l4.5-4.5 M4.5 20h15";
            case "stop" -> "M7 7h10v10H7z";
            case "close" -> "M6 6l12 12 M18 6L6 18";
            case "minimize" -> "M5 12h14";
            case "maximize" -> "M5.5 5.5h13v13h-13z";
            case "restore" -> "M4.5 4.5h10v10h-10z M7.5 17.5h12v-10 "
                    + "M19.5 17.5v2.5h-15v-15h2.5";
            case "check" -> "M5 12.5l4.5 4.5L19 7";
            case "trash" -> "M4 7h16 M9.5 7V4.5h5V7 M6.8 7l.9 13h8.6l.9-13 M10 11v5 M14 11v5";
            case "folder" -> "M3.5 6h6l2 2h9v11h-17V6z";
            case "search" -> "M10.5 4a6.5 6.5 0 1 0 0 13 6.5 6.5 0 0 0 0-13z M15.5 15.5L20 20";
            case "refresh" -> "M20 12a8 8 0 1 1-2.4-5.7 M20 4v5h-5";
            case "box" -> "M12 3l8 4.5v9L12 21l-8-4.5v-9L12 3z M4 7.5l8 4.5 8-4.5 M12 12v9";
            default -> "M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z";
        };
    }
}
