# Mabinogi on ARM

> **Warning: Highly Experimental.** This is an early, incomplete bring-up. Expect broken sessions, missing features, slow UI, anti-cheat (NGS) terminations and untested paths. Do not treat it as a supported way to play Mabinogi yet.

ARM64 port of the Mabinogi Linux setup, plus an Android APK. Two frontends are built from one stack:

1. **AArch64 Linux** — an AppImage/tarball launcher (the ARM build of the [Mabi-on-Linux](https://github.com/ETomberg391/Mabi-on-Linux) frontend) driving a native AArch64 Wine runner.
2. **Android** — `Mabinogi-ARM64-debug.apk`, a Winlator-based app with a Mabinogi WebView frontend that installs the Nexon launcher and runs the client on ARM64 phones (first target: Google Pixel 6 / Mali-G78).

**No Nexon material is bundled.** The APK contains no launcher, installer, client or account state. On your device it downloads `NexonLauncherSetup.exe` from Nexon's CDN (`download.nxfs.nexon.com`), runs the installer, and the Nexon launcher downloads the ~16 GB game client after you log in.

Everything here is highly experimental and under active bring-up. The ARM64 runner and APK were built and validated under `qemu-aarch64` on an x86_64 host; on-device Pixel 6 testing is in progress (the launcher login page now renders and the game client download is running; client launch is not yet verified).

## Release `arm64-v1`

Assets on the [release page](https://github.com/ETomberg391/Mabi-on-arm/releases/tag/arm64-v1):

| asset | what it is |
|---|---|
| `wine-12.0rc3-arm64-h1.tar.xz` (80 MB) + `.sha512sum` | ARM64 Wine runner: Hangover Wine 12.0-rc3 + h5 patches + FEX/Box64 emulator DLLs + DXVK 3.2.1 x32/arm64x |
| `Mabinogi-Launcher-aarch64.AppImage` (2.3 MB) + `.sha512sum` | AArch64 Linux launcher (arm64 busybox, arm64 `mabi-webview`) |
| `Mabinogi-Launcher-aarch64.tar.gz` (2.3 MB) + `.sha512sum` | same launcher payload without FUSE |
| `Mabinogi-ARM64-debug.apk` (278 MB) + `.sha512sum` | Android APK (debug-signed, package `com.winlator`) |

## The runner: why Hangover

Upstream Wine 12 supports ARM64 Linux but does **not** emulate x86/x86_64 Windows code on Linux (`dlls/xtajit64` is a stub). Mabinogi's client and launcher are PE32 (32-bit) x86; only `Client.exe` is PE32+.

`wine-12.0rc3-arm64-h1` is built from [Hangover](https://github.com/AndreRH/hangover) (`AndreRH/wine` branch `arm64ec`, commit `4ddf1ba`, Wine 12.0-rc3 + a 5-file patch):

- Native AArch64 Wine for the Unix side and builtins (`aarch64-unix`, `aarch64-windows`, `i386-windows`).
- x86_64 PE code runs under `libarm64ecfex.dll` (FEX); 32-bit x86 PE code runs under `wowbox64.dll` (Box64) or `libwow64fex.dll` (FEX).
- The project's h5 patch set: identity (iphlpapi/mountmgr/ntdll/wineboot), SMBIOS type 0–3 mask, hidden Unix environment, LFH heap reuse, plus a Wine 12.0-rc3 SMBIOS wide-string compatibility delta (`wine-12.0rc3-smbios-compat.patch`) and the Android rootfs temp-dir fix (`wine-12.0rc3-android-tmp.patch`: wineserver's socket dir lives at `<prefix>/.wineserver` instead of the unwritable `/tmp/.wine-<uid>`).
- DXVK 3.2.1: `aarch64-windows` (arm64x, for 64-bit processes) and `i386-windows` (x32, for `client.exe` / `nexon_client.exe`), plus a DXVK 1.10.3 x32 fallback for Vulkan 1.1 drivers in the Android rootfs.
- XComposite-enabled `winex11.so` (needed for the Electron/Nexon launcher window).

X86_64 Linux still uses the upstream [Mabi-on-Linux](https://github.com/ETomberg391/Mabi-on-Linux) repository; this repository is the ARM64 line.

## AArch64 Linux — requirements

| | |
|---|---|
| Architecture | aarch64 / arm64 |
| glibc | 2.38 or newer (highest GLIBC symbol imported by the runner is `GLIBC_2.38`) |
| Graphics | Vulkan loader (`libvulkan1`) + a hardware Vulkan 1.3 driver (DXVK 3.2.1). DXVK 1.10.3 is the D3D9 fallback for Vulkan 1.1 |
| Display | X11 or Wayland via XWayland; needs `libxcomposite1` (`winex11.so` loads it at runtime), `libwebkit2gtk-4.1-0` / `libgtk-3-0` for the launcher window (falls back to MiniBrowser/browser/`cli`) |
| Disk | ~16 GB client + ~1–2 GB runner + prefix |
| Host packages | `curl`, `ca-certificates`, `tar`, `xz-utils`, `zstd`, `cabextract`, `busybox`, Vulkan loader/driver |

Not yet verified on ARM64 hardware. The architecture check rejects x86_64 runners on aarch64 and aarch64 runners on x86_64; a Box64/FEX run of the x86_64 runner is not supported.

## AArch64 Linux — quick start

Get the runner and launcher from the [`arm64-v1` release](https://github.com/ETomberg391/Mabi-on-arm/releases/tag/arm64-v1). The installer's automatic runner URL still points at the upstream x86 repository until the fetch base is switched, so put the runner in place first:

```bash
mkdir -p ~/Games/runners
cd ~/Games/runners
curl -fsSLO https://github.com/ETomberg391/Mabi-on-arm/releases/download/arm64-v1/wine-12.0rc3-arm64-h1.tar.xz
curl -fsSLO https://github.com/ETomberg391/Mabi-on-arm/releases/download/arm64-v1/wine-12.0rc3-arm64-h1.tar.xz.sha512sum
sha512sum -c wine-12.0rc3-arm64-h1.tar.xz.sha512sum
tar xJf wine-12.0rc3-arm64-h1.tar.xz

curl -fsSLO https://github.com/ETomberg391/Mabi-on-arm/releases/download/arm64-v1/Mabinogi-Launcher-aarch64.AppImage
curl -fsSLO https://github.com/ETomberg391/Mabi-on-arm/releases/download/arm64-v1/Mabinogi-Launcher-aarch64.AppImage.sha512sum
sha512sum -c Mabinogi-Launcher-aarch64.AppImage.sha512sum
chmod +x Mabinogi-Launcher-aarch64.AppImage
./Mabinogi-Launcher-aarch64.AppImage      # Install, then Run the game
```

Or from a checkout:

```bash
./core/install_mabi_debian.sh --runner wine-12.0rc3-arm64-h1 --dir ~/Games/mabinogi
./core/start_mabi.sh play
```

The installer builds the prefix, installs the Microsoft font faces and the Nexon launcher bootstrap; the launcher itself fetches its runtime (~250 MB) and the client (~16 GB) after login. The AppImage carries no wine build, client or prefix; the game lives in `~/Games/mabinogi` by default. On a host without FUSE use `--appimage-extract-and-run` or the `.tar.gz` asset:

```bash
tar xzf Mabinogi-Launcher-aarch64.tar.gz -C mabi && cd mabi && ./AppRun
./Mabinogi-Launcher-aarch64.AppImage cli deps
./Mabinogi-Launcher-aarch64.AppImage serve 41880
```

## Android APK

Requirements: Android 8.0+ (API 26, `arm64-v8a`), a Vulkan-capable GPU, internet access for rootfs/runtime downloads and the Nexon launcher, and app-private storage (typically ~3–5 GB plus the ~16 GB game). Pixel 6 / Tensor G1 (Mali-G78) and Snapdragon 865 (Adreno 650) are the initial test targets.

`Mabinogi-ARM64-debug.apk` is a fork of [Winlator 11.3](https://github.com/brunodev85/winlator-app) (LGPL-2.1):

- The rootfs asset is Winlator's glibc-2.39 AArch64 rootfs with `/opt/wine` replaced by the patched ARM64 runner above (`build/wine12-arm64.sh` output). ELF interpreters are patched to the rootfs glibc loader (`/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1`) and missing runtime libraries (libpcap/sane/udev/usb/wayland/xkbcommon/xkbregistry + dbus/xml2/cap/ffi/ibverbs) are added to `rootfs/usr/lib`.
- `GuestProgramLauncherComponent` starts `/opt/wine/bin/wine` directly (no Box64) for `wine …` guest commands and sets DXVK native DLL overrides.
- `XServerDisplayActivity` supports `mabi_cmd` launch commands and copies our DXVK 3.2.1 x32/arm64x DLLs into the container (or the bundled DXVK 1.10.3 x32 fallback when enabled in Settings); Winlator's x86 DXVK/VKD3D extraction is skipped.
- `MabinogiActivity` is a WebView frontend modeled on the Linux launcher: **Prepare / Install**, **Install Nexon Launcher**, **Run Game**, **Stop**, resolution, DXVK 1.10.3 toggle, session log, and **Advanced** (stock Winlator UI).

### Android setup flow

1. Install the APK (debug-signed; enable "install unknown apps"). **Uninstall official Winlator first**: both use package id `com.winlator` because Winlator's rootfs libraries have `/data/data/com.winlator/files/rootfs` compiled in.
2. Launch **Mabinogi ARM64**. First run extracts the rootfs asset (~1 min). Keep the device online.
3. **Prepare / Install** — creates a clean `Mabinogi` container, runs `wineboot -u` on the stock container pattern, and downloads `NexonLauncherSetup.exe` from Nexon's CDN into `drive_c/windows/tmp/`. Nothing Nexon-related is in the APK.
4. **Install Nexon Launcher** — runs `NexonLauncherSetup.exe /S` under Wine; lays down `Program Files (x86)/Nexon/Nexon Launcher/nexon_launcher.exe` (bootstrap only; the runtime downloads on first launch).
5. **Run Game** — launches `nexon_launcher.exe` with the current ARM64 workarounds (`--disable-gpu --js-flags=--jitless`, plus `--remote-debugging-port=9222` for diagnostics). Log in there, let it download/install the game client, and play. Game window renders through Winlator's X server; Vulkan goes through **Vortek** by default (Android system Vulkan driver) with **Turnip** available for Adreno devices.

### Pixel 6 / Mali note

Pixel 6 has Tensor G1 + Mali-G78 MP20. Open Mesa PanVK for Android (`mali_kbase`) has been validated on Pixel 6a (same SoC/GPU) for D3D9–D3D12 via Wine/Proton + FEX; MaliBridge/DroidDeck also lists Mali-G78 among supported GPUs.

On-device status (Pixel 6, 2026-12-22):
- Runtime extraction, container setup, Nexon launcher bootstrap/runtime download, **launcher login page rendering and login all work on-device**. The Nexon launcher is downloading the ~16 GB game client; `client.exe` launch and in-game rendering are **not yet verified**.
- Working launcher requires these on-device workarounds (details in [`notes/android-apk-plan.md`](notes/android-apk-plan.md) §7 and [`android/nexon-launcher-patches/`](android/nexon-launcher-patches/)):
  - `--js-flags=--jitless` — without it V8 JIT hangs the renderer under Box64 and `did-finish-load main` never fires; with it load takes ~27–34 s and the UI is sluggish (~0.5 core).
  - `--disable-gpu` — Electron's DXVK GPU path renders a white window on this Hangover/winevulkan build (no `VK_KHR_win32_surface`); software compositing paints the page. This is the opposite of the x86_64 Linux notes.
  - Launcher runtime patches: pure-JS registry shim for `windows-api.js` + `ffi-napi` stub, hide the transparent `tooltip` window (Winlator X server has no XShape/compositing, so it paints black over the login form), and clean invalid host-path font entries from `system.reg`/`user.reg` while keeping real Microsoft core fonts + Wine TTF in `drive_c/windows/Fonts`.
- These launcher patches, font seeding and registry cleanup are currently manual on-device and **not yet automated into the APK Prepare/Install flow**; the working prefix has them applied by hand. `android/nexon-launcher-patches/` archives the shim/stub/cleanup script and instructions.
- Vortek wraps the Android system Vulkan driver. If the driver reports Vulkan < 1.3, DXVK 3.2.1 will fail: turn on **Use DXVK 1.10.3 (Vulkan 1.1 fallback)** and relaunch.
- If the launcher window is black, white, or the GPU process crashes, capture the Session log (or `adb logcat`) before changing more than one setting.
- NGS anti-cheat runs inside the Wine prefix; the runner carries the identity/SMBIOS/env/LFH patches, but this APK frontend does not yet apply the Linux project's `identity.env` registry writes, registry fixups or full font links. Expect NGS behavior to be tested/iterated after client launch.
- Package id `com.winlator`; app label **Mabinogi ARM64**; targetSdk 28 (required for exec of Wine from app data, same as Winlator).

### Razer Edge 5G result (2026-12-22)

On a Razer Edge 5G (Snapdragon G3x Gen 1, Adreno 660, 8 GB RAM), after the on-device prefix fixes (NGS/BlackCipher, DirectX/VC++ prerequisites, patched launcher ART/FFI, DroidDeck FEX, DXVK 1.10.3, `turnip,zink`), the Android APK reached the Mabinogi login screen and **entered the game**: walking around and attacking enemies worked.

- **Input fix:** `InputDeviceManager` routes synthetic `BUTTON_PRESS` / `BUTTON_RELEASE` to the pointer window (the game's `client.exe` child/descendant) instead of blindly to the X pointer-grab window. The earlier grab window was an internal `nexon_client` window; sending clicks there made the launcher/UI ignore Start/Play while hover still worked.
- **Launcher memory:** the Nexon launcher is ~2.2 GB across `nexon_client.exe` processes; `client.exe` + `BlackCipher64.aes` add another ~2.5–3 GB. On an 8 GB phone Android's lowmemorykiller still killed `com.winlator` (`reason: device is not responding`) after the game was already running, even with Google background apps disabled/force-stopped.
- **Do not auto-kill the launcher before NGS/client initialization finishes.** Killing `nexon_client.exe` as soon as `client.exe` exists makes the game show `Failed to Init NXALauncher`; `BlackCipher64.aes` also stays resident during play, so waiting for that process to exit is wrong. The current source has **no** automatic launcher killer; leave the launcher alive and use a 10–12 GB device (or wait for a later memory-safe cleanup design).
- **8 GB is the practical blocker, not the GPU path.** Next target: 10–12 GB RAM Android phone.
  (Quantified 2026-12-25 with the three-tier swap: 7.09 GB peak used on 7.06 GiB, zero LMK kills in
  10 min; a 12 GB phone leaves ~5 GB free — see working-combo doc §6.)

### Razer Edge 5G working combo (verified in-game, 2026-12-25)

Re-verified end-to-end over `adb` + CDP, with no manual UI on the launcher page: Prepare → Run Game →
CDP click on Play → `client.exe` → `BlackCipher64.aes` (+30 s) → pointer move/click on **Start
Mabinogi** → Logging in → in-game. The exact six-piece recipe (Microsoft DirectX Jun 2010 18 DLLs
and VC++ 2010 x64/x86, `DllOverrides` for every redistributable **and** the app-local VC++ 80/90/100/140
runtimes, DXVK 1.10.3 x32+x64 for Turnip, registry environment `FEX_SMCCHECKS=none` +
`HODLL=libwow64fex.dll`) and the failure each piece fixes are in
[`docs/razer-edge-working-combo.md`](docs/razer-edge-working-combo.md).

That run used the stock Hangover 12.0-rc3 FEX and a prefix **without** `NGService.exe` /
`Services\NGS`, so those earlier prerequisites are not required for this path. Check a device with
`tools/verify_edge_combo.sh` (read-only).

**Memory (10 min in-play, 7.06 GiB Edge, 17 GiB three-tier swap):** peak used 7.09 GB, MemAvailable
144 MB at login, swap 2.44 GiB all in zram0 (~3× compression; zram1 and the 10 GiB swapfile unused),
session PSS 3.8 GB + 2.0 GB swapped, **zero LMK kills**. On a 12 GB phone the same workload leaves
~5 GB free (golden); 8 GB is tight but workable. Full numbers, swap tiers and the monitor tools
(`tools/mem_monitor.sh`, `tools/memrow.sh`) are in
[`docs/razer-edge-working-combo.md`](docs/razer-edge-working-combo.md) §6.

## Build from source

### ARM64 runner (cross-build on x86_64 with Docker)

Needs Docker and ~12 GB scratch; ~15 min.

```bash
./build/wine12-arm64.sh                  # -> ~/Games/runners/wine-12.0rc3-arm64-h1
./build/runner-tarball.sh --runner wine-12.0rc3-arm64-h1 --gpu none
MABI_ARCH=aarch64 ./build/appimage.sh arm64-v1
```

`build/wine12-arm64.sh` pins and verifies:

- Hangover Wine source archive (`AndreRH/wine` `4ddf1ba`, Wine 12.0-rc3, sha512 `2e9ba04a…`);
- Hangover 12.0-rc3 Ubuntu 24.04 arm64 release (emulator DLLs `libarm64ecfex`, `libwow64fex`, `wowbox64` + FEX unix libs, sha512 `a004fce9…`);
- DXVK 3.2.1 release tarball (x32, sha512 `b3c07363…`) and DXVK v3.2.1 source (`83247ae…`, built to arm64x with llvm-mingw 20260908/20261202);
- builds inside `build/Dockerfile.wine-arm64` (Ubuntu 24.04 + arm64 multiarch dev libs + aarch64-linux-gnu-gcc + llvm-mingw 20261202).

The runner and AppImage carry their build provenance (`BUILD/`, `RUNNERMETA`, `.mabi-build`) and patches (Wine is LGPL-2.1; FEX/Box64/DXVK licenses apply).

### Android APK

The fork overlay is in [`android/winlator-app-overlay/`](android/winlator-app-overlay/). Build recipe used:

1. Android SDK 35 + build-tools 35.0.0 + NDK 24.0.8215888 + CMake 3.22.1 + JDK 21.
2. Clone `https://github.com/brunodev85/winlator-app` (v11.3 / `main`), copy `android/winlator-app-overlay/app/...` over `app/src/main/...`.
3. Replace `app/src/main/assets/rootfs.tzst` with the rootfs built from Winlator's stock `rootfs.tzst` (glibc 2.39 AArch64) with `/opt/wine` replaced by the extracted runner tarball, ELF interpreters patched to `/data/data/com.winlator/files/rootfs/lib/ld-linux-aarch64.so.1`, and missing libs added (see `notes/android-apk-plan.md`). Add DXVK 1.10.3 x32 under `/opt/wine/lib/wine/dxvk/i386-windows-1.10.3/`.
4. `ANDROID_HOME=... ./gradlew assembleDebug --no-daemon` → `app/build/outputs/apk/debug/app-debug.apk` (debug-signed, ~278 MB).

## Repository layout

```
build/wine12-arm64.sh          ARM64 runner cross-build (Hangover Wine 12.0-rc3 + h5 patches + emulator DLLs + DXVK)
build/Dockerfile.wine-arm64    cross-build container
build/wine12-arm64-build.sh    in-container build script
build/wine-12.0rc1-*.patch     h5 patches (identity, SMBIOS, env, LFH)
build/wine-12.0rc3-smbios-compat.patch  rc3 wide-string SMBIOS delta
build/appimage.sh              aarch64 AppImage/tarball cross-builder
build/runner-tarball.sh        arch-aware runner packager
core/, ui/, mabi-launcher.sh   ARM-aware Linux installer/play scripts and WebView UI
android/winlator-app-overlay/  Android fork sources (MabinogiActivity, DXVK/Wine launch changes, HTML frontend)
android/nexon-launcher-patches/  On-device Nexon launcher FFI shim, tooltip-hide patch, font-registry cleanup
notes/arm64-support.md         research, verified facts, risks
notes/android-apk-plan.md      Android analysis, implementation status, validation steps
docs/, NON_DEBIAN.md           player guide, non-Debian notes (Linux side), docs/razer-edge-working-combo.md (verified Android recipe)
tools/verify_edge_combo.sh     read-only ADB checker for the Edge working combo
tools/mem_monitor.sh           host-side 10 s memory monitor for the Winlator/Mabinogi session (TSV log)
tools/memrow.sh                device-side 75-column memory row script used by mem_monitor.sh
```

## Validation status

Verified on x86_64 host under `qemu-aarch64` + rootfs:
- `wine --version` → `wine-12.0-rc3 (Hangover)`; prefix creation; `cmd /c ver` → Windows 10.0.19045; 32-bit `syswow64\cmd.exe` via WowBox64; `.bat` launch; `wineboot -u` + `NexonLauncherSetup.exe /S` installs the bootstrap (rc 0).
- APK builds; manifest launcher is `com.winlator.MabinogiActivity`; label "Mabinogi ARM64"; rootfs asset hash matches; no Nexon executables in rootfs/container assets.
- First Pixel 6 run confirmed runtime extraction, container creation and `NexonLauncherSetup.exe` download; the `wineserver: mkdir /tmp/.wine-10327: Permission denied` blocker is fixed by `wine-12.0rc3-android-tmp.patch` (prefix-local `.wineserver`) and verified under qemu.
- Pixel 6 on-device (2026-12-22): Nexon launcher runtime downloaded; with the on-device launcher/FFI/tooltip/font-registry patches plus `--disable-gpu --js-flags=--jitless`, the login page renders, login succeeded and the ~16 GB game client download started (~10–24 MB/s observed).
- Razer Edge 5G (2026-12-25): launcher → PLAY → `client.exe` → `BlackXchg.aes` → `BlackCipher64.aes` → Start Mabinogi → login → in-game, driven over adb + CDP; all pieces from `docs/razer-edge-working-combo.md` verified by `tools/verify_edge_combo.sh`.

Not yet verified:
- On-device Android `client.exe` launch and in-game DXVK/D3D9 rendering on Mali-G78 (the Razer Edge/Adreno 660 path is verified in-game; Pixel 6/Mali remains launcher-only).
- On-device ARM64 Linux (AppImage, prefix creation, DXVK, game).
- APK automation of the launcher patches, Microsoft core-font seeding and font-registry cleanup (currently applied manually to the device prefix).
- Identity/registry/font fixups from the Linux scripts are not applied by APK v1; the ARM64 runner carries the compiled patches only.

## Known limits

- Anti-cheat (NGS) ends sessions on every Wine build tested in the upstream x86_64 project; the h5 patches make a prefix answer the Windows machine surfaces upstream Wine leaves unimplemented, not guarantee a fix. Expect iteration.
- The client is 32-bit PE32; only the newer `Client.exe` is PE32+.
- DXVK 3.2.1 requires Vulkan 1.3; use DXVK 1.10.3 for Vulkan 1.1 on old drivers/SoCs.
- Android APK keeps Winlator's `com.winlator` package id (rootfs paths are compiled in); side-by-side install with official Winlator is not supported.
- No Python at install/play time; bash, `busybox httpd`, HTML/CSS/JS.
- Not affiliated with Nexon. The launcher and client download from Nexon's own CDN on your machine; NGS runs inside the prefix as on Windows.

## More

- [Mabi-on-Linux](https://github.com/ETomberg391/Mabi-on-Linux) — x86_64 project and full measurement notes (identity/anti-cheat, DXVK pinning, failure tables).
- `notes/arm64-support.md` — ARM64 research and design rationale.
- `notes/android-apk-plan.md` — Android stack analysis and implementation notes.
- `edge-device-needs.md` — manual/binary/prefix prerequisites that were required on the Razer Edge and are not committed (app.asar, DirectX/VC++, NGS, FEX/DXVK, rootfs/APK assets).
- [`docs/razer-edge-working-combo.md`](docs/razer-edge-working-combo.md) — **verified working combo** (in-game on Razer Edge, 2026-12-25): exact DLLs, `DllOverrides`, DXVK 1.10.3 x32+x64, registry environment, automation, and the failure each piece fixes.
- `core/README.md` — installer/play reference (adapted for aarch64).
