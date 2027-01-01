package com.simplemc.launcher.ui;

import com.simplemc.launcher.core.AiLogAnalyzer;
import com.simplemc.launcher.core.LocalLogAnalyzer;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.scene.control.Alert;
import javafx.scene.control.ButtonType;
import javafx.scene.control.TextArea;

import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;

/**
 * 错误日志分析窗口：先用本地规则分析（不需要 AI / API 密钥）立即给出结果；
 * 如果开启了 AI 分析并填了 API 密钥，再把同一份日志发给 AI 做补充分析。
 */
public final class ErrorAnalysisDialog {

    private ErrorAnalysisDialog() {}

    public static void show(MainWindow window, Config config, Path mcDir, String reason) {
        if (window == null || config == null) return;
        Alert alert = new Alert(Alert.AlertType.INFORMATION);
        alert.setTitle("错误日志分析");
        alert.setHeaderText(reason == null || reason.isBlank()
                ? "错误日志分析" : "错误日志分析：" + reason);

        TextArea area = new TextArea("正在收集错误日志并进行本地规则分析...");
        area.setEditable(false);
        area.setWrapText(true);
        area.setPrefWidth(700);
        area.setPrefHeight(380);
        area.setStyle("-fx-font-size: 12.5px;");
        alert.getDialogPane().setContent(area);
        alert.getButtonTypes().setAll(ButtonType.CLOSE);
        try {
            alert.initOwner(window.stage());
        } catch (Exception ignored) {
        }
        alert.show();

        CompletableFuture.runAsync(() -> {
            String logText;
            String local;
            try {
                logText = AiLogAnalyzer.collectErrorLog(config, mcDir, reason);
                local = LocalLogAnalyzer.analyze(logText, reason);
            } catch (Exception e) {
                logText = "";
                local = "本地规则分析失败：\n" + e.getMessage();
            }
            final String baseText = local;
            Platform.runLater(() -> area.setText(baseText));

            if (!AiLogAnalyzer.aiReady(config)) return;
            final String logForAi = logText;
            final String provider = AiLogAnalyzer.provider(config);
            final String model = AiLogAnalyzer.model(config);
            final String aiHeader = "\n\n────────── AI 分析（" + provider + " / " + model + "）──────────\n";
            Platform.runLater(() -> area.setText(baseText + aiHeader + "正在请求 AI 分析，请稍候..."));
            try {
                String ai = AiLogAnalyzer.analyzeWithLog(config, logForAi, reason);
                Platform.runLater(() -> area.setText(baseText + aiHeader + ai));
            } catch (Exception e) {
                Log.warn("AI 错误分析失败: " + e.getMessage());
                Platform.runLater(() -> area.setText(baseText + aiHeader
                        + "AI 分析失败：" + e.getMessage()
                        + "\n\n请检查「设置 → AI 错误分析」里的服务商、API 密钥、接口地址和模型；"
                        + "上面的本地规则分析不受影响。"));
            }
        });
    }
}
