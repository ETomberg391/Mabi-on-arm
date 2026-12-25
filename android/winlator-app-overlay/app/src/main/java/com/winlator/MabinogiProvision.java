package com.winlator;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.preference.PreferenceManager;

import com.winlator.container.Container;
import com.winlator.xenvironment.RootFS;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.TimeUnit;

/**
 * Applies the verified Razer Edge / Mabinogi prefix fixes automatically (2026-12-25 combo):
 *  - Microsoft DirectX June 2010 + VC++ 2010 SP1 DLLs (both bitnesses) into system32 / syswow64
 *  - DllOverrides native,builtin pins, Nexon prerequisite keys, Installer product keys,
 *    registry environment FEX_SMCCHECKS=none + HODLL=libwow64fex.dll
 *  - core fonts (Wine faces from the rootfs + Microsoft corefonts downloaded from Microsoft's
 *    packages and unpacked with the bundled aarch64 cabextract) and the font-registry cleanup
 *  - DXVK 1.10.3 x64 + x32 from assets when the "DXVK 1.10.3" pref is on (Turnip/Adreno path)
 *  - Nexon launcher app.asar patch (windows-api shim + hidden tooltip window)
 *
 * Safe to call repeatedly; all file copies compare contents and the registry edits are idempotent.
 */
public final class MabinogiProvision {
    public static final int ASSET_VERSION = 2;

    private static final String[] WINE_FONTS = {
        "marlett.ttf", "symbol.ttf", "tahoma.ttf", "tahomabd.ttf", "wingding.ttf"
    };
    private static final String[] COREFONT_CHECK = {"arial.ttf", "times.ttf", "cour.ttf", "georgia.ttf"};
    /* winetricks' corefonts packages: Microsoft's own SFX/CAB installers, fetched on the machine (not bundled). */
    private static final String[] COREFONT_PKGS = {
        "andale32.exe", "arial32.exe", "arialb32.exe", "comic32.exe", "courie32.exe",
        "georgi32.exe", "impact32.exe", "times32.exe", "trebuc32.exe", "verdan32.exe", "webdin32.exe"
    };
    private static final String COREFONTS_URL = "https://downloads.sourceforge.net/corefonts/";

    private MabinogiProvision() {}

    public static File prefixDir(Container c) {
        return new File(c.getRootDir(), ".wine");
    }

    public static File driveC(Container c) {
        return new File(prefixDir(c), "drive_c");
    }

    public static File fontsDir(Container c) {
        return new File(driveC(c), "windows/Fonts");
    }

    public static boolean isProvisioned(Container c) {
        File m = new File(prefixDir(c), ".mabi-provisioned");
        if (!m.isFile()) return false;
        try {
            return (ASSET_VERSION + "").equals(new String(readAll(m), StandardCharsets.US_ASCII).trim());
        } catch (Exception e) { return false; }
    }

    public static void provision(Context ctx, RootFS rootFS, Container c) {
        if (c == null || rootFS == null) return;
        MabinogiLog.append(ctx, "provision: start (assets v" + ASSET_VERSION + ")");
        try {
            File prefix = prefixDir(c);
            File driveC = driveC(c);
            File win = new File(driveC, "windows");
            File sys32 = new File(win, "system32");
            File wow64 = new File(win, "syswow64");
            File fonts = new File(win, "Fonts");
            sys32.mkdirs(); wow64.mkdirs(); fonts.mkdirs();

            int n = 0;
            n += copyAssets(ctx, "mabi/redist/directx/x64", sys32);
            n += copyAssets(ctx, "mabi/redist/directx/x86", wow64);
            n += copyAssets(ctx, "mabi/redist/vc2010/x64", sys32);
            n += copyAssets(ctx, "mabi/redist/vc2010/x86", wow64);
            MabinogiLog.append(ctx, "provision: redist dlls updated=" + n);

            // fonts: Wine's own faces (LGPL) from the rootfs, then Microsoft corefonts if missing
            int wf = copyWineFonts(rootFS, fonts);
            boolean cf = ensureCoreFonts(ctx, rootFS, fonts);
            MabinogiLog.append(ctx, "provision: fonts wine+=" + wf + " corefonts=" + cf);

            // DXVK selection
            SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(ctx);
            boolean useOld = prefs.getBoolean("mabi_dxvk_old", true);
            int dv = installDxvk(ctx, rootFS, c, useOld);
            MabinogiLog.append(ctx, "provision: dxvk " + (useOld ? "1.10.3" : "3.2.1") + " updated=" + dv);

            // registry edits require wineserver down
            stopWineserver(rootFS, c);
            patchRegistry(ctx, c, fonts);

            patchLauncher(ctx, c);

            File marker = new File(prefix, ".mabi-provisioned");
            try (FileOutputStream out = new FileOutputStream(marker)) {
                out.write((ASSET_VERSION + "\n").getBytes(StandardCharsets.US_ASCII));
            }
            MabinogiLog.append(ctx, "provision: done");
        }
        catch (Exception e) {
            MabinogiLog.append(ctx, "provision failed: " + e);
        }
    }

    /** Copy DXVK DLLs into the prefix (assets 1.10.3 for both bitnesses, or the rootfs 3.2.1 set). */
    public static int installDxvk(Context ctx, RootFS rootFS, Container c, boolean useOld) {
        try {
            File win = new File(driveC(c), "windows");
            File sys32 = new File(win, "system32");
            File wow64 = new File(win, "syswow64");
            sys32.mkdirs(); wow64.mkdirs();
            if (useOld) {
                return copyAssets(ctx, "mabi/dxvk/x64", sys32) + copyAssets(ctx, "mabi/dxvk/x86", wow64);
            }
            File rootDir = rootFS.getRootDir();
            File src64 = new File(rootDir, "opt/wine/lib/wine/dxvk/aarch64-windows");
            File src32 = new File(rootDir, "opt/wine/lib/wine/dxvk/i386-windows");
            return copyDirDlls(src64, sys32) + copyDirDlls(src32, wow64);
        }
        catch (Exception e) {
            MabinogiLog.append(ctx, "provision: dxvk copy failed: " + e);
            return 0;
        }
    }

    // ---- assets / files ----

    private static byte[] readAsset(Context ctx, String path) throws IOException {
        try (InputStream in = ctx.getAssets().open(path)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static int copyAssets(Context ctx, String dir, File destDir) throws IOException {
        destDir.mkdirs();
        String[] names = ctx.getAssets().list(dir);
        if (names == null) return 0;
        int changed = 0;
        for (String name : names) {
            byte[] data = readAsset(ctx, dir + "/" + name);
            File dest = new File(destDir, name);
            if (dest.isFile() && dest.length() == data.length) continue;
            writeFile(dest, data);
            changed++;
        }
        return changed;
    }

    private static int copyDirDlls(File srcDir, File destDir) throws IOException {
        if (srcDir == null || !srcDir.isDirectory()) return 0;
        File[] files = srcDir.listFiles();
        if (files == null) return 0;
        int changed = 0;
        for (File f : files) {
            if (!f.isFile() || !f.getName().toLowerCase(Locale.US).endsWith(".dll")) continue;
            File dest = new File(destDir, f.getName());
            if (dest.isFile() && dest.length() == f.length()) continue;
            writeFile(dest, readAll(f));
            changed++;
        }
        return changed;
    }

    private static int copyWineFonts(RootFS rootFS, File fontsDir) {
        int changed = 0;
        File srcDir = new File(rootFS.getRootDir(), "opt/wine/share/wine/fonts");
        for (String name : WINE_FONTS) {
            File src = new File(srcDir, name);
            File dst = new File(fontsDir, name);
            try {
                if (!src.isFile()) continue;
                if (dst.isFile() && dst.length() == src.length()) continue;
                writeFile(dst, readAll(src));
                changed++;
            }
            catch (Exception e) { /* keep going */ }
        }
        return changed;
    }

    // ---- Microsoft core fonts ----

    private static boolean coreFontsPresent(File fontsDir) {
        for (String n : COREFONT_CHECK) {
            File f = new File(fontsDir, n);
            if (!f.isFile() || f.length() < 20000) return false;
        }
        return true;
    }

    private static boolean ensureCoreFonts(Context ctx, RootFS rootFS, File fontsDir) {
        if (coreFontsPresent(fontsDir)) return false;
        MabinogiLog.append(ctx, "provision: installing Microsoft core fonts (winetricks corefonts packages)");
        File cache = new File(ctx.getCacheDir(), "corefonts");
        cache.mkdirs();
        File outDir = new File(cache, "out");
        deleteTree(outDir);
        outDir.mkdirs();
        try {
            File cab = new File(rootFS.getRootDir(), "opt/mabi/bin/cabextract");
            File lib = new File(rootFS.getRootDir(), "opt/mabi/lib/libmspack.so.0");
            cab.getParentFile().mkdirs();
            lib.getParentFile().mkdirs();
            byte[] cabBytes = readAsset(ctx, "mabi/bin/cabextract");
            if (!cab.isFile() || cab.length() != cabBytes.length) { writeFile(cab, cabBytes); }
            cab.setExecutable(true, false);
            byte[] libBytes = readAsset(ctx, "mabi/bin/libmspack.so.0");
            if (!lib.isFile() || lib.length() != libBytes.length) { writeFile(lib, libBytes); }

            File loader = new File(rootFS.getRootDir(), "usr/lib/ld-linux-aarch64.so.1");
            String rootDir = rootFS.getRootDir().getPath();
            String libPath = rootDir + "/lib:" + rootDir + "/usr/lib:" + rootDir + "/usr/lib/aarch64-linux-gnu:" + rootDir + "/opt/mabi/lib";
            int got = 0;
            for (String pkg : COREFONT_PKGS) {
                File exe = new File(cache, pkg);
                if (!exe.isFile() || exe.length() < 10000) {
                    if (!httpDownload(COREFONTS_URL + pkg, exe)) {
                        MabinogiLog.append(ctx, "provision: corefonts download failed: " + pkg);
                        continue;
                    }
                }
                try {
                    File cabLog = new File(cache, "cabextract.log");
                    ProcessBuilder pb = new ProcessBuilder(loader.getPath(), "--library-path", libPath,
                        cab.getPath(), "-q", "-d", outDir.getPath(), exe.getPath());
                    pb.redirectErrorStream(true);
                    pb.redirectOutput(ProcessBuilder.Redirect.to(cabLog));
                    Process p = pb.start();
                    if (!p.waitFor(90, TimeUnit.SECONDS)) { p.destroy(); MabinogiLog.append(ctx, "provision: cabextract timeout " + pkg); continue; }
                    if (p.exitValue() != 0) {
                        String msg = "";
                        try { msg = new String(readAll(cabLog), StandardCharsets.UTF_8).trim(); } catch (Exception ignored) {}
                        MabinogiLog.append(ctx, "provision: cabextract " + pkg + " rc=" + p.exitValue() + " " + msg);
                    }
                }
                catch (Exception e) {
                    MabinogiLog.append(ctx, "provision: cabextract failed " + pkg + ": " + e);
                }
            }
            File[] files = outDir.listFiles();
            Map<String, String> existing = fontMap(fontsDir);
            if (files != null) {
                for (File f : files) {
                    if (!f.isFile()) continue;
                    String ln = f.getName().toLowerCase(Locale.US);
                    if (!ln.endsWith(".ttf") && !ln.endsWith(".ttc") && !ln.endsWith(".otf")) continue;
                    File dst = new File(fontsDir, ln);
                    try {
                        writeFile(dst, readAll(f));
                        got++;
                    }
                    catch (Exception ignored) {}
                }
            }
            MabinogiLog.append(ctx, "provision: corefonts faces=" + got);
            if (got > 0) deleteTree(outDir);
            return got > 0;
        }
        catch (Exception e) {
            MabinogiLog.append(ctx, "provision: corefonts failed: " + e);
            return false;
        }
    }

    private static boolean httpDownload(String urlStr, File dest) {
        File part = new File(dest.getPath() + ".part");
        HttpURLConnection conn = null;
        try {
            String cur = urlStr;
            for (int hop = 0; hop < 8; hop++) {
                URL url = new URL(cur);
                conn = (HttpURLConnection)url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0 (Mabinogi ARM64)");
                int code = conn.getResponseCode();
                if (code == 301 || code == 302 || code == 303 || code == 307 || code == 308) {
                    String loc = conn.getHeaderField("Location");
                    conn.disconnect();
                    if (loc == null) return false;
                    cur = new URL(url, loc).toString();
                    continue;
                }
                if (code != 200) { conn.disconnect(); return false; }
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                conn.disconnect();
                if (part.length() < 10000) return false;
                if (!part.renameTo(dest)) { part.delete(); return false; }
                return true;
            }
            return false;
        }
        catch (Exception e) {
            try { if (conn != null) conn.disconnect(); } catch (Exception ignored) {}
            part.delete();
            return false;
        }
    }

    // ---- registry ----

    private static void patchRegistry(Context ctx, Container c, File fontsDir) throws IOException {
        File prefix = prefixDir(c);
        Map<String, String> allowedByName = fontMap(fontsDir);
        Set<String> allowedLower = new HashSet<>();
        for (String k : allowedByName.keySet()) allowedLower.add(k.toLowerCase(Locale.US));
        Map<String, String> fontEntries = parseFontsReg(ctx, allowedLower);

        File userReg = new File(prefix, "user.reg");
        if (userReg.isFile()) {
            List<String> lines = hiveLines(readAll(userReg));
            MabinogiReg.Result r = MabinogiReg.patchUser(lines, allowedLower, fontEntries);
            if (r.changed) { backupOnce(userReg); writeHive(userReg, lines); }
            MabinogiLog.append(ctx, "provision: user.reg updated=" + r.changed);
        }
        File sysReg = new File(prefix, "system.reg");
        if (sysReg.isFile()) {
            List<String> lines = hiveLines(readAll(sysReg));
            MabinogiReg.Result r = MabinogiReg.patchSystem(lines, allowedLower, fontEntries);
            if (r.changed) { backupOnce(sysReg); writeHive(sysReg, lines); }
            MabinogiLog.append(ctx, "provision: system.reg updated=" + r.changed + " fontentries=" + fontEntries.size());
        }
    }

    private static Map<String, String> fontMap(File fontsDir) {
        Map<String, String> m = new HashMap<>();
        File[] files = fontsDir.listFiles();
        if (files != null) {
            for (File f : files) {
                if (f.isFile() && f.length() > 500) m.put(f.getName().toLowerCase(Locale.US), f.getName());
            }
        }
        return m;
    }

    /** Parse the bundled Windows-format fonts.reg, keeping entries whose font file exists in Fonts. */
    private static Map<String, String> parseFontsReg(Context ctx, Set<String> allowedLower) {
        Map<String, String> out = new HashMap<>();
        try {
            String text = new String(readAsset(ctx, "mabi/fonts/registry.reg"), StandardCharsets.UTF_8);
            boolean in = false;
            for (String line : text.split("\r?\n")) {
                String t = line.trim();
                if (t.startsWith("[")) {
                    in = t.equalsIgnoreCase("[HKEY_LOCAL_MACHINE\\Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts]");
                    continue;
                }
                if (!in || !t.startsWith("\"") || !t.contains("=")) continue;
                int eq = t.indexOf('=');
                String lhs = t.substring(0, eq).trim();
                String rhs = t.substring(eq + 1).trim();
                if (rhs.length() >= 2 && rhs.startsWith("\"") && rhs.endsWith("\"")) rhs = rhs.substring(1, rhs.length() - 1);
                rhs = rhs.replace("\\\\", "\\");
                int slash = Math.max(rhs.lastIndexOf('\\'), rhs.lastIndexOf('/'));
                String base = slash >= 0 ? rhs.substring(slash + 1) : rhs;
                String file = allowedLower.contains(base.toLowerCase(Locale.US)) ? base.toLowerCase(Locale.US) : null;
                if (file != null) out.put(lhs, file);
            }
        }
        catch (Exception e) {
            MabinogiLog.append(ctx, "provision: fonts.reg parse failed: " + e);
        }
        return out;
    }

    private static List<String> hiveLines(byte[] data) {
        String text = new String(data, StandardCharsets.ISO_8859_1);
        return new ArrayList<>(Arrays.asList(text.split("\n", -1)));
    }

    private static void writeHive(File f, List<String> lines) throws IOException {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) sb.append('\n');
            sb.append(lines.get(i));
        }
        writeFile(f, sb.toString().getBytes(StandardCharsets.ISO_8859_1));
    }

    private static void backupOnce(File f) {
        try {
            File bak = new File(f.getParentFile(), f.getName() + ".mabi-bak");
            if (!bak.isFile()) writeFile(bak, readAll(f));
        }
        catch (Exception ignored) {}
    }

    // ---- wineserver / launcher ----

    private static void stopWineserver(RootFS rootFS, Container c) {
        try {
            if (rootFS == null) return;
            File root = rootFS.getRootDir();
            File ws = new File(root, "opt/wine/bin/wineserver");
            if (!ws.isFile()) return;
            File prefix = prefixDir(c);
            File tmp = new File(root, "tmp");
            tmp.mkdirs();
            ProcessBuilder pb = new ProcessBuilder(ws.getPath(), "-k");
            java.util.Map<String, String> env = pb.environment();
            env.put("WINEPREFIX", prefix.getPath());
            env.put("HOME", new File(root, "home/xuser").getPath());
            env.put("TMPDIR", tmp.getPath());
            env.put("PATH", root.getPath() + "/opt/wine/bin:" + root.getPath() + "/usr/bin");
            env.put("LD_LIBRARY_PATH", new File(root, "usr/lib").getPath());
            env.put("WINEESYNC", "1");
            env.put("WINEDEBUG", "-all");
            Process p = pb.start();
            if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroy();
        }
        catch (Exception ignored) {}
    }

    private static void patchLauncher(Context ctx, Container c) throws IOException {
        File launcher = new File(driveC(c), "Program Files (x86)/Nexon/Nexon Launcher");
        File asar = new File(launcher, "bin/nexon_client/resources/app.asar");
        if (!asar.isFile()) {
            MabinogiLog.append(ctx, "provision: launcher app.asar not installed yet (patch pending)");
            return;
        }
        File marker = new File(prefixDir(c), ".mabi-asar");
        String key = asar.length() + ":" + asar.lastModified();
        if (marker.isFile()) {
            try {
                if (key.equals(new String(readAll(marker), StandardCharsets.US_ASCII).trim())) return;
            } catch (Exception ignored) {}
        }
        byte[] shim = readAsset(ctx, "mabi/launcher/windows-api.js");
        try {
            MabinogiAsar.Result r = MabinogiAsar.patchFile(asar, shim);
            MabinogiLog.append(ctx, "provision: launcher asar patched=" + r.patched + " " + r.detail);
            String nkey = asar.length() + ":" + asar.lastModified();
            writeFile(marker, nkey.getBytes(StandardCharsets.US_ASCII));
        }
        catch (Exception e) {
            MabinogiLog.append(ctx, "provision: launcher asar patch failed: " + e);
        }
    }

    // ---- io helpers ----

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) bos.write(buf, 0, n);
            return bos.toByteArray();
        }
    }

    private static void writeFile(File dest, byte[] data) throws IOException {
        File parent = dest.getParentFile();
        if (parent != null && !parent.isDirectory()) parent.mkdirs();
        File tmp = new File(dest.getParentFile(), dest.getName() + ".mabi-tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            out.write(data);
            out.getFD().sync();
        }
        if (!tmp.renameTo(dest)) {
            try (FileOutputStream out = new FileOutputStream(dest)) { out.write(data); }
            tmp.delete();
        }
    }

    private static void deleteTree(File f) {
        if (f == null || !f.exists()) return;
        File[] kids = f.listFiles();
        if (kids != null) for (File k : kids) deleteTree(k);
        f.delete();
    }
}
