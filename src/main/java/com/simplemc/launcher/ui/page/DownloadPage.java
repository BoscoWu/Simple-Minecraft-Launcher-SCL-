package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.*;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Downloader;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;


public final class DownloadPage {

    private static final String[] CATEGORIES = {
            "游戏", "模组", "整合包", "数据包", "资源包", "光影包"
    };
    private static final Map<String, String> CATEGORY_ICON = new LinkedHashMap<>();
    static {
        CATEGORY_ICON.put("游戏", "🎮");
        CATEGORY_ICON.put("模组", "🔧");
        CATEGORY_ICON.put("整合包", "📦");
        CATEGORY_ICON.put("数据包", "🗂");
        CATEGORY_ICON.put("资源包", "🎨");
        CATEGORY_ICON.put("光影包", "✨");
    }

    private final MainWindow window;
    private final Config config;
    private final VersionManager versionManager = new VersionManager(null);
    private final VanillaInstaller vanillaInstaller = new VanillaInstaller(Constants.MC_DIR);
    private final LoaderInstaller loaderInstaller = new LoaderInstaller(Constants.MC_DIR);

    private final BorderPane root = new BorderPane();
    private final VBox navBox = new VBox(2);
    private javafx.animation.Animation navAnim;
    private final StackPane contentArea = new StackPane();
    private final Map<String, Button> navButtons = new LinkedHashMap<>();
    private final Map<String, VBox> pages = new LinkedHashMap<>();
    private final Map<String, Runnable> pageInitialSearch = new LinkedHashMap<>();
    private final java.util.Set<String> searchStarted = new java.util.HashSet<>();

    private String currentCategory = "游戏";

    
    private VBox versionListBox;

    public DownloadPage(MainWindow window, Config config) {
        this.window = window;
        this.config = config;
        build();
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        
        navBox.getStyleClass().add("dl-nav");
        navBox.setPadding(new Insets(12, 8, 12, 8));
        
        navBox.setSpacing(2);
        navBox.setFillWidth(true);

        Label header = new Label("下载中心");
        header.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + "; -fx-padding: 0 0 10 8;");
        navBox.getChildren().add(header);

        for (String cat : CATEGORIES) {
            
            Button b = new Button(cat);
            b.getStyleClass().add("dl-nav-item");
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
            b.setPrefHeight(36);
            b.setMinHeight(36);
            b.setMaxHeight(36);
            b.setOnAction(e -> showCategory(cat));
            navBox.getChildren().add(b);
            navButtons.put(cat, b);
        }
        root.setLeft(navBox);

        contentArea.setStyle("-fx-background-color: " + Theme.BG + ";");
        root.setCenter(contentArea);

        pages.put("游戏", buildGamePage());
        showCategory("游戏");
    }

    


    public void playNavIntro() {
        if (navAnim != null) {
            navAnim.stop();
            navAnim = null;
        }
        java.util.List<javafx.scene.Node> items = new java.util.ArrayList<>();
        for (String cat : CATEGORIES) {
            Button b = navButtons.get(cat);
            if (b != null) items.add(b);
        }
        
        navAnim = com.simplemc.launcher.ui.UiAnimations
                .staggerSlideInFromLeft(items, 240, 160, 14);
    }

    
    public void showCategory(String cat) {
        currentCategory = cat;
        navButtons.forEach((k, b) -> {
            b.getStyleClass().remove("dl-nav-item-active");
            if (k.equals(cat)) b.getStyleClass().add("dl-nav-item-active");
        });
        VBox built = pages.get(cat);
        if (built == null) {
            built = "游戏".equals(cat) ? buildGamePage() : buildModrinthPage(cat);
            pages.put(cat, built);
            Runnable initial = pageInitialSearch.remove(cat);
            if (initial != null && searchStarted.add(cat)) {
                Platform.runLater(initial);
            }
        }
        javafx.scene.Node page = built;
        contentArea.getChildren().setAll(page);
        
        com.simplemc.launcher.ui.UiAnimations.fadeSlideIn(page, 8, 180);
    }

    

    private VBox buildGamePage() {
        VBox page = new VBox(10);
        page.setPadding(new Insets(16));

        
        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        versionListBox = new VBox(8);
        versionListBox.setPadding(new Insets(0, 2, 8, 2));
        scroll.setContent(versionListBox);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        page.getChildren().add(scroll);

        
        CompletableFuture.runAsync(() -> {
            try {
                List<VersionManager.VersionInfo> all = versionManager.listAllVersions();
                
                final java.util.Set<String> aprilIds = classifyByPython(all);
                Platform.runLater(() -> {
                    renderVersionGroups(all, aprilIds);
                    window.setProgress("就绪", 0, "0%");
                });
            } catch (Exception e) {
                Log.error("加载版本列表失败", e);
                Platform.runLater(() -> {
                    Label err = new Label("加载版本列表失败: " + e.getMessage());
                    err.getStyleClass().add("hint");
                    versionListBox.getChildren().setAll(err);
                });
            }
        });

        return page;
    }

    


    private java.util.Set<String> classifyByPython(List<VersionManager.VersionInfo> all) {
        if (!com.simplemc.launcher.util.PyBridge.isAvailable()) return null;
        try {
            
            com.fasterxml.jackson.databind.ObjectMapper mapper =
                    new com.fasterxml.jackson.databind.ObjectMapper();
            com.fasterxml.jackson.databind.node.ObjectNode req =
                    mapper.createObjectNode();
            req.put("action", "classify");
            com.fasterxml.jackson.databind.node.ArrayNode arr =
                    mapper.createArrayNode();
            for (VersionManager.VersionInfo v : all) {
                com.fasterxml.jackson.databind.node.ObjectNode o =
                        mapper.createObjectNode();
                o.put("id", v.id());
                o.put("type", v.type());
                o.put("releaseTime", v.releaseTime());
                arr.add(o);
            }
            req.set("versions", arr);

            com.fasterxml.jackson.databind.JsonNode r =
                    com.simplemc.launcher.util.PyBridge.call(
                            mapper.writeValueAsString(req));
            if (r == null) return null;

            com.fasterxml.jackson.databind.JsonNode april =
                    r.path("groups").path("april");
            if (!april.isArray()) return null;

            java.util.Set<String> ids = new java.util.LinkedHashSet<>();
            for (com.fasterxml.jackson.databind.JsonNode idNode : april) {
                ids.add(idNode.asText());
            }
            Log.info("版本分组由 Python 完成，愚人节版 " + ids.size() + " 个");
            return ids;
        } catch (Exception e) {
            Log.warn("Python 分组失败，回退 Java: " + e.getMessage());
            return null;
        }
    }

    
    private void renderVersionGroups(List<VersionManager.VersionInfo> all,
                                     java.util.Set<String> aprilIds) {
        versionListBox.getChildren().clear();

        Map<String, List<VersionManager.VersionInfo>> groups = new LinkedHashMap<>();
        groups.put("正式版", new ArrayList<>());
        groups.put("预览版", new ArrayList<>());
        groups.put("远古版", new ArrayList<>());
        groups.put("愚人节版", new ArrayList<>());

        

        for (VersionManager.VersionInfo v : all) {
            String type = v.type();
            if ("release".equals(type)) {
                groups.get("正式版").add(v);
            } else if ("snapshot".equals(type)) {
                boolean april = aprilIds != null
                        ? aprilIds.contains(v.id())
                        : isAprilFools(v.id(), v.releaseTime());
                if (april) {
                    groups.get("愚人节版").add(v);
                } else {
                    groups.get("预览版").add(v);
                }
            } else {
                groups.get("远古版").add(v);
            }
        }

        
        versionListBox.getChildren().add(buildLatestCard(all, groups));

        
        for (var e : groups.entrySet()) {
            List<VersionManager.VersionInfo> list = e.getValue();
            if (list.isEmpty()) continue;
            versionListBox.getChildren().add(buildGroupSection(e.getKey(), list));
        }
    }

    
    private VBox buildLatestCard(List<VersionManager.VersionInfo> all,
                                 Map<String, List<VersionManager.VersionInfo>> groups) {
        VBox card = new VBox(6);
        card.setPadding(new Insets(14));
        card.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");

        Label title = new Label("最新版本");
        title.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        card.getChildren().add(title);

        List<VersionManager.VersionInfo> releases = groups.get("正式版");
        if (!releases.isEmpty()) {
            card.getChildren().add(makeLatestRow(releases.get(0), "最新正式版"));
        }
        List<VersionManager.VersionInfo> snapshots = groups.get("预览版");
        if (!snapshots.isEmpty()) {
            card.getChildren().add(makeLatestRow(snapshots.get(0), "最新预览版"));
        }
        return card;
    }

    
    private HBox makeLatestRow(VersionManager.VersionInfo v, String label) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(6, 0, 6, 0));

        VBox info = new VBox(2);
        HBox.setHgrow(info, Priority.ALWAYS);
        info.setMinWidth(0);
        Label name = new Label(v.id());
        name.setStyle("-fx-font-size: 13.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        String time = formatReleaseTime(v.releaseTime());
        Label meta = new Label(label + "，发布于 " + time);
        meta.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        info.getChildren().addAll(name, meta);

        Button install = new Button("安装");
        install.getStyleClass().add("btn-primary");
        install.setStyle("-fx-padding: 3 14 3 14; -fx-font-size: 12px;");
        install.setMinWidth(64);
        install.setPrefWidth(64);
        install.setOnAction(e -> showInstallDialog(v));

        row.getChildren().addAll(info, install);
        return row;
    }

    
    private static String formatReleaseTime(String iso) {
        if (iso == null || iso.isBlank()) return "未知时间";
        try {
            
            java.time.OffsetDateTime odt = java.time.OffsetDateTime.parse(iso);
            java.time.ZonedDateTime local =
                    odt.atZoneSameInstant(java.time.ZoneId.systemDefault());
            return String.format("%d/%d/%d %02d:%02d",
                    local.getYear(), local.getMonthValue(), local.getDayOfMonth(),
                    local.getHour(), local.getMinute());
        } catch (Exception e) {
            try {
                java.time.Instant inst = java.time.Instant.parse(iso);
                java.time.ZonedDateTime local =
                        inst.atZone(java.time.ZoneId.systemDefault());
                return String.format("%d/%d/%d %02d:%02d",
                        local.getYear(), local.getMonthValue(), local.getDayOfMonth(),
                        local.getHour(), local.getMinute());
            } catch (Exception e2) {
                return iso.length() > 10 ? iso.substring(0, 10) : iso;
            }
        }
    }

    


    private VBox buildGroupSection(String name, List<VersionManager.VersionInfo> list) {
        VBox section = new VBox(0);
        section.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");

        
        HBox header = new HBox(8);
        header.setAlignment(Pos.CENTER_LEFT);
        header.setPadding(new Insets(12, 14, 12, 14));
        header.setStyle("-fx-cursor: hand;");

        Label title = new Label(name + " (" + list.size() + ")");
        title.setStyle("-fx-font-size: 13.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        HBox.setHgrow(title, Priority.ALWAYS);
        title.setMaxWidth(Double.MAX_VALUE);

        Label arrow = new Label("∨");
        arrow.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        header.getChildren().addAll(title, arrow);

        
        VBox content = new VBox(3);
        content.setPadding(new Insets(0, 10, 10, 10));
        content.setVisible(false);
        content.setManaged(false);

        
        final boolean[] loaded = {false};

        Runnable loadFirst = () -> {
            if (loaded[0]) return;
            loaded[0] = true;
            
            
            addVersionRowsChunked(content, list, 0);
        };

        
        header.setOnMouseClicked(e -> {
            boolean show = !content.isVisible();
            if (show) {
                loadFirst.run();
            }
            content.setVisible(show);
            content.setManaged(show);
            arrow.setText(show ? "∧" : "∨");
        });

        
        content.setVisible(false);
        content.setManaged(false);
        arrow.setText("∨");

        section.getChildren().addAll(header, content);
        return section;
    }

    
    private void addVersionRowsChunked(VBox content, List<VersionManager.VersionInfo> list,
                                       int from) {
        int to = Math.min(list.size(), from + 30);
        for (int i = from; i < to; i++) {
            content.getChildren().add(makeVersionRow(list.get(i)));
        }
        if (to < list.size()) {
            Platform.runLater(() -> addVersionRowsChunked(content, list, to));
        }
    }

    
    private static final java.util.Set<String> APRIL_FOOLS = java.util.Set.of(
            "15w14a",
            "1.rv-pre1",
            "3d shareware v1.34",
            "20w14infinite",
            "22w13oneblockatatime",
            "23w13a_or_b",
            "24w14potato",
            "25w14craftmine");

    


    private boolean isAprilFools(String id, String releaseTime) {
        
        if (isAprilFirst(releaseTime)) return true;

        
        if (id == null) return false;
        String low = id.toLowerCase().trim();
        if (APRIL_FOOLS.contains(low)) return true;

        
        if (low.contains("shareware") || low.contains("oneblockatatime")
                || low.contains("craftmine") || low.endsWith("potato")
                || low.contains("_or_b") || low.contains("rv-pre")) {
            return true;
        }
        
        for (int i = 0; i < id.length(); i++) {
            if (id.charAt(i) > 127) return true;
        }
        return false;
    }

    
    private static boolean isAprilFirst(String releaseTime) {
        if (releaseTime == null || releaseTime.isBlank()) return false;
        try {
            java.time.OffsetDateTime odt =
                    java.time.OffsetDateTime.parse(releaseTime);
            java.time.ZonedDateTime local =
                    odt.atZoneSameInstant(java.time.ZoneId.systemDefault());
            return local.getMonthValue() == 4 && local.getDayOfMonth() == 1;
        } catch (Exception ignored) {
        }
        try {
            java.time.Instant inst = java.time.Instant.parse(releaseTime);
            java.time.ZonedDateTime local =
                    inst.atZone(java.time.ZoneId.systemDefault());
            return local.getMonthValue() == 4 && local.getDayOfMonth() == 1;
        } catch (Exception ignored) {
        }
        
        return releaseTime.contains("-04-01") || releaseTime.contains("/04/01");
    }

    private HBox makeVersionRow(VersionManager.VersionInfo v) {
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        row.setPadding(new Insets(7, 10, 7, 10));
        row.setStyle("-fx-background-color: #f7fafd; -fx-background-radius: 5;"
                + "-fx-cursor: hand;");

        
        row.setOnMouseEntered(e -> row.setStyle(
                "-fx-background-color: #e9f2fb; -fx-background-radius: 5;"
                + "-fx-cursor: hand;"));
        row.setOnMouseExited(e -> row.setStyle(
                "-fx-background-color: #f7fafd; -fx-background-radius: 5;"
                + "-fx-cursor: hand;"));

        Label name = new Label(v.id());
        name.setStyle("-fx-font-weight: bold; -fx-font-size: 13px; -fx-text-fill: "
                + Theme.TEXT + ";");
        name.setPrefWidth(150);
        name.setMinWidth(150);       
        name.setMaxWidth(Region.USE_PREF_SIZE);

        
        Label time = new Label(formatReleaseTime(v.releaseTime()));
        time.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        spacer.setMinWidth(10);

        
        Label type = new Label(v.typeName());
        type.setStyle("-fx-font-size: 10.5px; -fx-text-fill: " + Theme.PRIMARY + ";"
                + "-fx-background-color: #e3eefb; -fx-background-radius: 4;"
                + "-fx-padding: 1 7 1 7;");
        type.setMinWidth(Region.USE_PREF_SIZE);

        Button install = new Button("安装");
        install.getStyleClass().add("btn-primary");
        install.setStyle("-fx-padding: 3 14 3 14; -fx-font-size: 12px;");
        install.setMinWidth(64);
        install.setPrefWidth(64);
        install.setOnAction(e -> showInstallDialog(v));

        row.getChildren().addAll(name, time, spacer, type, install);
        row.setMinWidth(Region.USE_PREF_SIZE);
        return row;
    }

    

    
    private void showInstallDialog(VersionManager.VersionInfo v) {
        if (installing) {
            alert(Alert.AlertType.INFORMATION, "已有安装任务正在进行，请稍候");
            return;
        }

        
        javafx.scene.layout.BorderPane overlay = new javafx.scene.layout.BorderPane();
        overlay.setStyle("-fx-background-color: " + Theme.BG + ";");
        overlay.setMaxWidth(Double.MAX_VALUE);
        overlay.setMaxHeight(Double.MAX_VALUE);

        
        VBox topArea = new VBox(8);
        topArea.setPadding(new Insets(14, 16, 10, 16));

        HBox top = new HBox(8);
        top.setAlignment(Pos.CENTER_LEFT);
        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        back.setOnAction(e -> window.closeOverlay());
        TextField verField = new TextField(v.id());
        verField.setEditable(false);
        verField.setDisable(true);
        verField.setStyle("-fx-font-size: 14px; -fx-opacity: 1;");
        HBox.setHgrow(verField, Priority.ALWAYS);
        verField.setMaxWidth(Double.MAX_VALUE);
        top.getChildren().addAll(back, verField);
        topArea.getChildren().add(top);

        
        ToggleGroup group = new ToggleGroup();
        LoaderInstaller.Loader[] loaders = {
                LoaderInstaller.Loader.VANILLA,
                LoaderInstaller.Loader.FORGE,
                LoaderInstaller.Loader.NEOFORGE,
                LoaderInstaller.Loader.FABRIC,
                LoaderInstaller.Loader.QUILT,
                LoaderInstaller.Loader.OPTIFINE
        };
        VBox loaderBox = new VBox(6);
        loaderBox.setFillWidth(true);

        for (LoaderInstaller.Loader l : loaders) {
            HBox item = new HBox(10);
            item.setAlignment(Pos.CENTER_LEFT);
            item.setPadding(new Insets(10, 14, 10, 14));
            item.setMaxWidth(Double.MAX_VALUE);
            item.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                    + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;"
                    + "-fx-cursor: hand;");

            RadioButton rb = new RadioButton();
            rb.setToggleGroup(group);
            rb.setUserData(l);
            
            if (l == LoaderInstaller.Loader.VANILLA) rb.setSelected(true);

            Label name = new Label(l.display);
            name.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                    + Theme.TEXT + ";");
            name.setPrefWidth(110);
            name.setMinWidth(110);

            Region spacer = new Region();
            HBox.setHgrow(spacer, Priority.ALWAYS);

            
            javafx.scene.Node actionNode = buildLoaderAction(l, v, rb);

            Label arrow = new Label("›");
            arrow.setStyle("-fx-font-size: 16px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

            item.getChildren().addAll(rb, name, spacer, actionNode, arrow);

            
            item.setOnMouseClicked(e -> rb.setSelected(true));
            
            rb.selectedProperty().addListener((obs, was, now) -> {
                if (now) {
                    item.setStyle("-fx-background-color: #e9f2fb; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.PRIMARY + "; -fx-border-radius: 8;"
                            + "-fx-border-width: 1.5; -fx-cursor: hand;");
                } else {
                    item.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.BORDER_LIGHT + ";"
                            + "-fx-border-radius: 8; -fx-cursor: hand;");
                }
            });
            if (rb.isSelected()) {
                item.setStyle("-fx-background-color: #e9f2fb; -fx-background-radius: 8;"
                        + "-fx-border-color: " + Theme.PRIMARY + "; -fx-border-radius: 8;"
                        + "-fx-border-width: 1.5; -fx-cursor: hand;");
            }
            loaderBox.getChildren().add(item);
        }

        ScrollPane sp = new ScrollPane(loaderBox);
        sp.setFitToWidth(true);
        sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        sp.setPadding(new Insets(0, 16, 0, 16));

        
        Button startBtn = new Button("⬇  开始下载");
        startBtn.setMaxWidth(Double.MAX_VALUE);
        startBtn.setPrefHeight(46);
        startBtn.setStyle("-fx-background-color: " + Theme.PRIMARY + ";"
                + "-fx-text-fill: white; -fx-font-size: 15px; -fx-font-weight: bold;"
                + "-fx-background-radius: 8; -fx-cursor: hand;");
        HBox.setHgrow(startBtn, Priority.ALWAYS);
        startBtn.setOnAction(e -> {
            Toggle sel = group.getSelectedToggle();
            LoaderInstaller.Loader loader = sel == null
                    ? LoaderInstaller.Loader.VANILLA
                    : (LoaderInstaller.Loader) sel.getUserData();
            if (loader == LoaderInstaller.Loader.OPTIFINE) {
                alert(Alert.AlertType.INFORMATION,
                        "OptiFine 需要手动安装：\n请到 optifine.net 下载对应版本后双击安装");
                return;
            }
            window.closeOverlay();
            doInstallVersion(v.id(), loader);
        });

        VBox bottomArea = new VBox();
        bottomArea.setPadding(new Insets(10, 16, 16, 16));
        bottomArea.getChildren().add(startBtn);

        
        overlay.setTop(topArea);
        overlay.setCenter(sp);
        overlay.setBottom(bottomArea);

        Log.info("显示下载覆盖层: " + v.id());
        window.showOverlay(overlay);
    }

    


    private javafx.scene.Node buildLoaderAction(LoaderInstaller.Loader l,
                                                VersionManager.VersionInfo v,
                                                RadioButton rb) {
        if (l == LoaderInstaller.Loader.VANILLA) {
            Label s = new Label("官方原版");
            s.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            return s;
        }
        if (l == LoaderInstaller.Loader.OPTIFINE) {
            Label s = new Label("需手动安装");
            s.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.WARN + ";");
            return s;
        }

        
        Button add = new Button("添加");
        add.setStyle("-fx-background-color: #e3eefb; -fx-text-fill: " + Theme.PRIMARY + ";"
                + "-fx-background-radius: 6; -fx-padding: 3 14 3 14;"
                + "-fx-font-size: 12px; -fx-font-weight: bold; -fx-cursor: hand;");
        add.setOnAction(e -> {
            rb.setSelected(true);
            showLoaderOptions(l, v);
        });
        return add;
    }

    
    private void showLoaderOptions(LoaderInstaller.Loader loader,
                                   VersionManager.VersionInfo v) {
        javafx.scene.layout.BorderPane overlay = new javafx.scene.layout.BorderPane();
        overlay.setStyle("-fx-background-color: " + Theme.BG + ";");

        VBox topArea = new VBox(8);
        topArea.setPadding(new Insets(14, 16, 10, 16));
        HBox top = new HBox(8);
        top.setAlignment(Pos.CENTER_LEFT);
        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        
        back.setOnAction(e -> showInstallDialog(v));
        Label title = new Label(loader.display + " — " + v.id());
        title.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        HBox.setHgrow(title, Priority.ALWAYS);
        title.setMaxWidth(Double.MAX_VALUE);
        top.getChildren().addAll(back, title);
        topArea.getChildren().add(top);
        overlay.setTop(topArea);

        VBox listBox = new VBox(6);
        listBox.setPadding(new Insets(0, 16, 0, 16));
        Label loading = new Label("正在获取可用版本...");
        loading.setStyle("-fx-text-fill: " + Theme.TEXT_MUTED + ";");
        listBox.getChildren().add(loading);

        ScrollPane sp = new ScrollPane(listBox);
        sp.setFitToWidth(true);
        sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        overlay.setCenter(sp);

        window.showOverlay(overlay);

        
        CompletableFuture.runAsync(() -> {
            List<LoaderInstaller.LoaderVersion> versions = new ArrayList<>();
            String err = null;
            try {
                versions.addAll(loaderInstaller.listLoaderVersions(loader, v.id()));
            } catch (Exception e) {
                err = e.getMessage();
            }
            final String errMsg = err;
            Platform.runLater(() -> {
                listBox.getChildren().clear();
                if (errMsg != null || versions.isEmpty()) {
                    Label e1 = new Label("获取失败: " + (errMsg == null ? "无可用版本" : errMsg));
                    e1.getStyleClass().add("hint");
                    listBox.getChildren().add(e1);
                    return;
                }
                
                Label count = new Label("共 " + versions.size() + " 个版本");
                count.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED
                        + "; -fx-padding: 0 0 4 2;");
                listBox.getChildren().add(count);

                for (LoaderInstaller.LoaderVersion lv : versions) {
                    HBox row = new HBox(10);
                    row.setAlignment(Pos.CENTER_LEFT);
                    row.setPadding(new Insets(10, 14, 10, 14));
                    row.setMaxWidth(Double.MAX_VALUE);
                    row.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.BORDER_LIGHT
                            + "; -fx-border-radius: 8; -fx-cursor: hand;");
                    Label verLbl = new Label(lv.version());
                    verLbl.setStyle("-fx-font-size: 13px; -fx-font-weight: bold;"
                            + "-fx-text-fill: " + Theme.TEXT + ";");
                    verLbl.setPrefWidth(140);
                    verLbl.setMinWidth(140);
                    Label badge = new Label(lv.stable() ? "稳定" : "测试");
                    badge.setStyle("-fx-font-size: 10.5px; -fx-text-fill: "
                            + (lv.stable() ? Theme.SUCCESS : Theme.WARN) + ";"
                            + "-fx-background-color: "
                            + (lv.stable() ? "#e6f5ea" : "#fef3e2") + ";"
                            + "-fx-background-radius: 4; -fx-padding: 1 7 1 7;");
                    Region spacer2 = new Region();
                    HBox.setHgrow(spacer2, Priority.ALWAYS);
                    Button pick = new Button("选择");
                    pick.setStyle("-fx-background-color: #e3eefb; -fx-text-fill: "
                            + Theme.PRIMARY + "; -fx-background-radius: 6;"
                            + "-fx-padding: 3 14 3 14; -fx-font-size: 12px;"
                            + "-fx-cursor: hand;");
                    final String chosen = lv.version();
                    pick.setOnAction(ev -> {
                        window.closeOverlay();
                        doInstallVersionWithLoader(v.id(), loader, chosen);
                    });
                    row.getChildren().addAll(verLbl, badge, spacer2, pick);
                    listBox.getChildren().add(row);
                }
            });
        });
    }

    

    private volatile boolean installing = false;

    
    private void doInstallVersion(String mcVersion, LoaderInstaller.Loader loader) {
        doInstallVersionWithLoader(mcVersion, loader, null);
    }

    


    private void doInstallVersionWithLoader(String mcVersion,
                                            LoaderInstaller.Loader loader,
                                            String loaderVersion) {
        if (installing) return;
        installing = true;
        final DownloadTaskManager.Task task = DownloadTaskManager.start(
                loader != null && loader != LoaderInstaller.Loader.VANILLA
                        ? "安装游戏 " + mcVersion + "（" + loader.display + "）"
                        : "安装游戏 " + mcVersion);

        CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    Downloader.setCancelToken(task::isCancelled);
            try {
                VanillaInstaller.Progress prog = new VanillaInstaller.Progress() {
                    @Override
                    public void onStage(String stage) {
                        DownloadTaskManager.stage(task, stage);
                        Platform.runLater(() -> window.setProgress(stage, 0, ""));
                    }
                    @Override
                    public void onProgress(long cur, long total) {
                        DownloadTaskManager.progress(task, cur, total);
                        double f = total > 0 ? (double) cur / total : 0;
                        Platform.runLater(() -> window.setProgress(
                                "", f, String.format("%.0f%%", f * 100)));
                    }
                };

                
                List<VersionManager.VersionInfo> all = versionManager.listAllVersions();
                var target = all.stream().filter(x -> x.id().equals(mcVersion))
                        .findFirst().orElseThrow(() ->
                                new IllegalStateException("找不到版本 " + mcVersion));
                vanillaInstaller.install(mcVersion,
                        com.simplemc.launcher.util.Http.fetchJson(target.url()), prog);

                String finalVersionId = mcVersion;

                
                if (loader != LoaderInstaller.Loader.VANILLA) {
                    DownloadTaskManager.stage(task, "安装 " + loader.display + "...");
                    Platform.runLater(() -> window.setProgress(
                            "安装 " + loader.display + "...", 0.9, ""));
                    List<JavaManager.JavaInfo> javas = JavaManager.detectAll();
                    JavaManager.JavaInfo jinfo = JavaManager.pickBest(javas,
                            JavaManager.requiredJavaMajor(mcVersion));
                    String javaBin = jinfo != null ? jinfo.path() : "java";

                    finalVersionId = switch (loader) {
                        case FABRIC -> loaderInstaller.installFabricLike(
                                LoaderInstaller.Loader.FABRIC, mcVersion, loaderVersion,
                                s -> {
                                    DownloadTaskManager.stage(task, s);
                                    Platform.runLater(() ->
                                            window.setProgress(s, 0.9, ""));
                                });
                        case QUILT -> loaderInstaller.installFabricLike(
                                LoaderInstaller.Loader.QUILT, mcVersion, loaderVersion,
                                s -> {
                                    DownloadTaskManager.stage(task, s);
                                    Platform.runLater(() ->
                                            window.setProgress(s, 0.9, ""));
                                });
                        case FORGE -> loaderInstaller.installForgeLike(
                                LoaderInstaller.Loader.FORGE, mcVersion, loaderVersion,
                                javaBin, s -> {
                                    DownloadTaskManager.stage(task, s);
                                    Platform.runLater(() ->
                                            window.setProgress(s, 0.9, ""));
                                });
                        case NEOFORGE -> loaderInstaller.installForgeLike(
                                LoaderInstaller.Loader.NEOFORGE, mcVersion, loaderVersion,
                                javaBin, s -> {
                                    DownloadTaskManager.stage(task, s);
                                    Platform.runLater(() ->
                                            window.setProgress(s, 0.9, ""));
                                });
                        default -> mcVersion;
                    };
                }

                final String vid = finalVersionId;
                config.set("current_version", vid).save();
                DownloadTaskManager.done(task);
                Platform.runLater(() -> {
                    window.setProgress("安装完成: " + vid, 1.0, "100%");
                    window.setStatus("安装完成");
                    alert(Alert.AlertType.INFORMATION, "安装完成: " + vid);
                });
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                Log.error("安装失败", e);
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setProgress("安装已取消", 0, "0%");
                        alert(Alert.AlertType.INFORMATION, "安装已取消");
                    } else {
                        window.setProgress("安装失败", 0, "0%");
                        alert(Alert.AlertType.ERROR, "安装失败:\n" + e.getMessage());
                    }
                });
            } finally {
                Downloader.setCancelToken(prevToken);
                installing = false;
            }
        });
    }


    

    private VBox buildModrinthPage(String category) {
        VBox page = new VBox(10);
        page.setPadding(new Insets(16));

        
        HBox titleRow = new HBox(10);
        titleRow.setAlignment(Pos.CENTER_LEFT);
        Label title = new Label(category);
        title.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        Region titleSpacer = new Region();
        HBox.setHgrow(titleSpacer, Priority.ALWAYS);
        titleRow.getChildren().addAll(title, titleSpacer);


        HBox searchRow = new HBox(8);
        searchRow.setAlignment(Pos.CENTER_LEFT);
        TextField search = new TextField();
        search.setPromptText("搜索" + category + "...");
        HBox.setHgrow(search, Priority.ALWAYS);
        Button searchBtn = new Button("搜索");
        searchBtn.getStyleClass().add("btn-primary");
        searchRow.getChildren().addAll(search, searchBtn);

        
        ComboBox<String> fSource = filterCombo(
                new String[]{"全部", "Modrinth"}, "全部", 110);
        ComboBox<String> fTag = filterCombo(tagOptions(category), "全部", 130);
        ComboBox<String> fSort = filterCombo(new String[]{
                "默认", "下载量", "最近更新", "最新发布", "关注数"}, "默认", 130);
        ComboBox<String> fVersion = filterCombo(versionOptions(), "任意", 150);
        ComboBox<String> fLoader = filterCombo(loaderOptions(category), "任意", 130);

        Button refresh = new Button("⟳");
        refresh.setStyle("-fx-background-color: transparent; -fx-font-size: 17px;"
                + "-fx-text-fill: " + Theme.PRIMARY + "; -fx-cursor: hand;");
        refresh.setTooltip(new javafx.scene.control.Tooltip("刷新"));

        HBox filterRow1 = new HBox(6,
                filterLabel("来源"), fSource,
                filterLabel("标签"), fTag,
                filterLabel("排序方式"), fSort,
                refresh);
        filterRow1.setAlignment(Pos.CENTER_LEFT);

        HBox filterRow2 = new HBox(6,
                filterLabel("版本"), fVersion,
                filterLabel("加载器"), fLoader);
        filterRow2.setAlignment(Pos.CENTER_LEFT);

        VBox filterBar = new VBox(6, filterRow1, filterRow2);
        filterBar.setPadding(new Insets(8, 10, 8, 10));
        filterBar.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");

        
        fSource.valueProperty().addListener((o, a, b) -> {
        });

        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        VBox list = new VBox(8);
        scroll.setContent(list);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        page.getChildren().addAll(titleRow, searchRow, filterBar, scroll);

        
        

        Modrinth.Category mc = switch (category) {
            case "模组" -> Modrinth.Category.MOD;
            case "整合包" -> Modrinth.Category.MODPACK;
            case "数据包" -> Modrinth.Category.DATAPACK;
            case "资源包" -> Modrinth.Category.RESOURCEPACK;
            case "光影包" -> Modrinth.Category.SHADER;
            default -> null;
        };

        Runnable doSearch = () -> {
            String q = search.getText();
            list.getChildren().setAll(new Label("搜索中..."));
            CompletableFuture.runAsync(() -> {
                try {
                    List<Modrinth.Hit> result;
                    if (mc == null) {
                        result = List.of();
                    } else {
                        
                        String pickedVer = fVersion.getValue();
                        String baseVer;
                        if (pickedVer != null && !pickedVer.startsWith("任意")) {
                            baseVer = pickedVer;
                        } else {
                            String gameVer = config.getString("current_version");
                            String parsed = new InstanceManager(Constants.MC_DIR)
                                    .resolveBaseVersion(gameVer);
                            if (!isPlausibleMcVersion(parsed)) {
                                Log.warn("解析出的游戏版本不合理（" + parsed
                                        + "），搜索时不带版本过滤");
                                baseVer = null;
                            } else {
                                baseVer = parsed;
                            }
                        }

                        String loader = loaderValue(fLoader.getValue());
                        String tag = tagValue(fTag.getValue());
                        String sort = sortValue(fSort.getValue());

                        List<Modrinth.Hit> found = Modrinth.search(
                                mc, q, baseVer, loader, tag, sort, 40);

                        
                        if (found.isEmpty() && baseVer != null) {
                            Log.info("限定 " + baseVer + " 没有结果，放宽版本条件重试");
                            found = Modrinth.search(mc, q, null, loader, tag, sort, 40);
                        }
                        result = found;
                    }
                    final List<Modrinth.Hit> hits = result;
                    Platform.runLater(() -> {
                        list.getChildren().clear();
                        if (hits.isEmpty()) {
                            Label empty = new Label("没有结果");
                            empty.getStyleClass().add("muted");
                            list.getChildren().add(empty);
                            return;
                        }
                        for (Modrinth.Hit h : hits) {
                            list.getChildren().add(makeModRow(h, category));
                        }
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> {
                        Label err = new Label("搜索失败: " + e.getMessage());
                        err.getStyleClass().add("hint");
                        list.getChildren().setAll(err);
                    });
                }
            });
        };

        searchBtn.setOnAction(e -> doSearch.run());
        search.setOnAction(e -> doSearch.run());
        refresh.setOnAction(e -> doSearch.run());
        
        for (ComboBox<String> cb : new ComboBox[]{fSource, fTag, fSort, fVersion, fLoader}) {
            cb.valueProperty().addListener((o, a, b) -> doSearch.run());
        }
        pageInitialSearch.put(category, doSearch);

        return page;
    }

    

    private Label filterLabel(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        return l;
    }

    private ComboBox<String> filterCombo(String[] items, String def, double width) {
        ComboBox<String> cb = new ComboBox<>();
        cb.getItems().addAll(items);
        cb.setValue(def);
        cb.setPrefWidth(width);
        cb.setMaxWidth(width);
        return cb;
    }

    
    private String[] tagOptions(String category) {
        return switch (category) {
            case "光影包" -> new String[]{"全部", "Cartoon", "Realistic", "Fantasy",
                    "Semi-realistic", "Vanilla-like"};
            case "资源包" -> new String[]{"全部", "16x", "32x", "64x", "128x", "256x+",
                    "Vanilla-like", "Realistic"};
            case "数据包" -> new String[]{"全部", "Adventure", "Utility", "Worldgen",
                    "Magic", "Technology"};
            case "整合包" -> new String[]{"全部", "Adventure", "Optimization",
                    "Technology", "Magic", "Questing", "Kitchen-sink"};
            default -> new String[]{"全部", "Optimization", "Technology", "Magic",
                    "Adventure", "Decoration", "Storage", "Utility", "Library",
                    "Worldgen"};
        };
    }

    
    private String[] loaderOptions(String category) {
        if ("模组".equals(category) || "整合包".equals(category)) {
            return new String[]{"任意", "Fabric", "Forge", "NeoForge", "Quilt"};
        }
        return new String[]{"任意"};
    }

    
    private String[] versionOptions() {
        return new String[]{"任意", "1.21.4", "1.21.1", "1.21", "1.20.6", "1.20.4",
                "1.20.1", "1.19.4", "1.19.2", "1.18.2", "1.16.5", "1.12.2"};
    }

    private String tagValue(String v) {
        return (v == null || v.startsWith("全部")) ? null : v.toLowerCase();
    }

    private String loaderValue(String v) {
        if (v == null || v.startsWith("任意")) return null;
        return switch (v) {
            case "NeoForge" -> "neoforge";
            default -> v.toLowerCase();
        };
    }

    private String sortValue(String v) {
        if (v == null) return "downloads";
        return switch (v) {
            case "默认" -> "relevance";
            case "下载量" -> "downloads";
            case "最近更新" -> "updated";
            case "最新发布" -> "newest";
            case "关注数" -> "follows";
            default -> "downloads";
        };
    }

    private HBox makeModRow(Modrinth.Hit hit, String category) {
        HBox card = new HBox(12);
        card.getStyleClass().add("mod-card");
        card.setAlignment(Pos.CENTER_LEFT);

        
        StackPane iconBox = new StackPane();
        iconBox.setPrefSize(48, 48);
        iconBox.setMinSize(48, 48);
        iconBox.setMaxSize(48, 48);
        iconBox.setStyle("-fx-background-color: #eef3f9; -fx-background-radius: 6;");
        Label iconPlaceholder = new Label("📦");
        iconPlaceholder.setStyle("-fx-font-size: 20px;");
        iconBox.getChildren().add(iconPlaceholder);

        if (hit.iconUrl() != null && !hit.iconUrl().isBlank()) {
            final String iconUrl = hit.iconUrl();
            CompletableFuture.runAsync(() -> {
                boolean acquired = false;
                try {
                    
                    IMG_SLOTS.acquire();
                    acquired = true;

                    byte[] data = loadImageBytes(iconUrl);
                    if (data == null || data.length == 0) {
                        Log.warn("图标下载失败: " + iconUrl);
                        return;
                    }

                    javafx.scene.image.Image img = decodeIcon(iconUrl, data);
                    if (img == null) {
                        Log.warn("图标格式不支持，使用占位图: " + iconUrl);
                        return;
                    }
                    Platform.runLater(() -> {
                        ImageView iv = new ImageView(img);
                        iv.setFitWidth(48);
                        iv.setFitHeight(48);
                        iv.setPreserveRatio(true);
                        iv.setSmooth(true);
                        javafx.scene.shape.Rectangle clip =
                                new javafx.scene.shape.Rectangle(48, 48);
                        clip.setArcWidth(12);
                        clip.setArcHeight(12);
                        iv.setClip(clip);
                        iconBox.getChildren().setAll(iv);
                    });
                } catch (Exception e) {
                    Log.warn("图标加载异常 " + iconUrl + ": " + e.getMessage());
                } finally {
                    if (acquired) IMG_SLOTS.release();
                }
            });
        }

        VBox info = new VBox(3);
        HBox.setHgrow(info, Priority.ALWAYS);
        info.setMinWidth(0);        
        Label name = new Label(McModSearch.displayTitle(hit.slug(), hit.title()));
        name.getStyleClass().add("mod-title");
        if (McModSearch.localChinese(hit.slug(), hit.title()) == null) {
            McModSearch.enrichAsync(hit.slug(), hit.title(), cn -> Platform.runLater(() -> {
                if (name.getScene() != null) {
                    name.setText(cn + "|" + hit.title());
                }
            }));
        }
        Label desc = new Label(hit.description());
        desc.getStyleClass().add("mod-desc");
        desc.setWrapText(true);
        desc.setMaxWidth(Double.MAX_VALUE);
        Label meta = new Label("⬇ " + Modrinth.formatDownloads(hit.downloads()));
        meta.getStyleClass().add("muted");
        info.getChildren().addAll(name, desc, meta);
        
        iconBox.setCursor(javafx.scene.Cursor.HAND);
        info.setCursor(javafx.scene.Cursor.HAND);
        iconBox.setOnMouseClicked(e -> doDownloadMod(hit, category));
        info.setOnMouseClicked(e -> doDownloadMod(hit, category));

        Button action = new Button("下载");
        action.getStyleClass().add("btn-primary");
        action.setStyle("-fx-padding: 5 16 5 16;");
        
        action.setMinWidth(76);
        action.setPrefWidth(76);
        action.setMaxWidth(76);
        action.setOnAction(e -> doDownloadMod(hit, category));

        card.getChildren().addAll(iconBox, info, action);
        return card;
    }

    


    private static boolean isPlausibleMcVersion(String v) {
        if (v == null || v.isBlank()) return false;
        String s = v.trim();
        if (s.length() > 40) return false;

        
        String low = s.toLowerCase();
        if (low.contains("forge") || low.contains("loader")
                || low.contains("fabric") || low.contains("quilt")
                || low.contains("optifine")) {
            return false;
        }

        
        if (s.matches("^\\d+\\.\\d+(\\.\\d+)?([-+][0-9A-Za-z._-]+)?$")) return true;

        
        
        if (s.matches("^\\d{2}w\\d{2}[0-9A-Za-z_.-]*$")) return true;

        
        if (s.matches("^(a|b|c|rd-|inf-)[0-9][0-9A-Za-z._-]*$")) return true;

        return false;
    }

    private void doDownloadMod(Modrinth.Hit hit, String category) {
        showVersionChoice(hit, category);
    }

    

    


    private void showVersionChoice(Modrinth.Hit hit, String category) {
        
        
        
        ResourceDetailPage detail = new ResourceDetailPage(
                window, config, hit, category, () -> showCategory(category));
        contentArea.getChildren().setAll(detail.root());
        com.simplemc.launcher.ui.UiAnimations.fadeSlideIn(detail.root(), 8, 180);
    }

    


    private void doDownloadToVersion(Modrinth.Hit hit, String category, String versionId) {
        final DownloadTaskManager.Task task = DownloadTaskManager.start(
                category + "下载: " + hit.title());
        CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    Downloader.setCancelToken(task::isCancelled);
            try {
                DownloadTaskManager.stage(task, "获取下载地址...");
                Platform.runLater(() -> window.setProgress(
                        "获取 " + hit.title() + " 的下载地址...", 0.2, ""));

                String baseVer = InstancePaths.baseVersionOf(versionId);
                String loader = InstancePaths.loaderOf(versionId);

                
                String loaderFilter = switch (category) {
                    case "资源包", "光影包", "数据包" -> null;
                    default -> loader.isBlank() ? null : loader;
                };
                String versionFilter = switch (category) {
                    case "光影包" -> null;      
                    default -> baseVer;
                };

                Modrinth.FileEntry file = Modrinth.fileFor(hit.slug(),
                        versionFilter, loaderFilter);
                if (file == null) {
                    String msg = "没有找到适用于 " + baseVer + " 的" + category;
                    DownloadTaskManager.fail(task, msg);
                    Platform.runLater(() -> alert(Alert.AlertType.WARNING, msg));
                    return;
                }

                
                Path dest;
                if ("数据包".equals(category)) {
                    Path worldDir = chooseWorldDir(versionId);
                    if (worldDir == null) {
                        DownloadTaskManager.cancel(task);
                        Platform.runLater(() -> window.setProgress("已取消", 0, "0%"));
                        return;
                    }
                    dest = worldDir.resolve("datapacks").resolve(file.filename());
                } else {
                    String sub = switch (category) {
                        case "模组" -> InstancePaths.MODS;
                        case "资源包" -> InstancePaths.RESOURCEPACKS;
                        case "光影包" -> InstancePaths.SHADERPACKS;
                        default -> InstancePaths.MODS;
                    };
                    Path dir = InstancePaths.ensureContentDir(versionId, sub);
                    dest = dir.resolve(file.filename());
                }

                Files.createDirectories(dest.getParent());

                DownloadTaskManager.stage(task, "下载文件: " + file.filename());
                Platform.runLater(() -> window.setProgress(
                        "下载 " + file.filename() + "...", 0.3, ""));
                Downloader.download(Modrinth.withMirrors(file.url()), dest, (cur, total) -> {
                    DownloadTaskManager.progress(task, cur, total);
                    double f = 0.3 + (total > 0 ? 0.7 * cur / total : 0.7);
                    Platform.runLater(() -> window.setProgress(
                            "下载 " + file.filename(), f,
                            String.format("%.0f%%", f * 100)));
                }, file.sha1());

                Log.info(category + " 已下载到 " + dest);
                DownloadTaskManager.done(task);
                Platform.runLater(() -> {
                    window.setProgress("下载完成: " + file.filename(), 1.0, "100%");
                    alert(Alert.AlertType.INFORMATION,
                            category + "已安装到：\n" + dest.getParent()
                            + "\n\n目标版本：" + versionId);
                });
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                Log.error("下载失败", e);
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setProgress("下载已取消", 0, "0%");
                        alert(Alert.AlertType.INFORMATION, "下载已取消");
                    } else {
                        window.setProgress("下载失败", 0, "0%");
                        alert(Alert.AlertType.ERROR, "下载失败:\n" + e.getMessage());
                    }
                });
            } finally {
                Downloader.setCancelToken(prevToken);
            }
        });
    }

    
    private Path chooseWorldDir(String versionId) {
        Path[] result = new Path[1];
        java.util.concurrent.CountDownLatch latch =
                new java.util.concurrent.CountDownLatch(1);

        Platform.runLater(() -> {
            try {
                
                List<Path> worlds = new ArrayList<>();
                Path iso = InstancePaths.versionDir(versionId).resolve("saves");
                Path shared = Constants.MC_DIR.resolve("saves");
                for (Path p : new Path[]{iso, shared}) {
                    if (Files.isDirectory(p)) {
                        try (var s = Files.list(p)) {
                            s.filter(Files::isDirectory).forEach(worlds::add);
                        }
                    }
                }

                if (worlds.isEmpty()) {
                    alert(Alert.AlertType.WARNING,
                            "没有找到任何世界存档。\n请先在游戏里创建世界，再安装数据包。");
                    return;
                }

                
                javafx.scene.layout.BorderPane overlay =
                        new javafx.scene.layout.BorderPane();
                overlay.setStyle("-fx-background-color: " + Theme.BG + ";");

                VBox top = new VBox(6);
                top.setPadding(new Insets(14, 16, 8, 16));
                HBox topRow = new HBox(8);
                topRow.setAlignment(Pos.CENTER_LEFT);
                Button back = new Button("←");
                back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                        + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;");
                back.setOnAction(e -> {
                    window.closeOverlay();
                    latch.countDown();
                });
                Label t = new Label("选择要安装数据包的世界");
                t.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;"
                        + "-fx-text-fill: " + Theme.TEXT + ";");
                topRow.getChildren().addAll(back, t);
                top.getChildren().add(topRow);
                overlay.setTop(top);

                VBox list = new VBox(6);
                list.setPadding(new Insets(0, 16, 16, 16));
                for (Path w : worlds) {
                    HBox row = new HBox(10);
                    row.setAlignment(Pos.CENTER_LEFT);
                    row.setPadding(new Insets(11, 14, 11, 14));
                    row.setMaxWidth(Double.MAX_VALUE);
                    row.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.BORDER_LIGHT + ";"
                            + "-fx-border-radius: 8; -fx-cursor: hand;");
                    Label n = new Label("🌍  " + w.getFileName());
                    n.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT + ";");
                    Region sp = new Region();
                    HBox.setHgrow(sp, Priority.ALWAYS);
                    Label p = new Label(w.toString());
                    p.setStyle("-fx-font-size: 10.5px; -fx-text-fill: "
                            + Theme.TEXT_MUTED + ";");
                    row.getChildren().addAll(n, sp, p);
                    row.setOnMouseClicked(e -> {
                        result[0] = w;
                        window.closeOverlay();
                        latch.countDown();
                    });
                    row.setOnMouseEntered(e -> row.setStyle(
                            "-fx-background-color: #e9f2fb; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.PRIMARY + ";"
                            + "-fx-border-radius: 8; -fx-cursor: hand;"));
                    row.setOnMouseExited(e -> row.setStyle(
                            "-fx-background-color: white; -fx-background-radius: 8;"
                            + "-fx-border-color: " + Theme.BORDER_LIGHT + ";"
                            + "-fx-border-radius: 8; -fx-cursor: hand;"));
                    list.getChildren().add(row);
                }
                ScrollPane sp = new ScrollPane(list);
                sp.setFitToWidth(true);
                sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
                overlay.setCenter(sp);

                window.showOverlay(overlay);
            } catch (Exception e) {
                Log.warn("列世界失败: " + e.getMessage());
                latch.countDown();
            }
        });

        try {
            
            if (!latch.await(3, java.util.concurrent.TimeUnit.MINUTES)) {
                return null;
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return null;
        }
        return result[0];
    }

    

    


    private static final java.net.http.HttpClient IMG_CLIENT =
            java.net.http.HttpClient.newBuilder()
                    .connectTimeout(java.time.Duration.ofSeconds(8))
                    .followRedirects(java.net.http.HttpClient.Redirect.ALWAYS)
                    .build();

    
    private static final java.util.concurrent.Semaphore IMG_SLOTS =
            new java.util.concurrent.Semaphore(6);

    


    private static final java.util.Map<String, javafx.scene.image.Image> IMG_CACHE =
            new java.util.concurrent.ConcurrentHashMap<>();

    private static void cacheIcon(String url, javafx.scene.image.Image img) {
        if (IMG_CACHE.size() > 320) IMG_CACHE.clear();
        IMG_CACHE.put(url, img);
    }

    
    private static java.nio.file.Path iconCacheDir() {
        java.nio.file.Path p = com.simplemc.launcher.util.Constants.DATA_DIR
                .resolve("cache").resolve("icons");
        try {
            java.nio.file.Files.createDirectories(p);
        } catch (Exception ignored) {
        }
        return p;
    }

    private static String urlHash(String url) {
        try {
            var md = java.security.MessageDigest.getInstance("SHA-1");
            byte[] d = md.digest(url.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 8; i++) sb.append(String.format("%02x", d[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString(url.hashCode());
        }
    }

    
    private static byte[] loadImageBytes(String url) {
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                java.net.http.HttpRequest req = java.net.http.HttpRequest
                        .newBuilder(java.net.URI.create(url))
                        .header("User-Agent", Constants.USER_AGENT)
                        .timeout(java.time.Duration.ofSeconds(12))
                        .GET().build();
                java.net.http.HttpResponse<byte[]> resp =
                        IMG_CLIENT.send(req, java.net.http.HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() == 200) return resp.body();
                if (resp.statusCode() == 429 || resp.statusCode() >= 500) {
                    
                    Thread.sleep(400L * (attempt + 1));
                    continue;
                }
                return null;
            } catch (Exception e) {
                if (attempt == 1) {
                    Log.warn("图标下载失败 " + url + ": " + e.getMessage());
                } else {
                    try {
                        Thread.sleep(300);
                    } catch (InterruptedException ie) {
                        Thread.currentThread().interrupt();
                        return null;
                    }
                }
            }
        }
        return null;
    }

    


    private static javafx.scene.image.Image decodeIcon(String url, byte[] data) {
        javafx.scene.image.Image cached = IMG_CACHE.get(url);
        if (cached != null) return cached;

        java.nio.file.Path pngFile = iconCacheDir().resolve(urlHash(url) + ".png");

        
        try {
            if (java.nio.file.Files.isRegularFile(pngFile)
                    && java.nio.file.Files.size(pngFile) > 0) {
                javafx.scene.image.Image img = new javafx.scene.image.Image(
                        pngFile.toUri().toString(), 48, 48, true, true);
                if (!img.isError() && img.getWidth() > 0) {
                    cacheIcon(url, img);
                    return img;
                }
            }
        } catch (Exception ignored) {
        }

        
        javafx.scene.image.Image direct = new javafx.scene.image.Image(
                new java.io.ByteArrayInputStream(data), 48, 48, true, true);
        if (!direct.isError() && direct.getWidth() > 0) {
            cacheIcon(url, direct);
            return direct;
        }

        
        if (com.simplemc.launcher.util.WebpDecoder.isWebp(data)) {
            javafx.scene.image.Image webp =
                    com.simplemc.launcher.util.WebpDecoder.decode(data, 48);
            if (webp != null) {
                cacheIcon(url, webp);
                return webp;
            }
        }

        
        byte[] png = com.simplemc.launcher.util.PyBridge.decodeWebp(data, 48);
        if (png == null || png.length == 0) {
            Log.warn("WebP 转换失败: " + url);
            return null;
        }
        javafx.scene.image.Image img = new javafx.scene.image.Image(
                new java.io.ByteArrayInputStream(png), 48, 48, true, true);
        if (img.isError() || img.getWidth() <= 0) {
            Log.warn("转换后的图标仍无法解码: " + url);
            return null;
        }
        cacheIcon(url, img);
        try {
            java.nio.file.Files.write(pngFile, png);
        } catch (Exception ignored) {
        }
        return img;
    }

    


    private static void saveRaw(byte[] data, java.nio.file.Path dest) {
        try {
            java.nio.file.Files.write(dest, data);
        } catch (Exception ignored) {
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
