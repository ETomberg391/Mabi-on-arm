# Edge device needs — what is not in the repository

Status: 2026-12-22. This documents the **manual, binary, and on-device pieces** that were required for
the Razer Edge 5G (Snapdragon G3x Gen 1 / Adreno 660, 8 GB RAM, Android 12) to reach the Mabinogi login
screen and enter the game (walking/attacking verified).

The repository contains the Android fork source in `android/winlator-app-overlay/`, the launcher patch
scripts in `android/nexon-launcher-patches/`, and the findings in `notes/android-apk-plan.md`. It does
**not** contain the local binaries or the manually patched Wine prefix below. A fresh build from the
repository alone will not reproduce the working Edge session without these steps or copies of these
assets.

> **Update 2026-12-25 — verified working combo:** the recipe that reached in-game on this device
> (stock FEX, no `NGService.exe`) is written down in
> [`docs/razer-edge-working-combo.md`](docs/razer-edge-working-combo.md), with a read-only checker
> `tools/verify_edge_combo.sh`. Where the 2026-12-22 notes below disagree with it, the working-combo
> doc is the measured result — in particular §4 (DroidDeck FEX) and §3 (`NGService.exe`) turned out
> not to be required once the registry environment carried `FEX_SMCCHECKS=none` and
> `HODLL=libwow64fex.dll`.

## 1. Nexon launcher `app.asar` patch (on-device)

The launcher runtime under
`...\Nexon\Nexon Launcher\bin\nexon_client\resources\app.asar` was patched on the device:

- Keep the **original `node_modules/ffi-napi/lib/ffi.js`** on Razer Edge. Native PE32 FFI works under
  Hangover/FEX here and is required to load `artcore.dll` (ART RPC). Replacing it with the pure-JS FFI
  stub breaks `artcore.dll` / `Client.exe` initialization and produces `Failed to Init NXALauncher`.
- Replace `main/modules/__utils/windows-api.js` with the pure-JS registry shim in
  `android/nexon-launcher-patches/windows-api.js`.
- Hide/disable the transparent `tooltip` window: Winlator's X server has no XShape/compositing and
  paints the tooltip as a large opaque black rectangle over the login form.
- Clean invalid host-path font entries from the prefix registry while retaining the Microsoft core
  fonts and Wine fonts (`clean-font-registry.py` in `android/nexon-launcher-patches/`).
- Current working/archived artifacts on the host: `/tmp/app_nativeffi.asar` (working native-FFI archive),
  `/tmp/app_debugspawn2.asar` (debug logging build), plus `app.asar.orig` / backup archives on device.
  These are **not committed** to the repository.

`MabinogiActivity` Prepare/Install does **not** automatically apply these launcher patches yet.

## 2. Microsoft DirectX Jun2010 and VC++ 2010 prerequisites (prefix)

The launcher's prerequisite scripts check registry keys and otherwise run `dxwsetup.exe` / VC++
installers that fail or hang under Wine.

Required in the Wine prefix:

- Genuine Microsoft DirectX Jun2010 runtime DLLs and VC++ 2010 x86/x64 DLLs copied into
  `drive_c/windows/system32` and `drive_c/windows/syswow64`, with `native,builtin` DLL overrides.
- `HKCU\Software\Nexon Launcher\Prerequisites\directx`.
- VC++ 2010 product keys under
  `HKLM\SOFTWARE\Classes\Installer\Products\1926E8D15D0BCE53481466615F760A7F` and
  `HKLM\SOFTWARE\Classes\Installer\Products\1D5E3C0FEDA1E123187686FED06E995A` — **without braces** —
  plus their `Wow6432Node` (32-bit registry view) equivalents. The launcher checks the 32-bit view;
  hand-added braced/64-bit-only keys kept the VC++ installer reappearing.
- Prefix backup used on device: `system.reg.prevc32` (plus `.predirectx` backups).
- Host source used for the DLLs: `/tmp/mabi-redist` (DirectX Jun2010 + VC++ 2010). Not in the
  repository.

## 3. NGS / BlackCipher (prefix)

- Game client ships `appdata/BlackCipher/BlackCipher64.aes`; it must run with the client.
- The working Edge prefix had `NGService.exe` (from `/tmp/NGService.exe`, 3,839,576 bytes) at
  `drive_c/ProgramData/Nexon/NGS/NGService.exe` with `NGS/temp` and `NGS/stub` directories.
- NGS service registration was attempted with:
  - `[System\ControlSet001\Services\NGS]` with
    `ImagePath="C:\ProgramData\Nexon\NGS\NGService.exe -service"`, `Type=0x110`, `Start=3`,
    `ObjectName="LocalSystem"`, `WOW64=1`, `ErrorControl=1`
  - `HKCU\Software\Nexon\NGS\NGService\0` (prerequisite key)
  - Backups: `system.reg.prengs` / `user.reg.prengs`.
- `sc start NGS` returned 1053 in testing; the final working Edge state used `sc delete NGS` to remove
  the service registration while `NGService.exe` remained on disk and `BlackCipher64.aes` still ran.
  Treat the service registration as **unresolved/experimental**, not a required known-good step.
- Do not bypass or patch anti-cheat binaries; only the prefix files/registration above are documented.
- **2026-12-25 re-test:** a prefix with no `NGService.exe`, no `ProgramData\Nexon\NGS` and no
  `Services\NGS` still reached `BlackXchg.aes` → `BlackCipher64.aes` → in-game once the
  DirectX/VC++ DLL pins and the registry environment (see §7 / working-combo doc §2.5) were in
  place. The broker was not required on this path.

## 4. DroidDeck-patched FEX (rootfs)

Stock Hangover/FEX in the fresh rootfs caused `Client.exe` to die with an immediate stack-overflow
exit. The Edge working rootfs has the DroidDeck-patched FEX:

- `libarm64ecfex.dll` in `rootfs/opt/wine/lib/wine/aarch64-windows/`
- `libarm64ecfex.so` in `rootfs/opt/wine/lib/wine/aarch64-unix/`

Built from `src/fex-droid`; stock backups were under `/tmp/fex_backup` on the host. These binaries are
not in the repository or the committed overlay.

**2026-12-25:** stock `libarm64ecfex.dll` / `libarm64ecfex.so` from Hangover 12.0-rc3 also reached
in-game once the registry environment carried `FEX_SMCCHECKS=none` and `HODLL=libwow64fex.dll`. The
immediate stack-overflow was not reproduced on that run.

## 5. DXVK 1.10.3 x32 fallback (rootfs/prefix)

DXVK 3.2.1 fails on this Adreno 660/Turnip stack because `storageBuffer8BitAccess` is unavailable
(`Failed to initialize DXVK`). The working Edge setup uses **DXVK 1.10.3** x32 DLLs:

- Installed in rootfs DXVK directories (`/opt/wine/lib/wine/dxvk/...`) and in the container
  `drive_c/windows/system32` / `syswow64` as required.
- Host copies were under `/tmp/dxvk1103`; source has the `mabi_dxvk_old` toggle and
  `copyMabinogiDxvk()` in `XServerDisplayActivity`, but the DLLs/rootfs asset themselves are not in the
  git commit.

## 6. Rootfs asset and APK

- The modified `android/winlator-app/app/src/main/assets/rootfs.tzst` (~137 MB, custom ARM64 rootfs with
  the runner/DXVK/FEX content) is local and **not committed**; the GitHub repository only holds the
  overlay sources and build recipe.
- The release APK/rootfs binaries were not rebuilt or uploaded in commit `882cea0`. The existing
  GitHub release assets predate the full Edge fixes.
- Reproducing the Edge APK requires rebuilding from the overlay with the rootfs asset carrying the
  DroidDeck FEX and DXVK 1.10.3 files, then applying the prefix fixes above.

## 7. Container and env state on the Edge

- Container `Mabinogi` #1 (created by the APK Prepare/Install flow).
- `graphicsDriver="turnip,zink"` (source default now also returns `turnip,zink`; an existing container
  may still need the setting changed from `turnip,gladio`).
- Preference `current_graphics_driver=turnip-26.2.0-zink-22.2.5`.
- Container env includes `FEX_SMCCHECKS=none` (required to avoid the FEX SMC spin), **and** the
  working 2026-12-25 combo adds `"FEX_SMCCHECKS"="none"` + `"HODLL"="libwow64fex.dll"` to
  `HKLM\System\ControlSet001\Control\Session Manager\Environment` in `system.reg`: the h5 env patch
  hides the Unix environment from the Windows env block, so container `envVars` never reach
  FEX/Hangover, while `add_registry_environment()` still seeds the block from the registry. `HODLL`
  moves 32-bit processes (`BlackXchg.aes`, PE32) from Box64 (`wowbox64.dll`, which spun at 200% CPU)
  to FEX (`libwow64fex.dll`). See `docs/razer-edge-working-combo.md` §2.5.
- Installed game client (~16 GB) under `C:\Nexon\Library\mabinogi`, logged-in launcher/account state,
  and the patched prefix artifacts above. None of this user/client data is redistributable in git.

## 8. Missing client DLL stand-ins (known limitation)

The game prefix had missing `LexianClientWrapper.dll` and `tcUserPolicy.dll` load errors. On the Edge
they were copied from the launcher's `bin\nexon_client\bin\nexon_x64.dll` into `appdata` as
**diagnostic stand-ins** (same 770,848-byte file, not real replacements). The client proceeded to login
and in-game with these stand-ins; real DLLs remain unresolved. They are not in git.

## 9. RAM / Android requirements

- Razer Edge 5G has 8 GB RAM; Android `lowmemorykiller` killed `com.winlator` with
  `reason: device is not responding` even with background Google apps disabled/force-stopped and with
  the game already in-game. The Nexon launcher alone is ~2.2 GB (`nexon_client.exe` processes) and the
  game + `BlackCipher64.aes` add ~2.5–3 GB.
- **Recommended target: a 10–12 GB RAM Android phone.** Do not try to make 8 GB work by killing the
  Nexon launcher early:
  - Killing `nexon_client.exe` as soon as `client.exe` appears produces `Failed to Init NXALauncher`.
  - `BlackCipher64.aes` remains resident while in-game, so waiting for its process to exit is also wrong.
  - The published source contains **no automatic launcher-kill watchdog**.
- Do not disable Android system/Settings/Razer packages for memory; the earlier attempt to disable 11
  packages caused a boot/launcher failure and a factory reset. All working changes above are inside the
  app/prefix only.

## Quick reproduction checklist (beyond the repo build)

1. Build the overlay APK with a rootfs containing the ARM64 Hangover runner + DroidDeck FEX +
   DXVK 1.10.3 x32.
2. Install into a fresh `Mabinogi` container; set `graphicsDriver=turnip,zink` and
   `FEX_SMCCHECKS=none`.
3. Patch the installed Nexon launcher `app.asar` as in section 1.
4. Add genuine DirectX Jun2010/VC++ 2010 runtime DLLs, overrides, and prerequisite registry keys
   (section 2).
5. Restore/copy `NGService.exe` and NGS files (section 3); test NGS behavior. The Edge working state
   used `sc delete NGS` while `BlackCipher64.aes` ran.
6. Add the `LexianClientWrapper.dll` / `tcUserPolicy.dll` diagnostic stand-ins if the client reports
   those missing modules (section 8).
7. Launch on a device with enough headroom (10–12 GB target); keep the launcher alive until NGS and
   the client window have initialized.

See also: `README.md`, `notes/android-apk-plan.md`, and `android/nexon-launcher-patches/README.md`.
