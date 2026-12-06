package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.InstanceMeta;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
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

/**
 * 单个实例的设置页（覆盖在启动器内容区上的页面，不是独立窗口）。
 *
 * <p>只放和「这一个实例」相关的东西：概览、快捷打开目录、
 * 改名、收藏、删除。跟启动器全局设置（内存、Java、下载源）分开，
 * 避免用户点「实例设置」却跳到全局设置里找不着北。</p>
 *
 * <p>视觉沿用启动器本身的风格：蓝色标题行 + 白色圆角卡片，
 * 不照搬别的启动器的三栏布局。</p>
 */
public final class InstanceSettingsPage {

    private final MainWindow window;
    private final Config config;
    private final Path dir;
    private final String id;
    private final String baseVersion;
    private final String loaderType;
    private final Runnable onChanged;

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

    /** 当前显示名（自定义优先） */
    private String displayName() {
        String custom = InstanceMeta.displayName(config, dir, id);
        return custom != null ? custom : id;
    }

    /** 组装整页内容 */
    public BorderPane build() {
        BorderPane page = new BorderPane();
        page.setStyle("-fx-background-color: " + Theme.BG + ";");

        // ---------- 顶部：返回 + 标题 ----------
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
        page.setTop(top);

        // ---------- 内容 ----------
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 16, 16, 16));

        body.getChildren().addAll(
                card(overviewBox()),
                card(folderBox()),
                card(personalizeBox()),
                card(dangerBox()));

        ScrollPane scroll = new ScrollPane(body);
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        page.setCenter(scroll);
        return page;
    }

    // ---------------- 各区块 ----------------

    /** 概览：版本 / 加载器 / 位置 */
    private VBox overviewBox() {
        VBox box = new VBox(8);

        Label name = new Label(displayName());
        name.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");

        HBox chips = new HBox(8);
        chips.setAlignment(Pos.CENTER_LEFT);
        chips.getChildren().addAll(
                chip("Minecraft " + baseVersion, Theme.PRIMARY, "#e8f1fb"),
                chip(loaderType.isBlank() ? "原版" : loaderType, "#2e7d32", "#e8f5e9"));

        Label path = new Label(dir.toString());
        path.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        path.setWrapText(true);

        box.getChildren().addAll(name, chips, path);
        return box;
    }

    /** 快捷打开各个目录 */
    private VBox folderBox() {
        VBox box = new VBox(8);
        box.getChildren().add(sectionTitle("快捷入口"));

        // 游戏目录：优先 ours(versions/<id>/game)，其次版本目录本身
        Path gameDir = resolveGameDir();

        HBox row1 = new HBox(8);
        row1.getChildren().addAll(
                openBtn("📁  实例文件夹", gameDir),
                openBtn("💾  存档文件夹", gameDir.resolve("saves")),
                openBtn("🔧  模组文件夹", gameDir.resolve("mods")));

        HBox row2 = new HBox(8);
        row2.getChildren().addAll(
                openBtn("🎨  资源包", gameDir.resolve("resourcepacks")),
                openBtn("✨  光影包", gameDir.resolve("shaderpacks")),
                openBtn("⚙  配置文件", gameDir.resolve("config")));

        Label hint = new Label("游戏目录：" + gameDir);
        hint.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        hint.setWrapText(true);

        box.getChildren().addAll(row1, row2, hint);
        return box;
    }

    /** 个性化：改名 + 收藏 */
    private VBox personalizeBox() {
        VBox box = new VBox(10);
        box.getChildren().add(sectionTitle("个性化"));

        HBox nameRow = new HBox(8);
        nameRow.setAlignment(Pos.CENTER_LEFT);
        Label nameLbl = new Label("显示名:");
        nameLbl.setMinWidth(60);
        TextField nameField = new TextField(displayName());
        nameField.setPrefWidth(260);
        Button rename = new Button("保存名称");
        rename.getStyleClass().add("btn-primary");
        nameRow.getChildren().addAll(nameLbl, nameField, rename);

        rename.setOnAction(e -> {
            String v = nameField.getText();
            InstanceMeta.setDisplayName(config, dir, id, v);
            Log.info("已重命名实例: " + id + " -> " + (v == null || v.isBlank() ? id : v));
            if (onChanged != null) onChanged.run();
            // 重开一次，标题跟着更新
            window.closeOverlay();
        });

        Label favState = new Label();
        Button favBtn = new Button();
        favBtn.getStyleClass().add("btn-default");
        Runnable refreshFav = () -> {
            boolean fav = InstanceMeta.isFavorite(config, dir, id);
            favBtn.setText(fav ? "★  已收藏" : "☆  加入收藏");
            favState.setText(fav ? "已加入收藏夹" : "");
            favState.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        };
        refreshFav.run();
        favBtn.setOnAction(e -> {
            InstanceMeta.toggleFavorite(config, dir, id);
            refreshFav.run();
            if (onChanged != null) onChanged.run();
        });

        HBox favRow = new HBox(8, favBtn, favState);
        favRow.setAlignment(Pos.CENTER_LEFT);

        box.getChildren().addAll(nameRow, favRow);
        return box;
    }

    /** 危险操作 */
    private VBox dangerBox() {
        VBox box = new VBox(8);
        box.getChildren().add(sectionTitle("删除"));

        Label hint = new Label("删除会永久移除这个实例的文件，不可恢复。");
        hint.setStyle("-fx-font-size: 11.5px; -fx-text-fill: #b26a00;");
        hint.setWrapText(true);

        Button del = new Button("🗑  删除实例");
        del.setStyle("-fx-background-color: #fdecea; -fx-text-fill: #c0392b;"
                + "-fx-border-color: #f5c6c2; -fx-border-radius: 6;"
                + "-fx-background-radius: 6; -fx-padding: 8 14 8 14; -fx-cursor: hand;");
        del.setOnAction(e -> confirmDelete());

        box.getChildren().addAll(hint, del);
        return box;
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
                        s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                            try {
                                Files.deleteIfExists(p);
                            } catch (Exception ignored) {
                            }
                        });
                    }
                }
                config.set("current_version", "");
                config.save();
                Log.info("已删除实例: " + id);
                window.closeOverlay();
                if (onChanged != null) onChanged.run();
            } catch (Exception ex) {
                Log.error("删除实例失败", ex);
                Alert err = new Alert(Alert.AlertType.ERROR);
                err.setTitle("删除失败");
                err.setHeaderText(null);
                err.setContentText(String.valueOf(ex.getMessage()));
                err.initOwner(window.stage());
                err.showAndWait();
            }
        });
    }

    // ---------------- 小工具 ----------------

    /** 找到这个实例实际使用的游戏目录 */
    private Path resolveGameDir() {
        Path versionDir = dir.resolve("versions").resolve(id);
        Path game = versionDir.resolve("game");
        if (Files.isDirectory(game)) return game;
        // PCL 风格：模组等直接在版本目录里
        for (String sub : new String[]{"mods", "config", "saves", "resourcepacks"}) {
            Path p = versionDir.resolve(sub);
            if (Files.isDirectory(p)) {
                try (var s = Files.list(p)) {
                    if (s.findAny().isPresent()) return versionDir;
                } catch (Exception ignored) {
                }
            }
        }
        return versionDir;
    }

    private Button openBtn(String text, Path target) {
        Button b = new Button(text);
        b.setStyle("-fx-background-color: white; -fx-border-color: " + Theme.BORDER_LIGHT
                + "; -fx-border-radius: 6; -fx-background-radius: 6;"
                + "-fx-padding: 8 12 8 12; -fx-font-size: 12.5px; -fx-cursor: hand;");
        b.setOnAction(e -> openFolder(target));
        return b;
    }

    private void openFolder(Path target) {
        try {
            if (!Files.isDirectory(target)) {
                Files.createDirectories(target);
            }
            java.awt.Desktop.getDesktop().open(target.toFile());
        } catch (Exception ex) {
            Log.warn("打开目录失败: " + ex.getMessage());
        }
    }

    private Label chip(String text, String fg, String bg) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + fg + ";"
                + "-fx-background-color: " + bg + ";"
                + "-fx-background-radius: 10; -fx-padding: 2 10 2 10;");
        return l;
    }

    private Label sectionTitle(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        return l;
    }

    /** 白色圆角卡片 */
    private VBox card(VBox content) {
        VBox box = new VBox(6);
        box.setPadding(new Insets(14));
        box.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");
        box.getChildren().add(content);
        return box;
    }

    /** 占位，避免未使用告警 */
    @SuppressWarnings("unused")
    private Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }
}
