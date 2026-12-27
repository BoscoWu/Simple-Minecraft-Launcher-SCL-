package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.JavaManager;
import com.simplemc.launcher.core.ServerManager;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Alert;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 单个服务器的设置页（覆盖整个启动器内容区）。
 *
 * <p>左侧分类：服务器配置 / 实例设置 / 插件 · 模组 / 更多功能。</p>
 */
public final class ServerSettingsPage {

    private final MainWindow window;
    private final Config config;
    private final ServerManager manager;
    private final String serverId;
    private final Path dir;

    private final BorderPane root = new BorderPane();
    private final VBox nav = new VBox(2);
    private final BorderPane content = new BorderPane();
    private final Map<String, Button> navButtons = new LinkedHashMap<>();
    private String current = "服务器配置";

    public ServerSettingsPage(MainWindow window, Config config,
                              ServerManager manager, String serverId) {
        this.window = window;
        this.config = config;
        this.manager = manager;
        this.serverId = serverId;
        this.dir = manager.serverDir(serverId);
        build();
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        root.setStyle("-fx-background-color: " + Theme.BG + ";");

        // ---------- 顶部：返回 + 标题 ----------
        HBox top = new HBox(10);
        top.setAlignment(Pos.CENTER_LEFT);
        top.setPadding(new Insets(12, 16, 10, 16));
        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        back.setOnAction(e -> window.closeOverlay());
        Label title = new Label("服务器设置 - " + serverId);
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        top.getChildren().addAll(back, title);
        root.setTop(top);

        // ---------- 左侧分类 ----------
        nav.setPadding(new Insets(0, 8, 12, 16));
        nav.setPrefWidth(170);
        nav.setMinWidth(170);
        nav.setMaxWidth(170);
        for (String name : new String[]{"服务器配置", "实例设置", "插件 · 模组", "更多功能"}) {
            Button b = new Button(name);
            b.setMaxWidth(Double.MAX_VALUE);
            b.setAlignment(Pos.CENTER_LEFT);
            b.setOnAction(e -> switchTo(name));
            nav.getChildren().add(b);
            navButtons.put(name, b);
        }
        root.setLeft(nav);

        // ---------- 右侧内容 ----------
        content.setPadding(new Insets(0, 16, 12, 0));
        root.setCenter(content);

        switchTo(current);
    }

    private String navNormal() {
        return "-fx-background-color: transparent; -fx-text-fill: " + Theme.TEXT + ";"
                + "-fx-font-size: 12.5px; -fx-padding: 7 10 7 10;"
                + "-fx-background-radius: 6; -fx-cursor: hand;";
    }

    private String navActive() {
        return "-fx-background-color: " + Theme.BG + "; -fx-text-fill: " + Theme.PRIMARY + ";"
                + "-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-padding: 7 10 7 10;"
                + "-fx-background-radius: 6; -fx-border-color: " + Theme.PRIMARY + ";"
                + "-fx-border-radius: 6; -fx-cursor: hand;";
    }

    private void switchTo(String name) {
        current = name;
        navButtons.forEach((k, b) -> b.setStyle(k.equals(name) ? navActive() : navNormal()));
        Node body = switch (name) {
            case "实例设置" -> buildInstance();
            case "插件 · 模组" -> buildPluginMods();
            case "更多功能" -> buildMore();
            default -> buildProperties();
        };
        content.setCenter(body);
        // 分区切换：淡入 + 轻微上移
        com.simplemc.launcher.ui.UiAnimations.fadeSlideIn(body, 6, 160);
    }

    private Node scroll(Node body) {
        ScrollPane sp = new ScrollPane(body);
        sp.setFitToWidth(true);
        sp.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        return sp;
    }

    private Label sectionTitle(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: " + Theme.TEXT + ";");
        return l;
    }

    private Region spacer() {
        Region r = new Region();
        HBox.setHgrow(r, Priority.ALWAYS);
        return r;
    }

    // ================= 服务器配置 =================

    private static final Map<String, String> PROP_HINTS = new LinkedHashMap<>();

    static {
        PROP_HINTS.put("online-mode", "正版验证：正版验证开启(true)，盗版/离线用户将无法进入，关闭请填 false");
        PROP_HINTS.put("gamemode", "游戏模式：survival(生存) / creative(创造) / adventure(冒险) / spectator(旁观)");
        PROP_HINTS.put("difficulty", "游戏难度：peaceful / easy / normal / hard");
        PROP_HINTS.put("max-players", "最大玩家数");
        PROP_HINTS.put("server-port", "服务器端口，非必要无需更改");
        PROP_HINTS.put("server-ip", "绑定服务器 IP，非必要请留空（这里不能自定义公网地址）");
        PROP_HINTS.put("enable-command-block", "启用命令方块 (true/false)");
        PROP_HINTS.put("view-distance", "视距，过大可能影响服务器性能");
        PROP_HINTS.put("pvp", "PVP 模式：玩家间是否可互相伤害 (true/false)");
        PROP_HINTS.put("level-name", "世界名称，默认 world");
        PROP_HINTS.put("motd", "服务器 MOTD，服务器列表中显示的简介");
        PROP_HINTS.put("allow-flight", "允许飞行（使用喷气背包等被误判时设为 true）");
        PROP_HINTS.put("white-list", "开启白名单 (true/false)");
        PROP_HINTS.put("enforce-whitelist", "白名单强制模式 (true/false)");
        PROP_HINTS.put("spawn-protection", "出生点保护半径");
        PROP_HINTS.put("max-world-size", "最大世界大小");
        PROP_HINTS.put("hardcore", "极限模式 (true/false)");
        PROP_HINTS.put("force-gamemode", "强制玩家使用默认游戏模式 (true/false)");
        PROP_HINTS.put("generate-structures", "生成结构 (true/false)");
        PROP_HINTS.put("allow-nether", "允许下界 (true/false)");
    }

    private Node buildProperties() {
        Path props = dir.resolve("server.properties");
        List<String> rawLines = new ArrayList<>();
        Map<String, String> values = new LinkedHashMap<>();
        Map<String, String> original = new LinkedHashMap<>();
        boolean existed = Files.isRegularFile(props);

        if (existed) {
            try {
                rawLines = Files.readAllLines(props, StandardCharsets.UTF_8);
                for (String line : rawLines) {
                    String s = line.trim();
                    if (s.isEmpty() || s.startsWith("#") || !s.contains("=")) continue;
                    int eq = s.indexOf('=');
                    String k = s.substring(0, eq).trim();
                    String v = s.substring(eq + 1).trim();
                    values.put(k, v);
                    original.put(k, v);
                }
            } catch (Exception e) {
                Log.warn("读取 server.properties 失败: " + e.getMessage());
            }
        } else {
            // 没有就展示一份默认配置
            String[] defaults = {"server-port=25565", "motd=A Minecraft Server",
                    "max-players=20", "online-mode=true", "gamemode=survival",
                    "difficulty=easy", "level-name=world", "pvp=true"};
            for (String d : defaults) {
                int eq = d.indexOf('=');
                values.put(d.substring(0, eq), d.substring(eq + 1));
                original.put(d.substring(0, eq), d.substring(eq + 1));
            }
        }
        final List<String> linesForSave = rawLines;

        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 0, 12, 0));

        Label head = sectionTitle("服务器配置（server.properties）");
        Label note = new Label(existed ? "修改后点底部「保存」，重启服务器生效。"
                : "这个服务器还没有 server.properties，保存后会按当前内容创建。");
        note.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        note.setWrapText(true);

        VBox rows = new VBox(8);
        Map<String, TextField> fields = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : values.entrySet()) {
            rows.getChildren().add(propRow(e.getKey(), e.getValue(), fields));
        }
        if (values.isEmpty()) {
            Label none = new Label("配置文件里没有可编辑的项目");
            none.getStyleClass().add("muted");
            rows.getChildren().add(none);
        }

        // 添加配置项
        HBox addRow = new HBox(8);
        addRow.setAlignment(Pos.CENTER_LEFT);
        TextField newKey = new TextField();
        newKey.setPromptText("配置项名称");
        newKey.setPrefWidth(170);
        TextField newVal = new TextField();
        newVal.setPromptText("配置值");
        newVal.setPrefWidth(170);
        Button add = new Button("添加配置项");
        add.getStyleClass().add("btn-default");
        add.setOnAction(e -> {
            String k = newKey.getText() == null ? "" : newKey.getText().trim();
            if (k.isEmpty()) return;
            String v = newVal.getText() == null ? "" : newVal.getText().trim();
            if (!fields.containsKey(k)) {
                values.put(k, v);
                rows.getChildren().add(propRow(k, v, fields));
            } else {
                fields.get(k).setText(v);
            }
            newKey.clear();
            newVal.clear();
        });
        addRow.getChildren().addAll(new Label("新配置项:"), newKey, newVal, add);

        Button save = new Button("保存");
        save.getStyleClass().add("btn-primary");
        save.setOnAction(e -> {
            // 收集当前所有值
            for (Map.Entry<String, TextField> fe : fields.entrySet()) {
                values.put(fe.getKey(), fe.getValue().getText() == null
                        ? "" : fe.getValue().getText().trim());
            }
            List<String> out = new ArrayList<>();
            List<String> written = new ArrayList<>();
            for (String line : linesForSave) {
                String s = line.trim();
                if (s.isEmpty() || s.startsWith("#") || !s.contains("=")) {
                    out.add(line);
                    continue;
                }
                int eq = s.indexOf('=');
                String k = s.substring(0, eq).trim();
                if (values.containsKey(k)) {
                    out.add(k + "=" + values.get(k));
                    written.add(k);
                } else {
                    out.add(line);
                }
            }
            // 新增的项追加到末尾
            for (Map.Entry<String, String> e2 : values.entrySet()) {
                if (!written.contains(e2.getKey())) {
                    out.add(e2.getKey() + "=" + e2.getValue());
                }
            }
            try {
                Files.createDirectories(dir);
                Files.writeString(props, String.join("\n", out) + "\n",
                        StandardCharsets.UTF_8);
                window.setStatus("已保存 server.properties（重启服务器后生效）");
                Log.info("已保存 server.properties: " + props);
            } catch (Exception ex) {
                alert(Alert.AlertType.ERROR, "保存失败:\n" + ex.getMessage());
            }
        });

        HBox foot = new HBox(8, spacer(), save);
        foot.setAlignment(Pos.CENTER_RIGHT);
        foot.setPadding(new Insets(4, 0, 0, 0));

        body.getChildren().addAll(head, note, rows, addRow, foot);
        return scroll(body);
    }

    private Node propRow(String key, String value, Map<String, TextField> fields) {
        VBox box = new VBox(3);
        HBox row = new HBox(10);
        row.setAlignment(Pos.CENTER_LEFT);
        Label k = new Label(key);
        k.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT + ";");
        k.setPrefWidth(180);
        TextField f = new TextField(value);
        f.setStyle("-fx-font-size: 12.5px;");
        HBox.setHgrow(f, Priority.ALWAYS);
        f.setMaxWidth(Double.MAX_VALUE);
        row.getChildren().addAll(k, f);
        fields.put(key, f);
        box.getChildren().add(row);
        String hint = PROP_HINTS.get(key);
        if (hint != null) {
            Label h = new Label("注: " + hint);
            h.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            h.setWrapText(true);
            box.getChildren().add(h);
        }
        return box;
    }

    // ================= 实例设置 =================

    private Node buildInstance() {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 0, 12, 0));
        body.getChildren().add(sectionTitle("实例设置"));

        Path jar = findJar();
        Label info = new Label(
                "服务器：" + serverId + "\n"
                        + "目录：" + dir + "\n"
                        + "核心文件：" + (jar == null ? "(未找到 jar)" : jar.getFileName()) + "\n"
                        + "状态：" + (manager.isRunning() ? "运行中" : "已关闭") + "\n"
                        + "EULA：" + (ServerManager.eulaAccepted(dir) ? "已同意" : "未同意"));
        info.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT + ";");
        info.setWrapText(true);

        TextField maxField = new TextField(
                fallback(config.getString("server_max_mem"), "2G"));
        maxField.setPrefWidth(100);
        TextField minField = new TextField(
                fallback(config.getString("server_min_mem"), "1G"));
        minField.setPrefWidth(100);
        HBox memRow = new HBox(8, new Label("最大内存:"), maxField,
                new Label("初始内存:"), minField);
        memRow.setAlignment(Pos.CENTER_LEFT);
        Label memNote = new Label("例：2G、512M。改完保存后，下次启动服务器生效。");
        memNote.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

        Label javaLbl = new Label("服务器 Java：检测中...");
        javaLbl.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        javaLbl.setWrapText(true);
        // 探测 Java 会启动进程，放后台，避免点开「实例设置」时卡顿
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            JavaManager.JavaInfo found = null;
            try {
                found = JavaManager.pickBest(JavaManager.detectAll(), 17);
            } catch (Exception ignored) {
            }
            final JavaManager.JavaInfo picked = found;
            final String text = "服务器 Java："
                    + (picked == null ? "未检测到 Java 17+（启动时会用 PATH 里的 java）"
                    : picked.path() + "（Java " + picked.major() + "）");
            Platform.runLater(() -> javaLbl.setText(text));
        });

        Button save = new Button("保存");
        save.getStyleClass().add("btn-primary");
        save.setOnAction(e -> {
            String mx = maxField.getText().trim();
            String mn = minField.getText().trim();
            if (!validMem(mx) || !validMem(mn)) {
                alert(Alert.AlertType.WARNING, "内存格式不对，示例：2G、512M");
                return;
            }
            config.set("server_max_mem", mx).set("server_min_mem", mn).save();
            window.setStatus("已保存服务器内存设置（重启服务器后生效）");
        });

        Button openDir = new Button("打开服务器目录");
        openDir.getStyleClass().add("btn-default");
        openDir.setOnAction(e -> openFolder(dir));

        Button openStart = new Button("打开启动脚本");
        openStart.getStyleClass().add("btn-default");
        openStart.setOnAction(e -> {
            Path bat = dir.resolve(isWindows() ? "start.bat" : "start.sh");
            if (Files.isRegularFile(bat)) openFolder(bat.getParent());
            else alert(Alert.AlertType.INFORMATION, "还没有启动脚本，先启动一次服务器或重新安装");
        });

        HBox buttons = new HBox(8, openDir, openStart);
        body.getChildren().addAll(info, new Label("—"), memRow, memNote, javaLbl, buttons,
                new HBox(8, spacer(), save));
        return scroll(body);
    }

    // ================= 插件 / 模组 =================

    private Node buildPluginMods() {
        VBox body = new VBox(14);
        body.setPadding(new Insets(0, 0, 12, 0));
        String[] sv = serverTypeAndVersion();
        String type = sv[0];
        boolean pluginServer = isPluginServer(type);
        boolean modServer = isModServer(type);

        HBox head = new HBox(8);
        head.setAlignment(Pos.CENTER_LEFT);
        head.getChildren().add(sectionTitle("插件 / 模组"));
        Region sp = new Region();
        HBox.setHgrow(sp, Priority.ALWAYS);
        head.getChildren().add(sp);
        if (pluginServer) {
            Button dl = new Button("下载插件");
            dl.getStyleClass().add("btn-primary");
            dl.setStyle("-fx-padding: 5 16 5 16; -fx-font-size: 12px;");
            dl.setOnAction(e -> openDownloadBrowser(true));
            head.getChildren().add(dl);
        }
        if (modServer) {
            Button dl = new Button("下载模组");
            dl.getStyleClass().add("btn-primary");
            dl.setStyle("-fx-padding: 5 16 5 16; -fx-font-size: 12px;");
            dl.setOnAction(e -> openDownloadBrowser(false));
            head.getChildren().add(dl);
        }
        String model = pluginServer ? "插件" : (modServer ? "模组" : "");
        Label hint = new Label(model.isEmpty()
                ? "服务端类型：" + (type.isBlank() ? "未知" : type)
                        + " · 原版服务端不支持插件或模组"
                : "服务端类型：" + type + " · 支持从 Modrinth 下载"
                        + model + "到 " + (pluginServer ? "plugins" : "mods") + " 目录");
        hint.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        hint.setWrapText(true);

        body.getChildren().addAll(head, hint,
                buildFileList("插件（plugins）", dir.resolve("plugins")),
                buildFileList("模组（mods）", dir.resolve("mods")));
        return scroll(body);
    }

    /** 读 server_info.json 里的服务端类型和 MC 版本，缺失时从目录名推断 */
    private String[] serverTypeAndVersion() {
        String type = "", ver = "";
        Path info = dir.resolve("server_info.json");
        if (Files.isRegularFile(info)) {
            try {
                var node = com.simplemc.launcher.util.Http.MAPPER.readTree(
                        Files.readString(info, StandardCharsets.UTF_8));
                type = node.path("type").asText("");
                ver = node.path("mc_version").asText("");
            } catch (Exception e) {
                Log.warn("读取 server_info.json 失败: " + e.getMessage());
            }
        }
        if (type.isBlank()) {
            int dash = serverId.indexOf('-');
            if (dash > 0) {
                type = serverId.substring(0, dash);
                if (ver.isBlank()) ver = serverId.substring(dash + 1);
            }
        }
        return new String[]{type, ver};
    }

    private static boolean isPluginServer(String type) {
        String t = type == null ? "" : type.toLowerCase();
        return t.equals("paper") || t.equals("purpur") || t.equals("spigot")
                || t.equals("leaves") || t.equals("folia") || t.equals("velocity")
                || t.equals("bungeecord");
    }

    private static boolean isModServer(String type) {
        String t = type == null ? "" : type.toLowerCase();
        return t.equals("fabric") || t.equals("quilt");
    }

    /** 在右侧内容区打开 Modrinth 浏览器（下载插件或模组到服务器目录） */
    private void openDownloadBrowser(boolean pluginMode) {
        String[] sv = serverTypeAndVersion();
        String loader = ServerContentBrowser.loaderFor(sv[0]);
        ServerContentBrowser browser = new ServerContentBrowser(
                window, config, serverId, dir, sv[0], sv[1], pluginMode, loader,
                () -> switchTo("插件 · 模组"));
        content.setCenter(browser.root());
    }

    private Node buildFileList(String title, Path folder) {
        VBox box = new VBox(8);
        HBox head = new HBox(8);
        head.setAlignment(Pos.CENTER_LEFT);
        Label t = new Label(title);
        t.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: " + Theme.TEXT + ";");

        List<Path> files = new ArrayList<>();
        if (Files.isDirectory(folder)) {
            try (var s = Files.list(folder)) {
                s.filter(Files::isRegularFile).sorted(java.util.Comparator.comparing(
                        p -> p.getFileName().toString().toLowerCase())).forEach(files::add);
            } catch (Exception ignored) {
            }
        }
        Button open = new Button("打开文件夹");
        open.getStyleClass().add("btn-default");
        open.setOnAction(e -> {
            if (Files.isDirectory(folder)) openFolder(folder);
            else alert(Alert.AlertType.INFORMATION, "目录不存在：" + folder
                    + "\n服务器首次启动或安装后才会出现。");
        });
        head.getChildren().addAll(t, new Label("（" + files.size() + "）"), spacer(), open);
        box.getChildren().add(head);

        if (files.isEmpty()) {
            Label none = new Label("暂无文件");
            none.getStyleClass().add("muted");
            box.getChildren().add(none);
        } else {
            for (Path f : files) {
                Label name = new Label(f.getFileName().toString());
                name.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT + ";");
                name.setPadding(new Insets(3, 8, 3, 8));
                box.getChildren().add(name);
            }
        }
        Label note = new Label("插件/模组变动需要重启服务器生效。");
        note.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        box.getChildren().add(note);
        return box;
    }

    // ================= 更多功能 =================

    private Node buildMore() {
        VBox body = new VBox(12);
        body.setPadding(new Insets(0, 0, 12, 0));
        body.getChildren().add(sectionTitle("更多功能"));

        Button openDir = new Button("打开服务器目录");
        openDir.getStyleClass().add("btn-default");
        openDir.setOnAction(e -> openFolder(dir));

        Button openProps = new Button("打开 server.properties");
        openProps.getStyleClass().add("btn-default");
        openProps.setOnAction(e -> {
            Path p = dir.resolve("server.properties");
            if (Files.isRegularFile(p)) openFolder(p.getParent());
            else alert(Alert.AlertType.INFORMATION, "还没有 server.properties（可在「服务器配置」里保存生成）");
        });

        Button openEula = new Button("打开 eula.txt 目录");
        openEula.getStyleClass().add("btn-default");
        openEula.setOnAction(e -> openFolder(dir));

        Button copyCmd = new Button("复制启动命令");
        copyCmd.getStyleClass().add("btn-default");
        copyCmd.setOnAction(e -> {
            Path jar = findJar();
            String mx = fallback(config.getString("server_max_mem"), "2G");
            String mn = fallback(config.getString("server_min_mem"), "1G");
            String cmd = "java -Xmx" + mx + " -Xms" + mn + " -jar "
                    + (jar == null ? "server.jar" : jar.getFileName()) + " nogui";
            ClipboardContent cc = new ClipboardContent();
            cc.putString(cmd);
            Clipboard.getSystemClipboard().setContent(cc);
            window.setStatus("已复制启动命令");
        });

        Button viewLog = new Button("打开日志文件夹");
        viewLog.getStyleClass().add("btn-default");
        viewLog.setOnAction(e -> {
            Path logs = dir.resolve("logs");
            if (Files.isDirectory(logs)) openFolder(logs);
            else alert(Alert.AlertType.INFORMATION, "还没有日志目录，服务器启动过后才会有");
        });

        body.getChildren().addAll(openDir, openProps, openEula, copyCmd, viewLog);
        return scroll(body);
    }

    // ================= 工具 =================

    private Path findJar() {
        try (var s = Files.list(dir)) {
            return s.filter(Files::isRegularFile)
                    .filter(p -> p.getFileName().toString().toLowerCase().endsWith(".jar"))
                    .filter(p -> !p.getFileName().toString().toLowerCase().startsWith("forge")
                            || p.getFileName().toString().toLowerCase().contains("server"))
                    .sorted(java.util.Comparator.comparing(
                            p -> p.getFileName().toString()))
                    .findFirst().orElse(null);
        } catch (Exception e) {
            return null;
        }
    }

    private static String fallback(String s, String def) {
        return (s == null || s.isBlank()) ? def : s;
    }

    private static boolean validMem(String s) {
        return s != null && s.matches("(?i)^\\d+\\s*[mg]$");
    }

    private static boolean isWindows() {
        return System.getProperty("os.name", "").toLowerCase().contains("win");
    }

    private void openFolder(Path p) {
        try {
            if (isWindows()) {
                new ProcessBuilder("explorer", p.toAbsolutePath().toString()).start();
            } else if (System.getProperty("os.name", "").toLowerCase().contains("mac")) {
                new ProcessBuilder("open", p.toAbsolutePath().toString()).start();
            } else {
                new ProcessBuilder("xdg-open", p.toAbsolutePath().toString()).start();
            }
        } catch (Exception e) {
            alert(Alert.AlertType.ERROR, "打开文件夹失败:\n" + e.getMessage());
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
