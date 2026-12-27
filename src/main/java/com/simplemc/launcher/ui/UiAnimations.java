package com.simplemc.launcher.ui;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.scene.Node;
import javafx.util.Duration;

/**
 * 界面软动画：页面切换淡入 + 轻微上移、覆盖层淡入淡出、按钮点击缩放反馈。
 *
 * <p>全部使用 JavaFX Timeline，不阻塞线程；在切换很快时由调用方 stop 并复位
 * 相关属性，避免界面停在半透明/偏移状态。</p>
 */
public final class UiAnimations {

    private UiAnimations() {}

    /** 淡入 + 从下方轻轻滑入到位 */
    public static Timeline fadeSlideIn(Node node, double offsetY, int millis) {
        if (node == null) return null;
        node.setOpacity(0);
        node.setTranslateY(offsetY);
        Timeline t = new Timeline(new KeyFrame(Duration.millis(millis),
                new KeyValue(node.opacityProperty(), 1, Interpolator.EASE_OUT),
                new KeyValue(node.translateYProperty(), 0, Interpolator.EASE_OUT)));
        t.play();
        return t;
    }

    /** 淡出后执行回调（用于关闭覆盖层时延迟移除节点） */
    public static Timeline fadeOut(Node node, int millis, Runnable onDone) {
        if (node == null) {
            if (onDone != null) onDone.run();
            return null;
        }
        Timeline t = new Timeline(new KeyFrame(Duration.millis(millis),
                new KeyValue(node.opacityProperty(), 0, Interpolator.EASE_IN)));
        if (onDone != null) {
            t.setOnFinished(e -> onDone.run());
        }
        t.play();
        return t;
    }

    /**
     * 从左侧屏幕外依次滑入到原位置（每个元素延迟 stepMillis 毫秒）。
     *
     * @param nodes     要动画的节点（按显示顺序）
     * @param offsetX   起始水平偏移（负值=左侧屏幕外）
     * @param millis    单个元素滑入时长
     * @param stepMillis 相邻元素的启动间隔
     */
    public static javafx.animation.ParallelTransition staggerSlideInFromLeft(
            java.util.List<Node> nodes, double offsetX, int millis, int stepMillis) {
        if (nodes == null || nodes.isEmpty()) return null;
        javafx.animation.ParallelTransition all = new javafx.animation.ParallelTransition();
        int index = 0;
        for (Node n : nodes) {
            if (n == null) continue;
            n.setOpacity(0);
            n.setTranslateX(-Math.abs(offsetX));
            Timeline t = new Timeline(new KeyFrame(Duration.millis(Math.max(1, millis)),
                    new KeyValue(n.opacityProperty(), 1, Interpolator.EASE_OUT),
                    new KeyValue(n.translateXProperty(), 0, Interpolator.EASE_OUT)));
            t.setDelay(Duration.millis((long) index * Math.max(0, stepMillis)));
            all.getChildren().add(t);
            index++;
        }
        all.play();
        return all;
    }

    /** 按钮按下/弹起的缩放反馈（target 传 0.96 或 1.0） */
    public static Timeline buttonScale(Node node, double target, int millis) {
        if (node == null) return null;
        Timeline t = new Timeline(new KeyFrame(Duration.millis(millis),
                new KeyValue(node.scaleXProperty(), target, Interpolator.EASE_OUT),
                new KeyValue(node.scaleYProperty(), target, Interpolator.EASE_OUT)));
        t.play();
        return t;
    }
}
