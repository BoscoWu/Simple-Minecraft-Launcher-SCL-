package com.simplemc.launcher.ui;

import com.simplemc.launcher.util.Log;
import com.sun.jna.Function;
import com.sun.jna.NativeLibrary;
import com.sun.jna.Pointer;
import javafx.stage.Stage;


public final class MacTitleBar {

    private MacTitleBar() {}

    
    private static final long FULL_SIZE_CONTENT_VIEW = 1L << 15;
    
    private static final long TITLE_HIDDEN = 1L;

    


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
            
            msgSend.invoke(Void.class, new Object[]{window,
                    sel(selRegister, "setTitlebarAppearsTransparent:"), 1});
            msgSend.invoke(Void.class, new Object[]{window,
                    sel(selRegister, "setTitleVisibility:"), TITLE_HIDDEN});

            Log.info("已启用 macOS 原生标题栏叠加（系统红黄绿点浮在品牌栏上）");
            return true;
        } catch (Throwable t) {
            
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
                    
                    int vis = (Integer) msgSend.invoke(Integer.class,
                            new Object[]{w, sel(selRegister, "isVisible")});
                    if (vis == 0) continue;
                    if (first == null) first = w;
                    if (wantTitle.equals(windowTitle(msgSend, selRegister, w))) {
                        return w;
                    }
                }
            }
            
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
