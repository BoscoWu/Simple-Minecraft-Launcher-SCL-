package com.simplemc.launcher.ui;

import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

import java.io.InputStream;


public final class MainWindow {

    private final Stage stage;
    private final BorderPane root = new BorderPane();
    private final StackPane contentHost = new StackPane();
    private final HBox navBox = new HBox(2);
    private final Label statusLabel = new Label("");

    private javafx.scene.control.ProgressBar globalProgress;
    private Label progressText;
    private Label progressPercent;

    private final java.util.Map<String, Runnable> pages = new java.util.LinkedHashMap<>();
    private final java.util.Map<String, Button> navButtons = new java.util.LinkedHashMap<>();
    private String currentPage = "";
    private double dragOffsetX, dragOffsetY;

    
    private javafx.animation.Timeline pageAnim;
    private javafx.scene.Node pageAnimNode;
    private javafx.animation.Timeline overlayAnim;
    private javafx.scene.control.ButtonBase pressedButton;
    private int pressSeq;
    
    private javafx.scene.Node downloadFab;
    private javafx.scene.Node stopFab;
    private Runnable gameStopAction;
    private StackPane floatingLayer;
    private Button maxButton;
    private Label fabBadge;
    private DownloadTaskPanel taskPanel;
    private javafx.scene.Node taskPanelOverlay;
    private javafx.animation.Timeline taskTick;
    private int lastRunningTasks;
    
    private Runnable onThemeChanged;
    
    private Scene scene;
    private BorderPane shell;

    public MainWindow(Stage stage) {
        this.stage = stage;
    }

    public void show() {
        root.setStyle("-fx-background-color: " + Theme.BG + ";");

        
        
        
        final boolean nativeChrome = Constants.isMac();

        shell = new BorderPane();
        shell.setTop(buildTitleBar());
        shell.setCenter(buildCenterWithDownloadFab());
        root.setCenter(shell);

        
        
        double w = Constants.isMac() ? 960 : 1080;
        double h = Constants.isMac() ? 660 : 760;
        try {
            var vb = javafx.stage.Screen.getPrimary().getVisualBounds();
            w = Math.min(w, vb.getWidth() * 0.9);
            h = Math.min(h, vb.getHeight() * 0.9);
        } catch (Exception ignored) {
        }
        scene = new Scene(root, w, h);
        scene.getStylesheets().add("data:text/css;base64," + java.util.Base64.getEncoder()
                .encodeToString(Theme.css().getBytes(java.nio.charset.StandardCharsets.UTF_8)));

        
        
        
        
        
        
        
        if (Theme.ROUNDED && !nativeChrome) {
            scene.setFill(javafx.scene.paint.Color.TRANSPARENT);
            root.setStyle("-fx-background-color: transparent;");
            shell.setStyle("-fx-background-color: " + Theme.BG + ";"
                    + "-fx-background-radius: " + (int) Theme.RADIUS + ";");
            applyRoundedClip();
        }

        
        
        installButtonFeedback();

        
        
        if (Constants.isMac()) {
            
        } else if (Constants.isLinux() && Theme.ROUNDED) {
            stage.initStyle(StageStyle.TRANSPARENT);
        } else {
            stage.initStyle(StageStyle.UNDECORATED);
        }
        stage.setScene(scene);
        stage.setTitle(Constants.APP_TITLE);
        stage.setMinWidth(Constants.isMac() ? 900 : 960);
        stage.setMinHeight(Constants.isMac() ? 600 : 660);

        
        try (InputStream in = MainWindow.class.getResourceAsStream("/icon.png")) {
            if (in != null) {
                stage.getIcons().add(new Image(in));
            }
        } catch (Exception ignored) {}

        stage.show();
        try {
            stage.centerOnScreen();
        } catch (Exception ignored) {
        }

        
        if (Constants.isMac()) {
            try {
                boolean ok = MacTitleBar.attach(stage);
                Log.info("macOS 原生标题栏: " + (ok ? "已启用" : "失败，使用普通系统标题栏"));
            } catch (Throwable t) {
                Log.warn("macOS 原生标题栏初始化异常: " + t);
            }
        }

        Log.info("主窗口已显示");
        startTaskTicker();

        
        
        
        
        applyWindowsChromeAsync();
    }

    


    private void applyWindowsChromeAsync() {
        if (!Constants.isWindows()) return;

        Thread t = new Thread(() -> {
            
            sleepQuietly(500);

            try {
                com.simplemc.launcher.util.Win11Corners.applyByPlatform();
            } catch (Exception e) {
                Log.warn("设置窗口圆角失败: " + e.getMessage());
            }

            try {
                java.nio.file.Path ico = com.simplemc.launcher.util.WinWindowIcon.extractIcon();
                if (ico != null) {
                    com.simplemc.launcher.util.WinWindowIcon.apply(ico);
                }
            } catch (Exception e) {
                Log.warn("设置窗口图标失败: " + e.getMessage());
            }
        }, "win-chrome");
        t.setDaemon(true);
        t.start();
    }

    private static void sleepQuietly(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    


    private void applyRoundedClip() {
        double r = Theme.RADIUS * 2;   
        javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
        clip.setArcWidth(r);
        clip.setArcHeight(r);
        clip.widthProperty().bind(root.widthProperty());
        clip.heightProperty().bind(root.heightProperty());
        root.setClip(clip);
    }

    

    private HBox buildTitleBar() {
        HBox bar = new HBox(10);
        bar.getStyleClass().add("titlebar");
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(0, 0, 0, 12));

        
        
        boolean nativeChrome = Constants.useNativeTitleBar();

        
        try (InputStream in = MainWindow.class.getResourceAsStream("/icon.png")) {
            if (in != null) {
                ImageView iv = new ImageView(new Image(in, 20, 20, true, true));
                bar.getChildren().add(iv);
            }
        } catch (Exception ignored) {}

        Label title = new Label("Simple MC");
        title.getStyleClass().add("titlebar-label");
        bar.getChildren().add(title);

        
        navBox.setAlignment(Pos.CENTER_LEFT);
        navBox.setPadding(new Insets(0, 0, 0, 20));
        bar.getChildren().add(navBox);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        bar.getChildren().add(spacer);

        
        statusLabel.setStyle("-fx-text-fill: #dce8f5; -fx-font-size: 12px;");
        statusLabel.setPadding(new Insets(0, 12, 0, 0));
        bar.getChildren().add(statusLabel);

        
        if (Constants.isMac()) {
            
            bar.setPadding(new Insets(0, 0, 0, 78));
        } else {
            
            Button min = new Button();
            min.getStyleClass().addAll("win-btn");
            min.setGraphic(windowGlyph("minimize"));
            min.setTooltip(new javafx.scene.control.Tooltip("最小化"));
            min.setFocusTraversable(false);
            min.setOnAction(e -> stage.setIconified(true));

            Button max = new Button();
            max.getStyleClass().addAll("win-btn");
            max.setFocusTraversable(false);
            maxButton = max;
            max.setOnAction(e -> stage.setMaximized(!stage.isMaximized()));

            Button close = new Button();
            close.getStyleClass().addAll("win-btn", "win-btn-close");
            close.setGraphic(windowGlyph("close"));
            close.setTooltip(new javafx.scene.control.Tooltip("关闭"));
            close.setFocusTraversable(false);
            close.setOnAction(e -> closeApp());

            
            
            if (Constants.isWindows()) {
                min.getStyleClass().add("win-btn-win");
                max.getStyleClass().add("win-btn-win");
                close.getStyleClass().add("win-btn-win");
            }

            bar.getChildren().addAll(min, max, close);

            
            stage.maximizedProperty().addListener((o, was, now) -> updateMaxButton(now));
            updateMaxButton(stage.isMaximized());

            
            bar.setOnMousePressed(e -> {
                dragOffsetX = e.getScreenX() - stage.getX();
                dragOffsetY = e.getScreenY() - stage.getY();
            });
            bar.setOnMouseDragged(e -> {
                if (!stage.isMaximized()) {
                    stage.setX(e.getScreenX() - dragOffsetX);
                    stage.setY(e.getScreenY() - dragOffsetY);
                }
            });
            bar.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) {
                    stage.setMaximized(!stage.isMaximized());
                }
            });
        }

        
        if (Constants.isMac()) {
            bar.setOnMousePressed(e -> {
                dragOffsetX = e.getScreenX() - stage.getX();
                dragOffsetY = e.getScreenY() - stage.getY();
            });
            bar.setOnMouseDragged(e -> {
                if (!stage.isMaximized()) {
                    stage.setX(e.getScreenX() - dragOffsetX);
                    stage.setY(e.getScreenY() - dragOffsetY);
                }
            });
            bar.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2) {
                    stage.setMaximized(!stage.isMaximized());
                }
            });
        }

        return bar;
    }

    
    private void updateMaxButton(boolean maximized) {
        if (maxButton == null) return;
        maxButton.setGraphic(windowGlyph(maximized ? "restore" : "maximize"));
        maxButton.setTooltip(new javafx.scene.control.Tooltip(maximized ? "向下还原" : "最大化"));
        maxButton.setAccessibleText(maximized ? "还原" : "最大化");
    }

    


    private static javafx.scene.layout.StackPane windowGlyph(String kind) {
        javafx.scene.shape.SVGPath p = new javafx.scene.shape.SVGPath();
        p.setContent(switch (kind == null ? "" : kind) {
            case "minimize" -> "M0.5 5.5h9";
            case "maximize" -> "M0.5 0.5h9v9h-9z";
            case "restore" -> "M3.5 3.5h6v6h-6z M1.5 1.5h5v2 M1.5 1.5v5h2";
            default -> "M0.5 0.5l9 9 M9.5 0.5l-9 9";
        });
        p.setFill(javafx.scene.paint.Color.TRANSPARENT);
        p.setStroke(javafx.scene.paint.Color.WHITE);
        p.setStrokeWidth(1.0);
        p.setStrokeLineCap(javafx.scene.shape.StrokeLineCap.BUTT);
        p.setStrokeLineJoin(javafx.scene.shape.StrokeLineJoin.MITER);
        p.setMouseTransparent(true);
        javafx.scene.layout.StackPane box = new javafx.scene.layout.StackPane(p);
        box.setMinSize(10, 10);
        box.setPrefSize(10, 10);
        box.setMaxSize(10, 10);
        box.setPickOnBounds(false);
        return box;
    }

    


    private HBox buildTrafficLights() {
        HBox box = new HBox(8);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setPadding(new Insets(0, 14, 0, 16));

        box.getChildren().addAll(
                trafficDot("#ff5f57", "#e0443e", "关闭", () -> closeApp()),
                trafficDot("#febc2e", "#dea123", "最小化", () -> stage.setIconified(true)),
                trafficDot("#28c840", "#1aab29", "最大化",
                        () -> stage.setMaximized(!stage.isMaximized())));
        return box;
    }

    
    private javafx.scene.layout.StackPane trafficDot(String color, String border,
                                                     String tip, Runnable action) {
        javafx.scene.layout.StackPane dot = new javafx.scene.layout.StackPane();
        dot.setPrefSize(12, 12);
        dot.setMinSize(12, 12);
        dot.setMaxSize(12, 12);
        String base = "-fx-background-radius: 6; -fx-background-color: " + color + ";"
                + "-fx-border-radius: 6; -fx-border-color: " + border
                + "; -fx-border-width: 0.5; -fx-cursor: hand;";
        dot.setStyle(base);

        javafx.scene.control.Label glyph = new javafx.scene.control.Label();
        glyph.setStyle("-fx-font-size: 8px; -fx-text-fill: rgba(0,0,0,0.55);"
                + "-fx-font-weight: bold;");
        glyph.setText("");
        dot.getChildren().add(glyph);

        javafx.scene.control.Tooltip.install(dot, new javafx.scene.control.Tooltip(tip));
        dot.setOnMouseEntered(e -> glyph.setText(switch (tip) {
            case "关闭" -> "×";
            case "最小化" -> "−";
            default -> "＋";
        }));
        dot.setOnMouseExited(e -> glyph.setText(""));
        dot.setOnMouseClicked(e -> {
            e.consume();
            action.run();
        });
        return dot;
    }

    
    private void closeApp() {
        Log.info("用户关闭窗口");
        Platform.exit();
        System.exit(0);
    }

    
    public void addPage(String name, Runnable onShow) {
        pages.put(name, onShow);
        Button btn = new Button(name);
        btn.getStyleClass().add("nav-btn");
        btn.setOnAction(e -> switchTo(name));
        navBox.getChildren().add(btn);
        navButtons.put(name, btn);
    }

    
    public void switchTo(String name) {
        Runnable show = pages.get(name);
        if (show == null) return;
        
        closeOverlay();
        currentPage = name;
        navButtons.forEach((k, b) -> {
            b.getStyleClass().remove("nav-btn-active");
            if (k.equals(name)) b.getStyleClass().add("nav-btn-active");
        });
        
        stopPageAnim();
        try {
            show.run();
        } catch (Exception e) {
            Log.error("切换页面失败: " + name, e);
        }
        
        if (!contentHost.getChildren().isEmpty()) {
            javafx.scene.Node pageRoot = contentHost.getChildren().get(0);
            pageAnimNode = pageRoot;
            pageAnim = UiAnimations.fadeSlideIn(pageRoot, 8, 200);
        }
    }

    
    private void stopPageAnim() {
        if (pageAnim != null) {
            pageAnim.stop();
            pageAnim = null;
        }
        if (pageAnimNode != null) {
            pageAnimNode.setOpacity(1);
            pageAnimNode.setTranslateY(0);
            pageAnimNode = null;
        }
    }

    public String currentPage() {
        return currentPage;
    }

    


    public void refreshTheme() {
        root.setStyle("-fx-background-color: " + Theme.BG + ";");
        if (shell != null) {
            shell.setStyle("-fx-background-color: " + Theme.BG + ";"
                    + "-fx-background-radius: " + (int) Theme.RADIUS + ";");
        }
        if (scene != null) {
            scene.getStylesheets().setAll("data:text/css;base64,"
                    + java.util.Base64.getEncoder().encodeToString(
                    Theme.css().getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        }
        if (progressPercent != null) {
            progressPercent.setStyle("-fx-font-weight: bold; -fx-text-fill: "
                    + Theme.PRIMARY + ";");
        }
        if (onThemeChanged != null) {
            try {
                onThemeChanged.run();
            } catch (Exception e) {
                Log.warn("重建页面失败: " + e.getMessage());
            }
        }
    }

    public void setOnThemeChanged(Runnable r) {
        this.onThemeChanged = r;
    }

    
    public void clearPages() {
        pages.clear();
        navButtons.clear();
        navBox.getChildren().clear();
        currentPage = "";
    }

    
    public StackPane contentHost() {
        return contentHost;
    }

    

    private javafx.scene.Node overlayNode;

    


    public javafx.scene.Node showOverlay(javafx.scene.Node overlay) {
        closeOverlay();
        
        StackPane wrapper = new StackPane(overlay);
        wrapper.setStyle("-fx-background-color: " + Theme.BG + ";");
        wrapper.setPickOnBounds(true);
        overlayNode = wrapper;
        contentHost.getChildren().add(wrapper);
        
        wrapper.toFront();
        
        overlayAnim = UiAnimations.fadeSlideIn(wrapper, 12, 180);
        return wrapper;
    }

    
    public void closeOverlay() {
        javafx.scene.Node old = overlayNode;
        overlayNode = null;
        if (old == null) return;
        if (old == taskPanelOverlay) {
            taskPanelOverlay = null;
            taskPanel = null;
            refreshDownloadFab();
        }
        if (overlayAnim != null) {
            overlayAnim.stop();
            overlayAnim = null;
        }
        
        old.setMouseTransparent(true);
        overlayAnim = UiAnimations.fadeOut(old, 120,
                () -> contentHost.getChildren().remove(old));
    }

    

    
    private StackPane buildCenterWithDownloadFab() {
        StackPane stack = new StackPane(contentHost);

        
        floatingLayer = new StackPane();
        floatingLayer.setPickOnBounds(false);
        floatingLayer.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        StackPane.setAlignment(floatingLayer, Pos.BOTTOM_RIGHT);
        StackPane.setMargin(floatingLayer, new Insets(0, 18, 18, 0));
        stack.getChildren().add(floatingLayer);

        Button fab = new Button();
        fab.getStyleClass().add("download-fab");
        fab.setGraphic(UiIcons.icon("download", 22, "#ffffff"));
        fab.setTooltip(new javafx.scene.control.Tooltip("下载任务"));
        fab.setFocusTraversable(false);
        fab.setOnAction(e -> toggleTaskPanel());

        fabBadge = new Label();
        fabBadge.getStyleClass().add("fab-badge");
        fabBadge.setMouseTransparent(true);
        fabBadge.setVisible(false);
        fabBadge.setManaged(false);

        StackPane wrap = new StackPane(fab, fabBadge);
        StackPane.setAlignment(fabBadge, Pos.TOP_RIGHT);
        StackPane.setMargin(fabBadge, new Insets(1, 1, 0, 0));
        wrap.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        wrap.setPickOnBounds(false);
        StackPane.setAlignment(wrap, Pos.BOTTOM_RIGHT);
        wrap.setVisible(false);
        wrap.setManaged(false);
        downloadFab = wrap;
        floatingLayer.getChildren().add(wrap);

        
        Button stop = new Button();
        stop.getStyleClass().addAll("download-fab", "stop-fab");
        stop.setGraphic(UiIcons.icon("stop", 18, "#ffffff"));
        stop.setTooltip(new javafx.scene.control.Tooltip("停止游戏"));
        stop.setFocusTraversable(false);
        stop.setOnAction(e -> {
            Runnable action = gameStopAction;
            if (action != null) action.run();
        });
        StackPane stopWrap = new StackPane(stop);
        stopWrap.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        stopWrap.setPickOnBounds(false);
        StackPane.setAlignment(stopWrap, Pos.BOTTOM_RIGHT);
        stopWrap.setVisible(false);
        stopWrap.setManaged(false);
        stopFab = stopWrap;
        floatingLayer.getChildren().add(stopWrap);

        return stack;
    }

    


    private void showFloating(javafx.scene.Node node, boolean show) {
        if (node == null) return;
        boolean wasVisible = node.isVisible();
        if (show == wasVisible) return;
        if (show) {
            if (floatingLayer != null) {
                floatingLayer.getChildren().remove(node);
                floatingLayer.getChildren().add(0, node);
                StackPane.setAlignment(node, Pos.BOTTOM_RIGHT);
            }
            node.setVisible(true);
            node.setManaged(true);
        } else {
            node.setVisible(false);
            node.setManaged(false);
        }
    }

    
    public void setGameStopVisible(boolean visible, Runnable stopAction) {
        gameStopAction = stopAction;
        showFloating(stopFab, visible);
    }

    
    private void refreshDownloadFab() {
        if (downloadFab == null) return;
        int total = com.simplemc.launcher.core.DownloadTaskManager.size();
        int running = com.simplemc.launcher.core.DownloadTaskManager.runningCount();
        
        boolean show = running > 0 && taskPanel == null;
        showFloating(downloadFab, show);
        if (fabBadge != null) {
            boolean b = running > 0;
            fabBadge.setText(String.valueOf(running));
            fabBadge.setVisible(b);
            fabBadge.setManaged(b);
        }
    }

    private void toggleTaskPanel() {
        if (taskPanel != null) {
            closeOverlay();
        } else {
            openTaskPanel();
        }
    }

    private void openTaskPanel() {
        taskPanel = new DownloadTaskPanel(this, this::closeOverlay);
        taskPanel.refresh();
        taskPanelOverlay = showOverlay(taskPanel.root());
        refreshDownloadFab();
    }

    
    private void startTaskTicker() {
        if (taskTick != null) return;
        taskTick = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.millis(250), e -> {
                    int running = com.simplemc.launcher.core.DownloadTaskManager.runningCount();
                    if (lastRunningTasks > 0 && running == 0) {
                        
                        
                        try {
                            if (pages.containsKey("启动")) switchTo("启动");
                        } catch (Exception ex) {
                            Log.warn("下载完成后返回启动页失败: " + ex.getMessage());
                        }
                        com.simplemc.launcher.core.DownloadTaskManager.clearFinished();
                    }
                    lastRunningTasks = running;
                    refreshDownloadFab();
                    if (taskPanel != null) {
                        try {
                            taskPanel.refresh();
                        } catch (Exception ignored) {
                        }
                    }
                }));
        taskTick.setCycleCount(javafx.animation.Animation.INDEFINITE);
        taskTick.play();
    }

    

    


    private void installButtonFeedback() {
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            javafx.scene.Node node = findClickable(e.getTarget());
            if (node == null || node.isDisabled()) return;
            if (pressedButton != null && pressedButton != node) releasePressedButton();
            pressedButton = (javafx.scene.control.ButtonBase) node;
            UiAnimations.buttonScale(node, 0.96, 70);
            
            final int seq = ++pressSeq;
            javafx.animation.PauseTransition reset = new javafx.animation.PauseTransition(
                    javafx.util.Duration.millis(400));
            reset.setOnFinished(ev -> {
                if (seq == pressSeq) releasePressedButton();
            });
            reset.play();
        });
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_RELEASED, e -> releasePressedButton());
    }

    private void releasePressedButton() {
        javafx.scene.control.ButtonBase btn = pressedButton;
        pressedButton = null;
        if (btn != null) {
            UiAnimations.buttonScale(btn, 1.0, 140);
        }
    }

    
    private static javafx.scene.Node findClickable(javafx.event.EventTarget target) {
        javafx.scene.Node n = target instanceof javafx.scene.Node
                ? (javafx.scene.Node) target : null;
        int depth = 0;
        while (n != null && depth < 6) {
            if (n instanceof javafx.scene.control.Button
                    || n instanceof javafx.scene.control.ToggleButton) {
                return n;
            }
            n = n.getParent();
            depth++;
        }
        return null;
    }

    public boolean hasOverlay() {
        return overlayNode != null;
    }

    public Stage stage() {
        return stage;
    }

    

    private HBox buildProgressBar() {
        HBox bar = new HBox(12);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(8, 16, 8, 16));
        bar.setStyle("-fx-background-color: white; -fx-border-color: "
                + Theme.BORDER_LIGHT + " transparent transparent transparent;"
                + "-fx-border-width: 1 0 0 0;");

        progressText = new Label("就绪");
        progressText.getStyleClass().add("muted");
        progressText.setPrefWidth(460);

        globalProgress = new javafx.scene.control.ProgressBar(0);
        globalProgress.setPrefHeight(12);
        HBox.setHgrow(globalProgress, Priority.ALWAYS);

        progressPercent = new Label("0%");
        progressPercent.setStyle("-fx-font-weight: bold; -fx-text-fill: " + Theme.PRIMARY + ";");
        progressPercent.setPrefWidth(46);
        progressPercent.setAlignment(Pos.CENTER_RIGHT);

        bar.getChildren().addAll(progressText, globalProgress, progressPercent);
        return bar;
    }

    


    public void setProgress(String text, double fraction, String percentText) {
        
    }

    
    public void setStatus(String text) {
        Platform.runLater(() -> {
            if (statusLabel != null) statusLabel.setText(text == null ? "" : text);
        });
    }
}
