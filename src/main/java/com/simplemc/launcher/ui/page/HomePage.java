package com.simplemc.launcher.ui.page;

import com.simplemc.launcher.core.AccountManager;
import com.simplemc.launcher.core.DownloadTaskManager;
import com.simplemc.launcher.core.GameLauncher;
import com.simplemc.launcher.core.InstanceManager;
import com.simplemc.launcher.core.JavaManager;
import com.simplemc.launcher.core.VersionManager;
import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.Theme;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import javafx.application.Platform;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.text.Font;

import java.io.InputStream;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;


public final class HomePage {

    private final MainWindow window;
    private final Config config;
    private final VersionManager versionManager;
    private final GameLauncher gameLauncher;

    private final BorderPane root = new BorderPane();
    private final Label playerName = new Label();
    private TextField playerNameField;
    private final Label playerStatus = new Label();
    
    private final Label playerNameReadOnly = new Label();
    
    
    private static final double AVATAR_FACE_SIZE = 96;
    private static final double AVATAR_HAT_SIZE = 112;
    private final javafx.scene.canvas.Canvas avatarCanvas =
            new javafx.scene.canvas.Canvas(AVATAR_HAT_SIZE, AVATAR_HAT_SIZE);
    private Image avatarFaceImage;
    private Image avatarHatImage;
    private volatile int avatarRequestSeq;
    private final Label versionLabel = new Label();
    private final Label welcomeTitle = new Label("欢迎使用极简 MC 启动器");
    private final Label versionInfo = new Label();
    private final Label gameDirInfo = new Label();
    private final Button launchBtn = new Button("启动游戏");

    private AccountManager.Account account;
    
    private volatile AccountManager.Account premiumAccountCache;
    
    private AccountManager.Session premiumSession;
    
    private com.simplemc.launcher.core.YggdrasilAuth.Account thirdPartyAccount;
    
    private javafx.scene.control.Dialog<?> profileDialog;
    private VBox profileListBox;
    
    private javafx.animation.Timeline sessionTimer;
    
    private boolean sessionCheckRunning;
    
    private javafx.scene.control.Dialog<Void> loginDialog;
    private Label loginStatusLabel;
    private volatile boolean gameRunning = false;
    private volatile boolean launching = false;
    private volatile boolean stopRequested = false;
    
    private final java.util.Map<String, AvatarImages> avatarCache =
            new java.util.concurrent.ConcurrentHashMap<>();

    
    private record AvatarImages(Image face, Image hat) {}

    
    private volatile GameLauncher activeLauncher;

    public HomePage(MainWindow window, Config config) {
        this.window = window;
        this.config = config;
        this.versionManager = new VersionManager(null);
        this.gameLauncher = new GameLauncher(Constants.MC_DIR);
        build();
    }

    

    


    private List<java.nio.file.Path> extraMcDirs() {
        List<java.nio.file.Path> out = new ArrayList<>();
        String raw = config.getString("extra_mc_dirs");
        if (raw == null || raw.isBlank()) return out;
        for (String line : raw.split("\\R")) {
            String s = line.trim();
            if (s.isEmpty()) continue;
            try {
                java.nio.file.Path p = java.nio.file.Path.of(s);
                if (Files.isDirectory(p) && !out.contains(p)
                        && !p.equals(Constants.MC_DIR)) {
                    out.add(p);
                }
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private void saveExtraMcDirs(List<java.nio.file.Path> dirs) {
        StringBuilder sb = new StringBuilder();
        for (java.nio.file.Path p : dirs) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(p.toAbsolutePath());
        }
        config.set("extra_mc_dirs", sb.toString()).save();
    }

    
    private List<java.nio.file.Path> allMcDirs() {
        List<java.nio.file.Path> out = new ArrayList<>();
        out.add(Constants.MC_DIR);
        out.addAll(extraMcDirs());
        return out;
    }

    
    private static List<String> versionsIn(java.nio.file.Path mcDir) {
        List<String> out = new ArrayList<>();
        java.nio.file.Path vdir = mcDir.resolve("versions");
        if (!Files.isDirectory(vdir)) return out;
        try (var s = Files.list(vdir)) {
            s.filter(Files::isDirectory).forEach(d -> {
                String id = d.getFileName().toString();
                if (Files.isRegularFile(d.resolve(id + ".json"))) out.add(id);
            });
        } catch (Exception ignored) {
        }
        out.sort(String.CASE_INSENSITIVE_ORDER);
        return out;
    }

    
    private java.nio.file.Path currentMcDir() {
        String raw = config.getString("current_mc_dir");
        if (raw != null && !raw.isBlank()) {
            try {
                java.nio.file.Path p = java.nio.file.Path.of(raw);
                if (Files.isDirectory(p)) return p;
            } catch (Exception ignored) {
            }
        }
        return Constants.MC_DIR;
    }

    
    private static com.fasterxml.jackson.databind.JsonNode readVersionJsonIn(
            java.nio.file.Path mcDir, String versionId) throws Exception {
        java.nio.file.Path json = mcDir.resolve("versions").resolve(versionId)
                .resolve(versionId + ".json");
        return com.simplemc.launcher.util.Http.MAPPER
                .readTree(Files.readAllBytes(json));
    }

    public BorderPane root() {
        return root;
    }

    private void build() {
        
        VBox sidebar = new VBox(8);
        sidebar.getStyleClass().add("sidebar");
        sidebar.setAlignment(Pos.TOP_CENTER);

        
        
        
        playerStatus.getStyleClass().add("player-status");
        playerStatus.setWrapText(false);
        playerStatus.setTextAlignment(javafx.scene.text.TextAlignment.CENTER);
        playerStatus.setAlignment(Pos.CENTER);
        playerStatus.setMaxWidth(Double.MAX_VALUE);
        playerStatus.setPadding(new Insets(4, 0, 4, 0));
        sidebar.getChildren().add(playerStatus);

        
        StackPane avatarPane = new StackPane();
        avatarPane.setPrefSize(AVATAR_FACE_SIZE, AVATAR_FACE_SIZE);
        avatarPane.setMinSize(AVATAR_FACE_SIZE, AVATAR_FACE_SIZE);
        avatarPane.setMaxSize(AVATAR_FACE_SIZE, AVATAR_FACE_SIZE);
        
        
        avatarCanvas.setWidth(AVATAR_HAT_SIZE);
        avatarCanvas.setHeight(AVATAR_HAT_SIZE);
        avatarPane.getChildren().add(avatarCanvas);
        
        VBox.setMargin(avatarPane, new Insets(6, 0, 12, 0));
        sidebar.getChildren().add(avatarPane);

        
        
        
        playerNameField = new TextField(config.getString("username"));
        playerNameField.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;"
                + "-fx-alignment: center; -fx-pref-width: 180;");
        playerNameField.setPromptText("输入玩家名");
        playerNameField.setOnAction(e -> applyPlayerName());
        playerNameField.focusedProperty().addListener((obs, was, now) -> {
            if (!now) applyPlayerName();
        });
        playerNameReadOnly.getStyleClass().add("muted");
        playerNameReadOnly.setStyle("-fx-font-size: 15px; -fx-font-weight: bold;"
                + "-fx-text-fill: " + Theme.TEXT + ";");
        sidebar.getChildren().addAll(playerNameField, playerNameReadOnly);

        
        Button profileBtn = new Button("选择档案");
        profileBtn.getStyleClass().add("btn-default");
        profileBtn.setOnAction(e -> showProfileManager());
        sidebar.getChildren().add(profileBtn);

        Region spacer = new Region();
        VBox.setVgrow(spacer, Priority.ALWAYS);
        sidebar.getChildren().add(spacer);

        
        HBox instBtns = new HBox(8);
        instBtns.setAlignment(Pos.CENTER);
        Button instSelect = new Button("实例选择");
        instSelect.getStyleClass().add("btn-primary");
        instSelect.setOnAction(e -> showInstancePicker());
        Button instSetting = new Button("实例设置");
        instSetting.getStyleClass().add("btn-primary");
        
        instSetting.setOnAction(e -> {
            String vid = config.getString("current_version");
            if (vid == null || vid.isBlank()) {
                showError("还没有选择实例", "请先点「实例选择」挑一个版本，再打开实例设置。");
                return;
            }
            java.nio.file.Path md = currentMcDir();
            String base;
            String display;
            try {
                base = new com.simplemc.launcher.core.InstanceManager(md)
                        .resolveBaseVersion(vid);
                display = new com.simplemc.launcher.core.InstanceManager(md).displayName(vid);
            } catch (Exception ex) {
                base = vid;
                display = vid;
            }
            openInstanceSettings(md, vid, base, display);
        });
        instBtns.getChildren().addAll(instSelect, instSetting);
        sidebar.getChildren().add(instBtns);

        
        versionLabel.getStyleClass().add("muted");
        versionLabel.setPadding(new Insets(8, 0, 6, 0));
        sidebar.getChildren().add(versionLabel);

        
        launchBtn.getStyleClass().add("btn-launch");
        launchBtn.setMaxWidth(Double.MAX_VALUE);
        launchBtn.setOnAction(e -> doLaunch());
        sidebar.getChildren().add(launchBtn);

        root.setLeft(sidebar);

        
        VBox content = new VBox(6);
        content.setAlignment(Pos.TOP_CENTER);
        content.setPadding(new Insets(60, 20, 20, 20));

        welcomeTitle.setStyle("-fx-font-size: 26px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        versionInfo.getStyleClass().add("muted");
        gameDirInfo.getStyleClass().add("muted");

        content.getChildren().addAll(welcomeTitle, versionInfo, gameDirInfo);
        root.setCenter(content);

        refreshAccount();
        refreshVersionLabel();
        versionInfo.setText("版本: " + Constants.VERSION);
        gameDirInfo.setText("游戏目录: " + Constants.MC_DIR);

        
        restorePremiumSession();
        startSessionWatcher();
    }

    
    public void refreshAccount() {
        String name = config.getString("username");
        if (name == null || name.isBlank()) name = "Steve";
        String mode = config.getString("auth_mode");

        
        String premiumName = premiumNameOrNull();
        boolean premium = premiumName != null;
        boolean third = !premium && thirdPartyAccount != null
                && thirdPartyAccount.username != null
                && !thirdPartyAccount.username.isBlank();

        if (premium) {
            name = premiumName;
            
            AccountManager.Account cached = premiumAccountCache;
            if (cached == null) cached = AccountManager.cachedAccount(premiumSession);
            if (cached != null && cached.username != null && !cached.username.isBlank()) {
                account = cached;
                premiumAccountCache = cached;
            } else {
                account = AccountManager.offline(premiumName);
                account.kind = "正版";
            }
        } else if (third) {
            name = thirdPartyAccount.username;
            account = AccountManager.offline(name);
            account.uuid = thirdPartyAccount.uuid;
            account.accessToken = thirdPartyAccount.accessToken;
            account.kind = "第三方";
        } else {
            account = AccountManager.offline(name);
            account.kind = mode.isBlank() ? "离线" : mode;
        }

        
        boolean fixed = premium || third;
        playerNameField.setVisible(!fixed);
        playerNameField.setManaged(!fixed);
        playerNameReadOnly.setVisible(fixed);
        playerNameReadOnly.setManaged(fixed);
        if (fixed) {
            playerNameReadOnly.setText(name);
        } else if (!playerNameField.isFocused()) {
            playerNameField.setText(name);
        }

        
        long leftMs = premium ? AccountManager.remainingMs(premiumSession) : 0;
        playerStatus.setText(third ? "第三方登录" : statusText(premium, name, leftMs));
        playerStatus.setStyle(fixed
                ? "-fx-text-fill: #1b7f3b; -fx-font-size: 11.5px; -fx-font-weight: bold;"
                : "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-font-size: 11.5px;");
        loadAvatar(name);
    }

    
    private String premiumNameOrNull() {
        if (premiumSession == null) return null;
        AccountManager.Account cached = AccountManager.cachedAccount(premiumSession);
        if (cached != null && cached.username != null && !cached.username.isBlank()) {
            premiumAccountCache = cached;
            return cached.username;
        }
        cached = premiumAccountCache;
        if (cached != null && cached.username != null && !cached.username.isBlank()) {
            return cached.username;
        }
        
        com.simplemc.launcher.core.AccountStore.Entry sel =
                com.simplemc.launcher.core.AccountStore.selected();
        if (sel != null && sel.isPremium() && sel.name != null && !sel.name.isBlank()) {
            return sel.name;
        }
        return null;
    }

    


    static String statusText(boolean premium, String name, long leftMs) {
        return premium ? "已登录" : "离线模式";
    }

    
    private void applyPlayerName() {
        if (playerNameField == null) return;
        String name = playerNameField.getText() == null
                ? "" : playerNameField.getText().trim();
        if (name.isBlank()) {
            
            playerNameField.setText(config.getString("username"));
            return;
        }
        
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            Alert a = new Alert(Alert.AlertType.WARNING);
            a.setTitle("名字不合法");
            a.setHeaderText(null);
            a.setContentText("玩家名只能包含字母、数字和下划线，长度 1-16。");
            a.initOwner(window.stage());
            a.showAndWait();
            playerNameField.setText(config.getString("username"));
            return;
        }
        String current = config.getString("username");
        if (name.equals(current) && "离线".equals(config.getString("auth_mode"))) {
            return;
        }
        account = AccountManager.offline(name);
        config.set("username", name).set("auth_mode", "离线").save();
        
        com.simplemc.launcher.core.AccountStore.Entry sel =
                com.simplemc.launcher.core.AccountStore.selected();
        if (sel != null && sel.isOffline()) {
            sel.name = name;
            sel.uuid = AccountManager.offlineUuid(name);
            com.simplemc.launcher.core.AccountStore.upsert(sel);
        }
        refreshAccount();
        Log.info("离线玩家名已设为: " + name);
    }

    private void loadAvatar(String name) {
        
        setAvatarImages(makePlaceholder(), null);
        final int seq = ++avatarRequestSeq;

        final com.simplemc.launcher.core.YggdrasilAuth.Account tp = thirdPartyAccount;
        final boolean third = tp != null && tp.apiRoot != null && !tp.apiRoot.isBlank()
                && tp.uuid != null && !tp.uuid.isBlank()
                && tp.username != null && !tp.username.isBlank();
        final boolean premium = premiumNameOrNull() != null;
        final String uuid = account != null && account.uuid != null ? account.uuid : "";
        final String key = third ? "tp:" + tp.apiRoot + ":" + tp.uuid
                : premium ? "premium:" + uuid + ":" + name
                : "name:" + name;
        AvatarImages cached = avatarCache.get(key);
        if (cached != null) {
            applyAvatar(cached);
            return;
        }

        CompletableFuture.runAsync(() -> {
            byte[] skin = null;
            
            if (third) {
                skin = com.simplemc.launcher.core.YggdrasilAuth.fetchSkinPng(tp);
            }
            
            if (skin == null && premium && !uuid.isBlank()) {
                skin = com.simplemc.launcher.core.YggdrasilAuth.fetchOfficialSkinPng(uuid);
            }
            
            if (skin == null) {
                skin = com.simplemc.launcher.core.YggdrasilAuth.fetchSkinByName(name);
            }
            AvatarImages imgs = skin == null ? null : splitSkin(skin);
            if (imgs == null) {
                
                byte[] def = com.simplemc.launcher.core.YggdrasilAuth.fetchDefaultSkin(
                        defaultSkinVariant(uuid));
                if (def != null) imgs = splitSkin(def);
            }
            if (imgs == null) {
                
                byte[] head = com.simplemc.launcher.core.YggdrasilAuth.fetchHeadByName(name);
                if (head != null) {
                    try {
                        Image img = new Image(new java.io.ByteArrayInputStream(head),
                                96, 96, true, true);
                        if (!img.isError()) imgs = new AvatarImages(img, null);
                    } catch (Exception ignored) {
                    }
                }
            }
            final AvatarImages result = imgs;
            if (result != null) {
                avatarCache.put(key, result);
                Platform.runLater(() -> {
                    
                    if (seq == avatarRequestSeq) applyAvatar(result);
                });
            }
        });
    }

    private void applyAvatar(AvatarImages imgs) {
        if (imgs == null) return;
        setAvatarImages(imgs.face(), imgs.hat());
    }

    private void setAvatarImages(Image face, Image hat) {
        avatarFaceImage = face;
        avatarHatImage = hat;
        drawAvatar();
    }

    


    private void drawAvatar() {
        javafx.scene.canvas.GraphicsContext gc = avatarCanvas.getGraphicsContext2D();
        double s = avatarCanvas.getWidth();
        gc.clearRect(0, 0, s, s);
        gc.setImageSmoothing(false);
        double offset = (s - AVATAR_FACE_SIZE) / 2;
        if (avatarFaceImage != null) {
            gc.drawImage(avatarFaceImage, 0, 0,
                    avatarFaceImage.getWidth(), avatarFaceImage.getHeight(),
                    offset, offset, AVATAR_FACE_SIZE, AVATAR_FACE_SIZE);
        }
        if (avatarHatImage != null) {
            gc.drawImage(avatarHatImage, 0, 0,
                    avatarHatImage.getWidth(), avatarHatImage.getHeight(),
                    0, 0, s, s);
        }
    }

    


    private static AvatarImages splitSkin(byte[] skin) {
        try {
            Image img = new Image(new java.io.ByteArrayInputStream(skin));
            if (img.isError()) return null;
            int w = (int) img.getWidth();
            int h = (int) img.getHeight();
            if (w < 32 || h < 32) return null;
            int scale = Math.max(1, w / 64);
            int unit = 8 * scale;
            if (8 * scale + unit > w || 8 * scale + unit > h) return null;
            javafx.scene.image.PixelReader pr = img.getPixelReader();
            if (pr == null) return null;
            javafx.scene.image.WritableImage face = new javafx.scene.image.WritableImage(
                    pr, 8 * scale, 8 * scale, unit, unit);
            javafx.scene.image.WritableImage hat = null;
            if (w >= 64 && h >= 32 && 40 * scale + unit <= w
                    && 8 * scale + unit <= h) {
                hat = new javafx.scene.image.WritableImage(
                        pr, 40 * scale, 8 * scale, unit, unit);
            }
            return new AvatarImages(face, hat);
        } catch (Exception e) {
            return null;
        }
    }

    
    private static String defaultSkinVariant(String uuid) {
        try {
            String id = uuid == null ? "" : uuid.replace("-", "");
            if (id.length() >= 24) {
                int a = Character.digit(id.charAt(7), 16);
                int b = Character.digit(id.charAt(15), 16);
                int c = Character.digit(id.charAt(23), 16);
                if (a >= 0 && b >= 0 && c >= 0) {
                    return ((a & 1) == 0 && (b & 1) == 0 && (c & 1) == 0) ? "Steve" : "Alex";
                }
            }
        } catch (Exception ignored) {
        }
        return "Steve";
    }

    private Image makePlaceholder() {
        
        javafx.scene.image.WritableImage img =
                new javafx.scene.image.WritableImage(8, 8);
        var writer = img.getPixelWriter();
        for (int y = 0; y < 8; y++) {
            for (int x = 0; x < 8; x++) {
                writer.setColor(x, y, (x + y) % 2 == 0
                        ? Color.web("#b8b8b8") : Color.web("#a0a0a0"));
            }
        }
        return img;
    }

    private void refreshVersionLabel() {
        String cur = config.getString("current_version");
        if (cur == null || cur.isBlank()) {
            versionLabel.setText("未选择版本");
            return;
        }
        
        
        java.nio.file.Path dir = currentMcDir();
        String display = null;
        try {
            display = com.simplemc.launcher.core.InstanceMeta.displayName(config, dir, cur);
        } catch (Exception e) {
            Log.warn("读取实例名称失败: " + e.getMessage());
        }
        if (display == null || display.isBlank()) {
            try {
                InstanceManager im = new InstanceManager(dir);
                String n = im.displayName(cur);
                if (n != null && !n.isBlank()) display = n;
            } catch (Exception e) {
                Log.warn("读取版本显示名失败: " + e.getMessage());
            }
        }
        versionLabel.setText(display == null || display.isBlank() ? cur : display);
    }

    
    public void refreshOnShow() {
        try {
            refreshVersionLabel();
        } catch (Exception e) {
            Log.warn("刷新启动页失败: " + e.getMessage());
        }
    }

    

    


    private void useOfflineName() {
        premiumSession = null;
        premiumAccountCache = null;
        AccountManager.clearSession();
        thirdPartyAccount = null;
        com.simplemc.launcher.core.YggdrasilAuth.clear();
        config.set("auth_mode", "离线").save();
        refreshAccount();
        if (playerNameField != null && playerNameField.isVisible()) {
            playerNameField.requestFocus();
            playerNameField.selectAll();
        }
        Log.info("已切换为离线模式");
    }

    


    private void doThirdPartyLogin() {
        javafx.scene.control.Dialog<Void> dlg = new javafx.scene.control.Dialog<>();
        dlg.setTitle("第三方登录（外置验证）");
        dlg.initOwner(window.stage());
        dlg.getDialogPane().getButtonTypes().setAll(
                javafx.scene.control.ButtonType.CANCEL);

        TextField apiField = new TextField(config.getString("thirdparty_api"));
        if (apiField.getText() == null || apiField.getText().isBlank()) {
            apiField.setText("https://littleskin.cn/api/yggdrasil");
        }
        apiField.setPromptText("https://littleskin.cn/api/yggdrasil");
        TextField emailField = new TextField();
        emailField.setPromptText("邮箱或用户名");
        PasswordField passField = new PasswordField();
        passField.setPromptText("密码");

        Label tip = new Label("支持所有兼容 Yggdrasil 的皮肤站（LittleSkin、Blessing Skin 等）。\n"
                + "只填皮肤站首页也行，会自动补上 /api/yggdrasil。");
        tip.setStyle("-fx-font-size: 11.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        tip.setWrapText(true);

        Label status = new Label("");
        status.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        status.setWrapText(true);

        Button login = new Button("登录");
        login.getStyleClass().add("btn-primary");

        VBox box = new VBox(8,
                new Label("验证服务器地址:"), apiField,
                new Label("邮箱/用户名:"), emailField,
                new Label("密码:"), passField,
                tip, login, status);
        box.setPadding(new Insets(10, 4, 4, 4));
        box.setPrefWidth(420);
        dlg.getDialogPane().setContent(box);

        login.setOnAction(e -> {
            String api = apiField.getText();
            String email = emailField.getText();
            String pw = passField.getText();
            status.setText("正在登录...");
            status.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            CompletableFuture.runAsync(() -> {
                try {
                    com.simplemc.launcher.core.YggdrasilAuth.Account acc =
                            com.simplemc.launcher.core.YggdrasilAuth.authenticate(api, email, pw);
                    Platform.runLater(() -> {
                        thirdPartyAccount = acc;
                        config.set("thirdparty_api", acc.apiRoot)
                                .set("username", acc.username)
                                .set("auth_mode", "第三方")
                                .save();
                        
                        com.simplemc.launcher.core.AccountStore.Entry entry =
                                new com.simplemc.launcher.core.AccountStore.Entry();
                        entry.kind = "第三方";
                        entry.name = acc.username;
                        entry.uuid = acc.uuid;
                        entry.id = acc.uuid.isBlank()
                                ? java.util.UUID.randomUUID().toString() : acc.uuid;
                        entry.email = acc.email;
                        entry.apiRoot = acc.apiRoot;
                        entry.accessToken = acc.accessToken;
                        entry.clientToken = acc.clientToken;
                        com.simplemc.launcher.core.AccountStore.upsert(entry);
                        com.simplemc.launcher.core.AccountStore.select(entry.id);
                        
                        premiumSession = null;
                        AccountManager.clearSession();
                        dlg.close();
                        refreshAccount();
                        window.setStatus("第三方登录成功: " + acc.username);
                    });
                } catch (Exception ex) {
                    Log.warn("第三方登录失败: " + ex.getMessage());
                    Platform.runLater(() -> {
                        String msg = ex.getMessage();
                        status.setText("登录失败: " + (msg == null || msg.isBlank()
                                ? ex.getClass().getSimpleName() : msg));
                        status.setStyle("-fx-font-size: 12px; -fx-text-fill: "
                                + Theme.DANGER + ";");
                    });
                }
            });
        });
        dlg.showAndWait();
    }

    


    private void doPremiumLogin() {
        CompletableFuture.runAsync(() -> {
            AccountManager.Session session;
            try {
                session = AccountManager.login(code -> Platform.runLater(
                        () -> showDeviceLoginDialog(code)));
            } catch (Exception e) {
                
                Log.error("正版登录失败", e);
                Log.warn("失败原因链: " + rootCause(e));
                closeLoginDialogQuietly();
                Platform.runLater(() -> showError("正版登录失败", friendlyAuthError(e)));
                return;
            }
            Platform.runLater(() -> onLoginSuccess(session));
        });
    }

    
    private void showDeviceLoginDialog(AccountManager.DeviceLogin code) {
        javafx.scene.control.Dialog<Void> dlg = new javafx.scene.control.Dialog<>();
        dlg.setTitle("Microsoft 正版登录");
        dlg.initOwner(window.stage());
        dlg.getDialogPane().getButtonTypes().setAll(javafx.scene.control.ButtonType.CANCEL);

        Label tip = new Label("设备码已复制到剪贴板，已自动打开浏览器登录页。"
                + "在页面上登录你的 Microsoft 账户即可，这个窗口会自己关闭。");
        tip.setStyle("-fx-font-size: 12.5px; -fx-text-fill: " + Theme.TEXT + ";");
        tip.setWrapText(true);

        Label codeLbl = new Label(code.userCode);
        codeLbl.setStyle("-fx-font-size: 26px; -fx-font-weight: bold;"
                + "-fx-text-fill: " + Theme.PRIMARY + ";");

        Label status = new Label("等待你在浏览器中完成登录…");
        status.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        status.setWrapText(true);

        Button reOpen = new Button("重新打开浏览器");
        reOpen.getStyleClass().add("btn-default");
        reOpen.setOnAction(e -> openBrowser(code.verificationUri));
        Button copy = new Button("复制设备码");
        copy.getStyleClass().add("btn-default");
        copy.setOnAction(e -> copyToClipboard(code.userCode));
        HBox acts = new HBox(8, reOpen, copy);

        VBox box = new VBox(10, tip, codeLbl, acts, status);
        box.setPadding(new Insets(10, 4, 4, 4));
        dlg.getDialogPane().setContent(box);
        dlg.getDialogPane().setPrefWidth(440);

        
        copyToClipboard(code.userCode);
        openBrowser(code.verificationUri);
        dlg.show();

        loginDialog = dlg;
        loginStatusLabel = status;
    }

    
    private void onLoginSuccess(AccountManager.Session session) {
        premiumSession = session;
        AccountManager.saveSession(session);
        AccountManager.Account acc;
        try {
            acc = AccountManager.toAccount(session);
        } catch (Exception e) {
            showError("登录成功但读取账户信息失败", e.getMessage());
            return;
        }
        premiumAccountCache = acc;
        config.set("username", acc.username)
                .set("auth_mode", "正版")
                .save();
        
        com.simplemc.launcher.core.AccountStore.Entry e =
                new com.simplemc.launcher.core.AccountStore.Entry();
        e.kind = "正版";
        e.name = acc.username;
        e.uuid = acc.uuid;
        e.id = acc.uuid.isBlank() ? java.util.UUID.randomUUID().toString() : acc.uuid;
        e.sessionJson = AccountManager.sessionToJson(session);
        com.simplemc.launcher.core.AccountStore.upsert(e);
        com.simplemc.launcher.core.AccountStore.select(e.id);
        thirdPartyAccount = null;
        closeLoginDialog();
        refreshAccount();
        Log.info("正版登录成功: " + acc.username);
    }

    
    private void closeLoginDialogQuietly() {
        Platform.runLater(() -> {
            if (loginDialog != null) {
                loginDialog.setOnHidden(null);
                loginDialog.close();
                loginDialog = null;
            }
            loginStatusLabel = null;
        });
    }

    private void closeLoginDialog() {
        if (loginDialog != null) {
            loginDialog.setOnHidden(null);
            loginDialog.close();
            loginDialog = null;
        }
        loginStatusLabel = null;
    }

    


    private static String friendlyAuthError(Throwable e) {
        if (e == null) return "未知错误";
        String raw = e.getMessage() == null ? "" : e.getMessage();
        if (raw.isBlank()) raw = e.getClass().getSimpleName();
        String name = e.getClass().getName();

        
        if (e instanceof java.util.concurrent.TimeoutException) {
            return "等待授权超时。请重新点「正版登录」，"
                    + "并在浏览器页面里完成登录（设备码有效期 15 分钟）。";
        }

        
        if (name.contains("XblRequestException")) {
            String hint = "";
            if (raw.contains("2148916233")) {
                hint = "\n\n该微软账户还没有 Xbox 档案，"
                        + "请先到 xbox.com 登录一次创建档案。";
            } else if (raw.contains("2148916238")) {
                hint = "\n\n这是未成年账户，需要家长在微软家庭组里同意。";
            } else if (raw.contains("2148916227")) {
                hint = "\n\n该账户已被 Xbox Live 封禁。";
            }
            return "Xbox Live 认证被拒绝。" + hint + "\n\n原始错误：" + raw;
        }

        
        if (name.contains("MinecraftServicesRequestException")) {
            String low = raw.toLowerCase();
            if (low.contains("404") || low.contains("not found")
                    || low.contains("does not own")) {
                return "这个微软账户没有购买 Minecraft Java 版，"
                        + "所以拿不到游戏档案。\n\n原始错误：" + raw;
            }
            return "Minecraft 服务拒绝了请求。\n\n原始错误：" + raw;
        }

        
        if (name.contains("MsaRequestException")) {
            return "微软账户认证失败。\n\n原始错误：" + raw;
        }

        
        String low = raw.toLowerCase();
        if (low.contains("timed out") || low.contains("timeout")
                || name.contains("Timeout")) {
            return "网络请求超时（可能是访问 Xbox Live / Minecraft 服务较慢）。\n"
                    + "请稍后重试；如果一直失败，"
                    + "在「设置 → 代理设置」里填上代理再试。\n\n原始错误：" + raw;
        }

        return raw;
    }

    
    private static String rootCause(Throwable e) {
        Throwable t = e;
        StringBuilder sb = new StringBuilder();
        int depth = 0;
        while (t != null && depth++ < 6) {
            sb.append(t.getClass().getSimpleName());
            String m = t.getMessage();
            if (m != null && !m.isBlank()) sb.append(": ").append(m);
            sb.append("  <-  ");
            t = t.getCause();
        }
        return sb.toString();
    }
    
    private static void copyToClipboard(String text) {
        try {
            javafx.scene.input.ClipboardContent c = new javafx.scene.input.ClipboardContent();
            c.putString(text);
            javafx.scene.input.Clipboard.getSystemClipboard().setContent(c);
        } catch (Exception e) {
            Log.warn("复制到剪贴板失败: " + e.getMessage());
        }
    }

    
    private static void openBrowser(String url) {
        try {
            if (java.awt.Desktop.isDesktopSupported()) {
                java.awt.Desktop.getDesktop().browse(java.net.URI.create(url));
                return;
            }
        } catch (Exception e) {
            Log.warn("Desktop 打开浏览器失败，尝试备用方式: " + e.getMessage());
        }
        try {
            String os = System.getProperty("os.name", "").toLowerCase();
            ProcessBuilder pb;
            if (os.contains("win")) {
                pb = new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
            } else if (os.contains("mac")) {
                pb = new ProcessBuilder("open", url);
            } else {
                pb = new ProcessBuilder("xdg-open", url);
            }
            pb.redirectErrorStream(true);
            pb.start();
        } catch (Exception e) {
            Log.warn("打开浏览器失败: " + e.getMessage());
        }
    }

    
    private void startSessionWatcher() {
        if (sessionTimer != null) return;
        javafx.animation.Timeline t = new javafx.animation.Timeline(
                new javafx.animation.KeyFrame(javafx.util.Duration.seconds(60),
                        e -> checkSession()));
        t.setCycleCount(javafx.animation.Animation.INDEFINITE);
        t.play();
        sessionTimer = t;
    }

    private void checkSession() {
        if (premiumSession == null) return;
        if (sessionCheckRunning) return;
        sessionCheckRunning = true;
        CompletableFuture.runAsync(() -> {
            try {
                
                AccountManager.Account acc = AccountManager.toAccount(premiumSession);
                premiumAccountCache = acc;
                AccountManager.saveSession(premiumSession);
                
                com.simplemc.launcher.core.AccountStore.Entry sel =
                        com.simplemc.launcher.core.AccountStore.selected();
                if (sel != null && sel.isPremium()) {
                    sel.sessionJson = AccountManager.sessionToJson(premiumSession);
                    sel.name = acc.username;
                    com.simplemc.launcher.core.AccountStore.upsert(sel);
                }
                Platform.runLater(() -> {
                    account = acc;
                    config.set("username", acc.username).save();
                    refreshAccount();
                });
            } catch (Exception ex) {
                Log.warn("会话已失效: " + ex.getMessage());
                Platform.runLater(() -> {
                    premiumSession = null;
                    premiumAccountCache = null;
                    AccountManager.clearSession();
                    config.set("auth_mode", "离线").save();
                    refreshAccount();
                });
            } finally {
                sessionCheckRunning = false;
            }
        });
    }

    
    private void restorePremiumSession() {
        com.simplemc.launcher.core.AccountStore.migrateIfNeeded(config);
        com.simplemc.launcher.core.AccountStore.Entry sel =
                com.simplemc.launcher.core.AccountStore.selected();
        if (sel != null) {
            selectEntry(sel);
            Log.info("已恢复档案: " + sel.name + "（" + sel.kindLabel() + "）");
        }
    }

    

    
    private void selectEntry(com.simplemc.launcher.core.AccountStore.Entry e) {
        if (e == null) return;
        premiumSession = null;
        premiumAccountCache = null;
        thirdPartyAccount = null;

        if (e.isPremium()) {
            AccountManager.Session s = AccountManager.sessionFromJson(e.sessionJson);
            if (s == null) s = AccountManager.loadSession();
            if (s != null) {
                premiumSession = s;
                AccountManager.saveSession(s);
                AccountManager.Account cached = AccountManager.cachedAccount(s);
                if (cached != null) {
                    premiumAccountCache = cached;
                    if (cached.username != null && !cached.username.isBlank()) {
                        e.name = cached.username;
                        e.uuid = cached.uuid;
                    }
                }
            } else {
                Log.warn("档案 " + e.name + " 的正版会话已失效");
            }
        } else if (e.isThirdParty()) {
            thirdPartyAccount = com.simplemc.launcher.core.AccountStore.toThirdParty(e);
            com.simplemc.launcher.core.YggdrasilAuth.save(thirdPartyAccount);
        } else {
            AccountManager.clearSession();
            com.simplemc.launcher.core.YggdrasilAuth.clear();
        }

        com.simplemc.launcher.core.AccountStore.select(e.id);
        config.set("username", e.name).set("auth_mode", e.kind).save();
        refreshAccount();
    }

    
    private void showProfileManager() {
        javafx.scene.control.Dialog<Void> dlg = new javafx.scene.control.Dialog<>();
        dlg.setTitle("档案管理");
        dlg.initOwner(window.stage());
        dlg.getDialogPane().getButtonTypes().setAll(
                javafx.scene.control.ButtonType.CLOSE);

        Label title = new Label("档案");
        title.setStyle("-fx-font-size: 15px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");

        VBox list = new VBox(6);
        rebuildProfileRows(list, dlg);

        Button add = new Button("＋");
        add.setStyle("-fx-background-color: transparent; -fx-border-color: "
                + Theme.BORDER + "; -fx-border-radius: 6; -fx-background-radius: 6;"
                + "-fx-font-size: 16px; -fx-min-width: 44px; -fx-min-height: 32px;"
                + "-fx-cursor: hand;");
        add.setOnAction(e -> {
            if (showNewProfileDialog()) rebuildProfileRows(list, dlg);
        });

        VBox box = new VBox(10, title, list, add);
        box.setPadding(new Insets(12, 8, 6, 8));
        box.setPrefWidth(380);
        dlg.getDialogPane().setContent(box);
        dlg.show();
    }

    private void refreshProfileManager() {
        if (profileDialog != null && profileDialog.isShowing() && profileListBox != null) {
            rebuildProfileRows(profileListBox, profileDialog);
        }
    }

    private void rebuildProfileRows(VBox list, javafx.scene.control.Dialog<?> dlg) {
        list.getChildren().clear();
        String selectedId = com.simplemc.launcher.core.AccountStore.selectedId();
        for (com.simplemc.launcher.core.AccountStore.Entry e
                : com.simplemc.launcher.core.AccountStore.all()) {
            HBox row = new HBox(8);
            row.setAlignment(Pos.CENTER_LEFT);
            row.setPadding(new Insets(6, 8, 6, 8));
            boolean isSel = e.id.equals(selectedId);
            row.setStyle("-fx-background-color: "
                    + (isSel ? Theme.PRIMARY_LIGHT : Theme.BG)
                    + "; -fx-background-radius: 6;");

            Label icon = new Label(e.isPremium() ? "👤" : (e.isThirdParty() ? "🌐" : "👤"));
            icon.setStyle("-fx-font-size: 16px;");

            VBox texts = new VBox(1);
            Label name = new Label(e.name);
            name.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                    + (isSel ? "white" : Theme.TEXT) + ";");
            Label kind = new Label(e.kindLabel());
            kind.setStyle("-fx-font-size: 11px; -fx-text-fill: "
                    + (isSel ? "#e8f0fb" : Theme.TEXT_MUTED) + ";");
            texts.getChildren().addAll(name, kind);
            HBox.setHgrow(texts, Priority.ALWAYS);

            Button edit;
            if (e.isPremium()) {
                edit = new Button("复制UUID");
                edit.setStyle("-fx-background-color: transparent; -fx-font-size: 11.5px;"
                        + "-fx-text-fill: " + (isSel ? "white" : Theme.PRIMARY)
                        + "; -fx-cursor: hand; -fx-padding: 2 2 2 2;");
                edit.setTooltip(new Tooltip("复制 UUID"));
                edit.setOnAction(ev -> {
                    ev.consume();
                    if (e.uuid == null || e.uuid.isBlank()) {
                        window.setStatus("该档案没有 UUID");
                    } else {
                        copyToClipboard(e.uuid);
                        window.setStatus("已复制 UUID");
                    }
                });
            } else {
                edit = new Button("✎");
                edit.setStyle("-fx-background-color: transparent; -fx-font-size: 13px;"
                        + "-fx-text-fill: " + (isSel ? "white" : Theme.PRIMARY)
                        + "; -fx-cursor: hand;");
                edit.setTooltip(new Tooltip("编辑"));
                edit.setOnAction(ev -> {
                    ev.consume();
                    showEditProfile(e);
                    rebuildProfileRows(list, dlg);
                });
            }

            Button del = new Button("🗑");
            del.setStyle("-fx-background-color: transparent; -fx-font-size: 13px;"
                    + "-fx-text-fill: " + (isSel ? "white" : Theme.DANGER)
                    + "; -fx-cursor: hand;");
            del.setTooltip(new Tooltip("删除档案"));
            del.setOnAction(ev -> {
                ev.consume();
                deleteProfile(e);
                rebuildProfileRows(list, dlg);
            });

            row.getChildren().addAll(icon, texts, edit, del);
            row.setOnMouseClicked(ev -> {
                selectEntry(e);
                dlg.close();
            });
            list.getChildren().add(row);
        }
        if (list.getChildren().isEmpty()) {
            Label empty = new Label("还没有档案，点下面的 ＋ 新建一个");
            empty.getStyleClass().add("muted");
            list.getChildren().add(empty);
        }
    }

    
    private void showEditProfile(com.simplemc.launcher.core.AccountStore.Entry e) {
        if (e.isOffline()) {
            TextInputDialog d = new TextInputDialog(e.name);
            d.setTitle("修改离线档案");
            d.setHeaderText("输入新的玩家名");
            d.setContentText("玩家名:");
            d.initOwner(window.stage());
            d.showAndWait().ifPresent(v -> {
                String name = v == null ? "" : v.trim();
                if (!name.matches("[A-Za-z0-9_]{1,16}")) {
                    showError("名字不合法", "玩家名只能包含字母、数字和下划线，长度 1-16。");
                    return;
                }
                e.name = name;
                e.uuid = AccountManager.offlineUuid(name);
                com.simplemc.launcher.core.AccountStore.upsert(e);
                if (e.id.equals(com.simplemc.launcher.core.AccountStore.selectedId())) {
                    selectEntry(e);
                }
            });
        } else {
            
            if (e.isPremium()) doPremiumLogin();
            else doThirdPartyLogin();
        }
    }

    private void deleteProfile(com.simplemc.launcher.core.AccountStore.Entry e) {
        Alert a = new Alert(Alert.AlertType.CONFIRMATION);
        a.setTitle("删除档案");
        a.setHeaderText("确定删除档案「" + e.name + "」？");
        a.initOwner(window.stage());
        a.showAndWait().ifPresent(bt -> {
            if (bt != ButtonType.OK && bt != ButtonType.YES) return;
            boolean wasSelected = e.id.equals(
                    com.simplemc.launcher.core.AccountStore.selectedId());
            com.simplemc.launcher.core.AccountStore.remove(e.id);
            if (wasSelected) {
                com.simplemc.launcher.core.AccountStore.Entry next =
                        com.simplemc.launcher.core.AccountStore.selected();
                if (next != null) selectEntry(next);
            }
        });
    }

    
    private boolean showNewProfileDialog() {
        javafx.scene.control.Dialog<javafx.scene.control.ButtonType> dlg =
                new javafx.scene.control.Dialog<>();
        dlg.setTitle("新建档案");
        dlg.initOwner(window.stage());

        
        javafx.scene.control.ButtonType contType =
                new javafx.scene.control.ButtonType("继续",
                        javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
        dlg.getDialogPane().getButtonTypes().setAll(
                contType, javafx.scene.control.ButtonType.CANCEL);

        Label title = new Label("新建档案 - 选择验证类型");
        title.setStyle("-fx-font-size: 17px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + ";");
        title.setMaxWidth(Double.MAX_VALUE);
        title.setAlignment(Pos.CENTER_LEFT);

        javafx.scene.control.ToggleGroup group = new javafx.scene.control.ToggleGroup();
        RadioButton rPremium = new RadioButton("正版验证");
        RadioButton rThird = new RadioButton("第三方验证");
        RadioButton rOffline = new RadioButton("离线验证");
        for (RadioButton rb : new RadioButton[]{rPremium, rThird, rOffline}) {
            rb.setToggleGroup(group);
            rb.setStyle("-fx-font-size: 13px; -fx-padding: 10 12 10 12;"
                    + "-fx-background-color: " + Theme.BG + ";"
                    + "-fx-background-radius: 6; -fx-border-color: " + Theme.BORDER_LIGHT
                    + "; -fx-border-radius: 6;");
            rb.setMaxWidth(Double.MAX_VALUE);
        }
        rOffline.setSelected(true);

        VBox box = new VBox(8, title, rPremium, rThird, rOffline);
        box.setPadding(new Insets(12, 8, 6, 8));
        box.setPrefWidth(330);
        dlg.getDialogPane().setContent(box);

        java.util.Optional<javafx.scene.control.ButtonType> res = dlg.showAndWait();
        if (res.isEmpty() || res.get() != contType) return false;

        
        
        boolean premium = rPremium.isSelected();
        boolean third = rThird.isSelected();
        Platform.runLater(() -> {
            if (premium) doPremiumLogin();
            else if (third) doThirdPartyLogin();
            else doOfflineLogin();
        });
        return true;
    }

    
    private void doOfflineLogin() {
        TextInputDialog d = new TextInputDialog(config.getString("username"));
        d.setTitle("离线验证");
        d.setHeaderText("输入玩家名（离线档案）");
        d.setContentText("玩家名:");
        d.initOwner(window.stage());
        d.showAndWait().ifPresent(v -> {
            String name = v == null ? "" : v.trim();
            if (!name.matches("[A-Za-z0-9_]{1,16}")) {
                showError("名字不合法", "玩家名只能包含字母、数字和下划线，长度 1-16。");
                return;
            }
            com.simplemc.launcher.core.AccountStore.Entry e =
                    new com.simplemc.launcher.core.AccountStore.Entry();
            e.kind = "离线";
            e.name = name;
            e.uuid = AccountManager.offlineUuid(name);
            e.id = e.uuid;
            com.simplemc.launcher.core.AccountStore.upsert(e);
            selectEntry(e);
            window.setStatus("已切换到离线档案: " + name);
        });
    }


    

    private void doLaunch() {
        if (gameRunning) {
            Alert a = new Alert(Alert.AlertType.CONFIRMATION,
                    "游戏正在运行，是否停止游戏？", ButtonType.YES, ButtonType.NO);
            a.initOwner(window.stage());
            a.showAndWait().ifPresent(bt -> {
                if (bt == ButtonType.YES) stopGameFromButton();
            });
            return;
        }
        if (launching) return;

        String versionId = config.getString("current_version");
        if (versionId == null || versionId.isBlank()) {
            showError("无法启动", "请先在「下载」页面安装一个游戏版本");
            return;
        }

        launching = true;
        launchBtn.setDisable(true);
        stopRequested = false;

        
        
        final java.nio.file.Path mcDir = currentMcDir();
        final AccountManager.Account accSnap = account;
        final AccountManager.Session premSnap = premiumSession;
        final com.simplemc.launcher.core.YggdrasilAuth.Account thirdSnap = thirdPartyAccount;
        window.setProgress("正在准备启动 " + versionId + " ...", 0.3, "");

        CompletableFuture.runAsync(() -> {
            try {
                
                int required = 17;
                try {
                    com.fasterxml.jackson.databind.JsonNode vjson =
                            readVersionJsonIn(mcDir, versionId);
                    required = JavaManager.requiredJavaMajor(versionId, vjson);
                } catch (Exception e) {
                    Log.warn("读取版本 JSON 失败，按版本号推断 Java: " + e.getMessage());
                    required = JavaManager.requiredJavaMajor(
                            new com.simplemc.launcher.core.InstanceManager(mcDir)
                                    .resolveBaseVersion(versionId));
                }
                Log.info("该版本需要 Java " + required);
                List<JavaManager.JavaInfo> javas = JavaManager.detectAll();
                JavaManager.JavaInfo java = pickUserJava(javas, required);
                if (java == null) {
                    int need = required;
                    Platform.runLater(() -> {
                        launching = false;
                        launchBtn.setDisable(false);
                        showJavaMissingError("需要 Java " + need,
                                "这个版本需要 Java " + need + "，当前没有可用的。\n\n"
                                        + "点下面的按钮会自动下载安装（约 150 MB，从 Adoptium 官方源），"
                                        + "装完再点一次「启动游戏」即可。", need);
                    });
                    return;
                }

                GameLauncher.LaunchOptions opt = new GameLauncher.LaunchOptions();
                opt.versionId = versionId;
                opt.username = accSnap != null ? accSnap.username : config.getString("username");
                opt.uuid = accSnap != null ? accSnap.uuid
                        : AccountManager.offlineUuid(opt.username);
                opt.accessToken = accSnap != null && accSnap.isPremium()
                        ? accSnap.accessToken : "0";

                
                if (premSnap != null) {
                    try {
                        AccountManager.Account fresh = AccountManager.toAccount(premSnap);
                        if (fresh != null && fresh.username != null) {
                            opt.username = fresh.username;
                            opt.uuid = fresh.uuid;
                            opt.accessToken = fresh.accessToken;
                            premiumAccountCache = fresh;
                        }
                    } catch (Exception e) {
                        Log.warn("刷新正版令牌失败（沿用现有令牌）: " + e.getMessage());
                    }
                }

                
                if (thirdSnap != null && thirdSnap.username != null
                        && !thirdSnap.username.isBlank()) {
                    opt.username = thirdSnap.username;
                    opt.uuid = thirdSnap.uuid;
                    opt.accessToken = thirdSnap.accessToken;
                    opt.thirdParty = true;
                    try {
                        opt.authlibJar = com.simplemc.launcher.core.YggdrasilAuth
                                .ensureInjector().toAbsolutePath().toString();
                        opt.authlibServer = thirdSnap.apiRoot;
                        opt.authlibPrefetched = com.simplemc.launcher.core.YggdrasilAuth
                                .prefetched(thirdSnap);
                        Log.info("第三方登录: " + thirdSnap.username
                                + " @ " + thirdSnap.apiRoot);
                    } catch (Exception e) {
                        Log.warn("准备 authlib-injector 失败: " + e.getMessage());
                        if (e instanceof InterruptedException) Thread.currentThread().interrupt();
                    }
                }

                
                var iopts = com.simplemc.launcher.core.InstanceMeta.options(config, mcDir, versionId);
                String instMax = iopts.get("max_mem");
                String instMin = iopts.get("min_mem");
                opt.maxMemMb = parseIntSafe(
                        instMax != null ? instMax : config.getString("max_mem"), 2048);
                opt.minMemMb = parseIntSafe(
                        instMin != null ? instMin : config.getString("min_mem"), 1024);
                if (instMax != null) {
                    Log.info("内存使用实例设置: Xmx=" + opt.maxMemMb + "MB, Xms="
                            + opt.minMemMb + "MB");
                }

                
                String instJava = iopts.get("java");
                if (instJava != null && !instJava.isBlank()
                        && Files.isRegularFile(Path.of(instJava))) {
                    opt.javaPath = instJava;
                    Log.info("Java 使用实例设置: " + instJava);
                } else {
                    opt.javaPath = java.path();
                }

                opt.jvmArgs = config.getString("jvm_args");
                opt.gameArgs = config.getString("game_args");

                String instTitle = iopts.get("window_title");
                opt.windowTitle = (instTitle != null && !instTitle.isBlank())
                        ? instTitle : config.getString("window_title");

                
                String isoSetting = iopts.getOrDefault("isolate",
                        config.getString("isolate_versions"));
                opt.isolate = !"false".equalsIgnoreCase(isoSetting);
                Log.info("版本隔离: " + (opt.isolate ? "开启" : "关闭")
                        + (iopts.containsKey("isolate") ? "（实例设置）" : "（全局设置）"));

                
                GameLauncher launcher = mcDir.equals(Constants.MC_DIR)
                        ? gameLauncher : new GameLauncher(mcDir);
                activeLauncher = launcher;
                Platform.runLater(() -> window.setProgress(
                        "正在启动 " + versionId + " ...", 0.6, ""));
                final long launchStartMs = System.currentTimeMillis();
                Process p = launcher.launch(opt);
                Platform.runLater(() -> {
                    launching = false;
                    setGameRunning(true);
                    window.setProgress("游戏运行中", 1.0, "");
                    window.setStatus("游戏运行中");
                });
                
                int code = exitCodeForStop(p.waitFor());
                final boolean stoppedByUser = stopRequested;
                final boolean gameCrashed = !stoppedByUser && (code != 0
                        || com.simplemc.launcher.core.AiLogAnalyzer.hasRecentCrashReport(
                                config, mcDir, launchStartMs));
                Log.info("游戏已退出 (code " + code + ")");
                
                
                final int needJava = detectJavaTooOld(code, mcDir);
                final int exitCode = code;
                Platform.runLater(() -> {
                    setGameRunning(false);
                    stopRequested = false;
                    window.setProgress("游戏已退出 (code " + exitCode + ")", 0, "0%");
                    window.setStatus("就绪");
                    if (needJava > 0) {
                        showJavaMissingError("无法启动",
                                "游戏是用 Java " + needJava + " 编译的，当前 Java 版本过低。\n\n"
                                        + "点击下面的按钮下载安装 Java " + needJava + "。",
                                needJava);
                    } else if (gameCrashed) {
                        maybeAutoAnalyze(mcDir, exitCode != 0
                                ? "游戏异常退出 (code " + exitCode + ")"
                                : "检测到新的游戏崩溃报告");
                    }
                });
            } catch (Exception e) {
                Log.error("启动失败", e);
                Platform.runLater(() -> {
                    launching = false;
                    if (!gameRunning) launchBtn.setDisable(false);
                    window.setProgress("启动失败", 0, "0%");
                    String msg = String.valueOf(e.getMessage());

                    
                    int need = extractNeedJava(msg);
                    if (msg.contains("该版本需要 Java") && need > 0) {
                        showJavaMissingError("无法启动", msg, need);
                        return;
                    }

                    
                    
                    int fromClassVer = javaMajorFromClassVersion(msg);
                    if (msg.contains("UnsupportedClassVersionError") && fromClassVer > 0) {
                        showJavaMissingError("无法启动",
                                "游戏是用 Java " + fromClassVer + " 编译的，"
                                        + "当前 Java 版本过低。\n\n点击下面的按钮自动下载安装。",
                                fromClassVer);
                        return;
                    }

                    showError("启动失败", msg);
                    maybeAutoAnalyze(mcDir, "启动失败: " + msg);
                });
            }
        });
    }

    private void setGameRunning(boolean running) {
        gameRunning = running;
        
        launchBtn.setText("启动游戏");
        launchBtn.setDisable(running);
        window.setGameStopVisible(running, this::stopGameFromButton);
    }

    
    private void stopGameFromButton() {
        if (!gameRunning) return;
        stopRequested = true;
        window.setStatus("正在停止游戏...");
        final GameLauncher launcher = activeLauncher != null && activeLauncher.isRunning()
                ? activeLauncher : gameLauncher;
        CompletableFuture.runAsync(() -> {
            try {
                launcher.stop();
            } catch (Exception e) {
                Log.warn("停止游戏失败: " + e.getMessage());
            }
        });
    }

    
    private int exitCodeForStop(int rawCode) {
        return stopRequested ? 0 : rawCode;
    }

    
    private void maybeAutoAnalyze(java.nio.file.Path mcDir, String reason) {
        try {
            com.simplemc.launcher.ui.ErrorAnalysisDialog.show(window, config, mcDir, reason);
        } catch (Exception e) {
            Log.warn("启动错误日志分析失败: " + e.getMessage());
        }
    }

    

    


    private void showInstancePicker() {
        javafx.scene.layout.BorderPane overlay = new javafx.scene.layout.BorderPane();
        overlay.setStyle("-fx-background-color: " + Theme.BG + ";");
        overlay.setMaxSize(Double.MAX_VALUE, Double.MAX_VALUE);

        
        HBox topBar = new HBox(10);
        topBar.setAlignment(Pos.CENTER_LEFT);
        topBar.setPadding(new Insets(14, 16, 10, 16));
        Button back = new Button("←");
        back.setStyle("-fx-background-color: transparent; -fx-font-size: 18px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-cursor: hand;"
                + "-fx-padding: 0 8 0 0;");
        back.setOnAction(e -> window.closeOverlay());
        Label title = new Label("实例选择");
        title.setStyle("-fx-font-size: 16px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.TEXT + ";");
        topBar.getChildren().addAll(back, title);
        overlay.setTop(topBar);

        
        VBox leftBox = new VBox(6);
        leftBox.setPadding(new Insets(0, 12, 12, 16));
        leftBox.setPrefWidth(230);
        leftBox.setMinWidth(230);
        leftBox.setMaxWidth(230);

        Label folderTitle = new Label("文件夹列表");
        folderTitle.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
        leftBox.getChildren().add(folderTitle);

        
        VBox folderItems = new VBox(4);
        leftBox.getChildren().add(folderItems);

        
        Label addTitle = new Label("添加或导入");
        addTitle.setStyle("-fx-font-size: 12px; -fx-text-fill: " + Theme.TEXT_MUTED
                + "; -fx-padding: 8 0 0 0;");
        leftBox.getChildren().add(addTitle);

        Button addFolder = new Button("📁  添加已有文件夹");
        addFolder.setMaxWidth(Double.MAX_VALUE);
        addFolder.setAlignment(Pos.CENTER_LEFT);
        addFolder.setStyle("-fx-background-color: white; -fx-background-radius: 6;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 6;"
                + "-fx-padding: 8 10 8 10; -fx-font-size: 12.5px; -fx-cursor: hand;");
        addFolder.setOnAction(e -> addExistingInstanceFolder());

        Button importPack = new Button("📦  导入整合包");
        importPack.setMaxWidth(Double.MAX_VALUE);
        importPack.setAlignment(Pos.CENTER_LEFT);
        importPack.setStyle("-fx-background-color: white; -fx-background-radius: 6;"
                + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 6;"
                + "-fx-padding: 8 10 8 10; -fx-font-size: 12.5px; -fx-cursor: hand;");
        importPack.setOnAction(e -> {
            window.closeOverlay();
            window.switchTo("下载");
            
            window.setStatus("已跳转到整合包页面，可拖入文件或点导入");
        });

        leftBox.getChildren().addAll(addFolder, importPack);
        overlay.setLeft(leftBox);

        
        VBox rightBox = new VBox(8);
        rightBox.setPadding(new Insets(0, 16, 12, 0));

        TextField search = new TextField();
        search.setPromptText("🔍  搜索游戏实例");
        search.setStyle("-fx-font-size: 12.5px; -fx-padding: 8 12 8 12;");

        ScrollPane scroll = new ScrollPane();
        scroll.setFitToWidth(true);
        scroll.setStyle("-fx-background-color: transparent; -fx-background: transparent;");
        VBox listBox = new VBox(4);
        listBox.setPadding(new Insets(4));
        scroll.setContent(listBox);
        VBox.setVgrow(scroll, Priority.ALWAYS);

        rightBox.getChildren().addAll(search, scroll);
        overlay.setCenter(rightBox);

        
        if (pickerFolder == null || !Files.isDirectory(pickerFolder)) {
            pickerFolder = currentMcDir();
        }

        
        renderFolderList(folderItems, listBox, search);
        
        
        renderFolderVersions(listBox, "");

        
        search.textProperty().addListener((obs, was, now) ->
                renderFolderVersions(listBox, now == null ? "" : now.trim().toLowerCase()));

        window.showOverlay(overlay);
    }

    
    private java.nio.file.Path pickerFolder;

    


    private void renderFolderList(VBox folderItems, VBox listBox, TextField search) {
        folderItems.getChildren().clear();

        List<java.nio.file.Path> dirs = allMcDirs();
        java.nio.file.Path currentInstanceDir = currentMcDir();

        for (java.nio.file.Path dir : dirs) {
            boolean isMain = dir.equals(Constants.MC_DIR);
            boolean selected = dir.equals(pickerFolder);
            boolean hasCurrent = dir.equals(currentInstanceDir);

            VBox item = new VBox(2);
            item.setPadding(new Insets(8, 10, 8, 10));
            item.setStyle(selected
                    ? "-fx-background-color: #e3eefb; -fx-background-radius: 6;"
                      + "-fx-border-color: " + Theme.PRIMARY + "; -fx-border-radius: 6;"
                      + "-fx-cursor: hand;"
                    : "-fx-background-color: white; -fx-background-radius: 6;"
                      + "-fx-border-color: " + Theme.BORDER_LIGHT + "; -fx-border-radius: 6;"
                      + "-fx-cursor: hand;");

            HBox titleRow = new HBox(4);
            titleRow.setAlignment(Pos.CENTER_LEFT);

            
            String name = isMain ? "当前文件夹" : dir.getFileName().toString();
            Label nameLbl = new Label(name);
            nameLbl.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: "
                    + (selected ? Theme.PRIMARY : Theme.TEXT) + ";");
            nameLbl.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(nameLbl, Priority.ALWAYS);

            titleRow.getChildren().add(nameLbl);

            
            if (!isMain) {
                Label remove = new Label("✕");
                remove.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED
                        + "; -fx-cursor: hand; -fx-padding: 0 2 0 2;");
                remove.setTooltip(new Tooltip("从列表移除（不删除文件）"));
                remove.setOnMouseClicked(ev -> {
                    ev.consume();
                    removeFolderFromList(dir);
                });
                titleRow.getChildren().add(remove);
            }

            int count = versionsIn(dir).size();
            Label sub = new Label(isMain ? ".minecraft" : "versions · " + count + " 个版本");
            sub.setStyle("-fx-font-size: 11px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");

            Label path = new Label(dir.toString());
            path.setStyle("-fx-font-size: 10.5px; -fx-text-fill: " + Theme.TEXT_MUTED + ";");
            path.setWrapText(true);

            item.getChildren().addAll(titleRow, sub, path);

            
            if (hasCurrent && !selected) {
                Label using = new Label("使用中");
                using.setStyle("-fx-font-size: 10px; -fx-text-fill: white;"
                        + "-fx-background-color: " + Theme.PRIMARY + ";"
                        + "-fx-background-radius: 3; -fx-padding: 0 4 0 4;");
                item.getChildren().add(using);
            }

            item.setOnMouseClicked(ev -> {
                pickerFolder = dir;
                renderFolderList(folderItems, listBox, search);
                renderFolderVersions(listBox, "");
                search.clear();
            });

            folderItems.getChildren().add(item);
        }
    }

    
    private void removeFolderFromList(java.nio.file.Path dir) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("移除文件夹");
        confirm.setHeaderText("从列表移除这个文件夹？");
        confirm.setContentText(dir + "\n\n只是不再显示，不会删除任何游戏文件。");
        confirm.initOwner(window.stage());
        confirm.showAndWait().ifPresent(bt -> {
            if (bt != javafx.scene.control.ButtonType.OK
                    && bt != javafx.scene.control.ButtonType.YES) return;
            List<java.nio.file.Path> extras = extraMcDirs();
            extras.removeIf(p -> p.toAbsolutePath().normalize()
                    .equals(dir.toAbsolutePath().normalize()));
            saveExtraMcDirs(extras);
            if (dir.equals(pickerFolder)) pickerFolder = Constants.MC_DIR;
            Log.info("已从列表移除文件夹: " + dir);
            showInstancePicker();
        });
    }

    
    private void renderFolderVersions(VBox listBox, String keyword) {
        java.nio.file.Path dir = pickerFolder != null ? pickerFolder : Constants.MC_DIR;
        CompletableFuture.runAsync(() -> {
            InstanceManager im = new InstanceManager(dir);
            List<InstanceEntry> entries = new ArrayList<>();
            for (String id : versionsIn(dir)) {
                String display;
                String base;
                try {
                    display = im.displayName(id);
                    base = im.resolveBaseVersion(id);
                } catch (Exception e) {
                    display = id;
                    base = id;
                }
                entries.add(new InstanceEntry(dir, id, display, base));
            }
            
            List<InstanceEntry> withNames = new ArrayList<>();
            for (InstanceEntry e : entries) {
                String custom = com.simplemc.launcher.core.InstanceMeta
                        .displayName(config, e.dir(), e.id());
                withNames.add(custom == null ? e
                        : new InstanceEntry(e.dir(), e.id(), custom, e.base()));
            }
            final List<InstanceEntry> finalEntries = withNames;
            Platform.runLater(() -> {
                if (finalEntries.isEmpty()) {
                    listBox.getChildren().clear();
                    Label empty = new Label(dir.equals(Constants.MC_DIR)
                            ? "这个文件夹还没有安装版本，请先到「下载」页面安装"
                            : "这个文件夹的 versions 里没有版本");
                    empty.setStyle("-fx-text-fill: " + Theme.TEXT_MUTED + ";");
                    listBox.getChildren().add(empty);
                    return;
                }
                renderInstanceList(listBox, finalEntries, keyword);
            });
        });
    }

    


    private void openInstanceSettings(java.nio.file.Path dir, String id,
                                      String base, String display) {
        InstanceSettingsPage page = new InstanceSettingsPage(
                window, config, dir, id, base, detectLoaderType(dir, id),
                () -> {
                    
                    refreshVersionLabel();
                    showInstancePicker();
                });
        window.showOverlay(page.build());
    }

    
    private static String detectLoaderType(java.nio.file.Path dir, String id) {
        String low = id.toLowerCase();
        if (low.startsWith("neoforge") || low.contains("neoforge")) return "NeoForge";
        if (low.contains("-forge-") || low.startsWith("forge-")) return "Forge";
        if (low.contains("fabric")) return "Fabric";
        if (low.contains("quilt")) return "Quilt";
        try {
            java.nio.file.Path json = dir.resolve("versions").resolve(id)
                    .resolve(id + ".json");
            if (Files.isRegularFile(json)) {
                var node = com.simplemc.launcher.util.Http.MAPPER
                        .readTree(Files.readAllBytes(json));
                String main = node.path("mainClass").asText("").toLowerCase();
                if (main.contains("neoforge")) return "NeoForge";
                if (main.contains("bootstraplauncher")) return "Forge";
                if (main.contains("fabric")) return "Fabric";
                if (main.contains("quilt")) return "Quilt";
            }
        } catch (Exception ignored) {
        }
        return "";
    }

    
    private record InstanceEntry(java.nio.file.Path dir, String id,
                                 String display, String base) {}

    
    private void renderInstanceList(VBox listBox, List<InstanceEntry> entries, String keyword) {
        listBox.getChildren().clear();
        String current = config.getString("current_version");
        java.nio.file.Path currentDir = currentMcDir();

        List<InstanceEntry> rows = new ArrayList<>();
        for (InstanceEntry e : entries) {
            if (!keyword.isEmpty()
                    && !e.id().toLowerCase().contains(keyword)
                    && !e.display().toLowerCase().contains(keyword)) {
                continue;
            }
            rows.add(e);
        }

        if (rows.isEmpty()) {
            Label none = new Label("没有匹配的实例");
            none.setStyle("-fx-text-fill: " + Theme.TEXT_MUTED + ";");
            listBox.getChildren().add(none);
            return;
        }

        Label header = new Label("共 " + rows.size() + " 个版本");
        header.setStyle("-fx-font-size: 12.5px; -fx-font-weight: bold; -fx-text-fill: "
                + Theme.PRIMARY + "; -fx-padding: 2 0 4 4;");
        listBox.getChildren().add(header);

        for (InstanceEntry e : rows) {
            String id = e.id();
            String display = e.display();
            String base = e.base();
            boolean fromMain = e.dir().equals(Constants.MC_DIR);
            boolean selected = id.equals(current) && e.dir().equals(currentDir);

            HBox item = new HBox(10);
            item.setAlignment(Pos.CENTER_LEFT);
            item.setPadding(new Insets(9, 12, 9, 12));
            item.setMaxWidth(Double.MAX_VALUE);
            String baseStyle = "-fx-background-radius: 6; -fx-border-radius: 6;"
                    + "-fx-cursor: hand;";
            String normalStyle = "-fx-background-color: white; -fx-border-color: "
                    + Theme.BORDER_LIGHT + ";" + baseStyle;
            String selStyle = "-fx-background-color: #e9f2fb; -fx-border-color: "
                    + Theme.PRIMARY + ";" + baseStyle;
            item.setStyle(selected ? selStyle : normalStyle);

            
            VBox info = new VBox(2);
            HBox.setHgrow(info, Priority.ALWAYS);
            info.setMinWidth(0);
            Label nameLbl = new Label(display);
            nameLbl.setStyle("-fx-font-size: 13px; -fx-font-weight: bold; -fx-text-fill: "
                    + Theme.TEXT + ";");

            StringBuilder sub = new StringBuilder(base);
            if (!id.equals(display)) sub.append("  ·  ").append(id);
            
            if (!fromMain) {
                sub.append("  ·  ").append(e.dir().getFileName());
            }
            Label subLbl = new Label(sub.toString());
            subLbl.setStyle("-fx-font-size: 11px; -fx-text-fill: "
                    + (fromMain ? Theme.TEXT_MUTED : Theme.PRIMARY) + ";");
            info.getChildren().addAll(nameLbl, subLbl);

            
            HBox actions = new HBox(4);
            actions.setAlignment(Pos.CENTER_RIGHT);

            
            boolean faved = com.simplemc.launcher.core.InstanceMeta
                    .isFavorite(config, e.dir(), id);
            Button fav = iconButton(faved ? "★" : "♡", faved ? "取消收藏" : "收藏");
            if (faved) {
                fav.setStyle(fav.getStyle() + "-fx-text-fill: #e6a700;");
            }
            fav.setOnAction(ev -> {
                com.simplemc.launcher.core.InstanceMeta.toggleFavorite(config, e.dir(), id);
                renderInstanceList(listBox, entries, keyword);
            });

            Button open = iconButton("📂", "打开目录");
            open.setOnAction(ev -> {
                try {
                    java.awt.Desktop.getDesktop().open(
                            e.dir().resolve("versions").resolve(id).toFile());
                } catch (Exception ex) {
                    Log.warn("打开目录失败: " + ex.getMessage());
                }
            });
            Button del = iconButton("🗑", "删除实例");
            del.setOnAction(ev -> deleteInstance(e.dir(), id, display));

            
            Button cfg = iconButton("⚙", "实例设置");
            cfg.setOnAction(ev -> openInstanceSettings(e.dir(), id, base, display));

            actions.getChildren().addAll(fav, open, del, cfg);

            item.getChildren().addAll(info, actions);

            
            item.setOnMouseClicked(ev -> {
                config.set("current_version", id);
                config.set("current_mc_dir", e.dir().toAbsolutePath().toString());
                config.save();
                refreshVersionLabel();
                Log.info("已选择实例: " + id + " (" + display + ") @ " + e.dir());
                
                window.closeOverlay();
                window.switchTo("启动");
            });

            listBox.getChildren().add(item);
        }
    }

    
    private Button iconButton(String icon, String tooltip) {
        Button b = new Button(icon);
        b.setStyle("-fx-background-color: transparent; -fx-font-size: 13px;"
                + "-fx-text-fill: " + Theme.TEXT_MUTED + "; -fx-padding: 4 8 4 8;"
                + "-fx-cursor: hand;");
        b.setTooltip(new Tooltip(tooltip));
        return b;
    }

    


    private void addExistingInstanceFolder() {
        javafx.stage.DirectoryChooser dc = new javafx.stage.DirectoryChooser();
        dc.setTitle("选择包含 versions 文件夹的 .minecraft 目录");
        java.io.File picked = dc.showDialog(window.stage());
        if (picked == null) return;

        java.nio.file.Path dir = resolveMinecraftDir(picked.toPath());
        if (dir == null) {
            showError("这个文件夹里没有游戏版本",
                    "在下面这些位置都没找到有效的版本（缺少 versions/<版本名>/<版本名>.json）：\n"
                    + picked.getAbsolutePath());
            return;
        }

        List<String> found = versionsIn(dir);
        if (found.isEmpty()) {
            showError("这个文件夹里没有游戏版本",
                    dir + " 下的 versions 目录是空的。");
            return;
        }

        
        if (dir.toAbsolutePath().normalize()
                .equals(Constants.MC_DIR.toAbsolutePath().normalize())) {
            showInfo("这就是当前正在使用的 .minecraft 目录，已经在列表里了。");
            return;
        }

        List<java.nio.file.Path> extras = extraMcDirs();
        boolean already = extras.stream().anyMatch(p -> p.toAbsolutePath().normalize()
                .equals(dir.toAbsolutePath().normalize()));
        if (!already) {
            extras.add(dir);
            saveExtraMcDirs(extras);
        }

        Log.info("添加实例目录: " + dir + "（" + found.size() + " 个版本）");
        showInfo((already ? "该文件夹已在列表中：" : "已添加文件夹：")
                + "\n" + dir
                + "\n\n识别到 " + found.size() + " 个版本：\n  "
                + String.join("\n  ", found));

        
        showInstancePicker();
    }

    


    private static java.nio.file.Path resolveMinecraftDir(java.nio.file.Path picked) {
        if (picked == null) return null;

        
        if (!versionsIn(picked).isEmpty()) return picked;

        
        java.nio.file.Path nested = picked.resolve(".minecraft");
        if (!versionsIn(nested).isEmpty()) return nested;

        
        try (var s = Files.list(picked)) {
            var hit = s.filter(Files::isDirectory)
                    .filter(p -> !versionsIn(p).isEmpty())
                    .findFirst();
            if (hit.isPresent()) return hit.get();
        } catch (Exception ignored) {
        }
        return null;
    }

    
    private void deleteInstance(java.nio.file.Path mcDir, String id, String display) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle("删除实例");
        confirm.setHeaderText("确定要删除该实例吗？");
        confirm.setContentText("实例: " + display + "\nID: " + id
                + "\n位置: " + mcDir.resolve("versions").resolve(id)
                + "\n\n这会永久删除该实例的所有文件，不可恢复。");
        confirm.initOwner(window.stage());
        confirm.showAndWait().ifPresent(bt -> {
            if (bt != javafx.scene.control.ButtonType.OK
                    && bt != javafx.scene.control.ButtonType.YES) return;
            CompletableFuture.runAsync(() -> {
                try {
                    java.nio.file.Path dir = mcDir.resolve("versions").resolve(id);
                    if (Files.isDirectory(dir)) {
                        try (var s = Files.walk(dir)) {
                            s.sorted(java.util.Comparator.reverseOrder()).forEach(p -> {
                                try { Files.deleteIfExists(p); } catch (Exception ignored) {}
                            });
                        }
                    }
                    Platform.runLater(() -> {
                        Log.info("已删除实例: " + id + " @ " + mcDir);
                        
                        if (id.equals(config.getString("current_version"))
                                && mcDir.equals(currentMcDir())) {
                            config.set("current_version", "");
                            config.set("current_mc_dir", "");
                            config.save();
                        }
                        showInstancePicker();
                    });
                } catch (Exception e) {
                    Log.error("删除实例失败", e);
                    Platform.runLater(() -> showError("删除失败", e.getMessage()));
                }
            });
        });
    }

    private void showInfo(String msg) {
        Alert a = new Alert(Alert.AlertType.INFORMATION);
        a.setTitle("提示");
        a.setHeaderText(null);
        a.setContentText(msg);
        a.initOwner(window.stage());
        a.showAndWait();
    }

    private static int parseIntSafe(String s, int def) {
        try { return Integer.parseInt(s.trim()); } catch (Exception e) { return def; }
    }

    


    private JavaManager.JavaInfo pickUserJava(List<JavaManager.JavaInfo> all, int required) {
        String saved = config.getString("java_path");
        if (saved != null && !saved.isBlank()) {
            try {
                if (java.nio.file.Files.isRegularFile(java.nio.file.Path.of(saved))) {
                    JavaManager.JavaInfo chosen = JavaManager.probe(saved);
                    if (chosen != null && chosen.major() >= required) {
                        com.simplemc.launcher.util.Log.info(
                                "使用用户指定的 Java: " + saved + "（Java " + chosen.major() + "）");
                        return chosen;
                    }
                    if (chosen != null) {
                        com.simplemc.launcher.util.Log.warn(
                                "用户指定的 Java 是 " + chosen.major() + "，"
                                + "但该版本需要 " + required + "，改用自动挑选");
                    }
                } else {
                    com.simplemc.launcher.util.Log.warn(
                            "配置里的 java_path 已不存在: " + saved);
                }
            } catch (Exception e) {
                com.simplemc.launcher.util.Log.warn(
                        "检查用户指定的 Java 失败: " + e.getMessage());
            }
        }
        return JavaManager.pickBest(all, required);
    }

    


    private static int extractNeedJava(String msg) {        try {
            var m = java.util.regex.Pattern
                    .compile("该版本需要 Java\\s*(\\d+)").matcher(msg);
            if (m.find()) return Integer.parseInt(m.group(1));
        } catch (Exception ignored) {}
        return -1;
    }

    


    


    private static int detectJavaTooOld(int exitCode, Path mcDir) {
        if (exitCode == 0) return -1;
        Path log = mcDir.resolve("logs").resolve("launcher-latest.log");
        if (!Files.isRegularFile(log)) return -1;
        try {
            java.util.List<String> lines = Files.readAllLines(
                    log, java.nio.charset.StandardCharsets.UTF_8);
            int from = Math.max(0, lines.size() - 300);
            for (int i = lines.size() - 1; i >= from; i--) {
                String line = lines.get(i);
                if (line.contains("UnsupportedClassVersionError")
                        || (line.contains("class file version") && line.contains("compiled"))) {
                    int major = javaMajorFromClassVersion(line);
                    if (major > 0) return major;
                }
            }
        } catch (Exception ignored) {
        }
        return -1;
    }

    private static int javaMajorFromClassVersion(String msg) {
        try {
            var m = java.util.regex.Pattern
                    .compile("class file version\\s*(\\d+)").matcher(msg);
            if (m.find()) {
                int cfv = Integer.parseInt(m.group(1));
                return cfv - 44;
            }
        } catch (Exception ignored) {}
        return -1;
    }

    private void showError(String title, String msg) {
        Platform.runLater(() -> {
            Alert a = new Alert(Alert.AlertType.ERROR);
            a.setTitle(title);
            a.setHeaderText(null);
            a.setContentText(msg);
            a.initOwner(window.stage());
            a.showAndWait();
        });
    }

    


    private void showJavaMissingError(String title, String msg, int javaMajor) {
        Platform.runLater(() -> {
            Alert a = new Alert(Alert.AlertType.ERROR);
            a.setTitle(title);
            a.setHeaderText("这个版本需要 Java " + javaMajor);

            javafx.scene.control.ButtonType downloadBtn =
                    new javafx.scene.control.ButtonType("下载 Java " + javaMajor);
            javafx.scene.control.ButtonType laterBtn =
                    new javafx.scene.control.ButtonType("稍后", javafx.scene.control.ButtonBar.ButtonData.CANCEL_CLOSE);
            a.getButtonTypes().setAll(downloadBtn, laterBtn);

            a.setContentText(msg);
            a.initOwner(window.stage());

            var picked = a.showAndWait();
            if (picked.isPresent() && picked.get() == downloadBtn) {
                downloadJava(javaMajor);
            }
        });
    }

    


    private void downloadJava(int major) {
        final DownloadTaskManager.Task task =
                DownloadTaskManager.start("下载 Java " + major);
        CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    com.simplemc.launcher.util.Downloader.setCancelToken(task::isCancelled);
            try {
                DownloadTaskManager.stage(task, "正在下载 Java " + major + "...");
                Platform.runLater(() -> window.setProgress(
                        "正在下载 Java " + major + "...", 0.2, ""));

                var javaBin = JavaManager.install(major, s -> {
                    DownloadTaskManager.stage(task, s);
                    Platform.runLater(() -> window.setProgress(s, 0.5, ""));
                }, (cur, total) -> {
                    DownloadTaskManager.progress(task, cur, total);
                    double f = total > 0 ? 0.2 + 0.7 * cur / total : 0.5;
                    Platform.runLater(() -> window.setProgress(
                            "下载 Java " + major, f, String.format("%.0f%%", f * 100)));
                });

                
                boolean pathOk = JavaManager.addToUserPath(javaBin.getParent());

                com.simplemc.launcher.util.Log.info("Java " + major + " 已安装: " + javaBin);
                DownloadTaskManager.done(task);

                Platform.runLater(() -> {
                    window.setProgress("Java " + major + " 安装完成", 1.0, "100%");
                    String extra = pathOk
                            ? "\n已添加到系统 PATH（新开的命令行可直接用 java）。"
                            : "\n（PATH 未能自动修改，不影响启动器使用）";
                    showInfo("Java " + major + " 安装完成\n\n" + javaBin + extra
                            + "\n\n请再点一次「启动游戏」。");
                    refreshVersionLabel();
                });
            } catch (Exception e) {
                DownloadTaskManager.fail(task, e.getMessage());
                com.simplemc.launcher.util.Log.error("Java 安装失败", e);
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setProgress("Java 下载已取消", 0, "0%");
                        showInfo("已取消下载 Java " + major);
                    } else {
                        window.setProgress("安装失败", 0, "0%");
                        showError("Java 安装失败", e.getMessage()
                                + "\n\n可到「设置 → Java」重试，或手动下载:"
                                + "\nhttps://adoptium.net/");
                    }
                });
            } finally {
                com.simplemc.launcher.util.Downloader.setCancelToken(prevToken);
            }
        });
    }
}
