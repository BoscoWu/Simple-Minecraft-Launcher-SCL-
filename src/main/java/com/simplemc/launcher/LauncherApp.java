package com.simplemc.launcher;

import com.simplemc.launcher.ui.MainWindow;
import com.simplemc.launcher.ui.page.DownloadPage;
import com.simplemc.launcher.ui.page.HomePage;
import com.simplemc.launcher.ui.page.ServerPage;
import com.simplemc.launcher.ui.page.SettingsPage;
import com.simplemc.launcher.util.Config;
import com.simplemc.launcher.util.Constants;
import com.simplemc.launcher.util.Log;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.stage.Stage;

/**
 * 程序入口。
 */
public class LauncherApp extends Application {

    private Config config;

    /** 目录自检结果（供界面提示用） */
    private com.simplemc.launcher.core.DirRepair.Result repairResult;
    private MainWindow window;

    public static void main(String[] args) {
        Log.info("========== 极简 MC 启动器 " + Constants.VERSION + " 启动 ==========");
        Log.info("程序目录: " + Constants.APP_DIR);
        Log.info("数据目录: " + Constants.DATA_DIR);

        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        Constants.ensureDirectories();
        config = new Config();

        // 应用代理设置：下载器与 NeoForge/Forge 安装器都会用到
        com.simplemc.launcher.util.ProxyUtil.applyFromConfig(config);

        // 应用已保存的下载线程数
        String savedThreads = config.getString("download_threads");
        int threads = 8;
        if (savedThreads != null && !savedThreads.isBlank()) {
            try {
                threads = Integer.parseInt(savedThreads.replaceAll("\\D", ""));
            } catch (Exception ignored) {
            }
        }
        com.simplemc.launcher.util.Downloader.setDefaultConnections(threads);
        Log.info("启动日志: 下载线程数=" + threads
                + (Constants.useRoundedCorners() ? ", 圆角界面" : ", 直角界面"));

        // 后台清理过期的分片缓存（超过 7 天没动过的下载残留）
        new Thread(() -> {
            try {
                Thread.sleep(5000);
                com.simplemc.launcher.util.Downloader.cleanupStaleParts();
            } catch (Exception ignored) {
            }
        }, "parts-cleanup").start();
        // 目录完整性自检：补回被误删的 .minecraft 及其子目录
        this.repairResult = com.simplemc.launcher.core.DirRepair.checkAndRepair();

        // 不再有启动闪屏，直接构建主窗口
        buildMain(primaryStage);
    }

    private void buildMain(Stage stage) {
        try {
            // 配色必须在创建窗口之前应用（样式表在窗口构建时生成）
            config = new Config();
            String savedColor = config.getString("theme_primary");
            if (com.simplemc.launcher.ui.Theme.normalizeHex(savedColor)) {
                com.simplemc.launcher.ui.Theme.applyPrimary(savedColor);
            } else {
                // 兼容旧版存的主题 id
                com.simplemc.launcher.ui.Theme.applyScheme(
                        config.getString("theme_scheme"));
            }
            Log.info("界面配色: " + com.simplemc.launcher.ui.Theme.entryOf(
                    com.simplemc.launcher.ui.Theme.PRIMARY));

            window = new MainWindow(stage);

            // 换配色时实时重建页面（页面里很多颜色是创建时取的值）
            window.setOnThemeChanged(() -> {
                try {
                    rebuildPages(stage);
                } catch (Exception e) {
                    Log.warn("重建页面失败: " + e.getMessage());
                }
            });

            // 先把窗口显示出来，让用户立刻看到界面，
            // 页面内容随后再填（构建页面涉及本地扫描，需要一点时间）。
            window.show();

            Platform.runLater(() -> {
                try {
                    buildPages(stage);
                } catch (Exception e) {
                    Log.error("构建页面失败", e);
                }
            });
        } catch (Exception e) {
            Log.error("构建主界面失败", e);
            javafx.scene.control.Alert a = new javafx.scene.control.Alert(
                    javafx.scene.control.Alert.AlertType.ERROR);
            a.setTitle("启动失败");
            a.setHeaderText("无法启动启动器");
            a.setContentText(String.valueOf(e.getMessage()));
            a.showAndWait();
            Platform.exit();
        }
    }

    /**
     * 配色改变后重建界面。
     *
     * <p>先清空已注册的页面和导航按钮，再走一遍 buildPages；
     * 这样页面里那些用 Theme 生成的 inline 颜色也会跟着更新。</p>
     */
    private void rebuildPages(Stage stage) {
        String keep = window.currentPage();
        window.clearPages();
        buildPages(stage, keep.isBlank() ? "设置" : keep);
    }

    /** 构建各页面并切到首页 */
    private void buildPages(Stage stage) {
        buildPages(stage, "启动");
    }

    /**
     * 构建各页面并切到初始页面。
     *
     * <p>页面按帧分开建：每页构造都要扫描目录、建大量控件，
     * 一次全建完会卡住刚显示的界面、点按钮没反应。</p>
     */
    private void buildPages(Stage stage, String initialPage) {
        HomePage home = new HomePage(window, config);
        window.addPage("启动", () -> {
            window.contentHost().getChildren().setAll(home.root());
            // 安装/下载完成、实例改名后再回到启动页时，版本标签要跟着刷新
            home.refreshOnShow();
        });
        window.switchTo("启动");
        javafx.application.Platform.runLater(() -> buildDownloadPage(stage, initialPage));
    }

    private void buildDownloadPage(Stage stage, String initialPage) {
        try {
            DownloadPage download = new DownloadPage(window, config);
            window.addPage("下载", () -> {
                window.contentHost().getChildren().setAll(download.root());
                download.playNavIntro();
            });
            // 全窗口拖拽导入整合包：拖到任意页面都能导入
            window.setModpackDropHandler(download::importModpackFromPath);
        } catch (Exception e) {
            Log.error("构建下载页失败", e);
        }
        javafx.application.Platform.runLater(() -> buildServerPage(stage, initialPage));
    }

    private void buildServerPage(Stage stage, String initialPage) {
        try {
            ServerPage server = new ServerPage(window, config);
            window.addPage("服务器", () -> {
                window.contentHost().getChildren().setAll(server.root());
                server.refreshServerList();
            });
        } catch (Exception e) {
            Log.error("构建服务器页失败", e);
        }
        javafx.application.Platform.runLater(() -> buildTunnelPage(stage, initialPage));
    }

    private void buildTunnelPage(Stage stage, String initialPage) {
        try {
            com.simplemc.launcher.ui.page.TunnelPage tunnel =
                    new com.simplemc.launcher.ui.page.TunnelPage(window, config);
            window.addPage("内网穿透", () -> {
                window.contentHost().getChildren().setAll(tunnel.root());
            });
        } catch (Exception e) {
            Log.error("构建内网穿透页失败", e);
        }
        javafx.application.Platform.runLater(() -> buildSettingsPage(stage, initialPage));
    }

    private void buildSettingsPage(Stage stage, String initialPage) {
        try {
            SettingsPage settings = new SettingsPage(window, config);
            window.addPage("设置", () -> {
                window.contentHost().getChildren().setAll(settings.root());
            });
        } catch (Exception e) {
            Log.error("构建设置页失败", e);
        }
        if (initialPage != null && !initialPage.isBlank() && !"启动".equals(initialPage)) {
            window.switchTo(initialPage);
        }
        Log.info("界面加载完成");

        // 后台自动检查更新
        if (config.getBoolean("auto_check_update")) {
            new Thread(() -> {
                try {
                    Thread.sleep(2500);
                    var r = com.simplemc.launcher.core.UpdateManager.check();
                    if (r.hasUpdate()) {
                        Platform.runLater(() -> {
                            javafx.scene.control.ButtonType updateBtn =
                                    new javafx.scene.control.ButtonType("更新",
                                            javafx.scene.control.ButtonBar.ButtonData.OK_DONE);
                            javafx.scene.control.ButtonType laterBtn =
                                    new javafx.scene.control.ButtonType("稍后",
                                            javafx.scene.control.ButtonBar.ButtonData.CANCEL_CLOSE);
                            javafx.scene.control.Alert a =
                                    new javafx.scene.control.Alert(
                                            javafx.scene.control.Alert.AlertType.CONFIRMATION);
                            a.setTitle("发现新版本");
                            a.setHeaderText(r.message());
                            a.setContentText("点击「更新」直接下载并安装新版本，"
                                    + "完成后会自动重启启动器。");
                            a.getButtonTypes().setAll(updateBtn, laterBtn);
                            a.initOwner(stage);
                            a.showAndWait().ifPresent(bt -> {
                                if (bt == updateBtn) downloadAndApplyUpdate(stage, r);
                            });
                        });
                    } else {
                        Log.info("自动检查：" + r.message());
                    }
                } catch (Exception e) {
                    Log.warn("自动检查更新失败: " + e.getMessage());
                }
            }, "auto-update").start();
        }
    }

    /** 下载并应用启动器更新（启动时弹窗点「更新」直接走这里） */
    private void downloadAndApplyUpdate(Stage stage,
                                        com.simplemc.launcher.core.UpdateManager.CheckResult r) {
        com.simplemc.launcher.util.Log.info("开始下载启动器更新: " + r.latestVersion());
        final com.simplemc.launcher.core.DownloadTaskManager.Task task =
                com.simplemc.launcher.core.DownloadTaskManager.start(
                        "下载启动器更新 " + r.latestVersion());
        Platform.runLater(() -> window.setProgress(
                "下载更新 " + r.latestVersion() + "（"
                        + com.simplemc.launcher.util.Downloader.humanSize(r.size()) + "）...",
                0.1, ""));
        java.util.concurrent.CompletableFuture.runAsync(() -> {
            java.util.function.BooleanSupplier prevToken =
                    com.simplemc.launcher.util.Downloader.setCancelToken(task::isCancelled);
            try {
                java.nio.file.Path file = com.simplemc.launcher.core.UpdateManager.download(r,
                        s -> {
                            com.simplemc.launcher.core.DownloadTaskManager.stage(task, s);
                            Platform.runLater(() -> window.setProgress(s, 0.1, ""));
                        },
                        (cur, total) -> {
                            com.simplemc.launcher.core.DownloadTaskManager.progress(task, cur, total);
                            double f = total > 0 ? 0.1 + 0.85 * cur / total : 0.5;
                            Platform.runLater(() -> window.setProgress("下载更新", f,
                                    String.format("%.0f%%", f * 100)));
                        });
                com.simplemc.launcher.core.DownloadTaskManager.done(task);
                Platform.runLater(() -> {
                    window.setProgress("正在应用更新...", 0.97, "");
                    try {
                        com.simplemc.launcher.core.UpdateManager.applyAndRestart(file);
                        // 让界面提示一下再退出；更新脚本会等这个进程结束
                        new Thread(() -> {
                            try {
                                Thread.sleep(700);
                            } catch (InterruptedException ignored) {
                            }
                            Platform.exit();
                            System.exit(0);
                        }, "update-exit").start();
                    } catch (Exception e) {
                        com.simplemc.launcher.util.Log.error("应用更新失败", e);
                        showUpdateError(stage, "应用更新失败:\n" + e.getMessage()
                                + "\n\n新版本文件位置:\n" + file);
                    }
                });
            } catch (Exception e) {
                com.simplemc.launcher.core.DownloadTaskManager.fail(task, e.getMessage());
                com.simplemc.launcher.util.Log.error("下载更新失败", e);
                Platform.runLater(() -> {
                    if (task.isCancelled()) {
                        window.setProgress("更新下载已取消", 0, "0%");
                    } else {
                        window.setProgress("更新失败", 0, "0%");
                        showUpdateError(stage, "下载更新失败:\n" + e.getMessage());
                    }
                });
            } finally {
                com.simplemc.launcher.util.Downloader.setCancelToken(prevToken);
            }
        });
    }

    private void showUpdateError(Stage stage, String msg) {
        javafx.scene.control.Alert a = new javafx.scene.control.Alert(
                javafx.scene.control.Alert.AlertType.ERROR);
        a.setTitle("更新失败");
        a.setHeaderText(null);
        a.setContentText(msg);
        a.initOwner(stage);
        a.showAndWait();
    }

    @Override
    public void stop() {
        try {
            com.simplemc.launcher.core.FrpRunner.stopAll();
        } catch (Exception ignored) {
        }
        Log.info("启动器退出");
    }
}
