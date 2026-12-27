package com.simplemc.launcher.ui;

import com.simplemc.launcher.core.DownloadTaskManager;
import com.simplemc.launcher.core.DownloadTaskManager.Status;
import com.simplemc.launcher.core.DownloadTaskManager.Task;
import com.simplemc.launcher.util.Downloader;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 「任务管理」面板：左侧总进度/下载速度/剩余文件，右侧每个下载任务的进度。
 *
 * <p>纯本启动器风格（白卡片 + 主题色），不是 MyServer 界面。</p>
 */
public final class DownloadTaskPanel {

    private final MainWindow window;
    private final Runnable onClose;
    private final BorderPane root = new BorderPane();

    private final Label overallLabel = new Label("—");
    private final Label speedLabel = new Label("0 B/s");
    private final Label remainLabel = new Label("0");
    private final Label countLabel = new Label("");
    private final VBox listBox = new VBox(10);
    private final Label emptyLabel = new Label("暂无下载任务");
    private final Button cancelAllBtn = new Button("全部取消");
    private final Button clearBtn = new Button("清除已完成");

    private final Map<String, Row> rows = new HashMap<>();

    public DownloadTaskPanel(MainWindow window, Runnable onClose) {
        this.window = window;
        this.onClose = onClose == null ? window::closeOverlay : onClose;
        build();
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        root.setStyle("-fx-background-color: " + Theme.BG + ";");

        // ---------- 顶部 ----------
        HBox top = new HBox(10);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(14, 16, 10, 16));
        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        back.setOnAction(e -> onClose.run());
        Label title = new Label("任务管理");
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        countLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        cancelAllBtn.getStyleClass().add("btn-default");
        cancelAllBtn.setStyle("-fx-padding: 5 12 5 12; -fx-font-size: 12px;");
        cancelAllBtn.setOnAction(e -> DownloadTaskManager.cancelAll());

        clearBtn.getStyleClass().add("btn-default");
        clearBtn.setStyle("-fx-padding: 5 12 5 12; -fx-font-size: 12px;");
        clearBtn.setOnAction(e -> DownloadTaskManager.clearFinished());

        top.getChildren().addAll(back, title, countLabel, spacer, cancelAllBtn, clearBtn);
        root.setTop(top);

        // ---------- 左侧统计 ----------
        VBox side = new VBox(12);
        side.setPadding(new Insets(0, 12, 12, 16));
        side.setPrefWidth(190);
        side.setMinWidth(190);
        side.setMaxWidth(190);

        VBox progressCard = statCard("总进度", overallLabel, true);
        VBox speedCard = statCard("下载速度", speedLabel, false);
        VBox remainCard = statCard("剩余文件", remainLabel, false);
        side.getChildren().addAll(progressCard, speedCard, remainCard);
        root.setLeft(side);

        // ---------- 右侧任务列表 ----------
        ScrollPane scroll = new ScrollPane(listBox);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        listBox.setPadding(new Insets(0, 16, 14, 0));

        emptyLabel.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        javafx.scene.layout.StackPane center = new javafx.scene.layout.StackPane(
                scroll, emptyLabel);
        center.setStyle("-fx-background-color: transparent;");
        root.setCenter(center);

        refresh();
    }

    private VBox statCard(String label, Label value, boolean big) {
        VBox card = new VBox(4);
        card.getStyleClass().add("task-stat-card");
        Label l = new Label(label);
        l.getStyleClass().add("task-stat-label");
        value.getStyleClass().add(big ? "task-big-value" : "task-stat-value");
        card.getChildren().addAll(l, value);
        return card;
    }

    /** 由 MainWindow 定时调用，更新统计与每一行 */
    public void refresh() {
        List<Task> tasks = DownloadTaskManager.snapshot();

        double overall = DownloadTaskManager.overallProgress();
        overallLabel.setText(overall < 0 ? "—" : String.format("%.2f%%", overall * 100));
        speedLabel.setText(Downloader.humanSize((long) DownloadTaskManager.totalSpeed()) + "/s");
        remainLabel.setText(String.valueOf(DownloadTaskManager.runningCount()));

        int active = DownloadTaskManager.runningCount();
        int done = 0;
        for (Task t : tasks) if (t.status == Status.DONE) done++;
        countLabel.setText(tasks.isEmpty() ? "" : ("进行中 " + active + " · 已完成 " + done));

        Set<String> ids = new HashSet<>();
        for (Task t : tasks) {
            ids.add(t.id);
            Row row = rows.get(t.id);
            if (row == null) {
                row = new Row(t);
                rows.put(t.id, row);
                listBox.getChildren().add(row.node);
            }
            row.update(t);
        }
        // 已从管理器里移除的任务
        rows.entrySet().removeIf(e -> {
            if (!ids.contains(e.getKey())) {
                listBox.getChildren().remove(e.getValue().node);
                return true;
            }
            return false;
        });

        boolean empty = tasks.isEmpty();
        emptyLabel.setVisible(empty);
        emptyLabel.setManaged(empty);
        listBox.setVisible(!empty);
        listBox.setManaged(!empty);
        cancelAllBtn.setDisable(active == 0);
        clearBtn.setDisable(tasks.size() == done);
    }

    /** 一个任务卡片 */
    private static final class Row {
        final Node node;
        final Label percent = new Label("");
        final Label detail = new Label("");
        final Label extra = new Label("");
        final ProgressBar bar = new ProgressBar(0);
        final Button action = new Button("取消");
        final Task task;

        Row(Task task) {
            this.task = task;
            HBox card = new HBox(12);
            card.getStyleClass().add("task-card");
            card.setAlignment(Pos.CENTER_LEFT);

            VBox info = new VBox(4);
            HBox.setHgrow(info, Priority.ALWAYS);
            info.setMinWidth(0);

            Label name = new Label(task.name);
            name.getStyleClass().add("task-name");
            name.setWrapText(true);
            name.setMaxWidth(Double.MAX_VALUE);

            detail.getStyleClass().add("task-detail");
            detail.setMaxWidth(Double.MAX_VALUE);

            bar.setPrefWidth(260);
            bar.setMaxWidth(Double.MAX_VALUE);
            HBox progRow = new HBox(10);
            progRow.setAlignment(Pos.CENTER_LEFT);
            HBox.setHgrow(bar, Priority.ALWAYS);
            percent.setMinWidth(58);
            percent.setAlignment(Pos.CENTER_RIGHT);
            percent.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                    + Theme.PRIMARY + ";");
            progRow.getChildren().addAll(bar, percent);

            extra.getStyleClass().add("task-detail");

            info.getChildren().addAll(name, detail, progRow, extra);

            action.getStyleClass().add("btn-default");
            action.setMinWidth(56);
            action.setStyle("-fx-padding: 4 10 4 10; -fx-font-size: 12px;");
            action.setOnAction(e -> {
                if (task.status == Status.RUNNING) {
                    DownloadTaskManager.cancel(task);
                } else {
                    DownloadTaskManager.remove(task);
                }
            });

            card.getChildren().addAll(info, action);
            this.node = card;
            update(task);
        }

        void update(Task t) {
            switch (t.status) {
                case RUNNING -> {
                    action.setText("取消");
                    action.setDisable(false);
                    detail.setText(t.detail == null || t.detail.isBlank() ? "下载中…" : t.detail);
                    double p = t.progress();
                    if (p < 0) {
                        bar.setProgress(-1);
                        percent.setText("…");
                    } else {
                        bar.setProgress(p);
                        percent.setText(String.format("%.0f%%", p * 100));
                    }
                    StringBuilder sb = new StringBuilder();
                    if (t.total > 0) {
                        sb.append(Downloader.humanSize(t.done)).append(" / ")
                                .append(Downloader.humanSize(t.total));
                    }
                    double speed = t.speed;
                    if (speed > 0.5) {
                        if (sb.length() > 0) sb.append("  ·  ");
                        sb.append(Downloader.humanSize((long) speed)).append("/s");
                    }
                    extra.setText(sb.toString());
                    extra.setManaged(sb.length() > 0);
                    extra.setVisible(sb.length() > 0);
                    percent.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                            + Theme.PRIMARY + ";");
                }
                case DONE -> {
                    action.setText("移除");
                    action.setDisable(false);
                    bar.setProgress(1);
                    percent.setText("100%");
                    percent.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                            + Theme.SUCCESS + ";");
                    detail.setText("已完成");
                    extra.setText(t.total > 0 ? Downloader.humanSize(t.total) : "");
                    extra.setManaged(extra.getText().length() > 0);
                    extra.setVisible(extra.getText().length() > 0);
                }
                case FAILED -> {
                    action.setText("移除");
                    action.setDisable(false);
                    bar.setProgress(0);
                    percent.setText("失败");
                    percent.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                            + Theme.DANGER + ";");
                    String msg = t.error == null || t.error.isBlank() ? "下载失败" : t.error;
                    if (msg.length() > 80) msg = msg.substring(0, 80) + "…";
                    detail.setText("失败：" + msg);
                    detail.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.DANGER + ";");
                    extra.setText("");
                    extra.setManaged(false);
                    extra.setVisible(false);
                }
                case CANCELLED -> {
                    action.setText("移除");
                    action.setDisable(false);
                    bar.setProgress(0);
                    percent.setText("已取消");
                    percent.setStyle("-fx-font-size: 12px; -fx-font-weight: bold; -fx-text-fill: "
                            + Theme.TEXT_MUTED + ";");
                    detail.setText("已取消");
                    extra.setText("");
                    extra.setManaged(false);
                    extra.setVisible(false);
                }
            }
        }
    }
}
