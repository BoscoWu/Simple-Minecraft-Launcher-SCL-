package com.simplemc.launcher.ui;

import com.simplemc.launcher.core.AiLogAnalyzer;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * AI 错误分析结果窗口：打开后立即显示「分析中」，后台请求 AI，完成后把结果填进文本框。
 */
public final class AiAnalysisDialog {

    private AiAnalysisDialog() {}

    public static void show(MainWindow window, Config config, Path mcDir, String reason) {
        if (window == null || config == null) return;
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("AI 错误分析");
        alert.setHeaderText(reason == null || reason.isBlank()
                ? "AI 正在分析错误日志" : "AI 错误分析：" + reason);

        TextArea area = new TextArea("正在收集错误日志并请求 AI 分析，请稍候...");
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefWidth(680);
        area.setPrefHeight(340);
        area.setStyle("-fx-font-size: 12.5px;");
        alert.getDialogPane().setContent(area);
        alert.getButtonTypes().setAll(ButtonType.CLOSE);
        try {
            alert.initOwner(window.stage());
        } catch (Exception ignored) {
        }
        alert.show();

        CompletableFuture.runAsync(() -> {
            try {
                String result = AiLogAnalyzer.analyze(config, mcDir, reason);
                Platform.runLater(() -> area.setText(result));
            } catch (Exception e) {
                Log.warn("AI 错误分析失败: " + e.getMessage());
                Platform.runLater(() -> area.setText("AI 分析失败：\n" + e.getMessage()
                        + "\n\n请检查「设置 → AI 错误分析」里的 API 密钥、接口地址和模型。"));
            }
        });
    }
}
