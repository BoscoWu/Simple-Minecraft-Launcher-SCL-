package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Log;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;

/**
 * 给 NeoForge / Forge 安装器 jar 打补丁：把内部硬编码的
 * {@code maven.neoforged.net} 换成可用的 {@code neoforged.forgecdn.net}。
 *
 * <p><b>为什么需要</b>：安装器 jar 内部写死了
 * {@code https://maven.neoforged.net}，会在运行时去那里下载依赖。
 * 这个域名在国内很多网络下连接超时（实测 3 次全部 42 秒无响应），
 * 而 {@code neoforged.forgecdn.net} 是同一份内容的 CDN 域名，可正常访问。</p>
 *
 * <p><b>为什么不能只改下载地址</b>：我们只能改「下载安装器 jar」的 URL，
 * 改不了 jar 内部的逻辑。所以下载完成后直接把 jar 里的字符串替换掉。</p>
 *
 * <p><b>为什么不用代理</b>：试过本地 HTTP 代理做主机改写，但 CDN 按
 * TLS 的 SNI 路由，SNI 仍是旧域名会被拒绝握手。改 jar 更直接。</p>
 *
 * <p>替换位置（实测）：</p>
 * <ul>
 *   <li>{@code SimpleInstaller.class} —— 代码里的仓库地址</li>
 *   <li>{@code version.json} / {@code install_profile.json} —— 依赖下载地址</li>
 * </ul>
 */
public final class InstallerPatcher {

    private static final String OLD_HOST = "maven.neoforged.net";
    private static final String NEW_HOST = "neoforged.forgecdn.net";

    private InstallerPatcher() {}

    /**
     * 把 jar 里的 {@code maven.neoforged.net} 替换成新域名。
     *
     * <p><b>class 文件要特别处理</b>：字符串存在常量池里，格式是
     * {@code tag(0x01) + length(2字节大端) + 内容}。只换内容不改长度，
     * 会让常量池解析错位，运行时抛
     * {@code ClassFormatError: Unknown constant tag}。</p>
     *
     * <p>所以对 {@code .class} 条目：如果是「紧跟着常量池长度标记」的
     * 那一份，连长度一起改；其他位置（比如 JSON 里）就直接换。</p>
     *
     * @return 处理过的条目数
     */
    public static int patchToForgeCdn(Path jar) {
        if (jar == null || !Files.isRegularFile(jar)) return 0;

        Path tmp = jar.resolveSibling(jar.getFileName() + ".patched");
        int patchedEntries = 0;
        long totalReplacements = 0;

        try {
            try (ZipFile zin = new ZipFile(jar.toFile());
                 ZipOutputStream zout = new ZipOutputStream(
                         new BufferedOutputStream(Files.newOutputStream(tmp)))) {

                var en = zin.entries();
                while (en.hasMoreElements()) {
                    ZipEntry e = en.nextElement();
                    byte[] data = zin.getInputStream(e).readAllBytes();

                    if (indexOf(data, OLD_HOST.getBytes(StandardCharsets.ISO_8859_1), 0) >= 0) {
                        byte[] patched;
                        if (e.getName().endsWith(".class")) {
                            patched = patchClass(data);
                        } else {
                            patched = patchPlain(data);
                        }
                        if (patched != data) {
                            patchedEntries++;
                            totalReplacements++;
                            Log.info("  补丁 " + e.getName());
                            data = patched;
                        }
                    }

                    ZipEntry out = new ZipEntry(e.getName());
                    out.setTime(e.getTime());
                    zout.putNextEntry(out);
                    zout.write(data);
                    zout.closeEntry();
                }
            }

            if (patchedEntries > 0) {
                Files.move(tmp, jar, StandardCopyOption.REPLACE_EXISTING);
                Log.info("安装器已改为 " + NEW_HOST + "（" + patchedEntries + " 个条目）");
            } else {
                Files.deleteIfExists(tmp);
                Log.info("安装器里没有需要替换的地址");
            }
            return patchedEntries;
        } catch (Exception e) {
            Log.warn("安装器改址失败（将直连原地址）: " + e.getMessage());
            try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
            return 0;
        }
    }

    /**
     * 处理 .class 文件：找出前面紧跟常量池 Utf8 长度标记的那一份，
     * 同时改长度和内容（长度从 19 变 22）。
     */
    private static byte[] patchClass(byte[] data) {
        byte[] oldB = OLD_HOST.getBytes(StandardCharsets.ISO_8859_1);
        byte[] newB = NEW_HOST.getBytes(StandardCharsets.ISO_8859_1);

        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 16);
        int pos = 0;
        boolean changed = false;

        while (true) {
            int idx = indexOf(data, oldB, pos);
            if (idx < 0) {
                out.write(data, pos, data.length - pos);
                break;
            }

            // 检查前面是否是 CONSTANT_Utf8 的头：tag=0x01 + 2字节长度=19
            boolean isConstantPool = idx >= 3
                    && data[idx - 3] == 0x01
                    && ((data[idx - 2] & 0xFF) << 8 | (data[idx - 1] & 0xFF)) == oldB.length;

            if (isConstantPool) {
                // 写到 tag 之前
                out.write(data, pos, (idx - 3) - pos);
                // 写新 tag + 新长度
                out.write(0x01);
                out.write((newB.length >> 8) & 0xFF);
                out.write(newB.length & 0xFF);
                out.write(newB, 0, newB.length);
                changed = true;
                pos = idx + oldB.length;
            } else {
                // 非常量池位置（比如其他数据区），只换内容
                out.write(data, pos, idx - pos);
                out.write(newB, 0, newB.length);
                changed = true;
                pos = idx + oldB.length;
            }
        }

        return changed ? out.toByteArray() : data;
    }

    /** 处理 JSON 等纯文本：直接替换 */
    private static byte[] patchPlain(byte[] data) {
        byte[] oldB = OLD_HOST.getBytes(StandardCharsets.ISO_8859_1);
        byte[] newB = NEW_HOST.getBytes(StandardCharsets.ISO_8859_1);

        ByteArrayOutputStream out = new ByteArrayOutputStream(data.length + 512);
        int pos = 0;
        boolean changed = false;
        while (true) {
            int idx = indexOf(data, oldB, pos);
            if (idx < 0) {
                out.write(data, pos, data.length - pos);
                break;
            }
            out.write(data, pos, idx - pos);
            out.write(newB, 0, newB.length);
            changed = true;
            pos = idx + oldB.length;
        }
        return changed ? out.toByteArray() : data;
    }

    /** byte 数组里查找子串 */
    private static int indexOf(byte[] hay, byte[] needle, int from) {
        outer:
        for (int i = Math.max(0, from); i <= hay.length - needle.length; i++) {
            for (int j = 0; j < needle.length; j++) {
                if (hay[i + j] != needle[j]) continue outer;
            }
            return i;
        }
        return -1;
    }

    /** 检查 jar 里是否还有旧域名（调试用） */
    public static int countOldHost(Path jar) {
        if (jar == null || !Files.isRegularFile(jar)) return -1;
        byte[] oldB = OLD_HOST.getBytes(StandardCharsets.ISO_8859_1);
        int count = 0;
        try (ZipFile zf = new ZipFile(jar.toFile())) {
            var en = zf.entries();
            while (en.hasMoreElements()) {
                ZipEntry e = en.nextElement();
                if (e.isDirectory()) continue;
                byte[] d = zf.getInputStream(e).readAllBytes();
                int pos = 0, idx;
                while ((idx = indexOf(d, oldB, pos)) >= 0) {
                    count++;
                    pos = idx + oldB.length;
                }
            }
        } catch (Exception ignored) {
        }
        return count;
    }
}
