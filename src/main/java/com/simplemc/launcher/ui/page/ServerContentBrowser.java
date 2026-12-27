package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.DownloadTaskManager;
import com.simplemc.launcher.core.Modrinth;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.ui.UiIcons;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.IconLoader;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.scene.shape.Rectangle;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * 服务器内容的 Modrinth 下载界面（下载插件或模组到服务器目录）。
 *
 * <p>从「服务器设置 → 插件 · 模组」进入，风格与下载中心里的模组页一致：
 * 搜索 + 排序 / 版本 / 加载器筛选 + 结果列表，下载到服务器的 plugins 或 mods 目录。</p>
 */
public final class ServerContentBrowser {

    private final MainWindow window;
    private final Config config;
    private final String serverId;
    private final Path serverDir;
    private final String serverType;
    private final String mcVersion;
    private final boolean pluginMode;
    private final String serverLoader;
    private final Runnable onBack;

    private final VBox root = new VBox(10);
    private final VBox list = new VBox(8);
    private final Label status = new Label("");

    private TextField search;
    private ComboBox<String> sortCombo;
    private ComboBox<String> versionCombo;
    private ComboBox<String> loaderCombo;

    public ServerContentBrowser(MainWindow window, Config config,
                                String serverId, Path serverDir,
                                String serverType, String mcVersion,
                                boolean pluginMode, String serverLoader,
                                Runnable onBack) {
        this.window = window;
        this.config = config;
        this.serverId = serverId;
        this.serverDir = serverDir;
        this.serverType = serverType == null ? "" : serverType;
        this.mcVersion = mcVersion == null ? "" : mcVersion;
        this.pluginMode = pluginMode;
        this.serverLoader = serverLoader == null ? "" : serverLoader;
        this.onBack = onBack == null ? () -> {} : onBack;
        build();
    }

    public Node root() {
        return root;
    }

    // ---------------- 加载器映射 ----------------

    /** 服务端类型 → Modrinth 加载器值 */
    public static String loaderFor(String type) {
        String t = type == null ? "" : type.toLowerCase();
        return switch (t) {
            case "fabric" -> "fabric";
            case "quilt" -> "quilt";
            case "paper", "purpur", "leaves" -> "paper";
            case "spigot" -> "spigot";
            case "folia" -> "folia";
            case "velocity" -> "velocity";
            case "bungeecord" -> "bungeecord";
            default -> "";
        };
    }

    private void build() {
        root.setPadding(new Insets(0, 0, 12, 0));

        HBox head = new HBox(8);
        head.setAlignment(Pos.CENTER_LEFT);
        Button back = new Button();
        back.setGraphic(UiIcons.icon("back", 16, Theme.TEXT_MUTED));
        back.setStyle("-fx-background-color: transparent; -fx-cursor: hand; -fx-padding: 0 4 0 0;");
        back.setTooltip(new javafx.scene.control.Tooltip("返回"));
        back.setOnAction(e -> onBack.run());

        Label title = new Label(pluginMode ? "下载插件" : "下载模组");
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        Label sub = new Label("服务器 " + serverId + "  ·  "
                + (serverType.isBlank() ? "未知类型" : serverType)
                + (mcVersion.isBlank() ? "" : " " + mcVersion)
                + (serverLoader.isBlank() ? "" : "  ·  " + serverLoader));
        sub.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        head.getChildren().addAll(back, title, sub, spacer);
        root.getChildren().add(head);

        // 搜索行
        HBox searchRow = new HBox(8);
        searchRow.setAlignment(Pos.CENTER_LEFT);
        search = new TextField();
        search.setPromptText(pluginMode ? "搜索插件..." : "搜索模组...");
        HBox.setHgrow(search, Priority.ALWAYS);
        Button searchBtn = new Button("搜索");
        searchBtn.getStyleClass().add("btn-primary");
        searchRow.getChildren().addAll(search, searchBtn);

        // 筛选栏
        sortCombo = combo(new String[]{"相关度", "下载量", "最近更新", "最新发布", "关注数"},
                "相关度", 120);
        String[] vers = mcVersion.isBlank() ? new String[]{"任意"}
                : new String[]{mcVersion, "任意"};
        versionCombo = combo(vers, mcVersion.isBlank() ? "任意" : mcVersion, 130);
        String[] loaders = loaderOptions();
        loaderCombo = combo(loaders, defaultLoader(loaders), 130);

        HBox filterRow = new HBox(6,
                filterLabel("排序"), sortCombo,
                filterLabel("版本"), versionCombo,
                filterLabel("加载器"), loaderCombo);
        filterRow.setAlignment(Pos.CENTER_LEFT);
        VBox filterBar = new VBox(6, filterRow);
        filterBar.setPadding(new Insets(8, 10, 8, 10));
        filterBar.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");

        // 结果列表
        ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        VBox.setVgrow(scroll, Priority.ALWAYS);
        list.setPadding(new Insets(2, 4, 8, 2));

        status.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        root.getChildren().addAll(searchRow, filterBar, status, scroll);

        Runnable doSearch = this::doSearch;
        searchBtn.setOnAction(e -> doSearch.run());
        search.setOnAction(e -> doSearch.run());
        sortCombo.valueProperty().addListener((o, a, b) -> doSearch.run());
        versionCombo.valueProperty().addListener((o, a, b) -> doSearch.run());
        loaderCombo.valueProperty().addListener((o, a, b) -> doSearch.run());
        Platform.runLater(doSearch);
    }

    private String[] loaderOptions() {
        if (pluginMode) {
            return new String[]{"任意", "Paper", "Spigot", "Folia", "Velocity",
                    "BungeeCord", "Bukkit", "Purpur"};
        }
        return new String[]{"任意", "Fabric", "Quilt", "Forge", "NeoForge"};
    }

    private String defaultLoader(String[] options) {
        if (serverLoader.isBlank()) return options[0];
        for (String s : options) {
            if (s.equalsIgnoreCase(serverLoader)) return s;
        }
        if ("paper".equalsIgnoreCase(serverLoader)) return "Paper";
        if ("bungeecord".equalsIgnoreCase(serverLoader)) return "BungeeCord";
        return options[0];
    }

    private ComboBox<String> combo(String[] items, String def, double width) {
        ComboBox<String> cb = new ComboBox<>();
        cb.getItems().addAll(items);
        cb.setValue(def);
        cb.setPrefWidth(width);
        cb.setMaxWidth(width);
        return cb;
    }

    private Label filterLabel(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        return l;
    }

    private String versionValue(String v) {
        return (v == null || v.startsWith("任意")) ? null : v.trim();
    }

    private String loaderValue(String v) {
        if (v == null || v.startsWith("任意")) return null;
        return switch (v) {
            case "NeoForge" -> "neoforge";
            case "BungeeCord" -> "bungeecord";
            default -> v.toLowerCase();
        };
    }

    private String sortValue(String v) {
        if (v == null) return "relevance";
        return switch (v) {
            case "下载量" -> "downloads";
            case "最近更新" -> "updated";
            case "最新发布" -> "newest";
            case "关注数" -> "follows";
            default -> "relevance";
        };
    }

    // ---------------- 搜索 ----------------

    private void doSearch() {
        final String query = search.getText() == null ? "" : search.getText().trim();
        final String ver = versionValue(versionCombo.getValue());
        final String ldr = loaderValue(loaderCombo.getValue());
        final String sort = sortValue(sortCombo.getValue());
        status.setText("正在搜索...");
        CompletableFuture.runAsync(() -> {
            try {
                List<Modrinth.Hit> hits = Modrinth.search(
                        pluginMode ? Modrinth.Category.PLUGIN : Modrinth.Category.MOD,
                        query, ver, ldr, null, sort, 30);
                Platform.runLater(() -> {
                    list.getChildren().clear();
                    if (hits.isEmpty()) {
                        Label none = new Label("没有找到结果，换个关键词试试");
                        none.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
                        list.getChildren().add(none);
                        status.setText("没有找到结果");
                        return;
                    }
                    status.setText("共找到 " + hits.size() + " 个结果");
                    for (Modrinth.Hit h : hits) list.getChildren().add(makeRow(h));
                });
            } catch (Exception e) {
                Log.warn("服务器内容搜索失败: " + e.getMessage());
                Platform.runLater(() -> {
                    Label err = new Label("搜索失败: " + e.getMessage());
                    err.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.DANGER + ";");
                    err.setWrapText(true);
                    list.getChildren().setAll(err);
                    status.setText("搜索失败");
                });
            }
        });
    }

    private HBox makeRow(Modrinth.Hit hit) {
        HBox card = new HBox(12);
        card.getStyleClass().add("mod-card");
        card.setAlignment(Pos.CENTER_LEFT);

        StackPane iconBox = new StackPane();
        iconBox.setPrefSize(48, 48);
        iconBox.setMinSize(48, 48);
        iconBox.setMaxSize(48, 48);
        iconBox.setStyle("-fx-background-color: #eef3f9; -fx-background-radius: 6;");
        iconBox.getChildren().add(UiIcons.icon(pluginMode ? "box" : "mods", 20, Theme.TEXT_MUTED));

        final String iconUrl = hit.iconUrl();
        if (iconUrl != null && !iconUrl.isBlank()) {
            CompletableFuture.runAsync(() -> {
                Image img = IconLoader.loadUrl(iconUrl, 48);
                if (img != null && img.getWidth() > 0) {
                    Platform.runLater(() -> {
                        ImageView iv = new ImageView(img);
                        iv.setFitWidth(48);
                        iv.setFitHeight(48);
                        iv.setPreserveRatio(true);
                        iv.setSmooth(true);
                        Rectangle clip = new Rectangle(48, 48);
                        clip.setArcWidth(12);
                        clip.setArcHeight(12);
                        iv.setClip(clip);
                        iconBox.getChildren().setAll(iv);
                    });
                }
            });
        }

        VBox info = new VBox(3);
        HBox.setHgrow(info, Priority.ALWAYS);
        info.setMinWidth(0);
        Label name = new Label(hit.title());
        name.getStyleClass().add("mod-title");
        Label desc = new Label(hit.description());
        desc.getStyleClass().add("mod-desc");
        desc.setWrapText(true);
        desc.setMaxWidth(Double.MAX_VALUE);
        Label meta = new Label("下载 " + Modrinth.formatDownloads(hit.downloads()));
        meta.getStyleClass().add("muted");
        info.getChildren().addAll(name, desc, meta);

        Button action = new Button("下载");
        action.getStyleClass().add("btn-primary");
        action.setStyle("-fx-padding: 5 16 5 16;");
        action.setMinWidth(76);
        action.setPrefWidth(76);
        action.setMaxWidth(76);
        action.setOnAction(e -> install(hit));

        card.getChildren().addAll(iconBox, info, action);
        return card;
    }

    // ---------------- 下载 ----------------

    private void install(Modrinth.Hit hit) {
        final String reqVer = versionValue(versionCombo.getValue());
        final String reqLdr = loaderValue(loaderCombo.getValue());
        final DownloadTaskManager.Task task = DownloadTaskManager.start(
                (pluginMode ? "插件下载: " : "模组下载: ") + hit.title());
        status.setText("正在下载: " + hit.title());

        CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    Downloader.setCancelToken(task::isCancelled);
            try {
                DownloadTaskManager.stage(task, "获取下载地址...");
                List<String> loaderCandidates = loaderCandidates(reqLdr);
                Modrinth.FileEntry file = findFile(hit.slug(), reqVer, loaderCandidates);
                if (file == null) {
                    String msg = "没有找到适用于 "
                            + (serverType.isBlank() ? "" : serverType + " ")
                            + (mcVersion.isBlank() ? "" : mcVersion + " ")
                            + (pluginMode ? "的插件" : "的模组");
                    DownloadTaskManager.fail(task, msg);
                    Platform.runLater(() -> {
                        status.setText("没有找到可用的文件");
                        alert(Alert.AlertType.WARNING, msg);
                    });
                    return;
                }

                Path targetDir = serverDir.resolve(pluginMode ? "plugins" : "mods");
                Files.createDirectories(targetDir);
                Path dest = targetDir.resolve(file.filename());

                DownloadTaskManager.stage(task, (pluginMode ? "下载插件: " : "下载模组: ")
                        + file.filename());
                Downloader.download(Modrinth.withMirrors(file.url()), dest, (cur, total) -> {
                    DownloadTaskManager.progress(task, cur, total);
                }, file.sha1());

                DownloadTaskManager.done(task);
                Log.info((pluginMode ? "插件" : "模组") + " 已下载到 " + dest);
                Platform.runLater(() -> status.setText(
                        (pluginMode ? "插件" : "模组") + "已下载: " + file.filename()
                                + " → " + targetDir));
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                Log.warn("服务器内容下载失败: " + e.getMessage());
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        status.setText("已取消下载");
                    } else {
                        status.setText("下载失败");
                        alert(Alert.AlertType.ERROR, "下载失败:\n" + e.getMessage());
                    }
                });
            } finally {
                Downloader.setCancelToken(prevToken);
            }
        });
    }

    /** 先按「所选加载器 + 游戏版本」找；找不到再依次放宽（兼容子类型加载器 / 不限制版本） */
    private Modrinth.FileEntry findFile(String slug, String ver, List<String> loaders)
            throws Exception {
        for (String l : loaders) {
            Modrinth.FileEntry f = Modrinth.fileFor(slug, ver, l);
            if (f != null) return f;
        }
        for (String l : loaders) {
            Modrinth.FileEntry f = Modrinth.fileFor(slug, null, l);
            if (f != null) return f;
        }
        return Modrinth.fileFor(slug, null, null);
    }

    /** 加载器候选（包含兼容回退） */
    private List<String> loaderCandidates(String selected) {
        LinkedHashSet<String> set = new LinkedHashSet<>();
        String base = selected == null || selected.isBlank() ? serverLoader : selected;
        if (!base.isBlank()) set.add(base.toLowerCase());
        if (pluginMode) {
            // Paper/Purpur 等也兼容 Spigot/Bukkit 插件
            set.add("paper");
            set.add("spigot");
            set.add("bukkit");
            set.add("folia");
            if ("velocity".equalsIgnoreCase(base) || "bungeecord".equalsIgnoreCase(base)) {
                set.add("velocity");
                set.add("bungeecord");
                set.add("waterfall");
            }
        } else {
            set.add("fabric");
            set.add("quilt");
            set.add("forge");
            set.add("neoforge");
        }
        List<String> out = new ArrayList<>();
        for (String s : set) {
            if (s != null && !s.isBlank()) out.add(s);
        }
        return out;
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
