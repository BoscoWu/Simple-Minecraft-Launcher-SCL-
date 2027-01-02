package com.simplemc.launcher.ui;

import javafx.animation.Interpolator;
import javafx.animation.KeyFrame;
import javafx.animation.KeyValue;
import javafx.animation.Timeline;
import javafx.scene.Node;
import javafx.util.Duration;


public final class UiAnimations {

    private UiAnimations() {}

    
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

    
    public static Timeline buttonScale(Node node, double target, int millis) {
        if (node == null) return null;
        Timeline t = new Timeline(new KeyFrame(Duration.millis(millis),
                new KeyValue(node.scaleXProperty(), target, Interpolator.EASE_OUT),
                new KeyValue(node.scaleYProperty(), target, Interpolator.EASE_OUT)));
        t.play();
        return t;
    }
}
