package com.simplemc.launcher.core;

import com.simplemc.launcher.util.Log;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.zip.*;


public final class InstallerPatcher {

    private static final String OLD_HOST = "maven.neoforged.net";
    private static final String NEW_HOST = "neoforged.forgecdn.net";

    private InstallerPatcher() {}

    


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

            
            boolean isConstantPool = idx >= 3
                    && data[idx - 3] == 0x01
                    && ((data[idx - 2] & 0xFF) << 8 | (data[idx - 1] & 0xFF)) == oldB.length;

            if (isConstantPool) {
                
                out.write(data, pos, (idx - 3) - pos);
                
                out.write(0x01);
                out.write((newB.length >> 8) & 0xFF);
                out.write(newB.length & 0xFF);
                out.write(newB, 0, newB.length);
                changed = true;
                pos = idx + oldB.length;
            } else {
                
                out.write(data, pos, idx - pos);
                out.write(newB, 0, newB.length);
                changed = true;
                pos = idx + oldB.length;
            }
        }

        return changed ? out.toByteArray() : data;
    }

    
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
