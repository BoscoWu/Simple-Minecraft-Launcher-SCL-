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

/**
 * 主窗口：自绘标题栏 + 内容区。
 */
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

    // ---- 软动画状态 ----
    private javafx.animation.Timeline pageAnim;
    private javafx.scene.Node pageAnimNode;
    private javafx.animation.Timeline overlayAnim;
    private javafx.scene.control.ButtonBase pressedButton;
    private int pressSeq;
    // ---- 下载任务悬浮按钮 ----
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
    /** 主题刷新后的回调（由 LauncherApp 注册，用来重建各页面） */
    private Runnable onThemeChanged;
    /** 场景与外壳，主题实时切换时需要重新设置样式 */
    private Scene scene;
    private BorderPane shell;

    public MainWindow(Stage stage) {
        this.stage = stage;
    }

    public void show() {
        root.setStyle("-fx-background-color: " + Theme.BG + ";");

        // macOS：使用系统 DECORATED 标题栏，随后用 MacTitleBar 把标题栏变透明、
        // 内容铺满，系统原生的红黄绿按钮就会浮在我们的品牌栏上（不自绘）。
        // Windows / Linux：继续自绘标题栏。
        final boolean nativeChrome = Constants.isMac();

        shell = new BorderPane();
        shell.setTop(buildTitleBar());
        shell.setCenter(buildCenterWithDownloadFab());
        root.setCenter(shell);

        // 初始窗口尺寸：macOS 的屏幕（逻辑分辨率）普遍比 Windows 小，
        // 原来的 1080x760 在 MacBook 上几乎铺满整个屏幕，像全屏一样。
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

        // 圆角处理：
        //   Windows 11 → DWM 原生圆角（由 applyWindowCorners 设置）
        //   Windows 10 → 保持直角（Theme.ROUNDED 为 false）
        //   Linux      → 必须用 StageStyle.TRANSPARENT，否则窗口没有 alpha 通道，
        //                圆角外面会变成不透明的直角（这是之前 Linux 没圆角的原因）
        //   macOS      → 使用系统原生窗口（DECORATED），圆角/阴影由系统处理，
        //                不需要自绘圆角和透明场景
        if (Theme.ROUNDED && !nativeChrome) {
            scene.setFill(javafx.scene.paint.Color.TRANSPARENT);
            root.setStyle("-fx-background-color: transparent;");
            shell.setStyle("-fx-background-color: " + Theme.BG + ";"
                    + "-fx-background-radius: " + (int) Theme.RADIUS + ";");
            applyRoundedClip();
        }

        // 全窗口拖拽导入整合包
        setupGlobalDragDrop(scene);
        // 全局按钮点击反馈
        installButtonFeedback();

        // 窗口样式：macOS 用默认 DECORATED（要有原生标题栏才有三个点）；
        // Linux 用 TRANSPARENT 才能有透明通道（圆角）；其它用 UNDECORATED。
        if (Constants.isMac()) {
            // 不调用 initStyle，保持默认 DECORATED
        } else if (Constants.isLinux() && Theme.ROUNDED) {
            stage.initStyle(StageStyle.TRANSPARENT);
        } else {
            stage.initStyle(StageStyle.UNDECORATED);
        }
        stage.setScene(scene);
        stage.setTitle(Constants.APP_TITLE);
        stage.setMinWidth(Constants.isMac() ? 900 : 960);
        stage.setMinHeight(Constants.isMac() ? 600 : 660);

        // 图标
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

        // macOS：系统标题栏透明化 + 内容铺满，让原生三个点浮在品牌栏上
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

        // 下面两件事都要起 PowerShell 去改窗口的 Win32 属性，
        // 每次最多等 20 秒。绝对不能放在 UI 线程上 —— 否则窗口刚出来
        // 就整个卡住。扔到后台线程，改失败了也只是外观差一点，
        // 不影响使用。
        applyWindowsChromeAsync();
    }

    /**
     * 后台设置 Windows 窗口圆角和任务管理器图标。
     *
     * <p>两者都通过 PowerShell + P/Invoke 操作 HWND，需要等进程返回，
     * 所以串行放在一个后台线程里跑，避免阻塞 UI。</p>
     */
    private void applyWindowsChromeAsync() {
        if (!Constants.isWindows()) return;

        Thread t = new Thread(() -> {
            // 等窗口句柄真正就绪，也避开 JavaFX 自己设置图标的时机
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

    /**
     * 把窗口内容裁成圆角。
     *
     * <p>光给容器设 {@code background-radius} 不够：标题栏、底部进度条
     * 各有自己的背景，会以直角盖在圆角上。所以给根节点套一个圆角裁剪，
     * 让所有子节点都落在圆角范围内。</p>
     *
     * <p>Windows 11 本身有 DWM 圆角，这里额外裁剪只是让边缘更干净，
     * 不会冲突；Windows 10 不走这段（Theme.ROUNDED 为 false）。</p>
     */
    private void applyRoundedClip() {
        double r = Theme.RADIUS * 2;   // arc 是直径，视觉半径才是 RADIUS
        javafx.scene.shape.Rectangle clip = new javafx.scene.shape.Rectangle();
        clip.setArcWidth(r);
        clip.setArcHeight(r);
        clip.widthProperty().bind(root.widthProperty());
        clip.heightProperty().bind(root.heightProperty());
        root.setClip(clip);
    }

    // ---------------- 全局拖拽导入整合包 ----------------

    /** 拖放回调：由 DownloadPage 注册 */
    private java.util.function.Consumer<java.nio.file.Path> modpackDropHandler;

    /** 拖拽时的全屏蒙层 */
    private javafx.scene.Node dropOverlay;

    public void setModpackDropHandler(java.util.function.Consumer<java.nio.file.Path> handler) {
        this.modpackDropHandler = handler;
    }

    /**
     * 全窗口拖拽：
     * 把 .zip / .mrpack 拖到启动器任意位置都能导入整合包。
     * 拖动时显示蒙层提示，松手后自动交给 DownloadPage 处理。
     */
    private void setupGlobalDragDrop(Scene scene) {
        scene.setOnDragEntered(e -> {
            if (hasModpackFile(e.getDragboard())) {
                showDropOverlay();
            }
        });
        scene.setOnDragOver(e -> {
            if (hasModpackFile(e.getDragboard())) {
                e.acceptTransferModes(javafx.scene.input.TransferMode.COPY);
            }
            e.consume();
        });
        scene.setOnDragExited(e -> hideDropOverlay());
        scene.setOnDragDropped(e -> {
            hideDropOverlay();
            var db = e.getDragboard();
            boolean ok = false;
            if (db.hasFiles() && !db.getFiles().isEmpty()) {
                java.io.File f = db.getFiles().get(0);
                String name = f.getName().toLowerCase();
                if (name.endsWith(".mrpack") || name.endsWith(".zip")) {
                    if (modpackDropHandler != null) {
                        modpackDropHandler.accept(f.toPath());
                        ok = true;
                    }
                }
            }
            e.setDropCompleted(ok);
            e.consume();
        });
    }

    private boolean hasModpackFile(javafx.scene.input.Dragboard db) {
        if (db == null || !db.hasFiles() || db.getFiles().isEmpty()) return false;
        String name = db.getFiles().get(0).getName().toLowerCase();
        return name.endsWith(".mrpack") || name.endsWith(".zip");
    }

    /** 显示拖拽蒙层（铺满整个窗口） */
    private void showDropOverlay() {
        if (dropOverlay != null) return;

        VBox box = new VBox(14);
        box.setAlignment(Pos.CENTER);
        box.setStyle("-fx-background-color: rgba(53,114,176,0.92);");
        box.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);

        Label icon = new Label("📦");
        icon.setStyle("-fx-font-size: 64px;");

        Label title = new Label("松开即可导入整合包");
        title.setStyle("-fx-font-size: 24px; -fx-font-weight: bold; -fx-text-fill: white;");

        Label sub = new Label("支持 .mrpack 和 .zip 格式");
        sub.setStyle("-fx-font-size: 14px; -fx-text-fill: #dce8f5;");

        box.getChildren().addAll(icon, title, sub);

        // 蒙层不拦截鼠标事件，避免影响拖拽
        box.setMouseTransparent(true);
        box.setPickOnBounds(false);

        dropOverlay = box;
        root.getChildren().add(box);
        box.toFront();
    }

    private void hideDropOverlay() {
        if (dropOverlay != null) {
            root.getChildren().remove(dropOverlay);
            dropOverlay = null;
        }
    }

    // ---------------- 标题栏 ----------------

    private HBox buildTitleBar() {
        HBox bar = new HBox(10);
        bar.getStyleClass().add("titlebar");
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(0, 0, 0, 12));

        // macOS：使用系统原生标题栏（由 MacTitleBar 把标题栏透明化、内容铺满），
        // 红黄绿三个点由系统绘制并浮在品牌栏上，左侧留出空间，不再自绘。
        boolean nativeChrome = Constants.useNativeTitleBar();

        // 图标
        try (InputStream in = MainWindow.class.getResourceAsStream("/icon.png")) {
            if (in != null) {
                ImageView iv = new ImageView(new Image(in, 20, 20, true, true));
                bar.getChildren().add(iv);
            }
        } catch (Exception ignored) {}

        Label title = new Label("Simple MC");
        title.getStyleClass().add("titlebar-label");
        bar.getChildren().add(title);

        // 导航
        navBox.setAlignment(Pos.CENTER_LEFT);
        navBox.setPadding(new Insets(0, 0, 0, 20));
        bar.getChildren().add(navBox);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        bar.getChildren().add(spacer);

        // 状态文字（很淡）
        statusLabel.setStyle("-fx-text-fill: #dce8f5; -fx-font-size: 12px;");
        statusLabel.setPadding(new Insets(0, 12, 0, 0));
        bar.getChildren().add(statusLabel);

        // 窗口按钮
        if (Constants.isMac()) {
            // 原生红黄绿点浮在品牌栏左侧，这里留出空间，不再自绘
            bar.setPadding(new Insets(0, 0, 0, 78));
        } else {
            // Windows / Linux：用矢量图标画窗口按钮，各系统都能正常显示（macOS 用原生红绿灯）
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

            // Windows 使用 46px 宽、全高、悬停半透明高亮的原生式窗口按钮；
            // Linux 保持 40px；macOS 走原生红绿灯，不会进入这里
            if (Constants.isWindows()) {
                min.getStyleClass().add("win-btn-win");
                max.getStyleClass().add("win-btn-win");
                close.getStyleClass().add("win-btn-win");
            }

            bar.getChildren().addAll(min, max, close);

            // 最大化（包括双击标题栏、系统 Win+↑ / 还原）时同步切换最大化/还原图标
            stage.maximizedProperty().addListener((o, was, now) -> updateMaxButton(now));
            updateMaxButton(stage.isMaximized());

            // 自己拖动窗口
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

        // macOS 也要能拖窗口（三个点本身不参与拖动）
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

    /** 根据窗口最大化状态切换最大化按钮的图标和提示文字 */
    private void updateMaxButton(boolean maximized) {
        if (maxButton == null) return;
        maxButton.setGraphic(windowGlyph(maximized ? "restore" : "maximize"));
        maxButton.setTooltip(new javafx.scene.control.Tooltip(maximized ? "向下还原" : "最大化"));
        maxButton.setAccessibleText(maximized ? "还原" : "最大化");
    }

    /**
     * 窗口右上角按钮图标（10x10 坐标系，1px 细线，像素对齐）。
     *
     * <p>不用字体字符「— □ ×」，也不放大 24 单位图标，避免不同系统/缩放下
     * 线条发虚或字形不一致；最小化、最大化、还原、关闭均按系统标题栏比例绘制。</p>
     */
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

    /**
     * macOS 的三颗「红绿灯」。
     *
     * <p>JavaFX 的无边框窗口拿不到系统原生的 NSWindow 按钮，
     * 所以这里按系统尺寸/配色/间距画出来，行为一致：</p>
     * <ul>
     *   <li>红：关闭</li>
     *   <li>黄：最小化</li>
     *   <li>绿：最大化 / 还原</li>
     * </ul>
     */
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

    /** 一颗红绿灯：12px 圆点，鼠标移上去显示对应符号 */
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

    /** 退出应用 */
    private void closeApp() {
        Log.info("用户关闭窗口");
        Platform.exit();
        System.exit(0);
    }

    /** 注册一个页面 */
    public void addPage(String name, Runnable onShow) {
        pages.put(name, onShow);
        Button btn = new Button(name);
        btn.getStyleClass().add("nav-btn");
        btn.setOnAction(e -> switchTo(name));
        navBox.getChildren().add(btn);
        navButtons.put(name, btn);
    }

    /** 切换页面 */
    public void switchTo(String name) {
        Runnable show = pages.get(name);
        if (show == null) return;
        // 切换页面时先关掉可能存在的覆盖层
        closeOverlay();
        currentPage = name;
        navButtons.forEach((k, b) -> {
            b.getStyleClass().remove("nav-btn-active");
            if (k.equals(name)) b.getStyleClass().add("nav-btn-active");
        });
        // 先把上一个页面可能没播完的淡入复位，避免留下半透明/偏移
        stopPageAnim();
        try {
            show.run();
        } catch (Exception e) {
            Log.error("切换页面失败: " + name, e);
        }
        // 页面切换：淡入 + 轻轻上移
        if (!contentHost.getChildren().isEmpty()) {
            javafx.scene.Node pageRoot = contentHost.getChildren().get(0);
            pageAnimNode = pageRoot;
            pageAnim = UiAnimations.fadeSlideIn(pageRoot, 8, 200);
        }
    }

    /** 停止页面淡入动画并把节点恢复原样 */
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

    /**
     * 主题颜色改变后刷新界面（实时生效，不用重启）。
     *
     * <p>做三件事：</p>
     * <ol>
     *   <li>重新生成样式表并替换到场景上（所有用 CSS 类的控件立即变色）</li>
     *   <li>更新 root / shell 的背景色（这两处是内联样式）</li>
     *   <li>调用回调重建页面（页面里大量内联颜色是创建时取的值）</li>
     * </ol>
     */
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

    /** 清空已注册的页面（重建前调用） */
    public void clearPages() {
        pages.clear();
        navButtons.clear();
        navBox.getChildren().clear();
        currentPage = "";
    }

    /** 内容区域（供页面放置） */
    public StackPane contentHost() {
        return contentHost;
    }

    // ---------------- 内嵌覆盖层 ----------------

    private javafx.scene.Node overlayNode;

    /**
     * 在启动器内容区上方显示一个覆盖层（铺满整个内容区域，不弹独立窗口）。
     * 同时会隐藏左侧导航按钮的点击效果，避免误切换。
     */
    public javafx.scene.Node showOverlay(javafx.scene.Node overlay) {
        closeOverlay();
        // 包一层透明底，保证覆盖层铺满且能捕获点击
        StackPane wrapper = new StackPane(overlay);
        wrapper.setStyle("-fx-background-color: " + Theme.BG + ";");
        wrapper.setPickOnBounds(true);
        overlayNode = wrapper;
        contentHost.getChildren().add(wrapper);
        // 保证在最上层
        wrapper.toFront();
        // 覆盖层淡入 + 轻微上移
        overlayAnim = UiAnimations.fadeSlideIn(wrapper, 12, 180);
        return wrapper;
    }

    /** 关闭当前覆盖层（淡出后再移除） */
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
        // 淡出期间不再拦截点击
        old.setMouseTransparent(true);
        overlayAnim = UiAnimations.fadeOut(old, 120,
                () -> contentHost.getChildren().remove(old));
    }

    // ---------------- 下载任务悬浮按钮 ----------------

    /** 内容区 + 右下角圆形下载按钮（按钮始终浮在页面和覆盖层之上） */
    private StackPane buildCenterWithDownloadFab() {
        StackPane stack = new StackPane(contentHost);

        // 右下角悬浮按钮层：下载按钮和停止按钮都放在这里（位置重叠）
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

        // 停止游戏按钮：游戏运行中才显示，点击直接停止游戏（不弹确认框）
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

    /**
     * 显示/隐藏右下角悬浮按钮，并按「先渲染的按钮在上面」维护叠放顺序。
     *
     * <p>JavaFX 的 StackPane 子节点越靠后越先绘制（在上层）。新出现的按钮放到
     * 渲染列表最前面（最底层），先前已经显示（先渲染）的按钮保持在它上面；
     * 多个按钮同样按出现先后依次从下往上叠。</p>
     */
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

    /** 游戏运行状态变化：显示/隐藏右下角停止按钮；点击时执行 stopAction */
    public void setGameStopVisible(boolean visible, Runnable stopAction) {
        gameStopAction = stopAction;
        showFloating(stopFab, visible);
    }

    /** 根据任务列表显示/隐藏圆形下载按钮及运行中数量角标 */
    private void refreshDownloadFab() {
        if (downloadFab == null) return;
        int total = com.simplemc.launcher.core.DownloadTaskManager.size();
        int running = com.simplemc.launcher.core.DownloadTaskManager.runningCount();
        // 只在有下载正在进行时显示圆形按钮；全部完成后面板自动回主页并隐藏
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

    /** 定时刷新下载按钮和（打开着的）任务管理面板 */
    private void startTaskTicker() {
        if (taskTick != null) return;
        taskTick = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.millis(250), e -> {
                    int running = com.simplemc.launcher.core.DownloadTaskManager.runningCount();
                    if (lastRunningTasks > 0 && running == 0) {
                        // 全部下载结束：关闭任务面板、回到启动页、清理已完成任务，
                        // 圆形下载按钮随之隐藏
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

    // ---------------- 按钮点击反馈 ----------------

    /**
     * 全局按钮点击反馈：在场景上装事件过滤器，所有 Button / ToggleButton
     * 按下瞬间轻微缩小、松开弹回。用过滤器所以后建出来的按钮也自动生效。
     */
    private void installButtonFeedback() {
        scene.addEventFilter(javafx.scene.input.MouseEvent.MOUSE_PRESSED, e -> {
            javafx.scene.Node node = findClickable(e.getTarget());
            if (node == null || node.isDisabled()) return;
            if (pressedButton != null && pressedButton != node) releasePressedButton();
            pressedButton = (javafx.scene.control.ButtonBase) node;
            UiAnimations.buttonScale(node, 0.96, 70);
            // 兜底：手指一直按着或在窗口外松开时，超时自动弹回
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

    /** 从点击目标往上找 ButtonBase（只处理按钮，不影响复选框等） */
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

    // ---------------- 底部进度 ----------------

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

    /**
     * 更新全局进度。
     *
     * <p>底部进度栏已经移除，进度统一显示在右下角下载按钮和「任务管理」面板里；
     * 这里保留方法签名作为兼容空实现，不再往界面线程排大量刷新任务。</p>
     */
    public void setProgress(String text, double fraction, String percentText) {
        // no-op：进度由 DownloadTaskManager + 任务管理面板展示
    }

    /** 顶部状态文字 */
    public void setStatus(String text) {
        Platform.runLater(() -> {
            if (statusLabel != null) statusLabel.setText(text == null ? "" : text);
        });
    }
}
