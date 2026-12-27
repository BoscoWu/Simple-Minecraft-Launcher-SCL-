package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.DownloadTaskManager;
import com.simplemc.launcher.core.Modrinth;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.ui.UiIcons;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.IconLoader;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;
import javafx.stage.FileChooser;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * 资源下载详情页：点击模组 / 整合包 / 数据包 / 资源包 / 光影包后打开。
 *
 * <p>列出项目支持的全部游戏版本（不只已安装的版本），按「游戏版本系列」筛选，
 * 有快照版本时额外提供「快照版」分类；版本列表按具体 MC 版本分组，可折叠/展开。
 * 点击某个版本的「下载」后弹出系统另存为对话框，保存到用户选择的位置。</p>
 */
public final class ResourceDetailPage {

    private final MainWindow window;
    private final Config config;
    private final Modrinth.Hit hit;
    private final String category;
    private final Runnable onBack;

    private final VBox root = new VBox(10);
    private final FlowPane gameChips = new FlowPane(6, 6);
    private final FlowPane loaderChips = new FlowPane(6, 6);
    private final VBox groupsBox = new VBox(8);
    private final Label status = new Label();
    private final Button retry = new Button("重试");
    private final Label loaderTitle = new Label("加载器筛选：");
    private final Label metaLabel = new Label();
    private final Label loadersInfo = new Label();
    private final Map<String, Button> gameChipButtons = new LinkedHashMap<>();
    private final Map<String, Button> loaderChipButtons = new LinkedHashMap<>();
    private final Set<String> expandedGroups = new LinkedHashSet<>();

    private String selectedSeries = "全部";
    private String selectedLoader = "全部";
    private List<Modrinth.ProjectVersion> versions = new ArrayList<>();
    private boolean autoExpandNext = true;

    public ResourceDetailPage(MainWindow window, Config config, Modrinth.Hit hit,
                              String category, Runnable onBack) {
        this.window = window;
        this.config = config;
        this.hit = hit;
        this.category = category == null ? "" : category;
        this.onBack = onBack == null ? () -> {} : onBack;
        build();
        load();
    }

    public Node root() {
        return root;
    }

    // ---------------- 界面 ----------------

    private void build() {
        root.setPadding(new Insets(0, 0, 12, 0));

        // 顶部：返回 + 标题
        HBox top = new HBox(8);
        top.setAlignment(Pos.CENTER_LEFT);
        Button back = new Button();
        back.setGraphic(UiIcons.icon("back", 16, Theme.TEXT_MUTED));
        back.setStyle("-fx-background-color: transparent; -fx-cursor: hand; -fx-padding: 0 4 0 0;");
        back.setTooltip(new javafx.scene.control.Tooltip("返回"));
        back.setOnAction(e -> onBack.run());
        Label title = new Label("资源下载 - " + hit.title());
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        Label catChip = new Label(category);
        catChip.setStyle("-fx-background-color: " + Theme.PRIMARY + "; -fx-text-fill: white;"
                + "-fx-background-radius: 999; -fx-padding: 3 12 3 12; -fx-font-size: 12px;");
        top.getChildren().addAll(back, title, spacer(), catChip);

        // 项目信息卡
        StackPane iconBox = new StackPane();
        iconBox.setPrefSize(64, 64);
        iconBox.setMinSize(64, 64);
        iconBox.setMaxSize(64, 64);
        iconBox.setStyle("-fx-background-color: #eef3f9; -fx-background-radius: 8;");
        iconBox.getChildren().add(UiIcons.icon(categoryIcon(), 26, Theme.PRIMARY));
        if (hit.iconUrl() != null && !hit.iconUrl().isBlank()) {
            final String iconUrl = hit.iconUrl();
            CompletableFuture.runAsync(() -> {
                Image img = IconLoader.loadUrl(iconUrl, 64);
                if (img != null && img.getWidth() > 0) {
                    Platform.runLater(() -> {
                        ImageView iv = new ImageView(img);
                        iv.setFitWidth(64);
                        iv.setFitHeight(64);
                        iv.setPreserveRatio(true);
                        iv.setSmooth(true);
                        Rectangle clip = new Rectangle(64, 64);
                        clip.setArcWidth(16);
                        clip.setArcHeight(16);
                        iv.setClip(clip);
                        iconBox.getChildren().setAll(iv);
                    });
                }
            });
        }

        Label name = new Label(hit.title());
        name.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        Label desc = new Label(hit.description());
        desc.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        desc.setWrapText(true);
        desc.setMaxWidth(Double.MAX_VALUE);
        metaLabel.setText("作者 " + (hit.author() == null || hit.author().isBlank() ? "未知" : hit.author())
                + "  ·  下载 " + Modrinth.formatDownloads(hit.downloads()));
        metaLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        loadersInfo.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        loadersInfo.setWrapText(true);

        HBox actionRow = new HBox(6);
        Button copyName = smallButton("复制名称");
        copyName.setOnAction(e -> copyText(hit.title(), "已复制名称"));
        Button copyLink = smallButton("复制链接");
        copyLink.setOnAction(e -> copyText(
                "https://modrinth.com/" + projectPath() + "/" + hit.slug(), "已复制链接"));
        actionRow.getChildren().addAll(copyName, copyLink);

        VBox info = new VBox(4, name, desc, metaLabel, loadersInfo, actionRow);
        info.setMinWidth(0);
        HBox.setHgrow(info, Priority.ALWAYS);
        HBox infoCard = new HBox(12, iconBox, info);
        infoCard.setAlignment(Pos.TOP_LEFT);
        infoCard.setPadding(new Insets(14));
        infoCard.setStyle("-fx-background-color: white; -fx-background-radius: 10;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 10;");

        // 筛选卡
        Label gameTitle = smallLabel("游戏版本：");
        for (Node n : new Node[]{gameTitle, gameChips, loaderTitle, loaderChips}) {
            if (n instanceof Region r) r.setMaxWidth(Double.MAX_VALUE);
        }
        gameChips.setMaxWidth(Double.MAX_VALUE);
        loaderChips.setMaxWidth(Double.MAX_VALUE);
        VBox filterCard = new VBox(6, gameTitle, gameChips, loaderTitle, loaderChips);
        filterCard.setPadding(new Insets(10, 12, 10, 12));
        filterCard.setStyle("-fx-background-color: white; -fx-background-radius: 10;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 10;");
        loaderTitle.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        // 状态行
        status.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        status.setWrapText(true);
        retry.getStyleClass().add("btn-default");
        retry.setStyle("-fx-padding: 3 12 3 12; -fx-font-size: 12px;");
        retry.setVisible(false);
        retry.setManaged(false);
        retry.setOnAction(e -> load());
        HBox statusRow = new HBox(8, status, retry);
        statusRow.setAlignment(Pos.CENTER_LEFT);

        // 版本分组列表
        groupsBox.setPadding(new Insets(0, 4, 8, 0));
        ScrollPane scroll = new ScrollPane(groupsBox);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        VBox.setVgrow(scroll, Priority.ALWAYS);

        root.getChildren().addAll(top, infoCard, filterCard, statusRow, scroll);
    }

    private String categoryIcon() {
        return switch (category) {
            case "模组" -> "mods";
            case "整合包" -> "box";
            case "数据包" -> "folder";
            case "资源包" -> "image";
            case "光影包" -> "shaderpacks";
            default -> "box";
        };
    }

    private String projectPath() {
        return switch (category) {
            case "整合包" -> "modpack";
            case "数据包" -> "datapack";
            case "资源包" -> "resourcepack";
            case "光影包" -> "shader";
            default -> "mod";
        };
    }

    private static Label smallLabel(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        return l;
    }

    private static Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private Button smallButton(String text) {
        Button b = new Button(text);
        b.getStyleClass().add("btn-default");
        b.setStyle("-fx-padding: 3 12 3 12; -fx-font-size: 12px;");
        return b;
    }

    private void copyText(String text, String statusText) {
        ClipboardContent cc = new ClipboardContent();
        cc.putString(text);
        Clipboard.getSystemClipboard().setContent(cc);
        window.setStatus(statusText);
    }

    private static String chipStyle(boolean active) {
        if (active) {
            return "-fx-background-color: " + Theme.PRIMARY + "; -fx-text-fill: white;"
                    + "-fx-background-radius: 999; -fx-padding: 3 13 3 13;"
                    + "-fx-font-size: 12px; -fx-cursor: hand;";
        }
        return "-fx-background-color: white; -fx-text-fill: " + Theme.TEXT + ";"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 999;"
                + "-fx-background-radius: 999; -fx-padding: 3 13 3 13;"
                + "-fx-font-size: 12px; -fx-cursor: hand;";
    }

    private void styleChips(Map<String, Button> map, String selected) {
        map.forEach((key, b) -> b.setStyle(chipStyle(key.equals(selected))));
    }

    // ---------------- 加载 ----------------

    private void load() {
        status.setText("正在加载版本列表...");
        status.setVisible(true);
        status.setManaged(true);
        retry.setVisible(false);
        retry.setManaged(false);
        groupsBox.getChildren().clear();
        CompletableFuture.runAsync(() -> {
            try {
                List<Modrinth.ProjectVersion> list = Modrinth.allVersions(hit.slug());
                Platform.runLater(() -> applyVersions(list));
            } catch (Exception e) {
                Log.warn("加载项目版本失败: " + e.getMessage());
                Platform.runLater(() -> {
                    status.setText("加载版本列表失败: " + e.getMessage());
                    retry.setVisible(true);
                    retry.setManaged(true);
                });
            }
        });
    }

    private void applyVersions(List<Modrinth.ProjectVersion> list) {
        versions = list == null ? new ArrayList<>() : list;
        retry.setVisible(false);
        retry.setManaged(false);

        if (versions.isEmpty()) {
            status.setText("该项目还没有可下载的版本");
            status.setVisible(true);
            status.setManaged(true);
            gameChips.getChildren().clear();
            loaderChips.getChildren().clear();
            loaderTitle.setVisible(false);
            loaderTitle.setManaged(false);
            return;
        }
        status.setVisible(false);
        status.setManaged(false);

        // 加载器集合
        LinkedHashSet<String> loaderSet = new LinkedHashSet<>();
        for (Modrinth.ProjectVersion v : versions) {
            for (String l : v.loaders()) {
                if (!l.isBlank()) loaderSet.add(l.toLowerCase());
            }
        }
        List<String> loaders = new ArrayList<>(loaderSet);
        loaders.sort((a, b) -> loaderOrder(a) - loaderOrder(b));
        loadersInfo.setText("支持加载器："
                + (loaders.isEmpty() ? "未知" : String.join(" / ",
                loaders.stream().map(ResourceDetailPage::loaderLabel).toList()))
                + "  ·  共 " + versions.size() + " 个版本");

        // 游戏版本系列（按正常发布版本收集，快照单独一个分类）
        LinkedHashSet<String> seriesSet = new LinkedHashSet<>();
        boolean hasSnapshot = false;
        for (Modrinth.ProjectVersion v : versions) {
            String primary = primaryGameVersion(v);
            if (isSnapshotGameVersion(primary)) {
                hasSnapshot = true;
            } else if (!primary.isBlank()) {
                seriesSet.add(seriesOf(primary));
            }
        }
        List<String> series = new ArrayList<>(seriesSet);
        series.sort((a, b) -> compareGameVersions(b, a));

        gameChipButtons.clear();
        gameChips.getChildren().clear();
        selectedSeries = "全部";
        addFilterChip(gameChips, gameChipButtons, "全部", true);
        for (String s : series) addFilterChip(gameChips, gameChipButtons, s, false);
        if (hasSnapshot) addFilterChip(gameChips, gameChipButtons, "快照版", false);
        styleChips(gameChipButtons, selectedSeries);

        loaderChipButtons.clear();
        loaderChips.getChildren().clear();
        selectedLoader = "全部";
        if (loaders.isEmpty()) {
            loaderTitle.setVisible(false);
            loaderTitle.setManaged(false);
            loaderChips.setVisible(false);
            loaderChips.setManaged(false);
        } else {
            loaderTitle.setVisible(true);
            loaderTitle.setManaged(true);
            loaderChips.setVisible(true);
            loaderChips.setManaged(true);
            addLoaderChip("全部");
            for (String l : loaders) addLoaderChip(l);
            styleChips(loaderChipButtons, selectedLoader);
        }

        autoExpandNext = true;
        rebuildGroups();
    }

    private void addFilterChip(FlowPane pane, Map<String, Button> map, String key, boolean active) {
        Button b = new Button(key);
        b.setStyle(chipStyle(active));
        b.setOnAction(e -> {
            selectedSeries = key;
            styleChips(gameChipButtons, selectedSeries);
            autoExpandNext = true;
            rebuildGroups();
        });
        map.put(key, b);
        pane.getChildren().add(b);
    }

    private void addLoaderChip(String key) {
        Button b = new Button("全部".equals(key) ? "全部" : loaderLabel(key));
        b.setStyle(chipStyle(key.equals(selectedLoader)));
        b.setOnAction(e -> {
            selectedLoader = key;
            styleChips(loaderChipButtons, selectedLoader);
            autoExpandNext = true;
            rebuildGroups();
        });
        loaderChipButtons.put(key, b);
        loaderChips.getChildren().add(b);
    }

    // ---------------- 版本分组 ----------------

    private void rebuildGroups() {
        groupsBox.getChildren().clear();
        Map<String, List<Modrinth.ProjectVersion>> grouped = new LinkedHashMap<>();
        for (Modrinth.ProjectVersion v : versions) {
            if (!"全部".equals(selectedLoader)
                    && v.loaders().stream().noneMatch(l -> l.equalsIgnoreCase(selectedLoader))) {
                continue;
            }
            String primary = primaryGameVersion(v);
            boolean snap = isSnapshotGameVersion(primary);
            if ("快照版".equals(selectedSeries)) {
                if (!snap) continue;
            } else if ("全部".equals(selectedSeries)) {
                if (snap) continue;
            } else {
                if (snap || !seriesOf(primary).equals(selectedSeries)) continue;
            }
            String key = snap ? firstSnapshotGameVersion(v) : firstReleaseGameVersion(v);
            if (key.isBlank()) continue;
            grouped.computeIfAbsent(key, k -> new ArrayList<>()).add(v);
        }

        if (grouped.isEmpty()) {
            Label none = smallLabel("没有符合条件的版本");
            groupsBox.getChildren().add(none);
            return;
        }
        List<String> keys = new ArrayList<>(grouped.keySet());
        // 正式版按版本号从新到旧；快照版保持 Modrinth 返回顺序（最新在前）
        if (!"快照版".equals(selectedSeries)) keys.sort((a, b) -> compareGameVersions(b, a));
        if (autoExpandNext && keys.stream().noneMatch(expandedGroups::contains)) {
            expandedGroups.add(keys.get(0));
        }
        autoExpandNext = false;
        for (String gv : keys) {
            List<Modrinth.ProjectVersion> list = grouped.get(gv);
            list.sort((a, b) -> b.datePublished().compareTo(a.datePublished()));
            groupsBox.getChildren().add(buildGroup(gv, list));
        }
    }

    private VBox buildGroup(String gv, List<Modrinth.ProjectVersion> list) {
        boolean expanded = expandedGroups.contains(gv);
        VBox group = new VBox(0);
        group.setStyle("-fx-background-color: white; -fx-background-radius: 10;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 10;");

        HBox head = new HBox(8);
        head.setAlignment(Pos.CENTER_LEFT);
        head.setPadding(new Insets(9, 12, 9, 12));
        head.setStyle("-fx-cursor: hand;");
        Label gvLabel = new Label(gv);
        gvLabel.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        Label count = smallLabel(list.size() + " 个版本");
        Label arrow = new Label(expanded ? "▾" : "▸");
        arrow.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        head.getChildren().addAll(gvLabel, count, spacer(), arrow);
        head.setOnMouseClicked(e -> {
            if (expandedGroups.contains(gv)) expandedGroups.remove(gv);
            else expandedGroups.add(gv);
            rebuildGroups();
        });
        group.getChildren().add(head);

        if (expanded) {
            VBox body = new VBox(2);
            body.setPadding(new Insets(0, 10, 10, 10));
            for (Modrinth.ProjectVersion v : list) body.getChildren().add(buildVersionRow(gv, v));
            group.getChildren().add(body);
        }
        return group;
    }

    private HBox buildVersionRow(String gv, Modrinth.ProjectVersion v) {
        StackPane iconBox = new StackPane();
        iconBox.setPrefSize(30, 30);
        iconBox.setMinSize(30, 30);
        iconBox.setMaxSize(30, 30);
        iconBox.setStyle("-fx-background-color: " + Theme.BG + "; -fx-background-radius: 6;");
        iconBox.getChildren().add(UiIcons.icon(categoryIcon(), 15, Theme.PRIMARY));

        Label name = new Label(versionTitle(v));
        name.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT + ";");
        String fileName = v.file() == null ? "" : v.file().filename();
        Label sub = new Label(fileName + "  ·  下载 "
                + Modrinth.formatDownloads(v.downloads()) + "  ·  更新于 "
                + relativeDate(v.datePublished()));
        sub.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        sub.setWrapText(true);
        VBox info = new VBox(2, name, sub);
        info.setMinWidth(0);
        HBox.setHgrow(info, Priority.ALWAYS);

        Button download = new Button("下载");
        download.getStyleClass().add("btn-primary");
        download.setStyle("-fx-padding: 3 14 3 14; -fx-font-size: 12px;");
        download.setMinWidth(64);
        download.setOnAction(e -> chooseSaveAndDownload(v));

        HBox row = new HBox(10, iconBox, info, download);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(5, 4, 5, 4));
        return row;
    }

    private static String versionTitle(Modrinth.ProjectVersion v) {
        String name = v.name() == null ? "" : v.name().trim();
        if (!name.isBlank()) return name;
        if (v.versionNumber() != null && !v.versionNumber().isBlank()) return v.versionNumber();
        return v.file() == null ? "未知版本" : v.file().filename();
    }

    // ---------------- 另存为 + 下载 ----------------

    private void chooseSaveAndDownload(Modrinth.ProjectVersion version) {
        Modrinth.FileEntry file = version.file();
        if (file == null || file.url().isBlank()) {
            alert(Alert.AlertType.WARNING, "这个版本没有可下载的文件");
            return;
        }
        FileChooser fc = new FileChooser();
        setupSaveFileChooser(fc, category);
        Path init = initialSaveDir();
        if (init != null) fc.setInitialDirectory(init.toFile());
        fc.setInitialFileName(file.filename().isBlank() ? "download" : file.filename());
        java.io.File chosen = fc.showSaveDialog(window.stage());
        if (chosen == null) return;

        Path dest = chosen.toPath();
        String fname = dest.getFileName().toString();
        String ext = defaultExtension(category);
        if (ext != null && !fname.contains(".")) {
            dest = dest.resolveSibling(fname + ext);
        }
        try {
            Path parent = dest.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
                config.set("last_save_dir", parent.toString()).save();
            }
        } catch (Exception e) {
            Log.warn("记录保存目录失败: " + e.getMessage());
        }
        downloadToPath(version, file, dest);
    }

    /** 设置系统另存为对话框（JavaFX 在 Windows / macOS / Linux 都使用系统原生对话框） */
    private static void setupSaveFileChooser(FileChooser fc, String category) {
        fc.setTitle("选择保存位置");
        fc.getExtensionFilters().clear();
        switch (category == null ? "" : category) {
            case "模组" -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("模组文件 (*.jar)", "*.jar"));
            case "整合包" -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("整合包文件 (*.mrpack, *.zip)",
                            "*.mrpack", "*.zip"));
            case "数据包" -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("数据包文件 (*.zip)", "*.zip"));
            case "资源包" -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("资源包文件 (*.zip)", "*.zip"));
            case "光影包" -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("光影包文件 (*.zip)", "*.zip"));
            default -> fc.getExtensionFilters().add(
                    new FileChooser.ExtensionFilter("所有文件", "*.*"));
        }
    }

    private static String defaultExtension(String category) {
        return switch (category == null ? "" : category) {
            case "模组" -> ".jar";
            case "整合包" -> ".mrpack";
            case "数据包", "资源包", "光影包" -> ".zip";
            default -> null;
        };
    }

    private Path initialSaveDir() {
        String last = config.getString("last_save_dir");
        if (last != null && !last.isBlank()) {
            try {
                Path p = Path.of(last);
                if (Files.isDirectory(p)) return p;
            } catch (Exception ignored) {
            }
        }
        String cur = config.getString("current_mc_dir");
        if (cur != null && !cur.isBlank()) {
            try {
                Path p = Path.of(cur);
                if (Files.isDirectory(p)) return p;
            } catch (Exception ignored) {
            }
        }
        Path mc = Constants.MC_DIR;
        if (mc != null && Files.isDirectory(mc)) return mc;
        try {
            Path home = Path.of(System.getProperty("user.home", "."));
            if (Files.isDirectory(home)) return home;
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 下载到用户选择的位置（与资源下载页其它下载一样进入任务管理、可取消） */
    private void downloadToPath(Modrinth.ProjectVersion version, Modrinth.FileEntry file, Path dest) {
        final DownloadTaskManager.Task task =
                DownloadTaskManager.start(category + "下载: " + hit.title());
        CompletableFuture.runAsync(() -> {
            BooleanSupplier prevToken = Downloader.setCancelToken(task::isCancelled);
            try {
                Path parent = dest.toAbsolutePath().getParent();
                if (parent != null) Files.createDirectories(parent);
                DownloadTaskManager.stage(task, "下载文件: " + file.filename());
                Downloader.download(Modrinth.withMirrors(file.url()), dest,
                        (cur, total) -> DownloadTaskManager.progress(task, cur, total),
                        file.sha1());
                DownloadTaskManager.done(task);
                Log.info(category + " 已保存到 " + dest);
                Platform.runLater(() -> window.setStatus(category + " 已保存: " + dest));
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                Log.warn(category + " 下载失败: " + e.getMessage());
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setStatus("下载已取消");
                    } else {
                        alert(Alert.AlertType.ERROR, "下载失败:\n" + e.getMessage());
                    }
                });
            } finally {
                Downloader.setCancelToken(prevToken);
            }
        });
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

    // ---------------- 版本判断 / 排序 / 格式化 ----------------

    /** 快照 / 预发布 / 候选版本（专门归到「快照版」分类） */
    private static boolean isSnapshotGameVersion(String v) {
        if (v == null || v.isBlank()) return false;
        String s = v.trim().toLowerCase();
        if (s.matches("^\\d{2}w\\d{2}[a-z].*$")) return true;
        return s.contains("-pre") || s.contains("-rc") || s.contains("-snapshot");
    }

    /** 项目版本的主要游戏版本：优先第一个正式版，否则第一个快照 */
    private static String primaryGameVersion(Modrinth.ProjectVersion v) {
        String first = v.gameVersions().isEmpty() ? "" : v.gameVersions().get(0);
        return first;
    }

    private static String firstReleaseGameVersion(Modrinth.ProjectVersion v) {
        for (String g : v.gameVersions()) {
            if (!isSnapshotGameVersion(g)) return g;
        }
        return "";
    }

    private static String firstSnapshotGameVersion(Modrinth.ProjectVersion v) {
        for (String g : v.gameVersions()) {
            if (isSnapshotGameVersion(g)) return g;
        }
        return "";
    }

    /** "1.21.1" → "1.21"，"26.4.1" → "26.4" */
    private static String seriesOf(String v) {
        if (v == null) return "";
        String[] p = v.trim().split("\\.");
        if (p.length >= 2) return p[0] + "." + p[1];
        return v.trim();
    }

    private static int compareGameVersions(String a, String b) {
        int[] pa = numericParts(a);
        int[] pb = numericParts(b);
        int n = Math.min(pa.length, pb.length);
        for (int i = 0; i < n; i++) {
            if (pa[i] != pb[i]) return Integer.compare(pa[i], pb[i]);
        }
        if (pa.length != pb.length) return Integer.compare(pa.length, pb.length);
        return String.valueOf(a).compareTo(String.valueOf(b));
    }

    private static int[] numericParts(String s) {
        if (s == null) return new int[0];
        List<Integer> nums = new ArrayList<>();
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\d+").matcher(s);
        while (m.find()) {
            try {
                nums.add(Integer.parseInt(m.group()));
            } catch (Exception ignored) {
                nums.add(0);
            }
        }
        int[] out = new int[nums.size()];
        for (int i = 0; i < nums.size(); i++) out[i] = nums.get(i);
        return out;
    }

    private static String loaderLabel(String loader) {
        if (loader == null) return "";
        return switch (loader.toLowerCase()) {
            case "fabric" -> "Fabric";
            case "quilt" -> "Quilt";
            case "forge" -> "Forge";
            case "neoforge" -> "NeoForge";
            case "iris" -> "Iris";
            case "optifine" -> "OptiFine";
            case "canvas" -> "Canvas";
            case "minecraft" -> "Minecraft";
            case "datapack" -> "数据包";
            default -> Character.toUpperCase(loader.charAt(0)) + loader.substring(1);
        };
    }

    private static int loaderOrder(String loader) {
        return switch (loader == null ? "" : loader.toLowerCase()) {
            case "fabric" -> 1;
            case "quilt" -> 2;
            case "forge" -> 3;
            case "neoforge" -> 4;
            case "iris" -> 5;
            case "optifine" -> 6;
            case "canvas" -> 7;
            case "minecraft" -> 8;
            case "datapack" -> 9;
            default -> 50;
        };
    }

    private static String relativeDate(String iso) {
        if (iso == null || iso.isBlank()) return "未知";
        try {
            OffsetDateTime t = OffsetDateTime.parse(iso);
            long sec = Duration.between(t.toInstant(), Instant.now()).getSeconds();
            if (sec < 0) sec = 0;
            if (sec < 60) return "刚刚";
            long min = sec / 60;
            if (min < 60) return min + " 分钟前";
            long h = min / 60;
            if (h < 24) return h + " 小时前";
            long d = h / 24;
            if (d < 30) return d + " 天前";
            long mo = d / 30;
            if (mo < 12) return mo + " 个月前";
            return (mo / 12) + " 年前";
        } catch (Exception e) {
            return iso.length() >= 10 ? iso.substring(0, 10) : iso;
        }
    }
}
