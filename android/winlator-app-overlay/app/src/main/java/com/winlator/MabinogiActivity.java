package com.winlator;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.webkit.JavascriptInterface;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;

import androidx.appcompat.app.AppCompatActivity;
import androidx.preference.PreferenceManager;

import com.winlator.container.Container;
import com.winlator.container.ContainerManager;
import com.winlator.container.DXWrappers;
import com.winlator.container.GraphicsDrivers;
import com.winlator.core.AppUtils;
import com.winlator.core.ProcessHelper;
import com.winlator.core.WineThemeManager;
import com.winlator.xenvironment.RootFS;
import com.winlator.xenvironment.RootFSInstaller;
import com.winlator.xserver.Window;
import com.winlator.xserver.XServer;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Mabinogi ARM64 launcher frontend.
 *
 * The rootfs asset carries the patched AArch64 Hangover Wine 12.0-rc3 runner at /opt/wine; Wine is
 * launched directly (no box64) by GuestProgramLauncherComponent inside XServerDisplayActivity, with
 * the Winlator XServer, Vortek/Turnip Vulkan and ALSA audio plumbing. This activity reuses the
 * project's WebView UI over a simple JS bridge for Install / Run / Stop / Settings / Logs.
 */
public class MabinogiActivity extends AppCompatActivity {
    private static final String PREF_CONTAINER = "mabi_container_id";
    private static final String PREF_RESOLUTION = "mabi_resolution";
    private static final String PREF_DXVK_OLD = "mabi_dxvk_old";
    private static final String CONTAINER_NAME = "Mabinogi";
    private static final String LAUNCHER_EXE = "Program Files (x86)/Nexon/Nexon Launcher/nexon_launcher.exe";
    private static final String SETUP_EXE = "windows/tmp/NexonLauncherSetup.exe";
    private static final String SETUP_URL = "https://download.nxfs.nexon.com/download-launcher?file=NexonLauncherSetup.exe";
    private static final String PLAY_ARGS = "--no-sandbox --disable-gpu-sandbox --disable-gpu --js-flags=--jitless --remote-debugging-port=9222 --disable-features=CalculateNativeWinOcclusion --disable-backgrounding-occluded-windows --disable-renderer-backgrounding --disable-background-timer-throttling";

    private WebView webView;
    private SharedPreferences prefs;
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private volatile String lastMessage = "";
    private Thread launcherCleanupThread;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        AppUtils.setActivityTheme(this);
        prefs = PreferenceManager.getDefaultSharedPreferences(this);
        if (!prefs.contains(PREF_RESOLUTION)) prefs.edit().putString(PREF_RESOLUTION, "1280x720").apply();
        // Turnip/Adreno lacks storageBuffer8BitAccess: DXVK 3.2.1 finds no adapter, 1.10.3 works (Edge verified).
        if (!prefs.contains(PREF_DXVK_OLD)) prefs.edit().putBoolean(PREF_DXVK_OLD, true).apply();

        webView = new WebView(this);
        WebView.setWebContentsDebuggingEnabled(true);
        webView.setBackgroundColor(0xFF0d1117);
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setAllowFileAccess(true);
        webView.setWebViewClient(new WebViewClient());
        webView.addJavascriptInterface(new Bridge(), "Android");
        setContentView(webView);
        webView.loadUrl("file:///android_asset/mabinogi/index.html");

        RootFS rootFS = RootFS.find(this);
        if (!rootFS.isValid() || rootFS.getVersion() < RootFSInstaller.LATEST_VERSION) {
            lastMessage = "Installing Android runtime files (first run, ~1 min)...";
            RootFSInstaller.installIfNeeded(this);
        }
    }

    @Override
    protected void onDestroy() {
        executor.shutdownNow();
        super.onDestroy();
    }

    private Container findContainer() {
        ContainerManager manager = new ContainerManager(this);
        int savedId = prefs.getInt(PREF_CONTAINER, -1);
        for (Container c : manager.getContainers()) {
            if (c.getName().equals(CONTAINER_NAME)) return c;
        }
        if (savedId > 0) {
            Container c = manager.getContainerById(savedId);
            if (c != null) return c;
        }
        return null;
    }

    private File prefixDir(Container c) {
        return new File(c.getRootDir(), ".wine");
    }

    private File driveC(Container c) {
        return new File(prefixDir(c), "drive_c");
    }

    private void writeBat(Container c, String name, String content) {
        try {
            File f = new File(driveC(c), name);
            try (FileOutputStream out = new FileOutputStream(f)) {
                out.write(content.replace("\n", "\r\n").getBytes("UTF-8"));
            }
        }
        catch (Exception e) {
            MabinogiLog.append(this, "cannot write " + name + ": " + e);
        }
    }

    private void writeLaunchScripts(Container c) {
        File override = new File(c.getRootDir(), ".mabi_play_override");
        if (override.isFile()) {
            try {
                String content = new String(java.nio.file.Files.readAllBytes(override.toPath()), "UTF-8").replace("\r", "");
                writeBat(c, "mabi_play.bat", content);
            }
            catch (Exception e) {
                MabinogiLog.append(this, "override failed: " + e);
            }
        }
        else {
            writeBat(c, "mabi_play.bat",
                "@echo off\n" +
                "cd /d \"C:\\Program Files (x86)\\Nexon\\Nexon Launcher\"\n" +
                "nexon_launcher.exe " + PLAY_ARGS + "\n" +
                ":keepalive\n" +
                "ping -n 11 127.0.0.1 >nul\n" +
                "tasklist | find /i \"nexon_\" >nul && goto keepalive\n" +
                "tasklist | find /i \"client.exe\" >nul && goto keepalive\n");
        }
        writeBat(c, "mabi_install.bat",
            "@echo off\n" +
            "\"C:\\windows\\tmp\\NexonLauncherSetup.exe\" /S\n");
    }

    private void startSession(Container c, String command, boolean truncateLog) {
        if (truncateLog) MabinogiLog.truncate(this);
        Intent intent = new Intent(this, XServerDisplayActivity.class);
        intent.putExtra("container_id", c.id);
        intent.putExtra("mabi_cmd", command);
        startActivity(intent);
    }

    /** Apply the verified prefix fixes on the worker thread, then launch the session on the UI thread. */
    private void provisionThenStart(Container c, String command, boolean watchdog) {
        lastMessage = "Preparing prefix...";
        executor.execute(() -> {
            try {
                MabinogiProvision.provision(MabinogiActivity.this, RootFS.find(MabinogiActivity.this), c);
            }
            catch (Exception e) {
                MabinogiLog.append(MabinogiActivity.this, "provision failed: " + e);
            }
            runOnUiThread(() -> {
                Container now = findContainer();
                if (now == null) now = c;
                writeLaunchScripts(now);
                if (watchdog) startLauncherCleanupWatchdog();
                startSession(now, command, true);
            });
        });
    }

    /**
     * Launcher cleanup watchdog, matching the released arm64-v1 APK: once a rendered client.exe /
     * Mabinogi window exists and BlackCipher64.aes is NOT running for 5 s, kill the Nexon launcher
     * helper processes only (never client.exe). In the verified working combo BlackCipher64.aes is
     * resident, so this stays idle during normal play.
     */
    private void startLauncherCleanupWatchdog() {
        if (launcherCleanupThread != null) launcherCleanupThread.interrupt();
        launcherCleanupThread = new Thread(() -> {
            boolean loggedClient = false;
            long readyAt = 0;
            try {
                while (!Thread.currentThread().isInterrupted()) {
                    Thread.sleep(1000);
                    ArrayList<Integer> clients = new ArrayList<>();
                    ArrayList<Integer> launchers = new ArrayList<>();
                    boolean blackCipherRunning = false;
                    File[] procs = new File("/proc").listFiles();
                    if (procs == null) continue;
                    for (File procDir : procs) {
                        if (!procDir.isDirectory()) continue;
                        int pid;
                        try { pid = Integer.parseInt(procDir.getName()); }
                        catch (NumberFormatException e) { continue; }
                        String name = ProcessHelper.getProcessName(pid);
                        if (name == null || name.isEmpty()) continue;
                        String lower = name.toLowerCase(Locale.US);
                        if (lower.endsWith("\\client.exe")) clients.add(pid);
                        else if (lower.endsWith("nexon_client.exe") || lower.endsWith("nexon_runtime.exe")) launchers.add(pid);
                        else if (lower.contains("blackcipher64.aes")) blackCipherRunning = true;
                    }
                    if (clients.isEmpty()) { readyAt = 0; continue; }
                    if (!loggedClient) {
                        loggedClient = true;
                        MabinogiLog.append(this, "cleanup: client.exe pid=" + clients + " launcher pids=" + launchers + " ngs=" + blackCipherRunning);
                    }
                    boolean rendered = false;
                    XServerDisplayActivity activity = XServerDisplayActivity.current;
                    if (activity != null) {
                        XServer xServer = activity.getXServer();
                        if (xServer != null) {
                            for (Window w : xServer.windowManager.getWindows()) {
                                String className = w.getClassName();
                                String winName = w.getName();
                                boolean gameWindow = (className != null && className.equalsIgnoreCase("client.exe")) ||
                                    (winName != null && winName.toLowerCase(Locale.US).contains("mabinogi"));
                                if (w.isRenderable() && gameWindow) { rendered = true; break; }
                            }
                        }
                    }
                    if (!blackCipherRunning && rendered) {
                        if (readyAt == 0) {
                            readyAt = System.currentTimeMillis();
                            MabinogiLog.append(this, "cleanup: NGS clear and client window rendered; waiting before launcher stop");
                        }
                        if (System.currentTimeMillis() - readyAt >= 5000 && !launchers.isEmpty()) {
                            for (int pid : launchers) {
                                try { ProcessHelper.killProcess(pid); }
                                catch (Exception e) { MabinogiLog.append(this, "cleanup kill failed pid=" + pid + ": " + e); }
                            }
                            MabinogiLog.append(this, "cleanup: killed Nexon launcher pids=" + launchers + " client=" + clients);
                            return;
                        }
                    }
                    else {
                        readyAt = 0;
                    }
                }
            }
            catch (InterruptedException ignored) {}
            catch (Exception e) {
                MabinogiLog.append(this, "cleanup failed: " + e);
            }
        }, "mabi-cleanup");
        launcherCleanupThread.setDaemon(true);
        launcherCleanupThread.start();
    }

    private void runWineboot(Container c) {
        try {
            RootFS rootFS = RootFS.find(this);
            File rootDir = rootFS.getRootDir();
            File prefix = new File(c.getRootDir(), ".wine");
            File driveC = new File(prefix, "drive_c");
            File tmpDir = new File(rootDir, "tmp");
            if (!tmpDir.isDirectory() && !tmpDir.mkdirs()) throw new IllegalStateException("cannot create " + tmpDir);
            new File(tmpDir, "shm").mkdirs();
            driveC.mkdirs();
            String wineboot = rootDir.getPath() + "/opt/wine/bin/wineboot";
            ProcessBuilder pb = new ProcessBuilder(wineboot, "-u");
            pb.directory(driveC);
            java.util.Map<String, String> env = pb.environment();
            env.put("WINEPREFIX", prefix.getPath());
            env.put("HOME", new File(rootDir, RootFS.HOME_PATH).getPath());
            env.put("TMPDIR", tmpDir.getPath());
            env.put("PATH", rootDir.getPath() + "/opt/wine/bin:" + rootDir.getPath() + "/usr/bin");
            env.put("LD_LIBRARY_PATH", new File(rootDir, "usr/lib").getPath());
            env.put("WINEESYNC", "1");
            env.put("WINEDEBUG", "-all");
            pb.redirectInput(new File("/dev/null"));
            pb.redirectErrorStream(true);
            pb.redirectOutput(ProcessBuilder.Redirect.appendTo(MabinogiLog.file(this)));
            Process p = pb.start();
            boolean done = p.waitFor(180, java.util.concurrent.TimeUnit.SECONDS);
            if (!done) p.destroy();
            MabinogiLog.append(this, "wineboot -u exit=" + (done ? p.exitValue() : -1));
        }
        catch (Exception e) {
            MabinogiLog.append(this, "wineboot failed: " + e);
        }
    }

    private void downloadSetup(Container c) {
        executor.execute(() -> {
            File marker = new File(c.getRootDir(), ".mabi-wineboot-done");
            if (!marker.isFile()) {
                lastMessage = "Updating Wine prefix (wineboot -u)...";
                runWineboot(c);
                try { marker.createNewFile(); } catch (Exception ignored) {}
            }
            lastMessage = "Applying Mabinogi prefix fixes...";
            MabinogiProvision.provision(this, RootFS.find(this), c);
            File dest = new File(driveC(c), SETUP_EXE);
            if (dest.isFile() && dest.length() > 100000) {
                lastMessage = "Nexon launcher bootstrap already downloaded";
                return;
            }
            lastMessage = "Downloading NexonLauncherSetup.exe...";
            MabinogiLog.append(this, "downloading " + SETUP_URL);
            HttpURLConnection conn = null;
            try {
                File parent = dest.getParentFile();
                if (!parent.isDirectory() && !parent.mkdirs()) throw new IllegalStateException("cannot create " + parent);
                URL url = new URL(SETUP_URL);
                conn = (HttpURLConnection)url.openConnection();
                conn.setInstanceFollowRedirects(true);
                conn.setConnectTimeout(30000);
                conn.setReadTimeout(60000);
                conn.setRequestProperty("User-Agent", "Mozilla/5.0");
                int code = conn.getResponseCode();
                if (code != 200) throw new IllegalStateException("HTTP " + code);
                File part = new File(dest.getPath() + ".part");
                try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(part)) {
                    byte[] buf = new byte[65536];
                    int n;
                    while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
                }
                if (!part.renameTo(dest)) throw new IllegalStateException("cannot rename installer");
                lastMessage = "NexonLauncherSetup.exe downloaded (" + (dest.length() / 1024) + " KB)";
            }
            catch (Exception e) {
                lastMessage = "Download failed: " + e.getMessage();
                MabinogiLog.append(this, lastMessage);
            }
            finally {
                if (conn != null) conn.disconnect();
            }
        });
    }

    private class Bridge {
        @JavascriptInterface
        public String state() {
            try {
                RootFS rootFS = RootFS.find(MabinogiActivity.this);
                Container c = findContainer();
                JSONObject o = new JSONObject();
                o.put("rootfs", rootFS.isValid() && rootFS.getVersion() >= RootFSInstaller.LATEST_VERSION);
                o.put("container", c != null ? c.id : 0);
                o.put("setup", c != null && new File(driveC(c), SETUP_EXE).isFile());
                o.put("launcher", c != null && new File(driveC(c), LAUNCHER_EXE).isFile());
                o.put("running", XServerDisplayActivity.isMabiRunning());
                o.put("msg", lastMessage);
                o.put("resolution", prefs.getString(PREF_RESOLUTION, "1280x720"));
                o.put("dxvkOld", prefs.getBoolean(PREF_DXVK_OLD, true));
                o.put("provisioned", c != null && MabinogiProvision.isProvisioned(c));
                o.put("log", MabinogiLog.tail(MabinogiActivity.this, 6000));
                return o.toString();
            }
            catch (Exception e) {
                return "{\"error\":\"" + e.getMessage() + "\"}";
            }
        }

        @JavascriptInterface
        public void prepare() {
            runOnUiThread(() -> {
                RootFS rootFS = RootFS.find(MabinogiActivity.this);
                if (!rootFS.isValid() || rootFS.getVersion() < RootFSInstaller.LATEST_VERSION) {
                    lastMessage = "Installing Android runtime files (first run)...";
                    RootFSInstaller.install(MabinogiActivity.this);
                    return;
                }
                ContainerManager manager = new ContainerManager(MabinogiActivity.this);
                Container existing = findContainer();
                if (existing != null) {
                    prefs.edit().putInt(PREF_CONTAINER, existing.id).apply();
                    writeLaunchScripts(existing);
                    downloadSetup(existing);
                    return;
                }
                try {
                    JSONObject data = new JSONObject();
                    data.put("name", CONTAINER_NAME);
                    data.put("screenSize", prefs.getString(PREF_RESOLUTION, "1280x720"));
                    data.put("envVars", Container.DEFAULT_ENV_VARS);
                    data.put("graphicsDriver", GraphicsDrivers.getDefaultDriver(MabinogiActivity.this));
                    data.put("dxwrapper", DXWrappers.DXVK);
                    data.put("wincomponents", "direct3d=0,directsound=0,directmusic=0,directshow=0,directplay=0,xaudio=0,vcrun2005=0,vcrun2010=0,wmdecoder=0");
                    data.put("drives", Container.DEFAULT_DRIVES);
                    data.put("audioDriver", Container.DEFAULT_AUDIO_DRIVER);
                    data.put("startupSelection", Container.STARTUP_SELECTION_ESSENTIAL);
                    data.put("desktopTheme", WineThemeManager.DEFAULT_DESKTOP_THEME);
                    data.put("hudMode", 0);
                    lastMessage = "Creating Mabinogi container...";
                    manager.createContainerAsync(data, container -> {
                        if (container == null) {
                            lastMessage = "Container creation failed";
                            return;
                        }
                        prefs.edit().putInt(PREF_CONTAINER, container.id).apply();
                        writeLaunchScripts(container);
                        downloadSetup(container);
                    });
                }
                catch (Exception e) {
                    lastMessage = "Prepare failed: " + e.getMessage();
                }
            });
        }

        @JavascriptInterface
        public void runInstall() {
            runOnUiThread(() -> {
                Container c = findContainer();
                if (c == null) { lastMessage = "Press Prepare first"; return; }
                provisionThenStart(c, "C:\\mabi_install.bat", false);
            });
        }

        @JavascriptInterface
        public void runPlay() {
            runOnUiThread(() -> {
                Container c = findContainer();
                if (c == null) { lastMessage = "Press Prepare first"; return; }
                provisionThenStart(c, "C:\\mabi_play.bat", true);
            });
        }

        @JavascriptInterface
        public void stop() {
            runOnUiThread(() -> {
                XServerDisplayActivity.stopCurrent();
                lastMessage = "Session stop requested";
            });
        }

        @JavascriptInterface
        public void setResolution(String res) {
            if (res == null || !res.matches("\\d+x\\d+")) return;
            prefs.edit().putString(PREF_RESOLUTION, res).apply();
            runOnUiThread(() -> {
                Container c = findContainer();
                if (c != null) {
                    c.setScreenSize(res);
                    c.saveData();
                }
            });
        }

        @JavascriptInterface
        public void setDxvkOld(boolean old) {
            prefs.edit().putBoolean(PREF_DXVK_OLD, old).apply();
        }

        @JavascriptInterface
        public void clearLog() {
            MabinogiLog.truncate(MabinogiActivity.this);
        }

        @JavascriptInterface
        public void openAdvanced() {
            runOnUiThread(() -> startActivity(new Intent(MabinogiActivity.this, MainActivity.class)));
        }
    }
}
