package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.AiLogAnalyzer;
import com.simplemc.launcher.core.DownloadTaskManager;
import com.simplemc.launcher.core.JavaManager;
import com.simplemc.launcher.core.UpdateManager;
import com.simplemc.launcher.ui.AiAnalysisDialog;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.layout.*;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 设置页：启动选项、内存、Java、更新。
 */
public final class SettingsPage {

    private final MainWindow window;
    private final Config config;
    private final BorderPane root = new BorderPane();

    private ComboBox<String> aiProviderCombo;
    private TextField aiBaseField;
    private TextField aiModelField;
    private PasswordField aiKeyField;
    private CheckBox aiAutoCheck;
    private TextField windowTitleField;
    private TextField jvmArgsField;
    private TextField gameArgsField;
    private CheckBox isolateCheck;
    private TextField customInfoField;
    private TextField proxyField;
    private ComboBox<String> isolationCombo;
    private ComboBox<String> visibleCombo;
    private ComboBox<String> priorityCombo;
    private ComboBox<String> windowSizeCombo;
    private ComboBox<String> authModeCombo;
    private ComboBox<String> ipProtocolCombo;
    private ComboBox<String> downloadSourceCombo;
    private Spinner<Integer> threadsSpinner;
    private CheckBox autoMemCheck;
    private Slider maxMemSlider;
    private Slider minMemSlider;
    private Label maxMemLabel;
    private Label minMemLabel;
    /** 手动输入内存（按所选单位显示），和滑块双向同步 */
    private TextField maxMemField;
    private TextField minMemField;
    /** 内存单位：MB / GB */
    private ComboBox<String> memUnitCombo;
    /** 防止输入框和滑块互相触发无限循环 */
    private boolean syncingMem;
    private ComboBox<String> javaCombo;
    private Label updateStatus;
    private TextArea logArea;

    public SettingsPage(MainWindow window, Config config) {
        this.window = window;
        this.config = config;
        build();
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        VBox page = new VBox(14);
        page.setPadding(new Insets(18));

        ScrollPane scroll = new ScrollPane(page);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        root.setCenter(scroll);
        // 每次显示时回到顶部（否则可能停在中间位置）
        root.sceneProperty().addListener((o, oldScene, newScene) -> {
            if (newScene != null) {
                Platform.runLater(() -> scroll.setVvalue(0));
            }
        });
        root.visibleProperty().addListener((o, was, now) -> {
            if (now) Platform.runLater(() -> scroll.setVvalue(0));
        });

        // ---------- 启动选项（完整） ----------
        VBox launchBox = new VBox(10);

        // 默认实例隔离
        isolationCombo = new ComboBox<>();
        isolationCombo.setMaxWidth(Double.MAX_VALUE);
        isolationCombo.getItems().addAll("隔离所有实例", "不隔离", "仅隔离整合包");
        isolationCombo.setValue(config.getString("instance_isolation_mode"));
        if (isolationCombo.getValue() == null || isolationCombo.getValue().isBlank()) {
            isolationCombo.setValue("隔离所有实例");
        }
        launchBox.getChildren().add(labeledField("默认实例隔离", isolationCombo));

        // 游戏窗口标题
        windowTitleField = new TextField(config.getString("window_title"));
        launchBox.getChildren().add(labeledField("游戏窗口标题", windowTitleField));

        // 自定义信息
        customInfoField = new TextField(config.getString("custom_info"));
        launchBox.getChildren().add(labeledField("自定义信息", customInfoField));

        // 启动器可见性
        visibleCombo = new ComboBox<>();
        visibleCombo.setMaxWidth(Double.MAX_VALUE);
        visibleCombo.getItems().addAll("游戏启动后仍保持不变", "游戏启动后最小化", "游戏启动后隐藏");
        visibleCombo.setValue(config.getString("launcher_visibility"));
        if (visibleCombo.getValue() == null || visibleCombo.getValue().isBlank()) {
            visibleCombo.setValue("游戏启动后仍保持不变");
        }
        launchBox.getChildren().add(labeledField("启动器可见性", visibleCombo));

        // 进程优先级
        priorityCombo = new ComboBox<>();
        priorityCombo.setMaxWidth(Double.MAX_VALUE);
        priorityCombo.getItems().addAll(
                "高（优先保证游戏运行，游戏性能更佳，但可能造成其他程序卡顿）",
                "普通", "低（不影响其他程序，但游戏性能可能下降）", "实时（不推荐）");
        priorityCombo.setValue(config.getString("process_priority"));
        if (priorityCombo.getValue() == null || priorityCombo.getValue().isBlank()) {
            priorityCombo.setValue("普通");
        }
        launchBox.getChildren().add(labeledField("进程优先级", priorityCombo));

        // 窗口大小
        windowSizeCombo = new ComboBox<>();
        windowSizeCombo.setMaxWidth(Double.MAX_VALUE);
        windowSizeCombo.getItems().addAll(
                "默认", "854×480", "1280×720", "1366×768", "1600×900", "1920×1080", "全屏");
        windowSizeCombo.setValue(config.getString("window_size"));
        if (windowSizeCombo.getValue() == null || windowSizeCombo.getValue().isBlank()) {
            windowSizeCombo.setValue("默认");
        }
        launchBox.getChildren().add(labeledField("窗口大小", windowSizeCombo));

        // 正版验证方式：只保留设备代码流
        // （浏览器跳转流程已删除，旧配置里残留的值会被自动纠正）
        authModeCombo = new ComboBox<>();
        authModeCombo.setMaxWidth(Double.MAX_VALUE);
        authModeCombo.getItems().add("设备代码流");
        authModeCombo.setValue("设备代码流");
        launchBox.getChildren().add(labeledField("正版验证方式", authModeCombo));

        // 正版登录：设备代码流，用官方 Java 版 title ID（LIVE 端点）。
        // 自己的 Azure 客户端 ID 三种端点都试过了，全部走不通，
        // 细节见 AccountManager.appConfig() 的注释。
        Label msHint = new Label("正版登录用设备代码流：点「正版登录」后自动复制设备码、"
                + "自动打开浏览器，登录完自动完成。\n"
                + "令牌过期会自动续期，下次启动无需重新登录。");
        msHint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        msHint.setWrapText(true);
        launchBox.getChildren().add(msHint);

        // IP 协议偏好
        ipProtocolCombo = new ComboBox<>();
        ipProtocolCombo.setMaxWidth(Double.MAX_VALUE);
        ipProtocolCombo.getItems().addAll("Java 默认", "优先 IPv4", "优先 IPv6");
        ipProtocolCombo.setValue(config.getString("ip_preference"));
        if (ipProtocolCombo.getValue() == null || ipProtocolCombo.getValue().isBlank()) {
            ipProtocolCombo.setValue("Java 默认");
        }
        launchBox.getChildren().add(labeledField("IP 协议偏好", ipProtocolCombo));

        // 代理设置
        proxyField = new TextField(config.getString("proxy"));
        proxyField.setPromptText("如 http://127.0.0.1:7890（留空使用 Java 默认）");
        launchBox.getChildren().add(labeledField("代理设置", proxyField));

        page.getChildren().add(sectionCard("启动选项", launchBox));

        // ---------- 游戏内存 ----------
        int cfgMax = parseInt(config.getString("max_mem"), 2048);
        int cfgMin = parseInt(config.getString("min_mem"), 1024);

        maxMemSlider = new Slider(512, 65536, cfgMax);
        maxMemSlider.setBlockIncrement(512);
        maxMemSlider.setMajorTickUnit(4096);
        maxMemSlider.setSnapToTicks(false);
        maxMemSlider.setShowTickLabels(false);
        maxMemSlider.setMaxWidth(Double.MAX_VALUE);

        minMemSlider = new Slider(256, 65536, cfgMin);
        minMemSlider.setBlockIncrement(256);
        minMemSlider.setMaxWidth(Double.MAX_VALUE);

        // 单位切换（MB / GB）。内部一律用 MB 存，显示时按单位换算，
        // 这样换单位不会改动实际内存值。
        memUnitCombo = new ComboBox<>();
        memUnitCombo.getItems().addAll("MB", "GB");
        String savedUnit = config.getString("mem_unit");
        memUnitCombo.setValue("GB".equalsIgnoreCase(savedUnit) ? "GB" : "MB");
        memUnitCombo.setPrefWidth(80);
        memUnitCombo.valueProperty().addListener((o, a, b) -> {
            if (syncingMem) return;
            // 换单位只改显示，不动实际值
            refreshMemFields();
            config.set("mem_unit", b).save();
        });

        maxMemField = memField();
        minMemField = memField();

        maxMemLabel = new Label();
        maxMemLabel.setStyle("-fx-text-fill: " + Theme.PRIMARY + "; -fx-font-weight: bold;");
        minMemLabel = new Label();
        minMemLabel.setStyle("-fx-text-fill: " + Theme.PRIMARY + "; -fx-font-weight: bold;");

        refreshMemFields();

        // 滑块 → 输入框单向同步。
        // 顺序约束（Xmx >= Xms）统一由 commitMem 处理，
        // 拖完滑块后再规范一次，避免出现「滑块能拖出非法关系」。
        maxMemSlider.valueProperty().addListener((o, a, b) -> {
            if (syncingMem) return;
            syncingMem = true;
            refreshMemFields();
            syncingMem = false;
            if (!maxMemSlider.isValueChanging()) commitMem();
        });
        minMemSlider.valueProperty().addListener((o, a, b) -> {
            if (syncingMem) return;
            syncingMem = true;
            refreshMemFields();
            syncingMem = false;
            if (!minMemSlider.isValueChanging()) commitMem();
        });

        VBox memBox = new VBox(8);
        autoMemCheck = new CheckBox("自动配置内存（推荐）");
        autoMemCheck.setSelected(config.getBoolean("auto_memory"));
        autoMemCheck.selectedProperty().addListener((o, a, b) -> {
            for (javafx.scene.Node n : new javafx.scene.Node[]{
                    maxMemField, minMemField, maxMemSlider, minMemSlider,
                    memUnitCombo}) {
                n.setDisable(b);
            }
        });
        for (javafx.scene.Node n : new javafx.scene.Node[]{
                maxMemField, minMemField, maxMemSlider, minMemSlider, memUnitCombo}) {
            n.setDisable(autoMemCheck.isSelected());
        }

        HBox unitRow = new HBox(8);
        unitRow.setAlignment(Pos.CENTER_LEFT);
        Label unitTitle = new Label("单位:");
        unitTitle.setMinWidth(120);
        unitRow.getChildren().addAll(unitTitle, memUnitCombo);

        HBox maxRow = new HBox(8);
        maxRow.setAlignment(Pos.CENTER_LEFT);
        Label maxTitle = new Label("最大内存 (Xmx):");
        maxTitle.setMinWidth(120);
        maxRow.getChildren().addAll(maxTitle, maxMemField, maxMemLabel);

        HBox minRow = new HBox(8);
        minRow.setAlignment(Pos.CENTER_LEFT);
        Label minTitle = new Label("初始内存 (Xms):");
        minTitle.setMinWidth(120);
        minRow.getChildren().addAll(minTitle, minMemField, minMemLabel);

        // 提示：本机物理内存
        long totalRamMb = totalPhysicalRamMb();
        Label memHint;
        if (totalRamMb > 0) {
            long suggest = Math.max(2048, Math.min(16384, (totalRamMb / 4 / 512) * 512));
            memHint = new Label("本机内存约 " + (totalRamMb / 1024) + " GB，"
                    + "一般给游戏 " + (suggest / 1024) + " GB 左右比较合适；"
                    + "模组很多（100+）时建议 6～8 GB。");
        } else {
            memHint = new Label("模组很多（100+）时建议 6～8 GB。");
        }
        memHint.setWrapText(true);
        memHint.getStyleClass().add("muted");

        memBox.getChildren().addAll(autoMemCheck, unitRow, maxRow, maxMemSlider,
                minRow, minMemSlider, memHint);
        page.getChildren().add(sectionCard("游戏内存", memBox));

        // ---------- 界面配色（调色板 + 取色器，实时生效） ----------
        VBox themeBox = new VBox(10);

        String curHex = config.getString("theme_primary");
        if (!Theme.normalizeHex(curHex)) curHex = Theme.PRIMARY;

        // 取色器 + 十六进制输入 + 名称显示
        javafx.scene.control.ColorPicker picker = new javafx.scene.control.ColorPicker(
                javafx.scene.paint.Color.web(curHex));
        picker.setPrefWidth(160);
        TextField hexField = new TextField(curHex);
        hexField.setPrefWidth(110);
        hexField.setPromptText("#000000");
        Label nameLabel = new Label(Theme.entryOf(curHex));
        nameLabel.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold;"
                + "-fx-text-fill: " + Theme.PRIMARY + ";");

        // 统一入口：应用颜色并立刻生效、写进配置
        java.util.function.Consumer<String> applyColor = hex -> {
            if (!Theme.normalizeHex(hex)) return;
            Theme.applyPrimary(hex);
            config.set("theme_primary", hex)
                    .set("theme_scheme", hex)
                    .save();
            nameLabel.setText(Theme.entryOf(hex));
            Log.info("界面配色已切换为 " + Theme.entryOf(hex));
            window.refreshTheme();
        };

        picker.setOnAction(e -> {
            javafx.scene.paint.Color c = picker.getValue();
            String hex = String.format("#%02x%02x%02x",
                    (int) Math.round(c.getRed() * 255),
                    (int) Math.round(c.getGreen() * 255),
                    (int) Math.round(c.getBlue() * 255));
            hexField.setText(hex);
            applyColor.accept(hex);
        });

        // 输入 #RRGGBB 后按回车或失焦生效
        Runnable commitHex = () -> {
            String hex = hexField.getText() == null ? "" : hexField.getText().trim();
            if (!hex.startsWith("#")) hex = "#" + hex;
            if (Theme.normalizeHex(hex)) {
                applyColor.accept(hex);
            } else {
                hexField.setText(Theme.PRIMARY);
            }
        };
        hexField.setOnAction(e -> commitHex.run());
        hexField.focusedProperty().addListener((o, was, now) -> {
            if (!now) commitHex.run();
        });

        HBox pickRow = new HBox(8, new Label("自定义:"), picker, hexField, nameLabel);
        pickRow.setAlignment(Pos.CENTER_LEFT);

        // 调色板：每项显示「#RRGGBB 名称」
        Label palTitle = new Label("调色板（点击即用）");
        palTitle.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        javafx.scene.layout.FlowPane palette = new javafx.scene.layout.FlowPane(8, 8);
        for (String entry : Theme.PALETTE) {
            String hex = Theme.hexOf(entry);
            String name = Theme.nameOf(entry);

            javafx.scene.layout.Region swatch = new javafx.scene.layout.Region();
            swatch.setPrefSize(16, 16);
            swatch.setMinSize(16, 16);
            swatch.setStyle("-fx-background-color: " + hex + ";"
                    + "-fx-background-radius: 4; -fx-border-radius: 4;"
                    + "-fx-border-color: #d0d7de;");

            Label txt = new Label(hex + " " + name);
            txt.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT + ";");

            HBox chip = new HBox(5, swatch, txt);
            chip.setAlignment(Pos.CENTER_LEFT);
            chip.setPadding(new Insets(4, 8, 4, 6));
            chip.setStyle("-fx-background-color: white; -fx-background-radius: 6;"
                    + "-fx-border-color: " + Theme.BORDER_LIGHT + ";"
                    + "-fx-border-radius: 6; -fx-cursor: hand;");
            chip.setOnMouseClicked(e -> {
                hexField.setText(hex);
                picker.setValue(javafx.scene.paint.Color.web(hex));
                applyColor.accept(hex);
            });
            palette.getChildren().add(chip);
        }

        Label themeHint = new Label("选好颜色立即生效，不用重启启动器。"
                + "悬停色、亮色和背景色会根据主色自动推导。");
        themeHint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        themeHint.setWrapText(true);

        themeBox.getChildren().addAll(pickRow, palTitle, palette, themeHint);
        // 界面外观放到最上面（启动选项之前）";
        javafx.scene.Node themeCard = sectionCard("界面外观", themeBox);
        page.getChildren().add(0, themeCard);


        // ---------- 高级启动选项 ----------
        VBox advBox = new VBox(10);
        jvmArgsField = new TextField(config.getString("jvm_args"));
        jvmArgsField.setPromptText("如 -XX:+UseG1GC -XX:MaxGCPauseMillis=50");
        advBox.getChildren().add(labeledField("JVM 参数", jvmArgsField));

        gameArgsField = new TextField(config.getString("game_args"));
        gameArgsField.setPromptText("额外传给 Minecraft 的参数");
        advBox.getChildren().add(labeledField("游戏参数", gameArgsField));

        // 版本隔离开关
        isolateCheck = new CheckBox("版本隔离（每个版本独立的存档 / 模组 / 设置）");
        String iso = config.getString("isolate_versions");
        isolateCheck.setSelected(!iso.equalsIgnoreCase("false"));
        Label isoHint = new Label(
                "开启后各版本用各自的 game 目录，互不干扰；"
                + "首次会复制现有存档（占更多磁盘）。关闭则所有版本共用一个目录。");
        isoHint.setWrapText(true);
        isoHint.getStyleClass().add("muted");
        advBox.getChildren().addAll(isolateCheck, isoHint);

        page.getChildren().add(sectionCard("高级启动选项", advBox));

        // ---------- 下载设置 ----------
        VBox dlBox = new VBox(10);

        HBox threadRow = new HBox(10);
        threadRow.setAlignment(Pos.CENTER_LEFT);
        Label threadLabel = new Label("下载线程数");
        threadLabel.setPrefWidth(110);
        threadLabel.setMinWidth(110);
        int savedThreads = Integer.parseInt(
                config.getString("download_threads").isBlank() ? "8"
                        : config.getString("download_threads").replaceAll("\\D", ""));
        if (savedThreads < 1) savedThreads = 8;
        threadsSpinner = new Spinner<>(1, 64, Math.min(64, savedThreads));
        threadsSpinner.setEditable(true);
        threadsSpinner.setPrefWidth(100);

        // 并发数改完就写进配置并立即生效（游戏下载、Java 下载、
        // 更新包下载都读同一个值，不用重启也不用点「保存设置」）
        Runnable applyThreads = () -> {
            int n = threadsSpinner.getValue() == null ? 8 : threadsSpinner.getValue();
            n = Math.max(1, Math.min(64, n));
            com.simplemc.launcher.util.Downloader.setDefaultConnections(n);
            config.set("download_threads", String.valueOf(n)).save();
            Log.info("下载并发数已保存: " + n);
        };
        threadsSpinner.valueProperty().addListener((o, a, b) -> {
            if (b != null) applyThreads.run();
        });
        // 可编辑 Spinner 里手打的值，回车/失焦时才提交
        Runnable commitEditor = () -> {
            try {
                String text = threadsSpinner.getEditor().getText();
                int v = Integer.parseInt(text == null ? "" : text.replaceAll("\\D", ""));
                v = Math.max(1, Math.min(64, v));
                threadsSpinner.getValueFactory().setValue(v);
                threadsSpinner.getEditor().setText(String.valueOf(v));
            } catch (Exception e) {
                // 输入不合法就还原成当前值
                threadsSpinner.getEditor().setText(
                        String.valueOf(threadsSpinner.getValue()));
            }
        };
        threadsSpinner.getEditor().setOnAction(e -> commitEditor.run());
        threadsSpinner.focusedProperty().addListener((o, was, now) -> {
            if (!now) commitEditor.run();
        });
        Label threadHint = new Label("并发下载数。实测 32 线程约 5 MB/s，低了明显变慢（推荐 32）");
        threadHint.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        threadRow.getChildren().addAll(threadLabel, threadsSpinner, threadHint);
        dlBox.getChildren().add(threadRow);

        // 下载源偏好
        HBox sourceRow = new HBox(10);
        sourceRow.setAlignment(Pos.CENTER_LEFT);
        Label sourceLabel = new Label("游戏资源来源");
        sourceLabel.setPrefWidth(110);
        sourceLabel.setMinWidth(110);
        downloadSourceCombo = new ComboBox<>();
        downloadSourceCombo.setMaxWidth(Double.MAX_VALUE);
        downloadSourceCombo.getItems().addAll(
                "官方 CDN（推荐）", "BMCLAPI 国内镜像");
        String savedSource = config.getString("download_source");
        // 兼容旧配置值
        String pick = "官方 CDN（推荐）";
        if (savedSource != null && savedSource.toLowerCase().contains("bmcl")) {
            pick = "BMCLAPI 国内镜像";
        }
        downloadSourceCombo.setValue(pick);
        downloadSourceCombo.setPrefWidth(260);
        sourceRow.getChildren().addAll(sourceLabel, downloadSourceCombo);
        dlBox.getChildren().add(sourceRow);

        page.getChildren().add(sectionCard("下载设置", dlBox));

        // ---------- Java ----------
        VBox javaBox = new VBox(10);
        HBox javaRow = new HBox(8);
        javaRow.setAlignment(Pos.CENTER_LEFT);
        javaCombo = new ComboBox<>();
        javaCombo.setPrefWidth(420);
        HBox.setHgrow(javaCombo, Priority.ALWAYS);

        // 选了就记住：把显示文本反查成路径存进配置。
        // 之前这个下拉框只是摆设 —— 选了不保存，启动时也不会用。
        javaCombo.valueProperty().addListener((o, oldV, newV) -> {
            if (newV == null) return;
            String path = javaPathByLabel(newV);
            if (path == null) return;
            config.set("java_path", path);
            config.save();
            Log.info("已记住 Java 选择: " + path);
        });
        Button detectBtn = new Button("重新检测");
        detectBtn.getStyleClass().add("btn-default");
        detectBtn.setOnAction(e -> detectJava());

        // 手动指定一个 java 可执行文件（自动检测漏掉的自定义安装位置）
        Button browseBtn = new Button("选择电脑上的 Java");
        browseBtn.getStyleClass().add("btn-default");
        browseBtn.setTooltip(new javafx.scene.control.Tooltip(
                "手动选一个 java.exe / java，例如自定义目录里安装的 JDK"));
        browseBtn.setOnAction(e -> chooseJavaManually());

        javaRow.getChildren().addAll(
                new Label("Java 路径:"), javaCombo, detectBtn, browseBtn);

        HBox javaInstallRow = new HBox(8);
        javaInstallRow.setAlignment(Pos.CENTER_LEFT);
        ComboBox<Integer> majorCombo = new ComboBox<>();
        majorCombo.getItems().addAll(8, 11, 17, 21, 25);
        majorCombo.setValue(21);
        Button installJavaBtn = new Button("下载安装 Java");
        installJavaBtn.getStyleClass().add("btn-primary");
        installJavaBtn.setOnAction(e -> installJava(majorCombo.getValue()));
        javaInstallRow.getChildren().addAll(
                new Label("安装版本:"), majorCombo, installJavaBtn);

        Label javaHint = new Label(
                "游戏启动时会自动挑合适的 Java。如果列表里没有你要的版本，"
                + "点「选择电脑上的 Java」手动指过去。");
        javaHint.setWrapText(true);
        javaHint.getStyleClass().add("muted");

        javaBox.getChildren().addAll(javaRow, javaInstallRow, javaHint);
        page.getChildren().add(sectionCard("Java 选择", javaBox));

        // ---------- AI 错误分析 ----------
        VBox aiBox = new VBox(10);
        CheckBox aiAuto = new CheckBox("游戏崩溃或启动失败时自动分析错误日志");
        aiAutoCheck = aiAuto;
        aiAuto.setSelected(AiLogAnalyzer.analysisEnabled(config));
        aiAuto.setStyle("-fx-text-fill: " + Theme.TEXT + ";");
        aiAuto.selectedProperty().addListener((o, a, b) ->
                config.set(AiLogAnalyzer.KEY_ENABLED, b).save());

        HBox aiProviderRow = new HBox(8);
        aiProviderRow.setAlignment(Pos.CENTER_LEFT);
        Label aiProviderLabel = new Label("AI 服务");
        aiProviderLabel.setPrefWidth(90);
        aiProviderCombo = new ComboBox<>();
        aiProviderCombo.getItems().addAll(
                AiLogAnalyzer.PROVIDER_DEEPSEEK,
                AiLogAnalyzer.PROVIDER_OPENAI,
                AiLogAnalyzer.PROVIDER_CUSTOM);
        aiProviderCombo.setValue(AiLogAnalyzer.provider(config));
        aiProviderCombo.setPrefWidth(240);
        aiProviderRow.getChildren().addAll(aiProviderLabel, aiProviderCombo);

        HBox aiBaseRow = new HBox(8);
        aiBaseRow.setAlignment(Pos.CENTER_LEFT);
        Label aiBaseLabel = new Label("接口地址");
        aiBaseLabel.setPrefWidth(90);
        aiBaseField = new TextField(AiLogAnalyzer.baseUrl(config));
        aiBaseField.setPromptText("https://api.deepseek.com 或 https://api.openai.com/v1");
        HBox.setHgrow(aiBaseField, Priority.ALWAYS);
        aiBaseRow.getChildren().addAll(aiBaseLabel, aiBaseField);

        HBox aiModelRow = new HBox(8);
        aiModelRow.setAlignment(Pos.CENTER_LEFT);
        Label aiModelLabel = new Label("模型");
        aiModelLabel.setPrefWidth(90);
        aiModelField = new TextField(AiLogAnalyzer.model(config));
        aiModelField.setPromptText("deepseek-chat / gpt-4o-mini");
        aiModelField.setPrefWidth(240);
        aiModelRow.getChildren().addAll(aiModelLabel, aiModelField);

        HBox aiKeyRow = new HBox(8);
        aiKeyRow.setAlignment(Pos.CENTER_LEFT);
        Label aiKeyLabel = new Label("API 密钥");
        aiKeyLabel.setPrefWidth(90);
        aiKeyField = new PasswordField();
        String savedAiKey = config.getString(AiLogAnalyzer.KEY_API_KEY);
        aiKeyField.setText(savedAiKey == null ? "" : savedAiKey);
        aiKeyField.setPromptText("粘贴你的 API Key（仅保存在本机配置文件）");
        HBox.setHgrow(aiKeyField, Priority.ALWAYS);
        aiKeyRow.getChildren().addAll(aiKeyLabel, aiKeyField);

        HBox aiActionRow = new HBox(10);
        aiActionRow.setAlignment(Pos.CENTER_LEFT);
        Button aiAnalyzeBtn = new Button("分析最近错误日志");
        aiAnalyzeBtn.getStyleClass().add("btn-default");
        aiAnalyzeBtn.setOnAction(e -> {
            saveAiSettings();
            String key = aiKeyField.getText() == null ? "" : aiKeyField.getText().trim();
            String base = aiBaseField.getText() == null ? "" : aiBaseField.getText().trim();
            String model = aiModelField.getText() == null ? "" : aiModelField.getText().trim();
            if (key.isEmpty() || base.isEmpty() || model.isEmpty()) {
                alert(Alert.AlertType.WARNING, "请先填写 AI API 密钥、接口地址和模型");
                return;
            }
            AiAnalysisDialog.show(window, config, aiGameDir(),
                    "手动分析：最近一次错误日志");
        });
        aiActionRow.getChildren().add(aiAnalyzeBtn);

        aiProviderCombo.valueProperty().addListener((o, oldV, newV) -> {
            if (newV == null) return;
            if (!AiLogAnalyzer.PROVIDER_CUSTOM.equals(newV)) {
                aiBaseField.setText(AiLogAnalyzer.defaultBaseUrl(newV));
                aiModelField.setText(AiLogAnalyzer.defaultModel(newV));
            }
            saveAiSettings();
        });
        // 失焦自动保存：只填了密钥没点保存也能生效
        javafx.beans.value.ChangeListener<Boolean> saveAiOnBlur = (o, was, now) -> {
            if (!now) saveAiSettings();
        };
        aiBaseField.focusedProperty().addListener(saveAiOnBlur);
        aiModelField.focusedProperty().addListener(saveAiOnBlur);
        aiKeyField.focusedProperty().addListener(saveAiOnBlur);

        Label aiHint = new Label(
                "需要自备 OpenAI 兼容接口的 API 密钥（DeepSeek / OpenAI / 自定义）。"
                + "游戏异常退出、出现新的崩溃报告或启动失败时，会自动把最近的启动器日志、"
                + "游戏日志与崩溃报告发送到所选 AI 服务并弹出分析结果；"
                + "密钥只保存在本机 launcher_config.json，不会上传到启动器服务器。");
        aiHint.setWrapText(true);
        aiHint.getStyleClass().add("muted");

        aiBox.getChildren().addAll(aiAuto, aiProviderRow, aiBaseRow, aiModelRow,
                aiKeyRow, aiActionRow, aiHint);
        page.getChildren().add(sectionCard("AI 错误分析", aiBox));

        // ---------- 启动器更新 ----------
        VBox updateBox = new VBox(10);
        HBox updateRow = new HBox(10);
        updateRow.setAlignment(Pos.CENTER_LEFT);
        updateStatus = new Label("当前版本: " + Constants.VERSION);
        updateStatus.getStyleClass().add("muted");
        Button checkBtn = new Button("检查更新");
        checkBtn.getStyleClass().add("btn-primary");
        checkBtn.setOnAction(e -> checkUpdate());
        updateRow.getChildren().addAll(updateStatus, checkBtn);

        CheckBox autoUpdate = new CheckBox("启动时自动检查更新");
        autoUpdate.setSelected(config.getBoolean("auto_check_update"));
        autoUpdate.setStyle("-fx-text-fill: " + Theme.TEXT + ";");
        autoUpdate.selectedProperty().addListener((o, a, b) ->
                config.set("auto_check_update", b).save());

        updateBox.getChildren().addAll(updateRow, autoUpdate);
        page.getChildren().add(sectionCard("启动器更新", updateBox));

        // ---------- 底部按钮 ----------
        HBox bottomRow = new HBox(10);
        bottomRow.setAlignment(Pos.CENTER_RIGHT);
        bottomRow.setPadding(new Insets(4, 0, 20, 0));
        Button resetBtn = new Button("恢复默认");
        resetBtn.getStyleClass().add("btn-gray");
        resetBtn.setOnAction(e -> resetDefaults());
        Button saveBtn = new Button("保存设置");
        saveBtn.getStyleClass().add("btn-primary");
        saveBtn.setOnAction(e -> saveSettings());
        bottomRow.getChildren().addAll(resetBtn, saveBtn);
        page.getChildren().add(bottomRow);

        // 首次加载 Java
        Platform.runLater(this::detectJava);
    }

    private VBox sectionCard(String title, Region content) {
        VBox card = new VBox(10);
        card.getStyleClass().add("card");
        card.setPadding(new Insets(14));
        Label t = new Label(title);
        t.getStyleClass().add("section-title");
        card.getChildren().addAll(t, content);
        return card;
    }

    private HBox labeledField(String label, Region field) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);

        Label l = new Label(label);
        l.setPrefWidth(120);
        l.setMinWidth(120);
        l.setMaxWidth(120);
        l.setWrapText(false);
        l.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT + ";");

        // 控件占满剩余宽度，但不要超出
        field.setMaxWidth(Double.MAX_VALUE);
        HBox.setHgrow(field, Priority.ALWAYS);

        row.getChildren().addAll(l, field);
        return row;
    }

    private static int parseInt(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    /** 解析小数（GB 模式输入 6.5 这种），失败返回 def */
    private static double parseDouble(String s, double def) {
        if (s == null || s.isBlank()) return def;
        try {
            return Double.parseDouble(s.trim());
        } catch (Exception e) {
            return def;
        }
    }

    // ---------------- 内存输入辅助 ----------------

    /** 当前是否用 GB 显示 */
    private boolean memUnitGb() {
        return memUnitCombo != null && "GB".equals(memUnitCombo.getValue());
    }

    /** 把输入框里的文字（按当前单位）换算成 MB */
    private int fieldTextToMb(String text) {
        double v = parseDouble(text, 0);
        return (int) Math.round(memUnitGb() ? v * 1024 : v);
    }

    /** MB → 当前单位的显示文字 */
    private String mbToDisplay(int mb) {
        if (!memUnitGb()) return String.valueOf(mb);
        double g = mb / 1024.0;
        if (Math.abs(g - Math.rint(g)) < 0.001) return String.valueOf((int) Math.rint(g));
        return String.format("%.1f", g);
    }

    /** 内存输入框（单位由下拉框决定） */
    private TextField memField() {
        TextField f = new TextField();
        f.setPrefWidth(90);
        f.setMaxWidth(90);
        // 只允许数字；GB 模式允许一位小数（如 6.5）
        f.setTextFormatter(new javafx.scene.control.TextFormatter<>(change -> {
            String t = change.getControlNewText();
            boolean ok = memUnitGb()
                    ? t.matches("\\d{0,3}(\\.\\d{0,2})?")
                    : t.matches("\\d{0,6}");
            return ok ? change : null;
        }));

        // 输入过程中只让滑块跟着走，不做任何补偿 ——
        // 边打字边纠正（比如刚打入 "6" 就被改成别的）体验很差。
        // 范围与顺序的统一处理放到 commitMem() 里（回车 / 失焦时）。
        f.textProperty().addListener((o, a, b) -> {
            if (syncingMem) return;
            int mb = fieldTextToMb(b);
            if (mb <= 0) return;
            syncingMem = true;
            if (f == maxMemField) {
                maxMemSlider.setValue(clamp(maxMemSlider, mb));
                maxMemLabel.setText(mbToDisplay(mb) + " " + memUnitCombo.getValue());
            } else {
                minMemSlider.setValue(clamp(minMemSlider, mb));
                minMemLabel.setText(mbToDisplay(mb) + " " + memUnitCombo.getValue());
            }
            syncingMem = false;
        });

        // 回车或失焦：规范化 + 立即写进配置（不用再点「保存设置」）
        f.setOnAction(e -> commitMem());
        f.focusedProperty().addListener((o, was, now) -> {
            if (!now) commitMem();
        });
        return f;
    }

    private static double clamp(Slider s, int v) {
        return Math.max(s.getMin(), Math.min(s.getMax(), v));
    }

    /** 按当前单位和滑块的值刷新两个输入框和标签 */
    private void refreshMemFields() {
        if (maxMemField == null || minMemSlider == null) return;
        int max = (int) Math.round(maxMemSlider.getValue());
        int min = (int) Math.round(minMemSlider.getValue());
        String unit = memUnitCombo == null ? "MB" : memUnitCombo.getValue();
        maxMemField.setText(mbToDisplay(max));
        minMemField.setText(mbToDisplay(min));
        maxMemLabel.setText(mbToDisplay(max) + " " + unit);
        minMemLabel.setText(mbToDisplay(min) + " " + unit);
    }

    /**
     * 规范化内存设置，写回控件，并<b>立即保存到配置</b>。
     *
     * <p>之前改完内存必须再点「保存设置」才生效，很多人改完直接启动游戏，
     * 结果还是旧值（日志里能看到 -Xmx2048m 没变）。现在改完就落盘。</p>
     *
     * <p>规则：</p>
     * <ul>
     *   <li>最大值范围 512–65536 MB，最小值范围 256–65536 MB</li>
     *   <li>Xmx 不能小于 Xms —— 违反时把最大值抬到最小值
     *       （只动最大值，不偷偷改用户刚输入的初始值）</li>
     * </ul>
     */
    private void commitMem() {
        if (maxMemField == null || minMemField == null) return;

        int max = fieldTextToMb(maxMemField.getText());
        int min = fieldTextToMb(minMemField.getText());
        if (max <= 0) max = (int) Math.round(maxMemSlider.getValue());
        if (min <= 0) min = (int) Math.round(minMemSlider.getValue());

        max = Math.max(512, Math.min(65536, max));
        min = Math.max(256, Math.min(65536, min));
        if (max < min) max = min;

        syncingMem = true;
        maxMemSlider.setValue(max);
        minMemSlider.setValue(min);
        syncingMem = false;
        refreshMemFields();

        // 立即生效，不必再点保存
        config.set("max_mem", String.valueOf(max))
                .set("min_mem", String.valueOf(min))
                .set("mem_unit", memUnitCombo == null ? "MB" : memUnitCombo.getValue())
                .set("auto_memory", autoMemCheck != null && autoMemCheck.isSelected())
                .save();
        Log.info("内存已更新: Xmx=" + max + "MB, Xms=" + min + "MB");
    }

    /**
     * 本机物理内存（MB）。
     *
     * <p>读不到就返回 0，界面只显示通用建议，不影响功能。</p>
     */
    private static long totalPhysicalRamMb() {
        try {
            var os = java.lang.management.ManagementFactory.getOperatingSystemMXBean();
            var m = os.getClass().getMethod("getTotalMemorySize");
            m.setAccessible(true);
            Object v = m.invoke(os);
            if (v instanceof Number n) {
                return n.longValue() / 1024 / 1024;
            }
        } catch (Throwable ignored) {
        }
        return 0;
    }

    // ---------------- 操作 ----------------

    /** 最近一次检测到的 Java 列表，用来把下拉框的显示文本反查回路径 */
    private volatile List<JavaManager.JavaInfo> knownJavas = java.util.List.of();

    /** 下拉框显示文本 → java 路径；找不到返回 null */
    private String javaPathByLabel(String label) {
        if (label == null) return null;
        for (JavaManager.JavaInfo j : knownJavas) {
            if (j.toString().equals(label)) return j.path();
        }
        // 手动选的路径可能不在列表里，但显示文本里带路径
        if (label.contains(java.io.File.separator)) {
            int idx = label.indexOf("  ");
            String tail = idx > 0 ? label.substring(idx).trim() : label.trim();
            if (tail.contains(java.io.File.separator)) return tail;
        }
        return null;
    }

    private void detectJava() {
        javaCombo.getItems().clear();
        CompletableFuture.runAsync(() -> {
            List<JavaManager.JavaInfo> list = JavaManager.detectAll();
            Platform.runLater(() -> {
                knownJavas = list;
                if (list.isEmpty()) {
                    javaCombo.getItems().add("未检测到 Java，请先安装");
                    return;
                }
                for (JavaManager.JavaInfo j : list) {
                    javaCombo.getItems().add(j.toString());
                }
                // 配置里记住的那个优先选中，否则选第一个
                String saved = config.getString("java_path");
                boolean selected = false;
                if (saved != null && !saved.isBlank()) {
                    for (JavaManager.JavaInfo j : list) {
                        if (j.path().equalsIgnoreCase(saved)) {
                            javaCombo.getSelectionModel().select(j.toString());
                            selected = true;
                            break;
                        }
                    }
                }
                if (!selected) javaCombo.getSelectionModel().selectFirst();
            });
        });
    }

    /**
     * 让用户手动选一个 java 可执行文件。
     *
     * <p>自动检测只扫常见安装位置和 PATH，装在 D 盘自定义目录、
     * 或者用 scoop / 解压版的人就找不到。选完会做一次可用性检查，
     * 再存进配置，之后启动游戏优先用它。</p>
     */
    private void chooseJavaManually() {
        javafx.stage.FileChooser fc = new javafx.stage.FileChooser();
        fc.setTitle("选择 java 可执行文件");
        fc.setInitialDirectory(new java.io.File(System.getProperty("user.home")));

        if (com.simplemc.launcher.util.Constants.isWindows()) {
            fc.getExtensionFilters().addAll(
                    new javafx.stage.FileChooser.ExtensionFilter(
                            "Java 可执行文件", "java.exe", "javaw.exe"),
                    new javafx.stage.FileChooser.ExtensionFilter("所有文件", "*.*"));
        }

        java.io.File picked = fc.showOpenDialog(window.stage());
        if (picked == null) return;

        java.nio.file.Path exe = picked.toPath();
        String name = exe.getFileName().toString().toLowerCase();
        if (!name.equals("java") && !name.equals("java.exe")
                && !name.equals("javaw") && !name.equals("javaw.exe")) {
            alert(Alert.AlertType.WARNING,
                    "选的文件不像 java 可执行文件（应为 java 或 java.exe）。\n"
                    + "已选：" + exe.getFileName());
            return;
        }

        // 后台验证：能不能跑、主版本多少、模块全不全
        CompletableFuture.runAsync(() -> {
            JavaManager.JavaInfo info;
            try {
                info = JavaManager.probe(exe.toAbsolutePath().toString());
            } catch (Exception e) {
                info = null;
            }
            final JavaManager.JavaInfo result = info;
            Platform.runLater(() -> {
                if (result == null) {
                    alert(Alert.AlertType.ERROR,
                            "这个文件无法运行或不是有效的 Java：\n" + exe
                            + "\n\n可以试着在命令行执行 \"" + exe + " -version\" 看具体报错。");
                    return;
                }

                // 存进配置，并把它加进下拉列表选中
                config.set("java_path", exe.toAbsolutePath().toString());
                config.save();
                String label = result.toString();
                if (!javaCombo.getItems().contains(label)) {
                    javaCombo.getItems().add(0, label);
                }
                javaCombo.getSelectionModel().select(label);

                String extra = JavaManager.usableForGame(result)
                        ? ""
                        : "\n\n注意：这个 Java 缺少部分模块（可能是精简过的运行时），"
                          + "启动部分整合包可能失败。";
                alert(Alert.AlertType.INFORMATION,
                        "已设置为：" + exe + "\n" + label + extra);
                Log.info("用户手动指定 Java: " + exe);
            });
        });
    }

    private void installJava(Integer major) {
        if (major == null) return;
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION,
                "将下载安装 Java " + major + "（约 180MB），是否继续？",
                ButtonType.YES, ButtonType.NO);
        confirm.initOwner(window.stage());
        confirm.showAndWait().ifPresent(bt -> {
            if (bt != ButtonType.YES) return;
            final DownloadTaskManager.Task task =
                    DownloadTaskManager.start("下载 Java " + major);
            CompletableFuture.runAsync(() -> {
                java.util.function.BooleanSupplier prevToken =
                        Downloader.setCancelToken(task::isCancelled);
                try {
                    DownloadTaskManager.stage(task, "正在下载 Java " + major + "...");
                    JavaManager.install(major, s -> {
                        DownloadTaskManager.stage(task, s);
                        Platform.runLater(() -> window.setProgress(s, 0.5, ""));
                    }, (cur, total) -> {
                        DownloadTaskManager.progress(task, cur, total);
                        double f = total > 0 ? 0.15 + 0.75 * cur / total : 0.5;
                        Platform.runLater(() -> window.setProgress(
                                "下载 Java " + major, f, String.format("%.0f%%", f * 100)));
                    });
                    DownloadTaskManager.done(task);
                    Platform.runLater(() -> {
                        window.setProgress("Java 安装完成", 1.0, "100%");
                        alert(Alert.AlertType.INFORMATION, "Java " + major + " 安装完成");
                        detectJava();
                    });
                } catch (Exception e) {
                    DownloadTaskManager.fail(task, e.getMessage());
                    Log.error("Java 安装失败", e);
                    Platform.runLater(() -> {
                        if (task.isCancelled()) {
                            window.setProgress("Java 下载已取消", 0, "0%");
                        } else {
                            window.setProgress("安装失败", 0, "0%");
                            alert(Alert.AlertType.ERROR, "Java 安装失败:\n" + e.getMessage());
                        }
                    });
                } finally {
                    Downloader.setCancelToken(prevToken);
                }
            });
        });
    }

    private void checkUpdate() {
        updateStatus.setText("正在检查...");
        CompletableFuture.runAsync(() -> {
            UpdateManager.CheckResult r = UpdateManager.check();
            Platform.runLater(() -> {
                if (r.hasUpdate()) {
                    updateStatus.setText(r.message());
                    updateStatus.setStyle("-fx-text-fill: " + Theme.SUCCESS + ";");
                    Alert a = new Alert(Alert.AlertType.CONFIRMATION);
                    a.setTitle("发现新版本");
                    a.setHeaderText(r.message());
                    a.setContentText("是否立即下载并更新？");
                    a.initOwner(window.stage());
                    a.showAndWait().ifPresent(bt -> {
                        if (bt == ButtonType.OK || bt == ButtonType.YES) {
                            downloadUpdate(r);
                        }
                    });
                } else {
                    updateStatus.setText(r.message());
                    updateStatus.setStyle("-fx-text-fill: " + Theme.TEXT_MUTED + ";");
                    alert(Alert.AlertType.INFORMATION, r.message());
                }
            });
        });
    }

    private void downloadUpdate(UpdateManager.CheckResult r) {
        final DownloadTaskManager.Task task = DownloadTaskManager.start(
                "下载启动器更新 " + r.latestVersion());
        CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    Downloader.setCancelToken(task::isCancelled);
            try {
                DownloadTaskManager.stage(task, "下载启动器更新...");
                java.nio.file.Path file = UpdateManager.download(r,
                        s -> {
                            DownloadTaskManager.stage(task, s);
                            Platform.runLater(() -> window.setProgress(s, 0.3, ""));
                        },
                        (cur, total) -> {
                            DownloadTaskManager.progress(task, cur, total);
                            double f = total > 0 ? 0.3 + 0.7 * cur / total : 0.5;
                            Platform.runLater(() -> window.setProgress(
                                    "下载更新", f, String.format("%.0f%%", f * 100)));
                        });
                DownloadTaskManager.done(task);

                Platform.runLater(() -> {
                    Alert a = new Alert(Alert.AlertType.CONFIRMATION);
                    a.setTitle("更新已下载");
                    a.setHeaderText("更新包已下载完成");
                    a.setContentText("是否立即重启并应用更新？");
                    a.initOwner(window.stage());
                    a.showAndWait().ifPresent(bt -> {
                        if (bt == ButtonType.OK || bt == ButtonType.YES) {
                            try {
                                UpdateManager.applyAndRestart(file);
                                Platform.exit();
                                System.exit(0);
                            } catch (Exception e) {
                                alert(Alert.AlertType.ERROR,
                                        "应用更新失败:\n" + e.getMessage()
                                        + "\n\n新版本文件位置:\n" + file);
                            }
                        }
                    });
                });
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                Log.error("下载更新失败", e);
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setProgress("更新下载已取消", 0, "0%");
                    } else {
                        alert(Alert.AlertType.ERROR,
                                "下载更新失败:\n" + e.getMessage());
                    }
                });
            } finally {
                Downloader.setCancelToken(prevToken);
            }
        });
    }

    private void saveSettings() {
        config.set("window_title", windowTitleField.getText())
                .set("jvm_args", jvmArgsField.getText())
                .set("game_args", gameArgsField.getText())
                .set("isolate_versions", String.valueOf(isolateCheck.isSelected()))
                .set("auto_memory", autoMemCheck.isSelected())
                // 以输入框为准（按当前单位换算），用户可能刚打完还没失焦就点了保存
                .set("max_mem", String.valueOf(Math.max(512, Math.min(65536,
                        fieldTextToMb(maxMemField.getText())))))
                .set("min_mem", String.valueOf(Math.max(256, Math.min(65536,
                        fieldTextToMb(minMemField.getText())))))
                .set("mem_unit", memUnitCombo == null ? "MB" : memUnitCombo.getValue())
                .set("instance_isolation_mode", isolationCombo.getValue())
                .set("custom_info", customInfoField.getText())
                .set("launcher_visibility", visibleCombo.getValue())
                .set("process_priority", priorityCombo.getValue())
                .set("window_size", windowSizeCombo.getValue())
                .set("auth_flow", authModeCombo.getValue())
                .set("ip_preference", ipProtocolCombo.getValue())
                .set("proxy", proxyField.getText())
                .set("download_threads", String.valueOf(threadsSpinner.getValue()))
                .set("download_source", downloadSourceCombo.getValue())
                .save();
        // 立即生效：更新下载器的并发数与代理
        com.simplemc.launcher.util.Downloader.setDefaultConnections(
                threadsSpinner.getValue());
        com.simplemc.launcher.util.ProxyUtil.apply(proxyField.getText());
        saveAiSettings();
        alert(Alert.AlertType.INFORMATION,
                "设置已保存（下载线程数：" + threadsSpinner.getValue() + "）");
        Log.info("设置已保存, 下载线程=" + threadsSpinner.getValue()
                + ", 下载源=" + downloadSourceCombo.getValue());
    }

    private void resetDefaults() {
        windowTitleField.setText("Minecraft");
        jvmArgsField.setText("");
        gameArgsField.setText("");
        customInfoField.setText("SimpleMCLauncher");
        proxyField.setText("");
        isolationCombo.setValue("隔离所有实例");
        visibleCombo.setValue("游戏启动后仍保持不变");
        priorityCombo.setValue("普通");
        windowSizeCombo.setValue("默认");
        authModeCombo.setValue("设备代码流");
        ipProtocolCombo.setValue("Java 默认");
        threadsSpinner.getValueFactory().setValue(8);
        downloadSourceCombo.setValue("官方 CDN（推荐，速度最快）");
        autoMemCheck.setSelected(true);
        maxMemSlider.setValue(2048);
        minMemSlider.setValue(1024);
        if (aiAutoCheck != null) aiAutoCheck.setSelected(true);
        if (aiProviderCombo != null) {
            aiProviderCombo.setValue(AiLogAnalyzer.PROVIDER_DEEPSEEK);
            aiBaseField.setText(AiLogAnalyzer.defaultBaseUrl(AiLogAnalyzer.PROVIDER_DEEPSEEK));
            aiModelField.setText(AiLogAnalyzer.defaultModel(AiLogAnalyzer.PROVIDER_DEEPSEEK));
        }
        alert(Alert.AlertType.INFORMATION, "已恢复默认值，记得点击「保存设置」");
    }

    private void saveAiSettings() {
        if (aiProviderCombo == null) return;
        config.set(AiLogAnalyzer.KEY_PROVIDER,
                        aiProviderCombo.getValue() == null ? AiLogAnalyzer.PROVIDER_DEEPSEEK
                                : aiProviderCombo.getValue())
                .set(AiLogAnalyzer.KEY_BASE_URL,
                        aiBaseField.getText() == null ? "" : aiBaseField.getText().trim())
                .set(AiLogAnalyzer.KEY_MODEL,
                        aiModelField.getText() == null ? "" : aiModelField.getText().trim())
                .set(AiLogAnalyzer.KEY_API_KEY,
                        aiKeyField.getText() == null ? "" : aiKeyField.getText().trim())
                .set(AiLogAnalyzer.KEY_ENABLED, aiAutoCheck != null && aiAutoCheck.isSelected())
                .save();
    }

    /** 当前实例的游戏目录（用于 AI 分析读取错误日志） */
    private java.nio.file.Path aiGameDir() {
        String cur = config.getString("current_mc_dir");
        if (cur != null && !cur.isBlank()) {
            try {
                java.nio.file.Path p = java.nio.file.Path.of(cur);
                if (java.nio.file.Files.isDirectory(p)) return p;
            } catch (Exception ignored) {
            }
        }
        return Constants.MC_DIR;
    }

    private void openPath(String path) {
        try {
            java.awt.Desktop.getDesktop().open(new java.io.File(path).getParentFile());
        } catch (Exception e) {
            Log.warn("打开路径失败: " + e.getMessage());
        }
    }

    private void alert(Alert.AlertType type, String msg) {
        Platform.runLater(() -> {
            Alert a = new Alert(type);
            a.setTitle(type == Alert.AlertType.ERROR ? "错误" : "提示");
            a.setHeaderText(null);
            a.setContentText(msg);
            a.initOwner(window.stage());
            a.showAndWait();
        });
    }
}
