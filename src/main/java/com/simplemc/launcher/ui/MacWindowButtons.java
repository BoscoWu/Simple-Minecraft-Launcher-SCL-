package com.simplemc.launcher.ui;

import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Cursor;
import javafx.scene.layout.HBox;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;

/**
 * macOS 风格的窗口控制按钮：左上角红黄绿三个圆点。
 *
 * <p>macOS 的窗口按钮在左上角，顺序是「关窗-最小化-最大化」，
 * 直径 12px、间距 8px。启动器用的是无边框窗口，
 * 系统不会自动画这三个点，所以自己画一套，行为对齐 macOS。</p>
 *
 * <p>单独抽出来是为了能在非 macOS 上直接测（不依赖系统判定）。</p>
 */
public final class MacWindowButtons {

    /** 关窗红 */
    public static final String CLOSE_NORMAL = "#ff5f57";
    public static final String CLOSE_HOVER = "#e0443e";
    /** 最小化黄 */
    public static final String MIN_NORMAL = "#febc2e";
    public static final String MIN_HOVER = "#dea123";
    /** 最大化绿 */
    public static final String ZOOM_NORMAL = "#28c840";
    public static final String ZOOM_HOVER = "#1aab29";

    /** 圆点半径（视觉半径 6 → 直径 12，和 macOS 一致） */
    public static final double RADIUS = 6;

    private MacWindowButtons() {}

    /**
     * 造一组红黄绿圆点。
     *
     * @param onClose    点红点
     * @param onMinimize 点黄点
     * @param onZoom     点绿点
     */
    public static HBox create(Runnable onClose, Runnable onMinimize, Runnable onZoom) {
        HBox box = new HBox(8);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(0, 10, 0, 2));
        box.getStyleClass().add("mac-window-buttons");

        Circle close = dot(CLOSE_NORMAL, CLOSE_HOVER, "关闭", onClose);
        Circle min = dot(MIN_NORMAL, MIN_HOVER, "最小化", onMinimize);
        Circle zoom = dot(ZOOM_NORMAL, ZOOM_HOVER, "缩放", onZoom);

        box.getChildren().addAll(close, min, zoom);
        return box;
    }

    private static Circle dot(String normal, String hover,
                              String tip, Runnable action) {
        Circle c = new Circle(RADIUS);
        Color base = Color.web(normal);
        c.setFill(base);
        c.setStroke(base.darker());
        c.setStrokeWidth(0.5);
        c.setCursor(Cursor.HAND);
        c.setAccessibleText(tip);

        // 悬停高亮，颜色变化提示可点
        c.setOnMouseEntered(e -> c.setFill(Color.web(hover)));
        c.setOnMouseExited(e -> c.setFill(base));
        if (action != null) {
            c.setOnMouseClicked(e -> action.run());
        }
        return c;
    }
}
