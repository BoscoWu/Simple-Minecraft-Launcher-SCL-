package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.InstanceMeta;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个实例的设置页：左侧分区导航 + 右侧内容。
 *
 * <p>分区：概览 / 设置 / 存档 / 截图 / 模组 / 资源包 / 光影包 / 服务器。</p>
 *
 * <p><b>绝不自动创建目录</b>：目录不存在就显示空状态并提供「打开文件夹」
 * （点了才发现不存在时也只在界面上提示，不替用户造目录）。
 * 用户可能只是没装资源，凭空多出一堆空文件夹反而让人困惑。</p>
 */
public final class InstanceSettingsPage {

    private final MainWindow window;
    private final Config config;
    private final Path dir;
    private final String id;
    private final String baseVersion;
    private final String loaderType;
    private final Runnable onChanged;

    private final BorderPane page = new BorderPane();
    private final VBox nav = new VBox(2);
    private final BorderPane content = new BorderPane();
    private final Map<String, Button> navButtons = new LinkedHashMap<>();
    private final Map<String, String> navIconIds = new LinkedHashMap<>();
    private String current = "概览";

    public InstanceSettingsPage(MainWindow window, Config config,
                                Path dir, String id, String baseVersion,
                                String loaderType, Runnable onChanged) {
        this.window = window;
        this.config = config;
        this.dir = dir;
        this.id = id;
        this.baseVersion = baseVersion == null || baseVersion.isBlank() ? id : baseVersion;
        this.loaderType = loaderType == null ? "" : loaderType;
        this.onChanged = onChanged;
    }

    private String displayName() {
        String custom = InstanceMeta.displayName(config, dir, id);
        if (custom != null && !custom.isBlank()) return custom;
        try {
            String n = new com.simplemc.launcher.core.InstanceManager(dir).displayName(id);
            if (n != null && !n.isBlank()) return n;
        } catch (Exception ignored) {
        }
        return id;
    }

    /** 这个实例实际使用的游戏目录（只读判断，不创建） */
    private Path gameDir() {
        Path versionDir = dir.resolve("versions").resolve(id);
        Path game = versionDir.resolve("game");
        if (Files.isDirectory(game)) return game;
        return versionDir;
    }

    // ---------------- 组装 ----------------

    public BorderPane build() {
        page.setStyle("-fx-background-color: " + Theme.BG + ";");
        page.setTop(buildHeader());
        page.setLeft(buildNav());
        page.setCenter(content);
        switchTo("概览");
        return page;
    }

    private Node buildHeader() {
        HBox top = new HBox(10);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(14, 16, 10, 16));

        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        back.setOnAction(e -> window.closeOverlay());

        Label title = new Label("实例设置");
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        Label sub = new Label(displayName());
        sub.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        top.getChildren().addAll(back, title, sub);
        return top;
    }

    private Node buildNav() {
        VBox box = new VBox(4);
        box.setPadding(new Insets(0, 10, 12, 16));
        box.setPrefWidth(140);
        box.setMinWidth(140);
        box.setMaxWidth(140);

        groupTitle(box, "游戏本体");
        addNav(box, "概览", "overview");
        addNav(box, "设置", "settings");

        groupTitle(box, "游戏资源");
        addNav(box, "存档", "saves");
        addNav(box, "截图", "image");
        addNav(box, "模组", "mods");
        addNav(box, "资源包", "resourcepacks");
        addNav(box, "光影包", "shaderpacks");
        addNav(box, "服务器", "servers");

        return box;
    }

    private void groupTitle(VBox box, String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED
                + "; -fx-padding: 10 0 2 8;");
        box.getChildren().add(l);
    }

    private void addNav(VBox box, String name, String iconId) {
        Button b = new Button(name);
        b.setGraphic(com.simplemc.launcher.ui.UiIcons.icon(iconId, 15, Theme.TEXT_MUTED));
        b.setGraphicTextGap(8);
        b.setContentDisplay(javafx.scene.control.ContentDisplay.LEFT);
        b.setMaxWidth(Double.MAX_VALUE);
        b.setAlignment(Pos.CENTER_LEFT);
        b.setOnAction(e -> switchTo(name));
        box.getChildren().add(b);
        navButtons.put(name, b);
        navIconIds.put(name, iconId);
    }

    private void switchTo(String name) {
        current = name;
        navButtons.forEach((k, b) -> {
            boolean active = k.equals(name);
            b.setStyle(active ? navActive() : navNormal());
            b.setGraphic(com.simplemc.launcher.ui.UiIcons.icon(
                    navIconIds.get(k), 15, active ? Theme.PRIMARY : Theme.TEXT_MUTED));
        });
        Node body = switch (name) {
            case "设置" -> buildSettings();
            case "存档" -> buildResource("存档", "saves", "存档", true);
            case "截图" -> buildResource("截图", "screenshots", "截图", false);
            case "模组" -> buildResource("模组", "mods", "模组", false);
            case "资源包" -> buildResource("资源包", "resourcepacks", "资源包", false);
            case "光影包" -> buildResource("光影包", "shaderpacks", "光影包", false);
            case "服务器" -> buildServers();
            default -> buildOverview();
        };
        content.setCenter(body);
        // 分区切换：淡入 + 轻微上移
        com.simplemc.launcher.ui.UiAnimations.fadeSlideIn(body, 6, 160);
    }

    private String navNormal() {
        return "-fx-background-color: transparent; -fx-text-fill: " + Theme.TEXT + ";"
                + "-fx-font-size: 12.5px; -fx-padding: 7 10 7 10;"
                + "-fx-background-radius: 6; -fx-cursor: hand;";
    }

    private String navActive() {
        return "-fx-background-color: #e3eefb; -fx-text-fill: " + Theme.PRIMARY + ";"
                + "-fx-font-size: 12.5px; -fx-font-weight: bold;"
                + "-fx-padding: 7 10 7 10; -fx-background-radius: 6; -fx-cursor: hand;";
    }

    // ---------------- 各页 ----------------

    private Node buildOverview() {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 16, 16, 16));

        // 标题卡
        VBox head = new VBox(6);
        Label name = new Label(displayName());
        name.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        HBox chips = new HBox(8);
        chips.getChildren().add(chip("Minecraft " + baseVersion, Theme.PRIMARY, "#e8f1fb"));
        if (!loaderType.isBlank()) {
            chips.getChildren().add(chip(loaderType, "#2e7d32", "#e8f5e9"));
        }
        Label path = new Label(dir.toString());
        path.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        path.setWrapText(true);
        head.getChildren().addAll(name, chips, path);

        // 快捷入口
        VBox quick = new VBox(8);
        quick.getChildren().add(sectionTitle("快捷入口"));
        HBox r1 = new HBox(8);
        r1.getChildren().addAll(
                folderBtn("实例文件夹", gameDir()),
                folderBtn("存档文件夹", gameDir().resolve("saves")),
                folderBtn("模组文件夹", gameDir().resolve("mods")));
        HBox r2 = new HBox(8);
        r2.getChildren().addAll(
                folderBtn("资源包", gameDir().resolve("resourcepacks")),
                folderBtn("光影包", gameDir().resolve("shaderpacks")),
                folderBtn("配置文件", gameDir().resolve("config")));
        Label hint = new Label("当前游戏目录：" + gameDir());
        hint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        hint.setWrapText(true);
        quick.getChildren().addAll(r1, r2, hint);

        // 个性化
        VBox personal = new VBox(10);
        personal.getChildren().add(sectionTitle("个性化"));

        HBox nameRow = new HBox(8);
        nameRow.setAlignment(Pos.CENTER_LEFT);
        Label nameLbl = new Label("显示名:");
        nameLbl.setMinWidth(60);
        TextField nameField = new TextField(displayName());
        nameField.setPrefWidth(240);
        Button rename = new Button("保存名称");
        rename.getStyleClass().add("btn-primary");
        rename.setOnAction(e -> {
            InstanceMeta.setDisplayName(config, dir, id, nameField.getText());
            Log.info("已重命名实例: " + id);
            if (onChanged != null) onChanged.run();
            window.closeOverlay();
        });
        nameRow.getChildren().addAll(nameLbl, nameField, rename);

        Label favState = new Label();
        Button favBtn = new Button();
        favBtn.getStyleClass().add("btn-default");
        Runnable refreshFav = () -> {
            boolean fav = InstanceMeta.isFavorite(config, dir, id);
            favBtn.setText(fav ? "★  已收藏" : "☆  加入收藏");
            favState.setText(fav ? "已加入收藏夹" : "");
            favState.setStyle("-fx-font-size: 11.5px; -fx-text-fill: "
                    + Theme.TEXT_MUTED + ";");
        };
        refreshFav.run();
        favBtn.setOnAction(e -> {
            InstanceMeta.toggleFavorite(config, dir, id);
            refreshFav.run();
            if (onChanged != null) onChanged.run();
        });
        HBox favRow = new HBox(8, favBtn, favState);
        favRow.setAlignment(Pos.CENTER_LEFT);
        personal.getChildren().addAll(nameRow, favRow);

        // 删除
        VBox danger = new VBox(8);
        danger.getChildren().add(sectionTitle("删除"));
        Label warn = new Label("删除会永久移除这个实例的文件，不可恢复。");
        warn.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #b26a00;");
        Button del = new Button("🗑  删除实例");
        del.setStyle("-fx-background-color: #fdecea; -fx-text-fill: #c0392b;"
                + "-fx-border-color: #f5c6c2; -fx-border-radius: 6;"
                + "-fx-background-radius: 6; -fx-padding: 8 14 8 14; -fx-cursor: hand;");
        del.setOnAction(e -> confirmDelete());
        danger.getChildren().addAll(warn, del);

        body.getChildren().addAll(card(head), card(quick), card(personal), card(danger));
        return scroll(body);
    }

    /** 设置页：实例级覆盖（默认跟随全局） */
    private Node buildSettings() {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 16, 16, 16));

        Map<String, String> opts = InstanceMeta.options(config, dir, id);

        // 启动选项
        VBox launch = new VBox(10);
        launch.getChildren().add(sectionTitle("启动选项"));

        // 内存
        ComboBox<String> memMode = new ComboBox<>();
        memMode.getItems().addAll("跟随全局", "自定义");
        memMode.setValue(opts.containsKey("max_mem") ? "自定义" : "跟随全局");
        memMode.setPrefWidth(160);

        TextField maxField = new TextField(opts.getOrDefault("max_mem",
                config.getString("max_mem")));
        maxField.setPrefWidth(90);
        TextField minField = new TextField(opts.getOrDefault("min_mem",
                config.getString("min_mem")));
        minField.setPrefWidth(90);
        HBox memRow = new HBox(8);
        memRow.setAlignment(Pos.CENTER_LEFT);
        memRow.getChildren().addAll(new Label("内存:"), memMode,
                new Label("最大"), maxField, new Label("MB"),
                new Label("初始"), minField, new Label("MB"));
        Runnable syncMem = () -> {
            boolean custom = "自定义".equals(memMode.getValue());
            maxField.setDisable(!custom);
            minField.setDisable(!custom);
        };
        memMode.valueProperty().addListener((o, a, b) -> syncMem.run());
        syncMem.run();

        // Java
        ComboBox<String> javaMode = new ComboBox<>();
        javaMode.getItems().addAll("跟随全局", "自定义");
        javaMode.setValue(opts.containsKey("java") ? "自定义" : "跟随全局");
        javaMode.setPrefWidth(160);
        TextField javaField = new TextField(opts.getOrDefault("java", ""));
        javaField.setPromptText("java.exe 的完整路径");
        javaField.setPrefWidth(280);
        HBox javaRow = new HBox(8);
        javaRow.setAlignment(Pos.CENTER_LEFT);
        javaRow.getChildren().addAll(new Label("游戏 Java:"), javaMode, javaField);
        Runnable syncJava = () -> javaField.setDisable(!"自定义".equals(javaMode.getValue()));
        javaMode.valueProperty().addListener((o, a, b) -> syncJava.run());
        syncJava.run();

        // 窗口标题
        TextField titleField = new TextField(opts.getOrDefault("window_title", ""));
        titleField.setPromptText("留空则跟随全局设置");
        titleField.setPrefWidth(320);
        HBox titleRow = new HBox(8);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        titleRow.getChildren().addAll(new Label("窗口标题:"), titleField);

        // 版本隔离
        CheckBox iso = new CheckBox("为这个实例启用版本隔离");
        iso.setSelected(!"false".equalsIgnoreCase(
                opts.getOrDefault("isolate", config.getString("isolate_versions"))));
        Label isoHint = new Label("关闭后直接用 .minecraft 根目录，模组/存档与他人共用。");
        isoHint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        Button save = new Button("保存实例设置");
        save.getStyleClass().add("btn-primary");
        save.setOnAction(e -> {
            // 内存
            if ("自定义".equals(memMode.getValue())) {
                int mx = parseInt(maxField.getText(), 2048);
                int mn = parseInt(minField.getText(), 1024);
                mx = Math.max(512, Math.min(65536, mx));
                mn = Math.max(256, Math.min(65536, mn));
                if (mx < mn) mx = mn;
                InstanceMeta.setOption(config, dir, id, "max_mem", String.valueOf(mx));
                InstanceMeta.setOption(config, dir, id, "min_mem", String.valueOf(mn));
            } else {
                InstanceMeta.setOption(config, dir, id, "max_mem", null);
                InstanceMeta.setOption(config, dir, id, "min_mem", null);
            }
            // Java
            if ("自定义".equals(javaMode.getValue()) && !javaField.getText().isBlank()) {
                InstanceMeta.setOption(config, dir, id, "java", javaField.getText().trim());
            } else {
                InstanceMeta.setOption(config, dir, id, "java", null);
            }
            // 标题
            InstanceMeta.setOption(config, dir, id, "window_title",
                    titleField.getText().isBlank() ? null : titleField.getText().trim());
            // 隔离
            InstanceMeta.setOption(config, dir, id, "isolate",
                    String.valueOf(iso.isSelected()));

            Log.info("实例设置已保存: " + id);
            alert(Alert.AlertType.INFORMATION, "已保存。下次启动这个实例时生效。");
        });

        launch.getChildren().addAll(memRow, javaRow, titleRow, iso, isoHint, save);

        body.getChildren().add(card(launch));
        return scroll(body);
    }

    /** 资源类页面：列文件；目录不存在时给空状态，且不创建目录 */
    private Node buildResource(String title, String subDir, String unit, boolean isSaves) {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 16, 16, 16));

        Path target = gameDir().resolve(subDir);
        boolean exists = Files.isDirectory(target);

        if (!exists) {
            // 关键：不创建目录，只提示
            VBox empty = new VBox(10);
            empty.setAlignment(Pos.CENTER);
            empty.setPadding(new Insets(30));
            Label t = new Label("还没有" + unit);
            t.setStyle("-fx-font-size: 15px; -fx-text-fill: " + Theme.PRIMARY + ";");
            Label d = new Label("这个实例里没有 " + subDir + " 目录。\n"
                    + "安装" + unit + "后会自动出现，本次不会替你新建空目录。");
            d.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            d.setWrapText(true);
            Button open = new Button("打开游戏目录");
            open.getStyleClass().add("btn-default");
            open.setOnAction(e -> openFolder(gameDir()));
            empty.getChildren().addAll(t, d, open);
            body.getChildren().add(card(empty));
            return scroll(body);
        }

        List<Path> items = new ArrayList<>();
        try (var s = Files.list(target)) {
            s.sorted(Comparator.comparing(p -> p.getFileName().toString().toLowerCase()))
                    .forEach(items::add);
        } catch (Exception e) {
            Log.warn("读取 " + subDir + " 失败: " + e.getMessage());
        }

        VBox list = new VBox(6);
        if (items.isEmpty()) {
            Label none = new Label("目录是空的：" + target);
            none.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            none.setWrapText(true);
            list.getChildren().add(none);
        } else {
            for (Path p : items) {
                list.getChildren().add(fileRow(p, subDir));
            }
        }

        HBox head = new HBox(10);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getChildren().addAll(
                sectionTitle(title + "（" + items.size() + "）"),
                spacer(),
                folderBtn("打开文件夹", target));

        body.getChildren().addAll(head, card(list));
        return scroll(body);
    }

    private Node fileRow(Path p, String kind) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(6, 8, 6, 8));
        row.setStyle("-fx-background-color: white; -fx-background-radius: 6;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 6;");

        Node icon = resourceIcon(p, kind);

        VBox texts = new VBox(1);
        Label name = new Label(p.getFileName().toString());
        name.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT + ";");
        Label meta = new Label(Files.isDirectory(p) ? "文件夹" : size(p));
        meta.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        texts.getChildren().addAll(name, meta);
        HBox.setHgrow(texts, Priority.ALWAYS);
        texts.setMaxWidth(Double.MAX_VALUE);

        Button open = new Button("打开");
        open.setStyle("-fx-background-color: transparent; -fx-text-fill: "
                + Theme.PRIMARY + "; -fx-cursor: hand; -fx-font-size: 11.5px;");
        open.setOnAction(e -> openFolder(p));

        row.getChildren().addAll(icon, texts, open);
        return row;
    }

    // ---------------- 图标 ----------------

    /** 列表项默认图标（矢量，不用 emoji，macOS 上也能正常显示） */
    private static String defaultIcon(String kind) {
        return switch (kind == null ? "" : kind) {
            case "saves" -> "saves";
            case "screenshots" -> "image";
            case "mods" -> "mods";
            case "resourcepacks" -> "resourcepacks";
            case "shaderpacks" -> "shaderpacks";
            default -> "box";
        };
    }

    private Node resourceIcon(Path p, String kind) {
        javafx.scene.layout.StackPane holder = new javafx.scene.layout.StackPane();
        holder.setMinSize(40, 40);
        holder.setPrefSize(40, 40);
        holder.setMaxSize(40, 40);
        holder.getChildren().add(com.simplemc.launcher.ui.UiIcons.icon(
                defaultIcon(kind), 22, Theme.TEXT_MUTED));

        // 异步加载：本地图标优先，没有就从 Modrinth 找对应项目图标
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            javafx.scene.image.Image img = null;
            try {
                img = localIcon(p, kind);
            } catch (Exception e) {
                Log.warn("读取图标失败 " + p.getFileName() + ": " + e.getMessage());
            }
            if (img == null) {
                try {
                    img = modrinthIcon(p, kind);
                } catch (Exception e) {
                    Log.warn("Modrinth 图标失败 " + p.getFileName() + ": " + e.getMessage());
                }
            }
            if (img != null && img.getWidth() > 0) {
                final javafx.scene.image.Image ready = img;
                javafx.application.Platform.runLater(() -> {
                    javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(ready);
                    iv.setFitWidth(36);
                    iv.setFitHeight(36);
                    iv.setPreserveRatio(true);
                    iv.setSmooth(true);
                    holder.getChildren().setAll(iv);
                });
            }
        });
        return holder;
    }

    /** 本地图标（存档 icon.png / 截图本身 / 模组 jar 内图标 / pack.png） */
    private static javafx.scene.image.Image localIcon(Path p, String kind) {
        return switch (kind == null ? "" : kind) {
            case "saves" -> Files.isDirectory(p) ? imageOf(p.resolve("icon.png")) : null;
            case "screenshots" -> Files.isRegularFile(p) ? imageOf(p) : null;
            case "resourcepacks" -> packIcon(p);
            case "shaderpacks" -> shaderIcon(p);
            case "mods" -> modIcon(p);
            default -> null;
        };
    }

    // ---------------- Modrinth 图标兜底 ----------------

    private static final Map<String, String> MODRINTH_ICON_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static String normName(String s) {
        if (s == null) return "";
        return s.toLowerCase().replaceAll("[^a-z0-9]", "");
    }

    /**
     * 从 Modrinth 找图标。
     *
     * <p>用文件名（或模组元数据里的展示名）去搜对应分类，按标题/别名的
     * 相似度挑最像的，拿 icon_url 下载。找不到就返回 null（界面保留 emoji）。</p>
     */
    private static javafx.scene.image.Image modrinthIcon(Path p, String kind) {
        com.simplemc.launcher.core.Modrinth.Category cat;
        switch (kind == null ? "" : kind) {
            case "mods" -> cat = com.simplemc.launcher.core.Modrinth.Category.MOD;
            case "resourcepacks" -> cat = com.simplemc.launcher.core.Modrinth.Category.RESOURCEPACK;
            case "shaderpacks" -> cat = com.simplemc.launcher.core.Modrinth.Category.SHADER;
            default -> {
                return null;
            }
        }
        String query = searchName(p, kind);
        if (query == null || query.isBlank()) return null;
        String cacheKey = cat + ":" + query.toLowerCase();

        if (!MODRINTH_ICON_CACHE.containsKey(cacheKey)) {
            String found = null;
            try {
                String nq = normName(query);
                int best = 0;
                // 先用完整名字搜，不够像再缩短关键词试一次
                for (String q : queryVariants(query)) {
                    var hits = com.simplemc.launcher.core.Modrinth.search(cat, q, null, null, 8);
                    for (var h : hits) {
                        if (h.iconUrl() == null || h.iconUrl().isBlank()) continue;
                        int score = iconScore(nq, q, h.title(), h.slug());
                        if (score > best) {
                            best = score;
                            found = h.iconUrl();
                        }
                    }
                    if (best >= 40) break;
                }
            } catch (Exception e) {
                Log.warn("Modrinth 搜索失败(" + query + "): " + e.getMessage());
            }
            // ConcurrentHashMap 不允许 null 值；空串代表「找不到」（负缓存）
            MODRINTH_ICON_CACHE.put(cacheKey, found == null ? "" : found);
        }
        String url = MODRINTH_ICON_CACHE.get(cacheKey);
        return url == null || url.isEmpty() ? null
                : com.simplemc.launcher.util.IconLoader.loadUrl(url, 96);
    }

    /** 给 Modrinth 搜索用的名字：优先模组元数据里的展示名，否则文件名去掉版本 */
    private static String searchName(Path p, String kind) {
        String name = p.getFileName().toString();
        if ("mods".equals(kind) && Files.isRegularFile(p)) {
            String display = modDisplayName(p);
            if (display != null && !display.isBlank()) return display;
        }
        name = name.replaceAll("(?i)\\.(jar|zip|mcpack|mrpack)$", "");
        name = name.replaceAll("\\s*\\([^)]*\\)\\s*$", "");
        // 版本后缀：-1.2.3 / _v4.7 / -r5.5 / -mc1.21.1 / -8.7b / _v4.7+mc1.21 ...
        name = name.replaceAll("(?i)[-_ .]+(?:v|r|mc)?\\d+(?:\\.\\d+)*.*$", "");
        // 驼峰拆词（ComplementaryShaders → Complementary Shaders），Modrinth 搜索需要词间有空格
        name = name.replaceAll("([a-z0-9])([A-Z])", "$1 $2");
        name = name.replaceAll("([A-Z]+)([A-Z][a-z])", "$1 $2");
        return name.trim().replaceAll("\\s+", " ");
    }

    /** 搜索词变体：完整名字不行时，用前两个词再搜一次 */
    private static String[] queryVariants(String query) {
        String trimmed = query.trim();
        String[] parts = trimmed.split("\\s+");
        if (parts.length > 2) {
            return new String[]{trimmed, parts[0] + " " + parts[1]};
        }
        return new String[]{trimmed};
    }

    /** 图标匹配打分（标题 / slug / 词重合） */
    private static int iconScore(String nq, String query, String title, String slug) {
        if (nq == null || nq.isEmpty()) return 0;
        String nt = normName(title);
        String ns = normName(slug);
        if (nt.equals(nq) || ns.equals(nq)) return 100;
        if (nt.contains(nq) || nq.contains(nt) || ns.contains(nq) || nq.contains(ns)) return 60;
        if (nt.startsWith(nq) || nq.startsWith(nt) || ns.startsWith(nq) || nq.startsWith(ns)) return 40;
        // 按词重合兜底（"Sildurs Vibrant Shaders" → "Sildur's Vibrant Shaders"）
        String[] words = (query == null ? "" : query.toLowerCase()).split("[^a-z0-9]+");
        int hit = 0;
        for (String w : words) {
            if (w.length() >= 3 && (nt.contains(w) || ns.contains(w))) hit++;
        }
        return hit > 0 ? 10 + hit * 8 : 0;
    }

    /** 读模组 jar 里的展示名（fabric / quilt / forge / neoforge） */
    private static String modDisplayName(Path jar) {
        byte[] fabric = zipEntry(jar, "fabric.mod.json");
        if (fabric != null) {
            String s = new String(fabric, java.nio.charset.StandardCharsets.UTF_8);
            String n = jsonText(s, "name");
            if (n != null && !n.isBlank()) return n;
            n = jsonText(s, "id");
            if (n != null && !n.isBlank()) return n;
        }
        byte[] toml = zipEntry(jar, "META-INF/mods.toml");
        if (toml == null) toml = zipEntry(jar, "META-INF/neoforge.mods.toml");
        if (toml != null) {
            String s = new String(toml, java.nio.charset.StandardCharsets.UTF_8);
            var m = java.util.regex.Pattern
                    .compile("(?m)^\\s*(?:displayName|modId)\\s*=\\s*[\"']([^\"']+)[\"']")
                    .matcher(s);
            if (m.find()) return m.group(1).trim();
        }
        return null;
    }

    private static String jsonText(String json, String field) {
        try {
            var node = com.simplemc.launcher.util.Http.MAPPER.readTree(json);
            var v = node.path(field);
            return v.isTextual() ? v.asText() : null;
        } catch (Exception ignored) {
            return null;
        }
    }

    /** 从文件同步加载一张小图（失败返回 null） */
    private static javafx.scene.image.Image imageOf(Path f) {
        return com.simplemc.launcher.util.IconLoader.loadFile(f, 72);
    }

    private static javafx.scene.image.Image imageOfBytes(byte[] data) {
        return com.simplemc.launcher.util.IconLoader.decode(
                "bytes:" + data.length + ":" + java.util.Arrays.hashCode(data), data, 96);
    }

    /** 资源包图标：文件夹找 pack.png，压缩包读 pack.png */
    private static javafx.scene.image.Image packIcon(Path p) {
        if (Files.isDirectory(p)) {
            javafx.scene.image.Image img = imageOf(p.resolve("pack.png"));
            if (img != null) return img;
            return null;
        }
        byte[] bytes = zipEntry(p, "pack.png");
        return bytes == null ? null : imageOfBytes(bytes);
    }

    /** 光影包图标：pack.png / icon / 根目录图片 / 压缩包里的预览图 */
    private static javafx.scene.image.Image shaderIcon(Path p) {
        if (Files.isDirectory(p)) {
            for (String n : new String[]{"pack.png", "icon.png", "preview.png", "logo.png"}) {
                javafx.scene.image.Image img = imageOf(p.resolve(n));
                if (img != null) return img;
            }
            try (var s = Files.list(p)) {
                for (Path q : s.toList()) {
                    if (Files.isRegularFile(q) && q.getFileName().toString().toLowerCase()
                            .matches(".*\\.(png|jpg|jpeg)$")) {
                        javafx.scene.image.Image img = imageOf(q);
                        if (img != null) return img;
                    }
                }
            } catch (Exception ignored) {
            }
            return null;
        }
        byte[] bytes = zipEntry(p, "pack.png");
        if (bytes == null) bytes = zipEntry(p, "icon.png");
        if (bytes == null) {
            // 根目录下的图片（不能随便拿 shaders/ 里的贴图）
            bytes = firstZipMatching(p, n -> {
                String l = n.toLowerCase();
                return l.indexOf('/') < 0 && l.matches(".*\\.(png|jpg|jpeg)$");
            });
        }
        if (bytes == null) {
            bytes = firstZipMatching(p, n -> {
                String l = n.toLowerCase();
                return l.matches(".*(?:^|/)(?:icon|logo|preview|cover)\\.(png|jpg|jpeg)$");
            });
        }
        return bytes == null ? null : imageOfBytes(bytes);
    }

    /** 模组图标：fabric.mod.json / quilt.mod.json / mods.toml 里声明的图标 */
    private static javafx.scene.image.Image modIcon(Path p) {
        if (Files.isDirectory(p)) {
            javafx.scene.image.Image img = imageOf(p.resolve("icon.png"));
            return img != null ? img : imageOf(p.resolve("pack.png"));
        }
        byte[] bytes = null;

        // Fabric
        byte[] fabric = zipEntry(p, "fabric.mod.json");
        if (fabric != null) {
            String entry = iconFromJson(new String(fabric, java.nio.charset.StandardCharsets.UTF_8));
            if (entry != null) bytes = zipEntry(p, entry);
        }
        // Quilt
        if (bytes == null) {
            byte[] quilt = zipEntry(p, "quilt.mod.json");
            if (quilt != null) {
                String entry = iconFromJson(new String(quilt, java.nio.charset.StandardCharsets.UTF_8));
                if (entry != null) bytes = zipEntry(p, entry);
            }
        }
        // Forge / NeoForge：META-INF/mods.toml 的 logoFile
        if (bytes == null) {
            byte[] toml = zipEntry(p, "META-INF/mods.toml");
            if (toml == null) toml = zipEntry(p, "META-INF/neoforge.mods.toml");
            if (toml != null) {
                String text = new String(toml, java.nio.charset.StandardCharsets.UTF_8);
                var m = java.util.regex.Pattern
                        .compile("(?m)^\\s*logoFile\\s*=\\s*[\"']([^\"']+)[\"']")
                        .matcher(text);
                if (m.find()) bytes = zipEntry(p, m.group(1).trim());
            }
        }
        // 兜底：第一张名字带 icon 的图
        if (bytes == null) bytes = firstZipIcon(p);
        return bytes == null ? null : imageOfBytes(bytes);
    }

    /** 从 JSON 里找图标路径：icon 可能是字符串，也可能是 {"128": "icon.png"} */
    private static String iconFromJson(String json) {
        try {
            var node = com.simplemc.launcher.util.Http.MAPPER.readTree(json);
            var icon = node.path("icon");
            if (icon.isTextual()) return icon.asText();
            if (icon.isObject()) {
                var it = icon.fields();
                while (it.hasNext()) {
                    var e = it.next();
                    if (e.getValue().isTextual()) return e.getValue().asText();
                }
            }
            var meta = node.path("metadata");
            if (meta.isObject()) {
                var icon2 = meta.path("icon");
                if (icon2.isTextual()) return icon2.asText();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private static byte[] zipEntry(Path zip, String entry) {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip.toFile())) {
            java.util.zip.ZipEntry e = zf.getEntry(entry);
            if (e == null || e.isDirectory() || e.getSize() > 4_000_000) return null;
            try (var in = zf.getInputStream(e)) {
                return in.readAllBytes();
            }
        } catch (Exception ex) {
            return null;
        }
    }

    private static byte[] firstZipPng(Path zip) {
        return firstZipMatching(zip, n -> n.toLowerCase().endsWith(".png"));
    }

    private static byte[] firstZipIcon(Path zip) {
        return firstZipMatching(zip, n -> {
            String l = n.toLowerCase();
            return l.endsWith(".png") && (l.contains("icon") || l.contains("logo"));
        });
    }

    private static byte[] firstZipMatching(Path zip, java.util.function.Predicate<String> match) {
        try (java.util.zip.ZipFile zf = new java.util.zip.ZipFile(zip.toFile())) {
            var it = zf.entries();
            while (it.hasMoreElements()) {
                java.util.zip.ZipEntry e = it.nextElement();
                if (e.isDirectory() || e.getSize() > 4_000_000) continue;
                if (!match.test(e.getName())) continue;
                try (var in = zf.getInputStream(e)) {
                    return in.readAllBytes();
                }
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    /** 服务器页：用 Hephaistos 读 servers.dat（NBT）并列出服务器 */
    private Node buildServers() {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 16, 16, 16));

        Path dat = gameDir().resolve("servers.dat");
        VBox box = new VBox(10);
        box.getChildren().add(sectionTitle("服务器列表"));

        if (!Files.isRegularFile(dat)) {
            Label none = new Label("这个实例还没有 servers.dat。\n"
                    + "在游戏内「多人游戏 → 添加服务器」保存一次后，这里就能看到了。");
            none.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            none.setWrapText(true);
            Button open = new Button("打开游戏目录");
            open.getStyleClass().add("btn-default");
            open.setOnAction(e -> openFolder(gameDir()));
            box.getChildren().addAll(none, open);
            body.getChildren().add(card(box));
            return scroll(body);
        }

        List<ServerEntry> list;
        try {
            list = readServersDat(dat);
        } catch (Exception e) {
            Log.warn("读取 servers.dat 失败: " + e.getMessage());
            Label err = new Label("读取 servers.dat 失败: " + e.getMessage());
            err.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.DANGER + ";");
            err.setWrapText(true);
            box.getChildren().addAll(err, folderBtn("打开所在文件夹", gameDir()));
            body.getChildren().add(card(box));
            return scroll(body);
        }

        if (list.isEmpty()) {
            Label none = new Label("servers.dat 里没有服务器");
            none.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            box.getChildren().addAll(none, folderBtn("打开所在文件夹", gameDir()));
        } else {
            VBox rows = new VBox(6);
            for (ServerEntry s : list) rows.getChildren().add(serverRow(s));
            box.getChildren().addAll(rows, folderBtn("打开所在文件夹", gameDir()));
        }

        body.getChildren().add(card(box));
        return scroll(body);
    }

    /** servers.dat 里的一条服务器 */
    public static final class ServerEntry {
        public String name = "";
        public String ip = "";
        /** data:image/png;base64,...（可能为空） */
        public String icon = "";
        public boolean acceptTextures;
    }

    /** 用 Hephaistos 读服务器列表（servers.dat 是未压缩的 NBT） */
    public static List<ServerEntry> readServersDat(Path dat) throws Exception {
        List<ServerEntry> out = new ArrayList<>();
        try (org.jglrxavpok.hephaistos.nbt.NBTReader reader =
                     new org.jglrxavpok.hephaistos.nbt.NBTReader(dat)) {
            org.jglrxavpok.hephaistos.nbt.NBT root = reader.read();
            if (!(root instanceof org.jglrxavpok.hephaistos.nbt.NBTCompound c)) return out;
            org.jglrxavpok.hephaistos.nbt.NBTList<org.jglrxavpok.hephaistos.nbt.NBTCompound> servers = c.getList("servers");
            if (servers == null) return out;
            for (org.jglrxavpok.hephaistos.nbt.NBTCompound s : servers) {
                ServerEntry e = new ServerEntry();
                e.name = s.getString("name") == null ? "" : s.getString("name");
                e.ip = s.getString("ip") == null ? "" : s.getString("ip");
                e.icon = s.getString("icon") == null ? "" : s.getString("icon");
                try {
                    Object at = s.get("acceptTextures");
                    if (at instanceof org.jglrxavpok.hephaistos.nbt.NBTByte b) {
                        e.acceptTextures = b.getValue() != 0;
                    }
                } catch (Exception ignored) {
                }
                out.add(e);
            }
        }
        return out;
    }

    private Node serverRow(ServerEntry s) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(6, 8, 6, 8));
        row.setStyle("-fx-background-color: white; -fx-background-radius: 6;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 6;");

        javafx.scene.layout.StackPane iconBox = new javafx.scene.layout.StackPane();
        iconBox.setMinSize(36, 36);
        iconBox.setPrefSize(36, 36);
        iconBox.setMaxSize(36, 36);
        // 先用矢量地球占位（emoji 在 macOS 上可能渲染不出来）
        iconBox.getChildren().add(com.simplemc.launcher.ui.UiIcons.icon(
                "globe", 20, Theme.TEXT_MUTED));
        try {
            String raw = s.icon == null ? "" : s.icon.trim();
            if (raw.startsWith("http://") || raw.startsWith("https://")) {
                // 少数格式把图标存成 URL：异步加载
                final String url = raw;
                java.util.concurrent.CompletableFuture.runAsync(() -> {
                    javafx.scene.image.Image img =
                            com.simplemc.launcher.util.IconLoader.loadUrl(url, 96);
                    if (img != null && img.getWidth() > 0) {
                        javafx.application.Platform.runLater(() -> {
                            javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(img);
                            iv.setFitWidth(32);
                            iv.setFitHeight(32);
                            iv.setPreserveRatio(true);
                            iv.setSmooth(true);
                            iconBox.getChildren().setAll(iv);
                        });
                    }
                });
            } else {
                // servers.dat 里的 icon 通常是裸 base64（PNG 数据），
                // 也兼容带 data:image/png;base64, 前缀的写法
                String b64 = raw;
                int comma = b64.indexOf(',');
                if (comma >= 0) b64 = b64.substring(comma + 1);
                b64 = b64.replaceAll("\\s", "");
                if (!b64.isEmpty()) {
                    byte[] png;
                    try {
                        png = java.util.Base64.getDecoder().decode(b64);
                    } catch (IllegalArgumentException ex) {
                        png = java.util.Base64.getUrlDecoder().decode(b64);
                    }
                    javafx.scene.image.Image iconImg =
                            com.simplemc.launcher.util.IconLoader.decode(
                                    "server:" + s.ip + ":"
                                            + Integer.toHexString(java.util.Arrays.hashCode(png)),
                                    png, 72);
                    if (iconImg != null && iconImg.getWidth() > 0) {
                        javafx.scene.image.ImageView iv = new javafx.scene.image.ImageView(iconImg);
                        iv.setFitWidth(32);
                        iv.setFitHeight(32);
                        iv.setPreserveRatio(true);
                        iv.setSmooth(true);
                        iconBox.getChildren().setAll(iv);
                    }
                }
            }
        } catch (Exception e) {
            Log.warn("服务器图标解析失败 " + s.name + ": " + e.getMessage());
        }

        VBox texts = new VBox(1);
        Label name = new Label(s.name.isBlank() ? "（未命名）" : s.name);
        name.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        Label ip = new Label(s.ip);
        ip.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        texts.getChildren().addAll(name, ip);
        HBox.setHgrow(texts, Priority.ALWAYS);
        texts.setMaxWidth(Double.MAX_VALUE);

        Button copy = new Button("复制地址");
        copy.setStyle("-fx-background-color: transparent; -fx-text-fill: "
                + Theme.PRIMARY + "; -fx-cursor: hand; -fx-font-size: 11.5px;");
        copy.setOnAction(e -> {
            var cc = new javafx.scene.input.ClipboardContent();
            cc.putString(s.ip);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(cc);
            window.setStatus("已复制服务器地址: " + s.ip);
        });

        row.getChildren().addAll(iconBox, texts, copy);
        return row;
    }

    // ---------------- 小组件 ----------------

    private Button folderBtn(String text, Path target) {
        Button b = new Button(text);
        b.setStyle("-fx-background-color: white; -fx-border-color: " + Theme.BORDER_LIGHT
                + "; -fx-border-radius: 6; -fx-background-radius: 6;"
                + "-fx-padding: 8 12 8 12; -fx-font-size: 12.5px; -fx-cursor: hand;");
        b.setOnAction(e -> openFolder(target));
        return b;
    }

    /**
     * 打开目录。
     *
     * <p><b>不创建目录</b>：不存在就提示用户，由用户决定是否安装资源。
     * 凭空建一堆空文件夹只会让人以为「已经装了什么」。</p>
     */
    private void openFolder(Path target) {
        try {
            if (target == null || !Files.exists(target)) {
                alert(Alert.AlertType.INFORMATION,
                        "这个目录还不存在：\n" + target
                        + "\n\n安装对应的资源后它才会出现，这里不会替你新建。");
                return;
            }
            java.awt.Desktop.getDesktop().open(target.toFile());
        } catch (Exception ex) {
            Log.warn("打开目录失败: " + ex.getMessage());
            alert(Alert.AlertType.WARNING, "打开目录失败：" + ex.getMessage());
        }
    }

    private void confirmDelete() {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle("删除实例");
        a.setHeaderText("确定删除「" + displayName() + "」吗？");
        a.setContentText("位置：" + dir.resolve("versions").resolve(id)
                + "\n\n所有文件都会被永久删除，不可恢复。");
        a.initOwner(window.stage());
        a.showAndWait().ifPresent(bt -> {
            if (bt != ButtonType.OK && bt != ButtonType.YES) return;
            try {
                Path target = dir.resolve("versions").resolve(id);
                if (Files.isDirectory(target)) {
                    try (var s = Files.walk(target)) {
                        s.sorted(Comparator.reverseOrder()).forEach(p -> {
                            try {
                                Files.deleteIfExists(p);
                            } catch (Exception ignored) {
                            }
                        });
                    }
                }
                config.set("current_version", "").save();
                Log.info("已删除实例: " + id);
                window.closeOverlay();
                if (onChanged != null) onChanged.run();
            } catch (Exception ex) {
                Log.error("删除实例失败", ex);
                alert(Alert.AlertType.ERROR, "删除失败：" + ex.getMessage());
            }
        });
    }

    private void alert(Alert.AlertType type, String msg) {
        Alert a = new Alert(type);
        a.setTitle(type == Alert.AlertType.ERROR ? "错误" : "提示");
        a.setHeaderText(null);
        a.setContentText(msg);
        a.initOwner(window.stage());
        a.showAndWait();
    }

    private Node scroll(Node body) {
        ScrollPane sp = new ScrollPane(body);
        sp.setFitToWidth(true);
        sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        return sp;
    }

    private VBox card(Node content) {
        VBox box = new VBox(8);
        box.setPadding(new Insets(14));
        box.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");
        box.getChildren().add(content);
        return box;
    }

    private Label sectionTitle(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        return l;
    }

    private Label chip(String text, String fg, String bg) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + fg + ";"
                + "-fx-background-color: " + bg + ";"
                + "-fx-background-radius: 10; -fx-padding: 2 10 2 10;");
        return l;
    }

    private Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    private static String size(Path p) {
        try {
            long n = Files.size(p);
            if (n < 1024) return n + " B";
            if (n < 1024 * 1024) return String.format("%.0f KB", n / 1024.0);
            return String.format("%.1f MB", n / 1024.0 / 1024.0);
        } catch (Exception e) {
            return "";
        }
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return def;
        }
    }
}
