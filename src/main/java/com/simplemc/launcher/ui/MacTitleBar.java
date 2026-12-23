package com.simplemc.launcher.ui;

import com.simplemc.launcher.util.Log;
import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import javafx.stage.Stage;

/**
 * macOS 原生标题栏叠加：把窗口内容铺到系统标题栏下方，让系统自己画
 * 红黄绿三个按钮。这样三个点是原生的，但浮在我们的品牌栏上，不需要自绘。
 *
 * <p>原理：JavaFX 没有公开 API 操作 NSWindow，这里通过 JNA 调用
 * Objective-C 运行时（objc_msgSend），对当前窗口设置：</p>
 * <ul>
 *   <li>{@code styleMask |= NSWindowStyleMaskFullSizeContentView}（内容铺满）</li>
 *   <li>{@code titlebarAppearsTransparent = YES}（标题栏透明）</li>
 *   <li>{@code titleVisibility = NSWindowTitleHidden}（隐藏标题文字）</li>
 * </ul>
 *
 * <p>全部调用包在 try/catch(Throwable) 里：JNA 缺失、系统版本不支持、
 * 找不到窗口等任何情况都只返回 false，由调用方回退到普通系统标题栏，
 * 绝不因为这段效果导致启动器崩溃。</p>
 */
public final class MacTitleBar {

    private MacTitleBar() {}

    /** NSWindowStyleMaskFullSizeContentView */
    private static final long FULL_SIZE_CONTENT_VIEW = 1L << 15;
    /** NSWindowTitleHidden */
    private static final long TITLE_HIDDEN = 1L;

    /**
     * 尝试把当前窗口设成「内容铺满 + 透明标题栏」。
     *
     * @return true 成功（原生三个点已浮在品牌栏上）；false 失败
     */
    public static boolean attach(Stage stage) {
        try {
            NativeLibrary objc = NativeLibrary.getInstance("objc");
            Function objcGetClass = objc.getFunction("objc_getClass");
            Function selRegister = objc.getFunction("sel_registerName");
            Function msgSend = objc.getFunction("objc_msgSend");

            Pointer nsAppClass = (Pointer) objcGetClass.invoke(Pointer.class,
                    new Object[]{cstr("NSApplication")});
            if (nsAppClass == null) return false;

            Pointer nsApp = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{nsAppClass, sel(selRegister, "sharedApplication")});
            if (nsApp == null) return false;

            Pointer window = findWindow(msgSend, selRegister, nsApp, stage);
            if (window == null) {
                Log.warn("macOS 原生标题栏：没有找到当前窗口");
                return false;
            }

            long style = (Long) msgSend.invoke(Long.class,
                    new Object[]{window, sel(selRegister, "styleMask")});
            long newStyle = style | FULL_SIZE_CONTENT_VIEW;
            if (newStyle != style) {
                msgSend.invoke(Void.class,
                        new Object[]{window, sel(selRegister, "setStyleMask:"), newStyle});
            }
            // BOOL 参数用 32 位整数传，x86_64 / arm64 都能正确读取
            msgSend.invoke(Void.class, new Object[]{window,
                    sel(selRegister, "setTitlebarAppearsTransparent:"), 1});
            msgSend.invoke(Void.class, new Object[]{window,
                    sel(selRegister, "setTitleVisibility:"), TITLE_HIDDEN});

            Log.info("已启用 macOS 原生标题栏叠加（系统红黄绿点浮在品牌栏上）");
            return true;
        } catch (Throwable t) {
            // JNA 缺失 / 调用失败 / 系统不支持：静默回退，不影响使用
            Log.warn("macOS 原生标题栏设置失败，使用普通系统标题栏: " + t);
            return false;
        }
    }

    private static Pointer findWindow(Function msgSend, Function selRegister,
                                      Pointer nsApp, Stage stage) {
        String wantTitle = stage == null ? "" : String.valueOf(stage.getTitle());
        try {
            Pointer windows = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{nsApp, sel(selRegister, "windows")});
            Pointer first = null;
            if (windows != null) {
                long count = (Long) msgSend.invoke(Long.class,
                        new Object[]{windows, sel(selRegister, "count")});
                for (long i = 0; i < Math.min(count, 64); i++) {
                    Pointer w = (Pointer) msgSend.invoke(Pointer.class,
                            new Object[]{windows, sel(selRegister, "objectAtIndex:"), i});
                    if (w == null) continue;
                    // 跳过隐藏窗口（JavaFX 可能创建辅助窗口）
                    int vis = (Integer) msgSend.invoke(Integer.class,
                            new Object[]{w, sel(selRegister, "isVisible")});
                    if (vis == 0) continue;
                    if (first == null) first = w;
                    if (wantTitle.equals(windowTitle(msgSend, selRegister, w))) {
                        return w;
                    }
                }
            }
            // 标题对不上就退回系统认定的关键窗口 / 主窗口 / 第一个窗口
            Pointer key = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{nsApp, sel(selRegister, "keyWindow")});
            if (key != null) return key;
            Pointer main = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{nsApp, sel(selRegister, "mainWindow")});
            if (main != null) return main;
            return first;
        } catch (Throwable t) {
            return null;
        }
    }

    private static String windowTitle(Function msgSend, Function selRegister,
                                      Pointer window) {
        try {
            Pointer nsTitle = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{window, sel(selRegister, "title")});
            if (nsTitle == null) return "";
            Pointer utf8 = (Pointer) msgSend.invoke(Pointer.class,
                    new Object[]{nsTitle, sel(selRegister, "UTF8String")});
            return utf8 == null ? "" : utf8.getString(0, "UTF-8");
        } catch (Throwable t) {
            return "";
        }
    }

    /** C 字符串（NUL 结尾）分配成原生内存；调用期间保持引用不被回收 */
    private static Pointer cstr(String s) {
        byte[] b = s.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        com.sun.jna.Memory m = new com.sun.jna.Memory(b.length + 1);
        m.write(0, b, 0, b.length);
        m.setByte(b.length, (byte) 0);
        return m;
    }

    private static Pointer sel(Function selRegister, String name) {
        return (Pointer) selRegister.invoke(Pointer.class,
                new Object[]{cstr(name)});
    }
}
