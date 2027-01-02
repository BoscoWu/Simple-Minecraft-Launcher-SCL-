package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.FrpRunner;
import com.simplemc.launcher.core.TunnelApi;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CompletableFuture;

/**
 * 内网穿透页：OpenFRP / ME Frp / MSL Frp 的隧道管理。
 *
 * <p>本页做的是「面板」的事：查看账号、隧道、节点，创建和删除隧道。
 * 真正的转发需要 frpc，本页只负责把连接地址给你。</p>
 */
public final class TunnelPage {

    private final MainWindow window;
    private final Config config;

    private final BorderPane root = new BorderPane();
    private final VBox tunnelListBox = new VBox(6);
    private final Label statusLabel = new Label("");
    private final TextArea logArea = new TextArea();
    private final Label creditLabel = new Label("");
    private final Label addressLabel = new Label();
    private final Button copyAddressBtn = new Button("复制地址");
    private HBox addressRow;
    private String addressKey = "";
    private List<TunnelApi.Tunnel> lastTunnels = List.of();
    /** 已启动隧道的连接地址缓存（列表接口不返回地址时用配置里的 serverAddr/remotePort） */
    private final Map<String, String> runningAddresses = new ConcurrentHashMap<>();
    private ComboBox<TunnelApi.Provider> providerCombo;
    private TextField tokenField;
    private TextField userField;
    private PasswordField passField;
    private ComboBox<TunnelApi.Node> nodeCombo;
    private TextField nameField;
    private TextField localPortField;
    private TextField remotePortField;
    private Button loginBtn;

    public TunnelPage(MainWindow window, Config config) {
        this.window = window;
        this.config = config;
        build();
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        VBox page = new VBox(10);
        page.setPadding(new Insets(14));

        // ---------- 服务商 + 凭证 ----------
        HBox providerRow = new HBox(8);
        providerRow.setAlignment(Pos.CENTER_LEFT);
        providerRow.getChildren().add(new Label("服务商:"));
        providerCombo = new ComboBox<>();
        providerCombo.getItems().addAll(TunnelApi.Provider.values());
        providerCombo.setValue(TunnelApi.Provider.OPENFRP);
        providerCombo.setPrefWidth(120);
        providerRow.getChildren().add(providerCombo);

        loginBtn = new Button("账号登录");
        loginBtn.getStyleClass().add("btn-default");
        loginBtn.setOnAction(e -> doLogin());
        providerRow.getChildren().add(loginBtn);

        userField = new TextField();
        userField.setPromptText("OpenFRP 用户名/邮箱");
        userField.setPrefWidth(160);
        passField = new PasswordField();
        passField.setPromptText("密码");
        passField.setPrefWidth(110);
        providerRow.getChildren().addAll(userField, passField);

        tokenField = new TextField();
        tokenField.setPromptText("访问 Token / Authorization");
        tokenField.setPrefWidth(240);
        providerRow.getChildren().add(tokenField);

        Button loadBtn = new Button("加载");
        loadBtn.getStyleClass().add("btn-primary");
        loadBtn.setOnAction(e -> doLoad());
        providerRow.getChildren().add(loadBtn);

        page.getChildren().add(providerRow);

        statusLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        page.getChildren().add(statusLabel);

        // 连接地址卡片：隧道启动后显示，带复制按钮
        addressRow = new HBox(8);
        addressRow.setAlignment(Pos.CENTER_LEFT);
        addressRow.setPadding(new Insets(8, 10, 8, 10));
        addressRow.setStyle("-fx-background-color: white; -fx-background-radius: 8;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 8;");
        Label addrTitle = new Label("连接地址");
        addrTitle.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        addressLabel.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        copyAddressBtn.getStyleClass().add("btn-default");
        copyAddressBtn.setStyle("-fx-padding: 3 12 3 12; -fx-font-size: 12px;");
        copyAddressBtn.setOnAction(e -> {
            String a = addressLabel.getText();
            if (a != null && !a.isBlank() && !a.startsWith("暂未")) {
                ClipboardContent cc = new ClipboardContent();
                cc.putString(a.trim());
                Clipboard.getSystemClipboard().setContent(cc);
                window.setStatus("已复制连接地址");
            }
        });
        Region addrSpacer = new Region();
        HBox.setHgrow(addrSpacer, Priority.ALWAYS);
        addressRow.getChildren().addAll(addrTitle, addressLabel, addrSpacer, copyAddressBtn);
        addressRow.setVisible(false);
        addressRow.setManaged(false);
        page.getChildren().add(addressRow);

        // ---------- 创建隧道 ----------
        HBox createRow = new HBox(8);
        createRow.setAlignment(Pos.CENTER_LEFT);
        createRow.getChildren().add(new Label("节点:"));
        nodeCombo = new ComboBox<>();
        nodeCombo.setEditable(true);
        nodeCombo.setPrefWidth(200);
        createRow.getChildren().add(nodeCombo);
        createRow.getChildren().add(new Label("名称:"));
        nameField = new TextField();
        nameField.setPromptText("隧道名（英文）");
        nameField.setPrefWidth(120);
        createRow.getChildren().add(nameField);
        createRow.getChildren().add(new Label("本地端口:"));
        localPortField = new TextField("25565");
        localPortField.setPrefWidth(65);
        createRow.getChildren().add(localPortField);
        createRow.getChildren().add(new Label("远程端口:"));
        remotePortField = new TextField();
        remotePortField.setPromptText("留空自动");
        remotePortField.setPrefWidth(80);
        createRow.getChildren().add(remotePortField);
        Button createBtn = new Button("创建隧道");
        createBtn.getStyleClass().add("btn-primary");
        createBtn.setOnAction(e -> doCreate());
        createRow.getChildren().add(createBtn);
        page.getChildren().add(createRow);

        // ---------- 隧道列表 ----------
        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        tunnelListBox.setPadding(new Insets(6));
        tunnelListBox.setStyle("-fx-background-color: white; -fx-background-radius: 8;");
        scroll.setContent(tunnelListBox);
        VBox.setVgrow(scroll, Priority.ALWAYS);
        page.getChildren().add(scroll);

        // frpc 运行日志
        logArea.setEditable(false);
        logArea.setWrapText(false);
        logArea.setPrefHeight(110);
        logArea.setStyle("-fx-font-family: 'Consolas','Courier New',monospace; -fx-font-size: 11.5px;");
        logArea.setPromptText("frpc 输出会显示在这里");
        Button stopAll = new Button("停止全部隧道");
        stopAll.getStyleClass().add("btn-gray");
        stopAll.setOnAction(e -> {
            FrpRunner.stopAll();
            runningAddresses.clear();
            addressKey = "";
            hideAddress();
            setStatus("已停止全部隧道", false);
            if (!lastTunnels.isEmpty()) renderTunnels(lastTunnels);
        });
        page.getChildren().addAll(logArea, stopAll);
        Label hint = new Label("提示：创建隧道只改面板配置；实际转发需要 frpc，"
                + "这里会给出连接地址和端口。");
        hint.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        hint.setWrapText(true);
        page.getChildren().add(hint);

        creditLabel.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        page.getChildren().add(creditLabel);
        updateCredit();

        root.setCenter(page);

        // 服务商切换时调整输入控件
        providerCombo.valueProperty().addListener((o, a, b) -> {
            boolean openfrp = b == TunnelApi.Provider.OPENFRP;
            userField.setVisible(openfrp);
            userField.setManaged(openfrp);
            passField.setVisible(openfrp);
            passField.setManaged(openfrp);
            loginBtn.setVisible(openfrp);
            loginBtn.setManaged(openfrp);
            nodeCombo.getItems().clear();
            tunnelListBox.getChildren().clear();
            lastTunnels = List.of();
            addressKey = "";
            hideAddress();
            statusLabel.setText("");
            updateCredit();
            tokenField.setText(config.getString(tokenKey(b)));
            tokenField.setPromptText(openfrp ? "OpenFRP Authorization（登录后自动填入）"
                    : "访问 Token");
        });
        tokenField.setText(config.getString(tokenKey(providerCombo.getValue())));
    }

    /** 按服务商显示 API 署名（各家的使用条款都要求标注） */
    private void updateCredit() {
        TunnelApi.Provider p = providerCombo.getValue();
        if (p == null) return;
        creditLabel.setText(switch (p) {
            case OPENFRP -> "内网穿透服务：使用 OpenFrp OPENAPI 提供  ·  openfrp.net";
            case MEFRP -> "内网穿透服务：ME Frp 开放 API  ·  mefrp.com";
            default -> "本服务由 MSL 开服器提供  ·  www.mslmc.net";
        });
    }
    private String tokenKey(TunnelApi.Provider p) {
        return "frp_token_" + p.name().toLowerCase();
    }

    private String token() {
        String t = tokenField.getText() == null ? "" : tokenField.getText().trim();
        if (!t.isBlank()) {
            config.set(tokenKey(providerCombo.getValue()), t).save();
        }
        return t;
    }

    private void setStatus(String s, boolean error) {
        statusLabel.setText(s);
        statusLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                + (error ? Theme.DANGER : Theme.TEXT_MUTED) + ";");
    }

    // ---------------- 登录 ----------------

    private void doLogin() {
        String u = userField.getText() == null ? "" : userField.getText().trim();
        String pw = passField.getText() == null ? "" : passField.getText();
        if (u.isBlank() || pw.isBlank()) {
            alert(Alert.AlertType.WARNING, "请输入 OpenFRP 账号和密码");
            return;
        }
        setStatus("正在登录 OpenFRP...", false);
        CompletableFuture.runAsync(() -> {
            try {
                String auth = TunnelApi.openfrpLogin(u, pw);
                Platform.runLater(() -> {
                    tokenField.setText(auth);
                    passField.clear();
                    setStatus("登录成功", false);
                    doLoad();
                });
            } catch (Exception e) {
                Platform.runLater(() -> setStatus("登录失败: " + friendly(e), true));
            }
        });
    }

    // ---------------- 加载 ----------------

    private void doLoad() {
        TunnelApi.Provider p = providerCombo.getValue();
        String t = token();
        if (t.isBlank()) {
            setStatus("请先填写 Token（OpenFRP 可点「账号登录」）", true);
            return;
        }
        setStatus("加载中...", false);
        tunnelListBox.getChildren().setAll(new Label("加载中..."));
        CompletableFuture.runAsync(() -> {
            try {
                String info = TunnelApi.userInfo(p, t);
                List<TunnelApi.Node> nodes = TunnelApi.nodes(p, t);
                List<TunnelApi.Tunnel> tunnels = TunnelApi.list(p, t);
                Platform.runLater(() -> {
                    statusLabel.setText("账号: " + info);
                    statusLabel.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                            + Theme.TEXT_MUTED + ";");
                    nodeCombo.getItems().setAll(nodes);
                    if (!nodes.isEmpty()) nodeCombo.setValue(nodes.get(0));
                    renderTunnels(tunnels);
                });
            } catch (Exception e) {
                Platform.runLater(() -> {
                    String msg = friendly(e);
                    setStatus("加载失败: " + msg, true);
                    tunnelListBox.getChildren().setAll(new Label("加载失败: " + msg));
                });
            }
        });
    }

    private void renderTunnels(List<TunnelApi.Tunnel> tunnels) {
        lastTunnels = tunnels == null ? List.of() : tunnels;
        List<TunnelApi.Node> nodes = new ArrayList<>(nodeCombo.getItems());
        tunnelListBox.getChildren().clear();
        if (tunnels.isEmpty()) {
            Label empty = new Label("还没有隧道，可以在上面创建一条");
            empty.getStyleClass().add("muted");
            empty.setPadding(new Insets(12));
            tunnelListBox.getChildren().add(empty);
            return;
        }
        for (TunnelApi.Tunnel t : tunnels) {
            HBox row = new HBox(8);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setPadding(new Insets(6, 8, 6, 8));
            row.setStyle("-fx-background-color: " + Theme.BG
                    + "; -fx-background-radius: 6;");

            Label name = new Label(t.toString());
            name.setStyle("-fx-font-size: 13px; -fx-text-fill: " + Theme.TEXT + ";");
            name.setMaxWidth(Double.MAX_VALUE);
            VBox nameBox = new VBox(2, name);
            HBox.setHgrow(nameBox, Priority.ALWAYS);
            nameBox.setMinWidth(0);
            String rowKey = providerCombo.getValue() == null ? ""
                    : providerCombo.getValue().name() + "-" + t.id;
            String resolvedAddr = resolvedAddress(t, nodes, rowKey);
            if (!resolvedAddr.isBlank()) {
                Label addr = new Label("连接地址: " + resolvedAddr);
                addr.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.PRIMARY + ";");
                addr.setWrapText(true);
                nameBox.getChildren().add(addr);
            }

            if (!resolvedAddr.isBlank()) {
                Button copy = new Button("复制地址");
                copy.getStyleClass().add("btn-default");
                copy.setStyle("-fx-padding: 3 10 3 10; -fx-font-size: 12px;");
                final String copyAddr = resolvedAddr;
                copy.setOnAction(e -> {
                    ClipboardContent cc = new ClipboardContent();
                    cc.putString(copyAddr);
                    Clipboard.getSystemClipboard().setContent(cc);
                    window.setStatus("已复制连接地址");
                });
                row.getChildren().add(copy);
            }

            Button del = new Button("删除");
            del.getStyleClass().add("btn-danger");
            del.setStyle("-fx-padding: 3 10 3 10; -fx-font-size: 12px;");
            del.setOnAction(e -> doDelete(t));
            row.getChildren().add(del);

            row.getChildren().add(0, nameBox);
            String key = providerCombo.getValue().name() + "-" + t.id;
            boolean running = FrpRunner.isRunning(key);
            Button start = new Button(running ? "停止" : "启动");
            start.getStyleClass().add(running ? "btn-danger" : "btn-primary");
            start.setStyle("-fx-padding: 3 10 3 10; -fx-font-size: 12px;");
            start.setOnAction(e -> {
                if (FrpRunner.isRunning(key)) {
                    FrpRunner.stop(key);
                    runningAddresses.remove(key);
                    setStatus("已停止 " + t.name, false);
                    renderTunnels(tunnels);
                } else {
                    doStart(t);
                }
            });
            row.getChildren().add(0, start);
            tunnelListBox.getChildren().add(row);
        }
        // 刷新正在运行隧道的连接地址卡片
        updateRunningAddress(tunnels);
    }

    /** 从隧道信息 / 节点信息解析公开连接地址 */
    private static String tunnelAddress(TunnelApi.Tunnel t, List<TunnelApi.Node> nodes) {
        if (t == null) return "";
        String addr = t.connectAddress == null ? "" : t.connectAddress.trim();
        boolean tcp = t.type == null || t.type.isBlank() || "tcp".equalsIgnoreCase(t.type);
        if (!addr.isBlank()) {
            if (tcp && t.remotePort > 0 && !hasPort(addr)) addr = addr + ":" + t.remotePort;
            return addr;
        }
        String host = "";
        if (nodes != null) {
            for (TunnelApi.Node n : nodes) {
                if (n == null) continue;
                if ((!t.nodeId.isBlank() && t.nodeId.equals(n.id))
                        || (!t.nodeName.isBlank() && t.nodeName.equals(n.name))) {
                    host = n.host == null ? "" : n.host.trim();
                    break;
                }
            }
        }
        if (!host.isBlank() && !host.contains("无权")) {
            return host + (t.remotePort > 0 ? ":" + t.remotePort : "");
        }
        return "";
    }

    private static boolean hasPort(String addr) {
        if (addr == null) return false;
        String s = addr.trim();
        if (s.startsWith("[")) {
            int end = s.indexOf("]:");
            return end >= 0;
        }
        int i = s.lastIndexOf(':');
        if (i <= 0 || i == s.length() - 1) return false;
        for (int k = i + 1; k < s.length(); k++) {
            if (!Character.isDigit(s.charAt(k))) return false;
        }
        return true;
    }

    private void showAddress(String key, String addr) {
        addressKey = key == null ? "" : key;
        boolean known = addr != null && !addr.isBlank();
        addressLabel.setText(known ? addr.trim() : "暂未获取到连接地址，请点「加载」刷新");
        addressLabel.setStyle("-fx-font-size: 14px; -fx-font-weight: bold; -fx-text-fill: "
                + (known ? Theme.PRIMARY : Theme.TEXT_MUTED) + ";");
        copyAddressBtn.setVisible(known);
        copyAddressBtn.setManaged(known);
        addressRow.setVisible(true);
        addressRow.setManaged(true);
    }

    private void hideAddress() {
        addressRow.setVisible(false);
        addressRow.setManaged(false);
    }

    /** 优先用隧道/节点信息；取不到时用启动时从 frpc 配置解析出的地址 */
    private String resolvedAddress(TunnelApi.Tunnel t, List<TunnelApi.Node> nodes, String key) {
        String a = tunnelAddress(t, nodes);
        if (a.isBlank() && key != null) {
            a = runningAddresses.getOrDefault(key, "");
        }
        return a;
    }

    /**
     * 从 frpc 配置里解析连接地址。
     *
     * <p>ME Frp / MSL 的列表接口对 TCP 隧道经常不返回 connectAddress，
     * 但 frpc 配置里的 serverAddr + remotePort 就是实际连接地址；
     * HTTP/HTTPS 则尝试 customDomains / domain。</p>
     */
    private static String addressFromFrpcConfig(String cfg, TunnelApi.Tunnel t) {
        if (cfg == null || cfg.isBlank()) return "";
        String server = firstRegex(cfg,
                "(?im)^\\s*server_?addr(?:ess)?\\s*=\\s*\"?([^\"'\\r\\n]+?)\"?\\s*$");
        if (server == null) server = "";
        server = server.trim();
        String type = t == null || t.type == null ? "" : t.type.toLowerCase();
        if (type.isBlank()) {
            String pt = firstRegex(cfg, "(?im)^\\s*type\\s*=\\s*\"?([A-Za-z]+)");
            if (pt != null) type = pt.toLowerCase();
        }
        if (type.isBlank() || "tcp".equals(type) || "udp".equals(type)) {
            int port = t == null ? 0 : t.remotePort;
            if (port <= 0) {
                String ps = firstRegex(cfg, "(?im)^\\s*remote_?port\\s*=\\s*\"?(\\d+)");
                if (ps != null) {
                    try {
                        port = Integer.parseInt(ps);
                    } catch (Exception ignored) {
                    }
                }
            }
            if (!server.isBlank() && port > 0) return server + ":" + port;
            return "";
        }
        // HTTP / HTTPS：customDomains = ["a.com"] 或 domain = "a.com"
        String list = firstRegex(cfg, "(?is)custom_?domains\\s*=\\s*\\[([^\\]]*)\\]");
        if (list != null) {
            java.util.regex.Matcher qm = java.util.regex.Pattern
                    .compile("\"([^\"]+)\"|'([^']+)'").matcher(list);
            if (qm.find()) {
                String d = qm.group(1) != null ? qm.group(1) : qm.group(2);
                if (d != null && !d.isBlank()) return d.trim();
            }
        }
        String dom = firstRegex(cfg,
                "(?im)^\\s*(?:domain|bind_?domain)\\s*=\\s*\"?([^\"'\\r\\n\\s]+)");
        return dom == null ? "" : dom.trim();
    }

    private static String firstRegex(String text, String regex) {
        try {
            java.util.regex.Matcher m = java.util.regex.Pattern.compile(regex).matcher(text);
            if (m.find()) {
                String g = m.group(1);
                return g == null ? null : g.trim();
            }
        } catch (Exception ignored) {
        }
        return null;
    }

    private void updateRunningAddress(List<TunnelApi.Tunnel> tunnels) {
        if (providerCombo.getValue() == null || tunnels == null) return;
        List<TunnelApi.Node> nodes = new ArrayList<>(nodeCombo.getItems());
        String fallbackKey = null;
        String fallbackAddr = null;
        boolean anyRunning = false;
        for (TunnelApi.Tunnel t : tunnels) {
            String key = providerCombo.getValue().name() + "-" + t.id;
            if (!FrpRunner.isRunning(key)) continue;
            anyRunning = true;
            String a = resolvedAddress(t, nodes, key);
            if (a.isBlank()) continue;
            if (key.equals(addressKey)) {
                showAddress(key, a);
                return;
            }
            if (fallbackAddr == null) {
                fallbackKey = key;
                fallbackAddr = a;
            }
        }
        if (fallbackAddr != null) {
            showAddress(fallbackKey, fallbackAddr);
        } else if (anyRunning) {
            showAddress(addressKey, "");
        } else {
            hideAddress();
        }
    }

    private void appendLog(String line) {
        logArea.appendText(line + "\n");
    }

    /** 真正启动 frpc */
    private void doStart(TunnelApi.Tunnel t) {
        TunnelApi.Provider p = providerCombo.getValue();
        String tok = token();
        String key = p.name() + "-" + t.id;
        final List<TunnelApi.Node> nodes = new ArrayList<>(nodeCombo.getItems());
        setStatus("正在获取配置并启动 " + t.name + " ...", false);
        CompletableFuture.runAsync(() -> {
            try {
                String cfg = TunnelApi.config(p, tok, t);
                appendLogPlatform("[系统] 启动隧道 " + t.name + "，配置 " + cfg.length() + " 字符");
                FrpRunner.start(key, cfg, line -> Platform.runLater(() -> appendLog(line)));
                String resolved = tunnelAddress(t, nodes);
                if (resolved.isBlank()) resolved = addressFromFrpcConfig(cfg, t);
                final String addr = resolved;
                if (!addr.isBlank()) runningAddresses.put(key, addr);
                Platform.runLater(() -> {
                    if (!addr.isBlank()) {
                        showAddress(key, addr);
                        setStatus("已启动: " + t.name + "  ·  " + addr, false);
                    } else {
                        showAddress(key, "");
                        setStatus("已启动: " + t.name, false);
                    }
                    doLoad();
                });
            } catch (Exception ex) {
                Log.warn("启动隧道失败: " + ex.getMessage());
                Platform.runLater(() -> {
                    appendLog("[系统] 启动失败: " + friendly(ex));
                    setStatus("启动失败: " + friendly(ex), true);
                });
            }
        });
    }

    private void appendLogPlatform(String line) {
        Platform.runLater(() -> appendLog(line));
    }

    private void doCreate() {
        TunnelApi.Provider p = providerCombo.getValue();
        String t = token();
        if (t.isBlank()) {
            setStatus("请先填写 Token", true);
            return;
        }
        TunnelApi.Node node = nodeCombo.getValue();
        String nodeId = node != null ? node.id
                : nodeCombo.getEditor().getText().trim();
        String name = nameField.getText() == null ? "" : nameField.getText().trim();
        if (nodeId.isBlank()) {
            alert(Alert.AlertType.WARNING, "请先选择节点");
            return;
        }
        if (name.isBlank()) {
            alert(Alert.AlertType.WARNING, "请输入隧道名称（英文）");
            return;
        }
        int localPort = parseInt(localPortField.getText(), 25565);
        int remotePort = parseInt(remotePortField.getText(), 0);
        setStatus("正在创建隧道...", false);
        CompletableFuture.runAsync(() -> {
            try {
                TunnelApi.create(p, t, name, nodeId, localPort, remotePort);
                Platform.runLater(() -> {
                    setStatus("创建成功", false);
                    doLoad();
                });
            } catch (Exception e) {
                Platform.runLater(() -> setStatus("创建失败: " + friendly(e), true));
            }
        });
    }

    private void doDelete(TunnelApi.Tunnel tunnel) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle("删除隧道");
        a.setHeaderText("确定删除隧道「" + tunnel.name + "」？");
        a.initOwner(window.stage());
        a.showAndWait().ifPresent(bt -> {
            if (bt != ButtonType.OK && bt != ButtonType.YES) return;
            TunnelApi.Provider p = providerCombo.getValue();
            String t = token();
            CompletableFuture.runAsync(() -> {
                try {
                    TunnelApi.delete(p, t, tunnel.id);
                    Platform.runLater(() -> {
                        setStatus("已删除 " + tunnel.name, false);
                        doLoad();
                    });
                } catch (Exception e) {
                    Platform.runLater(() -> setStatus("删除失败: " + friendly(e), true));
                }
            });
        });
    }

    private static int parseInt(String s, int def) {
        try {
            return Integer.parseInt(String.valueOf(s).trim());
        } catch (Exception e) {
            return def;
        }
    }

    private static String friendly(Exception e) {
        String m = e.getMessage();
        return (m == null || m.isBlank()) ? e.getClass().getSimpleName() : m;
    }

    private void alert(Alert.AlertType type, String msg) {
        Alert a = new Alert(type);
        a.setHeaderText(null);
        a.setContentText(msg);
        a.initOwner(window.stage());
        a.showAndWait();
    }
}
