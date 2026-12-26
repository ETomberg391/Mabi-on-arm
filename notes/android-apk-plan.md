# Android APK plan (Pixel 6 / SD865) — 2026-12-20

Goal from the user: an Android APK with a frontend like the AppImage that starts the Nexon launcher, logs
in, downloads the game and runs `client.exe`.

## 1. Pixel 6 GPU viability

Pixel 6 = Google Tensor (G1), GPU **ARM Mali-G78 MP20** (Valhall, arch v9, JM frontend). Pixel 6a uses
the same Tensor G1 + Mali-G78 MP20.

Current Android ecosystem evidence (Dec 2026):
- **Mesa PanVK on mali_kbase (open source, Vulkan 1.4)** — `zenithblue-oss/panvk-kbase-android`:
  universal driver for Mali v6–v14 talked to `/dev/mali0`. Tested on **Pixel 6a (Mali-G78)**:
  PanProbe 41/41, PanPlay Wine/Proton + FEX + bundled X server D3D9/D3D10/D3D11/D3D12 (FL 11_x) pass.
  So an open Vulkan 1.4 driver exists for this GPU without the vendor driver.
- **MaliBridge / DroidDeck Mali** (`ASEbrahim/MaliBridge`, built on DroidDeck 0.8): DXVK 3.2 fork made for
  Mali, lists Mali-G78 / Tensor G1 (Pixel 6) among supported GPUs with community reports (smaller titles:
  Momodora ~52 fps, Blasphemous 2 ~21 fps on Galaxy S21/Mali-G78). It uses the device's own driver
  ("no custom GPU driver to install") for some paths; PanVK covers the open path.
- **Winlator 11.3** (Winlator is the mainstream Android Wine app: Wine + Box64 + Turnip/Mesa + its own
  XServer; Adreno works best; Mali support is the weaker side).
- DXVK 3.2 needs Vulkan 1.3 + features; PanVK provides 1.4 on Valhall. Vendor Mali-G78 Android driver
  may be lower; testing with PanVK is the safer route. DXVK 1.10.3 (D3D9 only, Vulkan 1.1) is the
  fallback if only an older driver is available (same fallback the project documents for Kepler).

Verdict: **Pixel 6 is a plausible first test device for a D3D9 game** — GPU driver side is covered by
PanVK (or MaliBridge's D3D8–11), not guaranteed vendor driver. Two risks remain on Pixel 6:
- CPU: Tensor G1 (2×X1 + 2×A76 + 4×A55) with x86-32/64 translation (FEX/Box64); Mabinogi is single-thread
  CPU-bound even on x86 (notes: ~1.2 cores on i7-9750H).
- NGS anti-cheat under Android/proot/emulation — untested; same risk as any Wine session plus proot/ptrace.

SD865 (Adreno 650) is the stronger GPU target: Mesa Turnip is mature and Winlator-verified. Pixel 6 is
the harder-but-possible one.

## 2. What an Android APK actually needs (not a repackage of the AppImage)

The arm64 Linux AppImage/runner is **glibc**. Android is **bionic** and has no X11/Wayland, no system
Vulkan ICD path for glibc processes, no exec from writable app storage (targetSdk ≥ 29), and kills
background processes. An APK that runs Mabinogi needs:

1. **glibc userland in a container**: `proot` + Ubuntu 24.04 arm64 rootfs (or Termux/proot-distro style)
   inside app-private storage. Our arm64 runner (glibc ≥2.38, aarch64 ELF) fits in a 24.04 arm64 rootfs.
   Alternative: build Wine for Android/bionic (Termux has `hangover-wine` 11.16 recipe in
   termux-packages x11-packages; would need h5 patches + 12.0-rc3 port) and avoid proot.
2. **X11 surface**: no display server on Android. Need an in-app X server (Termux:X11 / PanPlay's built-in
   X server / Winlator's XServer) presenting through `SurfaceView`/`ANativeWindow`, with touch→mouse,
   keyboard, gamepad input.
3. **Vulkan path for Wine**: bundled Vulkan loader + driver for the SoC:
   - Pixel 6 (Mali-G78): PanVK (Mesa, mali_kbase) as above; must be available to the Wine process inside
     the container.
   - SD865 (Adreno 650): Turnip (Mesa freedreno) like Winlator.
   - Linux glibc Vulkan drivers from Ubuntu do not simply use Android's vendor ICD; the APK stack must
     package the right loader/driver pair (Winlator/PanPlay already solved this for their stacks).
4. **Audio**: PulseAudio/ALSA inside the container bridged to Android audio (AAudio/OpenSL) via an app
   wrapper (Winlator's android_alsa / Termux pulseaudio + audio wrapper).
5. **Process survival**: foreground service + wake lock during install/download/play; keep the rootfs in
   app-private ext4 (`/data/data/...`) — **not** shared storage (FUSE/sdcardfs lacks symlinks and is
   case-insensitive; a Wine prefix cannot live there).
6. **Assets**: APK sideloaded (GitHub releases, <2 GB/asset). First-run download/extract options:
   Ubuntu rootfs (~300–500 MB), runner tarball (~130 MB), optional prefix skeleton, fonts. The ~16 GB
   client still comes from Nexon's CDN via the launcher inside Wine (default `C:\Nexon\Library\mabinogi`
   in the prefix), same as on x86_64.
7. **16 KB page size**: Android 15+ future-proofing — build native binaries/proot/X server with 16 KB page
   alignment (`-Wl,-z,max-page-size=16384`); Pixel 6 currently runs a 4 KB kernel so not blocking there.
8. **Licensing / anti-cheat**: Wine/Hangover/FEX/Box64/DXVK/Mesa are LGPL/MIT/zlib — ship sources/patches
   with the APK (the runner's `BUILD/` provenance already does this for Wine). NGS runs inside Wine and is
   not modified; proot/ptrace and emulation are new detection surfaces (unknown, must test).

## 3. Premade prefix — viable?

Yes, with conditions:
- Build the prefix with the **arm64 runner** (`wine-12.0rc3-arm64-h1`) on an arm64 Linux box (or inside
  proot) — a prefix built by x86_64 Wine carries x86_64 DXVK in system32 and is wrong for the arm64 runner.
  Our arm64 runner ships DXVK 3.2.1 arm64x in `files/lib/wine/dxvk/aarch64-windows` and x32 in
  `i386-windows`; `link_dxvk`/installer pin them into system32/syswow64.
- `core/golden_prefix.sh export` strips the ~16 GB client, Nexon launcher runtime, login session
  (`NexonLauncher`/`AppData/**`), NGS state, logs and the game shortcuts, leaving the Windows skeleton
  plus its bootstrap. The existing golden skeleton is ~677 MB compressed.
- Symlinks: the skeleton stores absolute links into the runner; `golden_prefix.sh restore` re-points them
  by basename/arch (patched for aarch64). Still needs `scrub` after restore because `Z:\home/...` paths
  differ in proot.
- Never publish a prefix that has ever logged in (cookies/tokens in `AppData`/NexonLauncher). Export a
  fresh prefix built with `--skip-launcher`/before first login, verify with the export's leftover count.
- For the APK: shipping 677 MB in the APK is heavy; better as a first-run download or build the prefix on
  device with the installer's from-nothing path + `core/registry/*.reg` (which is what makes the login page
  paint; measured 16.84% paint from nothing + registry vs 0.00% bare). Test both; a premade skeleton is a
  fallback if wineboot under proot/FEX is unreliable/slow.
- App-private storage is required (ext4, symlinks, case-sensitive). Windows paths in the prefix use
  `C:\...`; host path scrub is already implemented.

## 4. APK architecture options

| Option | What it is | Effort / risk |
|---|---|---|
| **A. Fork Winlator 11.3** (LGPL-2.1, brunodev85/winlator) | Its Android app already has proot rootfs, XServer, input, audio, Vulkan/Turnip, component install. Replace its UI with our WebView frontend + add our arm64 runner/h5 patches as a component | Android SDK/NDK + Gradle build; fork is big (Java/Kotlin + native submodules); Winlator's Wine is x86_64+Box64, so either run our arm64 runner as a glibc component inside its rootfs or port patches to its Wine. Biggest chance of working GPU/input/audio |
| **B. Fork PanPlay** (zenithblue-oss/panvk-kbase-android apps/panvk-launcher) | Built-in X server + Wine/Proton with FEX-Emu + bundled PanVK (tested on Pixel 6a Mali-G78). Closest stack to Hangover (ARM64 Wine + FEX) | Repo ~1 GB; no license metadata visible (check source/licences before redistributing); replace launcher UI with ours; bundle our patched runner |
| **C. Own minimal Android app + Termux-style components** | Kotlin WebView UI + proot + embedded rootfs + Termux:X11 X server + PanVK + our runner | Full control, but X server/native proot/audio/vulkan integration from scratch is a multi-session project |
| **D. Termux + Termux:X11 + proot-distro (no custom APK)** | User installs Termux + Termux:X11; run our arm64 runner inside proot Ubuntu; Termux has bionic `hangover-wine` package too | Fastest smoke test of the arm64 runner/UI on the phones, but not a single APK; GPU via Termux's Vulkan loader/Turnip or PanVK package; Termux:X11 display |

Recommendation: first get the arm64 h5 runner + arm64 AppImage/tarball built and smoke-tested on the phones
via route D (or inside a rootfs), then pick A or B for the APK rather than writing an X server and Vulkan
stack from scratch. A's LGPL-2.1 is the cleanest license and its XServer/Vulkan plumbing is already proven
on Mali/Adreno; PanPlay (B) is the closest to our ARM64 Wine+FEX design and has explicit Pixel 6a validation.

Frontend reuse: our `ui/` is plain HTML/CSS/JS plus bash CGI over busybox httpd. An Android WebView can
load the same `ui/index.html` if the backend runs in the container (busybox httpd on loopback; WebView
loads `http://127.0.0.1:PORT`) — reuse the UI nearly unchanged and implement the CGI actions in the
container/proot.

## 5. Implemented fork (v1, 2026-12-20)

Fork of Winlator 11.3 (`brunodev85/winlator-app`, LGPL-2.1) built locally with Android SDK 35 + NDK
24.0.8215888 + CMake 3.22.1 (`android-sdk` under `~/android-sdk`). Overlay sources are kept in
`android/winlator-app-overlay/`; output APK is `Mabinogi-ARM64-debug.apk` in the release-assets folder
(not committed).

What the v1 APK changes:
- `assets/rootfs.tzst` (128 MB): Winlator's glibc-2.39 AArch64 rootfs with `/opt/wine` replaced by the
  patched ARM64 runner (`wine-12.0rc3-arm64-h1`: Hangover Wine 12.0-rc3 + FEX/Box64 DLLs + h5 patches +
  DXVK 3.2.1 arm64x/x32 + DXVK 1.10.3 x32 fallback). ELF interpreters in the runner are patched to
  `/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1` (Winlator's patched glibc loader
  expects rootfs-prefixed paths). Missing runtime libs (libpcap/sane/udev/usb/wayland/xkbcommon/
  xkbregistry + dbus/xml2/cap/ffi/ibverbs closure) copied into rootfs/usr/lib. Package id stays
  `com.winlator` because Winlator's rootfs libraries have that path compiled in (do not install next to
  the official Winlator).
- `ContainerManager.copyCommonDlls("aarch64-windows", ...)` and `restoreBuiltinDllFiles` use
  aarch64-windows builtins.
- `GuestProgramLauncherComponent`: `wine …` guest commands run `/opt/wine/bin/wine` directly (no
  box64), set `WINEDLLOVERRIDES` for DXVK, work dir = active container's `drive_c`.
- `XServerDisplayActivity`: intent extra `mabi_cmd` overrides the guest command (used for
  `C:\mabi_install.bat` / `C:\mabi_play.bat`); `copyMabinogiDxvk()` copies our runner's arm64x/x32
  DXVK DLLs into the container (or x32 DXVK 1.10.3 when the `mabi_dxvk_old` pref is set) and skips
  Winlator's x86 DXVK/vkd3d extraction; session log captured into `files/mabinogi.log`.
- `MabinogiActivity` (new launcher, WebView): our Mabinogi UI (styling/layout from `ui/index.html`)
  with a JS bridge for Prepare, Install Nexon Launcher, Run, Stop, resolution, DXVK 1.10.3 toggle,
  logs, Advanced (stock Winlator UI). **No Nexon material is baked into the APK or rootfs**: "Prepare"
  creates the container (`Mabinogi`), runs `wineboot -u` on it (container pattern is Winlator's stock
  Wine 10.10 prefix; wineboot upgrade was required for the NSIS installer to return 0), then downloads
  `NexonLauncherSetup.exe` from Nexon's CDN to `drive_c/windows/tmp/`. "Install Nexon Launcher" runs
  `C:\mabi_install.bat` (`"C:\windows\tmp\NexonLauncherSetup.exe" /S`). "Run Game" runs
  `C:\mabi_play.bat` (`cd` to `Program Files (x86)\Nexon\Nexon Launcher`, `nexon_launcher.exe` with the
  project's known-good Electron switches). The ~16 GB game client is downloaded by the Nexon launcher
  after login, as on Linux.
- `MainActivity` remains for the Advanced button; manifest launcher entry is `MabinogiActivity`;
  app label is "Mabinogi ARM64".

Validation done on this x86_64 host (no phone connected):
- Runner executed under `qemu-aarch64-static` + rootfs (`ld-linux` baked path via a host symlink at
  `/data/data/com.winlator/files/rootfs`): `wine --version` = `wine-12.0-rc3 (Hangover)`, prefix
  creation, `cmd /c ver` = Windows 10.0.19045, 32-bit `syswow64\cmd.exe` via WowBox64
  (`PROCESSOR_ARCHITEW6432=ARM64`), `.bat` execution all pass.
- Winlator container-pattern prefix + `wineboot -u` + NexonLauncherSetup.exe `/S` installed
  `Program Files (x86)/Nexon/Nexon Launcher/nexon_launcher.exe` under qemu (rc=0). Without wineboot -u
  the old Winlator 10.10 pattern made NSIS return 53.
- APK built (278 MB, debug signed), manifest resolves to `com.winlator/.MabinogiActivity`, label
  "Mabinogi ARM64"; rootfs asset sha256 matches app asset; no Nexon/Mabinogi executables present in
  rootfs/container assets.

Not yet verified (needs Pixel 6):
- On-device rootfs extraction, Wine execution on Android kernel/bionic, XServer/Vortek rendering,
  DXVK on Mali-G78 (vendor Vulkan vs PanVK; DXVK 3.2.1 needs Vulkan 1.3; toggle 1.10.3 for Vulkan 1.1),
  audio, input, Nexon launcher Electron GPU process, game login/download, NGS behavior.
- Our identity/SMBIOS/env/LFH patches are compiled into the runner, but this v1 frontend does not yet
  apply `identity.env` registry writes / `core/registry/*.reg` / font links from the Linux project.
  Next step after first launch: port the Linux setup steps or wire the existing bash scripts inside
  the rootfs (needs a minimal Ubuntu userland overlay: bash/coreutils/curl plus ldd-free checks).
- Screen resolution change updates the container for the next launch; DXVK toggle also applies next
  launch (copy happens in `extractDXWrapperFiles` when cache id changes).
- Target package id `com.winlator` means it conflicts with an installed official Winlator; change
  package id + repatch rootfs libs if side-by-side installs are needed later.

## 6. First Pixel 6 run (2026-12-20) — first blocker fixed

The first on-device run reached: runtime files extracted (`yes`), container #1 created, Nexon setup
downloaded (`yes`), launcher not yet installed; Session log showed:

    wineserver: mkdir /tmp/.wine-10327: Permission denied

Cause: Wine's wineserver/ntdll keep their server socket directory at a hard-coded `/tmp/.wine-<uid>`
unless compiled with `__ANDROID__`. Our runner is a glibc aarch64 build, so it used `/tmp`, and Android
has no writable `/tmp` for the app. Upstream Wine already has the Android branch: put the directory under
the prefix (`<config_dir>/.wineserver`). Added `build/wine-12.0rc3-android-tmp.patch`, which makes both
`server/request.c` and `dlls/ntdll/unix/server.c` always use `%s/.wineserver` under `config_dir`
(the active prefix), and rebuilt `wine-12.0rc3-arm64-h1`. Also added `/tmp` (mode 1777) to the Android
rootfs and made `MabinogiActivity.runWineboot` create `rootfs/tmp/shm` before running `wineboot -u`.

## 7. Pixel 6 on-device bring-up (2026-12-21/22) — launcher login reached

Device: Google Pixel 6 (`oriole`, Tensor G1, Mali-G78, 8 cores, 2400x1080). Work was done over
adb; the running launcher/downloader was **not** stopped once login/download started.

### What works now

- Runtime extraction, container #1, `NexonLauncherSetup.exe /S` bootstrap and the launcher's ~320-file
  runtime download all succeeded on-device.
- Nexon launcher login page loads and paints; the account was logged in, and the launcher started
  downloading the game client into `C:\Nexon\Library\mabinogi` (progress 10%+ when this note was written).
- `did-finish-load main` is the discriminator, same as in the Linux notes (`notes/STATUS.md` §1875):
  it fires ~27–34 s after `create_window => main` with the workarounds below.

### Launcher patches (manual on-device, archived in `android/nexon-launcher-patches/`)

The bootstrap leaves `bin/nexon_client/resources/app.asar`; Electron loads an unpacked
`resources/app` in preference, so we extracted it there and applied:

1. **Native FFI shim** — `main/modules/__utils/windows-api.js` uses `ref-napi`/`ffi-napi` native
   `.node` addons, which do not work in this ARM64 Wine/Box64 stack. Replaced with a pure-JS
   registry store (`~/.config/nexon_registry_shim.json`, including `MachineGuid` and
   `HKCU\SOFTWARE\Nexon Launcher`) and stubbed `node_modules/ffi-napi/lib/ffi.js`. The shim covers
   `regutil.getString/setString/split_regkey`, `getReg/setReg`, `getFreeSpace`, `shellExecute`,
   version helpers and no-op library calls.
2. **Tooltip window** — the coreapp opens an 800x300 transparent, always-on-top `tooltip`
   BrowserWindow at startup. Winlator's X server has no XShape/compositing (`Xlib: extension
   "SHAPE" missing on display ":0"`), so it paints opaque black across the login form. Patched
   `main/windows-handler.js` to skip `win.show()` for `tooltip` and
   `main/modules/nxl-api/handler/main-handler.js` to make `tooltipShow` a no-op with a guarded
   `tooltipSend`.
3. **Fonts / font registry** — prefix has 30 Microsoft core fonts in `drive_c/windows/Fonts`
   (`arial.ttf` 275572, `times.ttf` 330412, `cour.ttf` 302688, `georgia.ttf` 142964) plus 5 Wine
   TTF faces copied from `opt/wine/share/wine/fonts` (marlett, symbol, tahoma, tahomabd, wingding).
   `system.reg` + `user.reg` carried 454+ host/Unix font entries (`\??\unix\system\fonts\...`,
   `Z:\opt\wine\...`) that point at paths absent in the Android rootfs. With wineserver stopped,
   both registry hives were cleaned to keep only basenames present in `drive_c/windows/Fonts`
   (system.reg kept 70 / dropped 462; user.reg kept 6 / dropped 227); originals backed up as
   `*.prefontclean`. Script: `android/nexon-launcher-patches/clean-font-registry.py`.

### Electron flags (now in `MabinogiActivity.PLAY_ARGS`)

- **`--js-flags=--jitless`** — **required** on this stack. With default V8 JIT, the renderer's
  `CrRendererMain` pegs ~1 core a few seconds after preload (preload completes, DOM ready/title set,
  `launcher-react` logs, then the event loop stops; CDP `Runtime.evaluate` never returns) and
  `did-finish-load main` never fires. With `--jitless`, load completes in ~27–34 s and the page DOM
  is fully populated (main document + `https://www.nexon.com/account/en/login?autologin=true` iframe
  with the login form). Cost: UI is sluggish and the renderer burns ~0.5 core. Root cause is likely
  V8-generated x86 code under Box64/WowBox64; a lighter flag (`--no-turbofan` / `--no-sparkplug`)
  or Box64 setting has not been tested yet.
- **`--disable-gpu`** — required for painting here. Without it the window renders white (DXVK GPU
  path cannot present; logs include `VK_KHR_win32_surface` not supported in this Hangover/winevulkan
  build). With `--disable-gpu` Electron uses software compositing and the page paints. Note this is
  the opposite of the x86_64 Linux notes, where `--disable-gpu` was the blank-screen failure and
  DXVK rendered. The marker file `...\Nexon Launcher\disable-gpu` makes `main.js:74` append the
  same switch; the device had the marker plus a temporary `.mabi_play_override` while testing.
- `--remote-debugging-port=9222` — used for diagnostics via `adb forward tcp:9222 tcp:9222` and
  `/json/list` + CDP `Runtime.evaluate`; kept in the debug APK.
- Launcher `mabi_play.bat` now loops keepalive with `ping`/`tasklist` and `runWineboot` redirects
  stdin from `/dev/null` (ZeroMQ stdio IPC / EOF issue from the Linux notes).

### Download behaviour / performance observed

- `nexon_runtime.exe` (installer/download/verify) is the active worker at ~1 full core
  (largely single-threaded, plus Box64 translation); Electron renderer ~0.5 core under `--jitless`;
  main process ~0.1 core — the other cores are idle. This is why the UI feels slow even though the
  network is fine.
- Launcher log download rate samples: ~10–24 MB/s; progress 8% → 10% in ~12 s (16 GB client, so
  download should be ~15–25 min on a good link).
- Client launch (`client.exe`), D3D9/DXVK rendering, audio/input and NGS are **not yet tested**;
  download was still running when this note was written.

### Still to automate / open risks

- Bake launcher patch application (unpack app.asar, copy shim + ffi stub, tooltip patch), font
  seeding (Microsoft core fonts + Wine TTF), registry cleanup and the final Electron flags into the
  APK/Prepare flow so a fresh device works without adb. Currently the working state lives in the
  on-device prefix; `android/nexon-launcher-patches/` archives the code/shims and instructions.
- Find a faster V8/Box64 configuration than `--jitless` for a responsive UI.
- Check `client.exe` launch: DXVK D3D9 also needs a usable Vulkan Win32 surface/swapchain; if the
  missing `VK_KHR_win32_surface` blocks it, the game window may need a different DXVK/Wine path
  (or software rendering) — unverified until download completes.
- Cosmetic: Wine's console window (small white bar top-left) is still visible from `cmd.exe`/bootstrap;
  hide it later. Tooltip hover text is disabled by the tooltip fix.

## 8. After client download: DirectX/VC++ prerequisites, NGS/BlackCipher and memory (2026-12-22)

### Download and DirectX/VC++ dependency modal

- The 16.7 GB client finished downloading at ~04:49 UTC into `C:\Nexon\Library\mabinogi` (`appdata/Client.exe`
  is PE32+ x86-64, `Mabinogi.exe` PE32 x86). Pressing Play opened the launcher's "Installing DirectX End User
  Runtime..." modal with no way to complete/cancel it.
- Root cause confirmed from `drive_c/windows/logs/DXError.log`:
  `dxwsetup.cpp:76 CDXWSetup::CDXWSetup - Failed API: RegisterInstallEngineCallback() (0x80004001) - Not
  implemented.` The launcher's install script `12ac766ca6405ed8` (DirectX 9.0c Runtime) runs
  `redist\directx\dxwesetup.exe /Q`; it extracts Microsoft's `dxwebsetup.exe` wrapper to
  `Temp\IXP000.TMP\dxwsetup.exe /windowsupdate`, fails, and the inner process stays running; the launcher
  modal waits forever. The second script `251843ba9d6caeef` is VC++ 2010 (`vcredist_x64.exe`/`vcredist_x86.exe
  /q /norestart`).
- The DLLs already in the prefix were Wine builtins, not Microsoft's:
  `syswow64/d3dx9_43.dll` 577,536 B and `system32/d3dx9_43.dll` 1,703,936 B (Microsoft's are
  1,998,168 B / 2,401,112 B; `Client.exe` also carries its own `appdata/D3DX9_42.dll` and `D3DX9_43.dll`).
- Fix used on-device (prefix stopped):
  - Microsoft `directx_Jun2010_redist.exe` (96 MB, sha256 `053f76d...`, verified) unpacked with `cabextract`;
    placed the 8 runtime DLLs (`d3dx9_43`, `d3dx10_43`, `d3dx11_43`, `d3dcsx_43`, `d3dcompiler_43`,
    `xaudio2_7`, `xactengine3_7`, `xapofx1_5`) x86 -> `syswow64`, x64 -> `system32`.
  - Microsoft VC++ 2010 `vcredist_x86.exe`/`vcredist_x64.exe` extracted (`vc_red.cab`) and placed
    `msvcr100`, `msvcp100`, `vcomp100`, `mfc100`, `mfc100u`, `mfcm100`, `mfcm100u`, `atl100` in both trees.
  - Added all names to `HKCU\Software\Wine\DllOverrides` = `native,builtin` (backed up
    `system.reg`/`user.reg` as `.predirectx`).
  - Read the launcher's Python install-script logic (`bin/modules/contenttools/installscript.pyc`,
    decompiled): a prerequisite with a `registry` object and no `value_name` is skipped when the key already
    exists. Added `HKCU\Software\Nexon Launcher\Prerequisites\directx` and the two VC++ 2010 product keys
    `HKLM\Software\Classes\Installer\Products\{1926E8D15D0BCE53481466615F760A7F, 1D5E3C0FEDA1E123187686FED06E995A}`
    (plus Wow6432Node twins).
  - After restarting the launcher, Play skipped both dependency modals and went straight to launch; no
    `dxwsetup`/`vcredist` process started.

### NGS / BlackCipher

- Client launch still did not stay up. User confirmed **BlackCipher/NGS is required for `client.exe`**. Observed:
  no `BlackCipher*/NGClient*` logs or processes are created, and `drive_c/ProgramData/Nexon/NGS` was absent
  (the launcher's per-product install script list only requested DirectX + VC++ 2010; NGS Service is predefined
  script `d2746d87e2cbfa39`, which runs `NGS_Installer.exe install -download` and checks
  `HKCU\Software\Nexon\NGS\NGService\0`).
- Ran `NGS_Installer.exe install -download` on-device: it downloaded 8.3 MB and extracted `NGService.exe`
  (3,839,576 B) to `windows/tmp`, then ran `NGService_Install.bat` -> `NGService.exe -install`. That inner
  broker pegged ~100% CPU for minutes, never created `ProgramData/Nexon/NGS` or the service key, and the
  installer sat on a "Starting up..." dialog; the session was force-stopped.
- Manual fallback applied (not yet validated): copied `NGService.exe` to
  `ProgramData/Nexon/NGS/NGService.exe` (+ `temp/`, `stub/`), added
  `[System\ControlSet001\Services\NGS]` (`ImagePath = C:\ProgramData\Nexon\NGS\NGService.exe -service`,
  `Type=0x110`, `Start=3`, `ObjectName=LocalSystem`, `WOW64=1`), and added
  `HKCU\Software\Nexon\NGS\NGService\0` prerequisite key.
- Note the upstream notes' observation: on a working Linux prefix `ProgramData/Nexon/NGS/NGService.exe` was
  created when the client first ran, the service was `STOPPED` during play, and `BlackCipher64.aes` ran as its
  own process; the service broker fires and exits. A clean NGS install/service start still needs validation.

### Memory / freeze on Pixel 6 (GrapheneOS)

- Device: Pixel 6 on **GrapheneOS**, 7.6 GB RAM, 3.07 GB zram swap. During Play attempts:
  - RAM: `MemFree` ~72 MB, `MemAvailable` ~765 MB; swap **3057/3071 MB used** (only ~14 MB free).
  - Launcher alone: six `nexon_client.exe` processes totaling ~2.5 GB RSS (including the hidden `tooltip`
    window's renderer ~500 MB); plus other apps (Roku remote ~400 MB, Play Store ~590 MB, etc.).
  - No root (`adbd cannot run as root in production builds`), so zram cannot be resized and no disk swap file
    can be added; GrapheneOS does not support root/custom kernels (forum examples only via custom kernel/root).
- Freed memory by force-stopping background apps and the old launcher: free RAM 72 MB -> **~2.85 GB**, swap
  used 3057 -> **~2.28 GB** (791 MB free). Also patched `main.js` to **not create** the tooltip window at all
  (`open_window('tooltip')` removed; saved ~500 MB when relaunched).
- Play timing observed with free RAM: launcher verification + install scripts + SDK ~?; `client.exe` (x86-64,
  FEX) appeared ~46 s after the Play tap, RSS grew 124 -> 179 MB under FEX, then vanished ~10 s later. With
  the manual NGS service in place, Play still left the launcher on the spinner / froze at the login menu and
  no `client.exe`/BlackCipher stayed running. User reports the screen freezes at the same point when clicking
  Play (the NGS/BlackCipher splash never appears). During one monitor `adb` lost the device (`no devices/
  emulators found`) — device/UI freeze or crash.
- Likely contributors, in order: NGS/BlackCipher not initialising; GPU/Vortek Vulkan + DXVK on Mali-G78
  (DXVK/FEX path untested for the 64-bit client; Wine's `VK_KHR_win32_surface` warning on this runner);
  severe memory pressure/swap exhaustion; FEX 64-bit emulation being slow (~46 s to spawn client).
- Next device to try: **Razer Edge 5G (8 GB, Snapdragon G3x Gen 1 / Adreno)** — different SoC/GPU/Vulkan
  driver than Tensor G1/Mali-G78; same 8 GB RAM but can isolate GPU-driver vs. Mali/Vortek vs. NGS issues.
  Prepare an updated APK/flow with the launcher patches, Microsoft DirectX/VC++ install, manual NGS files and
  no-tooltip memory saving before testing.

## 2026-12-22 — Razer Edge 5G reaches in-game; 8 GB LMK limit

- Device: Razer Edge 5G, Snapdragon G3x Gen 1 / Adreno 660, 8 GB RAM, Android 12.
- After applying the on-device prefix fixes (NGS/BlackCipher registration, Microsoft DirectX/VC++ prerequisites,
  patched Nexon launcher `app.asar` with original `ffi-napi` ART service + `windows-api` shim + hidden tooltip,
  DroidDeck FEX, DXVK 1.10.3 x32 fallback, `turnip,zink`), the APK reached the Mabinogi login screen and
  **entered the game**: the player walked around and attacked enemies. This is the first verified in-game
  Android ARM64 session.
- Input fix in overlay `InputDeviceManager`: synthetic button press/release is delivered to the pointer window
  (game `client.exe` window/descendant) instead of the active X pointer-grab window. The previous grab window was
  an internal `nexon_client` window, so clicks were lost while hover still worked. Press and release must use the
  same target.
- Memory: five/six `nexon_client.exe` processes (~2.2 GB) + `client.exe` (~2.5–3 GB) + `BlackCipher64.aes` on
  8 GB RAM still triggers Android `lowmemorykiller`:
  `Kill 'com.winlator' ... oom_score_adj 0 ... reason: device is not responding`. It kills the whole Winlator
  process even after background Google apps are disabled/force-stopped. No root on the device; zram/swap cannot
  be resized.
- Launcher lifecycle findings:
  - Killing `nexon_client.exe` too early (as soon as `client.exe` appears) causes `Failed to Init NXALauncher`.
  - `BlackCipher64.aes` stays running while in-game; waiting for that process to exit before cleanup is wrong.
  - Automatic cleanup was removed from the v1 source tree; the published arm64-v1 APK still carried the
    `startLauncherCleanupWatchdog` implementation (it only kills launcher pids when a rendered client/Mabinogi
    window exists and `blackcipher64.aes` is absent for 5 s — idle when NGS is resident, as in the verified
    working combo). arm64-v2 restores that watchdog verbatim in `MabinogiActivity`; freeing the launcher while
    NGS is running remains an untested future idea (`notes/arm-ideas-12-25-2026.md` §1).
- Source overlay now carries the full modified fork surface: `MabinogiActivity`, `MabinogiLog`,
  `MabinogiProvision`, `MabinogiReg`, `MabinogiAsar`, `XServerDisplayActivity`, `ContainerManager`,
  `GraphicsDrivers`, `ProcessHelper`, `GLRenderer`, `TouchpadView`, `RootFSInstaller`,
  `GuestProgramLauncherComponent`, `DesktopHelper`, `InputDeviceManager`, `WindowManager`,
  `XClientRequestHandler`, `WindowRequests`, `AndroidManifest.xml`, `strings.xml`, and
  `assets/mabinogi/index.html`.

## 9. arm64-v2 APK automation (2026-12-25) — the working combo applied by the app

The 2026-12-25 working combo (`docs/razer-edge-working-combo.md`) was applied by hand to the Edge prefix
during that session. arm64-v2 automates it in `MabinogiActivity` / `XServerDisplayActivity` via three new
classes:

| class | role |
|---|---|
| `MabinogiProvision` | copies `assets/mabi/redist/{directx,vc2010}/{x64,x86}` DLLs into `system32`/`syswow64`; copies the 5 Wine TTF faces from the rootfs and installs the Microsoft corefonts (11 SFX/CAB packages downloaded from the corefonts SourceForge project — same packages winetricks fetches, EULA applies; nothing Microsoft-font is bundled) and unpacks them with the bundled aarch64 `cabextract` run through `usr/lib/ld-linux-aarch64.so.1`; selects DXVK (assets 1.10.3 when `mabi_dxvk_old`, default true; else rootfs 3.2.1); kills any lingering `wineserver`; runs the registry patch; patches `resources/app.asar`; writes prefix marker `.mabi-provisioned` |
| `MabinogiReg` | pure-Java text edits of `user.reg` / `system.reg`: `HKCU\Software\Wine\DllOverrides` native,builtin for the 30 redistributable/runtime names; `HKCU\Software\Nexon Launcher\Prerequisites\directx` and `HKCU\Software\Nexon\NGS\NGService\0`; `HKLM\Software\Classes\Installer\Products\{1926E8D1…,1D5E3C0F…}` + `Wow6432Node` mirrors with `ProductName`; `HKLM\System\ControlSet001\Control\Session Manager\Environment` `FEX_SMCCHECKS=none` + `HODLL=libwow64fex.dll`; font-registry cleanup (drops entries whose basename is not in `C:\windows\Fonts`, normalises kept entries to basenames) and merge of `assets/mabi/fonts/registry.reg` entries for installed fonts |
| `MabinogiAsar` | parses/repacks `resources/app.asar` (checksum-preserving; SHA-256 integrity recomputed for the 3 patched files; unpacked `.node` files and `link` entries preserved; keeps `app.asar.mabi-orig` once): patches `main/windows-handler.js` (tooltip `win.show = () => {}`, `did-finish-load` and focus `win.show()` guarded by `name !== 'tooltip'`), `main/modules/nxl-api/handler/main-handler.js` (tooltipShow no-op, guarded tooltipSend), replaces `main/modules/__utils/windows-api.js` with the shim |

Trigger order:
- `Prepare / Install`: creates container → `wineboot -u` (once, marker `.mabi-wineboot-done`) →
  `MabinogiProvision.provision()` → downloads `NexonLauncherSetup.exe`.
- `Install Nexon Launcher` / `Run Game`: `provisionThenStart()` runs `MabinogiProvision.provision()` on the
  worker thread, then starts `XServerDisplayActivity` on the UI thread (`Run Game` also starts the launcher
  cleanup watchdog from arm64-v1).
- `XServerDisplayActivity.setupWineSystemFiles()`: after `extractDXWrapperFiles()` and the first-launch
  `extractWinComponentFiles()` (which restores Wine builtins for `direct3d`/`vcrun2010` and strips their
  `DllOverrides` pins), calls `MabinogiProvision.provision()` again before the environment starts. This is
  what makes a fresh container keep the Microsoft DLLs and pins on its first launch.

`mabi_dxvk_old` now defaults to **true** (Turnip/Adreno 660 lacks `storageBuffer8BitAccess`; the Edge verified
DXVK 1.10.3 for both bitnesses). The UI shows `Prefix fixes` yes/no and `DXVK 1.10.3 x64 + x32 (Vulkan 1.1)`
or `3.2.1 x64/x32 (Vulkan 1.3)`.

Assets bundled (62 MB, `android/winlator-app-overlay/app/src/main/assets/mabi/`): DirectX June 2010 9+9
DLLs; VC++ 2010 SP1 8+8 DLLs; DXVK 1.10.3 6+6 DLLs; `launcher/windows-api.js`; `fonts/registry.reg`
(35 entries lifted from the working prefix's cleaned Wine registry — registry names only, no font files);
`bin/cabextract` + `bin/libmspack.so.0` from Ubuntu 24.04 noble arm64 packages (cabextract GPLv2,
libmspack LGPL; source at Ubuntu ports). The custom runner rootfs (`assets/rootfs.tzst`, 142,734,991 B) is
not committed; v2 used the one from the `arm64-v1` release APK.

Host validation done (no device connected during the build): `MabinogiReg` against the real Edge
`user.reg`/`system.reg` (all keys/pins/fonts present, second run idempotent); `MabinogiAsar` against the
original 24,303,984 B `app.asar` (6931 entries: only the 3 target files differ, integrity hashes valid,
offsets contiguous, second run byte-idempotent). APK built with SDK 35 / build-tools 35.0.0 / NDK 24.0.8215888
/ CMake 3.22.1 / JDK 21 (`org.gradle.jvmargs=-Xmx4g`), 264,314,200 B. On-device validation of the
automation is the immediate next step.

## 10. 2026-12-25 — Pixel 6 (Tensor G1, GrapheneOS): arm64-v2 reaches Play, client dies in the private-ntdll map

arm64-v2 was installed on a Pixel 6 (Tensor gs101 / Mali-G78 MP20, GrapheneOS, **Android 17 / sdk 37**,
kernel `6.1.182-android14-11-gd888ecda03b1`, 4 KiB pages, 7.6 GiB RAM, **no root** — unprivileged adbd).
This is the first non-Adreno device to run the automated combo.

What works:
- `Prepare / Install` + `Run Game`: the Nexon launcher renders and logs in; **both prerequisite modals
  (DirectX, VC++ 2010) are gone** — the 5/5 prereq keys and DLL pins are in place; Play reaches the
  client launch.
- The `An Error has occured while loading imports. Wrong DLL present.` dialog is gone too: all DirectX +
  VC++ 2010/140 DLLs load **native** (module trace: `VCRUNTIME140`/`MSVCP140`/`CONCRT140` native).
- The user-reported earlier freeze ("in, login, press play, bypass the installer block, frozen from
  there") is what the trace below explains.

What fails: `client.exe` starts after Play and dies ~20 s later (five occurrences in a row), with
`WINEDEBUG=err-all,seh,module,loaddll,file,reg,service` the chain is the same one the Edge fixed
(`docs/razer-edge-working-combo.md`):

```
00ac  code=6ba   RPC_S_SERVER_UNAVAILABLE      kernelbase.dll+0002a968
00a4  code=c000008e EXCEPTION_FLT_DIVIDE_BY_ZERO kernelbase.dll+0008eb40
00a4  code=c0000005 EXCEPTION_ACCESS_VIOLATION addr=0x11EEE20 (ntdll.dll+000fee20)   <- private ntdll copy at 0x10f0000
00a4  code=c0000026 EXCEPTION_INVALID_DISPOSITION addr=0x6FE13A2A79D8 (ntdll.dll+000979d8)   x2061
        call_vectored_handlers handler at ... returned 0
        err:virtual:virtual_setup_exception stack overflow 1104 bytes ...
```

`d3d9.dll` never loads before the crash → **not** a DXVK/graphics issue.

Ruled out by experiment:
- **prefix**: transplanted the Edge's entire `.wine` (1.67 GB tar, 14319 entries, minus the 16 GB game)
  onto the Pixel and moved the game back in → *identical* crash. (Pitfall: the tar must include the
  hidden `.update-timestamp`, or `XServerDisplayActivity` crashes in `WineUtils.isWineprefixWasUpdated`.)
  Registry, DLL pins and prereq keys were diffed/checked equal; Pixel had a few extra harmless pins
  (`atl100`, `mfc100*`, `vcomp100`). The Edge prefix additionally has wine-mono installed; the Pixel
  transplant carried it — no change.
- **runner/game files**: `libarm64ecfex.dll` (`87a7ba1a…`), `libwow64fex.dll` (`5dfa8492…`),
  `ntdll.dll` (`36791a0c…`), `Client.exe` (`d05bc49d…`) md5-identical to the Edge; 1014 rootfs files same.
- **FEX env knobs**: `FEX_SMCCHECKS=none` (container env + registry env), `HODLL=libwow64fex.dll`,
  `FEX_TSOENABLED=0`, `FEX_MULTIBLOCK=0` → no change.

One visible environment difference remains — the **ntdll mapping layout**:
- Edge: main ntdll at `0x150000`, private copy at `0x5f00000` (both low).
- Pixel: main ntdll at `0x6f55bc4c0000`, private copy at `0x10f0000`; the trace logs
  `relocating ntdll.dll dynamic base 180000000 -> 6f55bc4c0000 mapped at 0x10f0000` (relocation target
  is the existing ntdll's base, mapping done elsewhere).

Open hypothesis: the anti-cheat's vectored handler (which returns 0 on the execute AV at
`ntdll+0xfee20`) may rely on that layout; forcing a low ntdll base on the Pixel was not attempted.

**Decision (2026-12-25): Android bring-up is parked until a Snapdragon/Adreno phone with ≥12 GB RAM is
available** (the Edge working combo is verified in-game; the Tensor/Mali Pixel 6 is blocked at this
private-ntdll step). The Mac project (`Mabi-on-Mac`) is active again.




