package com.winlator;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Patches the Nexon launcher's resources/app.asar on device (the launcher loads app.asar, not an
 * unpacked resources/app directory). Pure Java + org.json so it can be unit-tested on the host.
 *
 * A copy of the original archive is kept once as app.asar.mabi-orig.
 * Patches applied (docs/razer-edge-working-combo.md, android/nexon-launcher-patches):
 *  - main/windows-handler.js: hide the transparent tooltip window (no X SHAPE on Winlator's X server)
 *  - main/modules/nxl-api/handler/main-handler.js: tooltipShow no-op, guarded tooltipSend
 *  - main/modules/__utils/windows-api.js: pure-JS registry shim
 */
public final class MabinogiAsar {
    public static final class Result {
        public boolean patched;
        public String detail = "";
    }

    private static final int BLOCK = 4 * 1024 * 1024;

    private MabinogiAsar() {}

    public static Result patchFile(File asarFile, byte[] windowsApiShim) throws Exception {
        Result r = new Result();
        byte[] data = readAll(asarFile);
        if (data.length < 16) throw new IOException("asar too small: " + asarFile);
        long headerSize = le32(data, 4) & 0xffffffffL;
        int jsonLen = le32(data, 12);
        int dataBase = 8 + (int)headerSize;
        if (16 + jsonLen > data.length || dataBase > data.length) throw new IOException("bad asar header");
        String json = new String(data, 16, jsonLen, StandardCharsets.UTF_8);
        JSONObject root = new JSONObject(json);

        Map<String, JSONObject> files = new LinkedHashMap<>();
        walk(root, "", files);

        Map<String, byte[]> replacement = new LinkedHashMap<>();
        String[] targets = {
            "/main/windows-handler.js",
            "/main/modules/nxl-api/handler/main-handler.js",
            "/main/modules/__utils/windows-api.js"
        };
        for (String path : targets) {
            JSONObject e = files.get(path);
            if (e == null) { r.detail += " missing:" + path; continue; }
            if (e.optBoolean("unpacked", false) || e.has("link")) continue;
            int size = e.getInt("size");
            long off = Long.parseLong(e.optString("offset", "0"));
            if (off < 0 || dataBase + off + size > data.length) { r.detail += " bad:" + path; continue; }
            byte[] old = Arrays.copyOfRange(data, dataBase + (int)off, dataBase + (int)off + size);
            byte[] neu;
            if (path.endsWith("windows-api.js")) neu = windowsApiShim;
            else {
                String text = new String(old, StandardCharsets.UTF_8);
                String patched = path.endsWith("windows-handler.js") ? patchWindowsHandler(text) : patchMainHandler(text);
                neu = patched.getBytes(StandardCharsets.UTF_8);
            }
            if (Arrays.equals(old, neu)) r.detail += " ok:" + path;
            else { replacement.put(path, neu); r.detail += " patch:" + path; }
        }
        if (replacement.isEmpty()) { r.patched = false; return r; }

        Map<String, byte[]> contents = new LinkedHashMap<>();
        for (Map.Entry<String, JSONObject> en : files.entrySet()) {
            JSONObject e = en.getValue();
            if (e.optBoolean("unpacked", false) || e.has("link")) continue;
            byte[] repl = replacement.get(en.getKey());
            if (repl != null) { contents.put(en.getKey(), repl); continue; }
            int size = e.getInt("size");
            long off = Long.parseLong(e.optString("offset", "0"));
            if (off < 0 || dataBase + off + size > data.length) throw new IOException("bad entry " + en.getKey());
            contents.put(en.getKey(), Arrays.copyOfRange(data, dataBase + (int)off, dataBase + (int)off + size));
        }
        data = null;

        long pos = 0;
        for (Map.Entry<String, JSONObject> en : files.entrySet()) {
            JSONObject e = en.getValue();
            if (e.optBoolean("unpacked", false) || e.has("link")) continue;
            byte[] c = contents.get(en.getKey());
            e.put("size", c.length);
            e.put("offset", Long.toString(pos));
            if (replacement.containsKey(en.getKey())) setIntegrity(e, c);
            pos += c.length;
        }
        byte[] hbytes = root.toString().getBytes(StandardCharsets.UTF_8);
        int padded = (hbytes.length + 3) & ~3;
        int pickleSize = 4 + padded;
        int newHeaderSize = 4 + pickleSize;

        File backup = new File(asarFile.getParentFile(), asarFile.getName() + ".mabi-orig");
        if (!backup.isFile()) copyFile(asarFile, backup);

        File tmp = new File(asarFile.getParentFile(), asarFile.getName() + ".mabi-tmp");
        try (FileOutputStream out = new FileOutputStream(tmp)) {
            writeLe32(out, 4);
            writeLe32(out, newHeaderSize);
            writeLe32(out, pickleSize);
            writeLe32(out, hbytes.length);
            out.write(hbytes);
            for (int i = hbytes.length; i < padded; i++) out.write(0);
            for (Map.Entry<String, JSONObject> en : files.entrySet()) {
                JSONObject e = en.getValue();
                if (e.optBoolean("unpacked", false) || e.has("link")) continue;
                out.write(contents.get(en.getKey()));
            }
            out.getFD().sync();
        }
        if (!tmp.renameTo(asarFile)) {
            copyFile(tmp, asarFile);
            tmp.delete();
        }
        r.patched = true;
        return r;
    }

    // ---- launcher text patches ----

    public static String patchWindowsHandler(String s) {
        if (s.contains("name !== 'tooltip'") && s.contains("win.show = () => {}")) return s;
        // 1. create_window case 'tooltip': keep the window alive for tooltipSend but never show it.
        s = s.replace("case 'tooltip':\n            win.setIgnoreMouseEvents(true)\n            break",
            "case 'tooltip':\n            win.setIgnoreMouseEvents(true)\n            // X server has no SHAPE/transparency: keep the window hidden but alive for tooltipSend.\n            win.show = () => {}\n            break");
        if (!s.contains("win.show = () => {}")) {
            s = Pattern.compile("case 'tooltip':\\s*win\\.setIgnoreMouseEvents\\(true\\)")
                .matcher(s).replaceFirst(Matcher.quoteReplacement(
                    "case 'tooltip':\n            win.setIgnoreMouseEvents(true)\n            win.show = () => {}"));
        }
        // 2. did-finish-load show path
        s = s.replace("if (show) {\n            win.show()\n        }",
            "if (show && name !== 'tooltip') {\n            win.show()\n        }");
        s = Pattern.compile("if \\(show\\) \\{\\s*win\\.show\\(\\)\\s*\\}")
            .matcher(s).replaceFirst(Matcher.quoteReplacement(
                "if (show && name !== 'tooltip') {\n            win.show()\n        }"));
        // 3. open_window focus path when win.state == 'loaded'
        s = s.replace("if (win.state == 'loaded') {\n        // already created one\n        win.show() // focus\n    }",
            "if (win.state == 'loaded' && name !== 'tooltip') {\n        // already created one\n        win.show() // focus\n    }");
        s = Pattern.compile("if \\(win\\.state == 'loaded'\\) \\{\\s*// already created one\\s*win\\.show\\(\\) // focus\\s*\\}")
            .matcher(s).replaceFirst(Matcher.quoteReplacement(
                "if (win.state == 'loaded' && name !== 'tooltip') {\n        // already created one\n        win.show() // focus\n    }"));
        return s;
    }

    public static String patchMainHandler(String s) {
        if (s.contains("tooltip window is kept hidden")) return s;
        s = Pattern.compile("ipcMain\\.on\\('tooltipShow',\\s*\\(\\)\\s*=>\\s*\\{\\s*global\\.windows\\['tooltip'\\]\\.show\\(\\);\\s*\\}\\);")
            .matcher(s).replaceFirst(Matcher.quoteReplacement(
                "ipcMain.on('tooltipShow', () => {\n    // tooltip window is kept hidden: this X server has no SHAPE/transparency support\n});"));
        s = Pattern.compile("ipcMain\\.on\\('tooltipSend',\\s*\\(event, eventName, params\\)\\s*=>\\s*\\{\\s*global\\.windows\\['tooltip'\\]\\.webContents\\.send\\(eventName, params\\)\\s*\\}\\);")
            .matcher(s).replaceFirst(Matcher.quoteReplacement(
                "ipcMain.on('tooltipSend', (event, eventName, params) => {\n    const w = global.windows['tooltip'];\n    if (w && !w.isDestroyed()) w.webContents.send(eventName, params);\n});"));
        return s;
    }

    // ---- asar helpers ----

    private static void walk(JSONObject node, String prefix, Map<String, JSONObject> out) {
        JSONObject f = node.optJSONObject("files");
        if (f == null) return;
        Iterator<String> it = f.keys();
        while (it.hasNext()) {
            String name = it.next();
            Object o = f.opt(name);
            if (!(o instanceof JSONObject)) continue;
            JSONObject e = (JSONObject)o;
            String path = prefix + "/" + name;
            if (e.has("files")) walk(e, path, out);
            else out.put(path, e);
        }
    }

    private static void setIntegrity(JSONObject e, byte[] c) throws Exception {
        JSONObject integ = new JSONObject();
        integ.put("algorithm", "SHA256");
        integ.put("hash", sha256Hex(c, 0, c.length));
        integ.put("blockSize", BLOCK);
        JSONArray blocks = new JSONArray();
        for (int off = 0; off < c.length; off += BLOCK) blocks.put(sha256Hex(c, off, Math.min(BLOCK, c.length - off)));
        if (blocks.length() == 0) blocks.put(sha256Hex(new byte[0], 0, 0));
        integ.put("blocks", blocks);
        e.put("integrity", integ);
    }

    private static String sha256Hex(byte[] b, int off, int len) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        md.update(b, off, len);
        byte[] d = md.digest();
        StringBuilder sb = new StringBuilder(d.length * 2);
        for (byte x : d) sb.append(String.format("%02x", x & 0xff));
        return sb.toString();
    }

    private static int le32(byte[] b, int off) {
        return (b[off] & 0xff) | ((b[off + 1] & 0xff) << 8) | ((b[off + 2] & 0xff) << 16) | ((b[off + 3] & 0xff) << 24);
    }

    private static void writeLe32(FileOutputStream out, int v) throws IOException {
        out.write(v & 0xff);
        out.write((v >>> 8) & 0xff);
        out.write((v >>> 16) & 0xff);
        out.write((v >>> 24) & 0xff);
    }

    private static byte[] readAll(File f) throws IOException {
        try (FileInputStream in = new FileInputStream(f)) {
            long len = f.length();
            if (len > Integer.MAX_VALUE) throw new IOException("file too big");
            byte[] buf = new byte[(int)len];
            int off = 0;
            while (off < buf.length) {
                int n = in.read(buf, off, buf.length - off);
                if (n < 0) break;
                off += n;
            }
            return off == buf.length ? buf : Arrays.copyOf(buf, off);
        }
    }

    private static void copyFile(File src, File dst) throws IOException {
        try (FileInputStream in = new FileInputStream(src); FileOutputStream out = new FileOutputStream(dst)) {
            byte[] buf = new byte[65536];
            int n;
            while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            out.getFD().sync();
        }
    }
}
