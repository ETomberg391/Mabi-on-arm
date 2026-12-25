# Razer Edge working combo (verified in-game, 2026-12-25)

This is the **verified end-to-end recipe** for running Mabinogi (NGS/BlackCipher + D3D9) on the
Android APK: launcher → `client.exe` → `BlackCipher64.aes` → Start Mabinogi → login → in-game.

Device: Razer Edge 5G Wi-Fi (Snapdragon G3x Gen 1 / Adreno 660), 8 GB RAM, LineageOS 24 (2026-12-19),
APK `com.winlator` (MabinogiActivity), runner `wine-12.0rc3-arm64-h1 (h5 patches)`, container `#1`,
graphics driver `turnip-26.2.0-zink-22.2.5`.

It supersedes the earlier "DroidDeck FEX required" note in `edge-device-needs.md`: on this run the
**stock Hangover 12.0-rc3 FEX + an environment registry block** carried the client and the anti-cheat.
`NGService.exe` and `Services\NGS` are **not** needed for this path (they were absent).

All paths below are on the device:

| symbol | meaning |
|---|---|
| `$ROOTFS` | `/data/data/com.winlator/files/rootfs` |
| `$PFX` | `$ROOTFS/home/xuser-1/.wine` |
| `$W` | `$PFX/drive_c/windows` |
| `$APP` | `$PFX/drive_c/Nexon/Library/mabinogi/appdata` |

Stop the session (`am force-stop com.winlator` + kill `wineserver`) before touching `user.reg` /
`system.reg`; wineserver rewrites both on exit.

---

## 1. The six pieces that make it work (and the failure each one fixes)

| # | Piece | Failure without it (observed) |
|---|---|---|
| 1 | **DirectX Jun 2010 + VC++ 2010 (Microsoft DLLs, both bitnesses)** + registry keys | Launcher/redist prerequisite modals; guarded client rejects Wine stubs |
| 2 | **`DllOverrides` = `native,builtin` for every Microsoft redist name including the app-local VC++ 80/90/100/140 runtimes** | `"An Error has occured while loading imports. Wrong DLL present."` dialog; client stuck at ~850 MB until OK; with the VC runtimes still builtin, 4 × `handle_syscall_fault c0000005` then exit |
| 3 | **DXVK 1.10.3 for *both* bitnesses** (`x32` → `syswow64`, `x64` → `system32`) | DXVK 3.2.1 logs `Skipping: Device does not support required feature 'storageBuffer8BitAccess'`, `No adapters found` → no D3D9 device, no window, client exits after ~4–5 min |
| 4 | **Registry environment: `FEX_SMCCHECKS=none` and `HODLL=libwow64fex.dll`** | Client runs to the NGS splash; game spawns `BlackXchg.aes "100"` (PE32, 32-bit), which spins at ~200% CPU in Box64 for 13+ min (`BlackXchg.log` frozen) and `BlackCipher64.aes` never spawns |
| 5 | **`--remote-debugging-port=9222` + CDP trusted click** for Play (automation only) | Synthetic `input tap` on the Electron page does nothing; a JS `.click()` does not fire the handler either |
| 6 | **Pointer MOVE + DOWN + UP** for the in-client "Start Mabinogi" button | `input tap` at the right coordinates did not register in the game window |

Order matters only in that 1–2 are needed before the client's import guard passes, 3 before a D3D9
device is created, and 4 before NGS hands off.

---

## 2. The prefix build, in order

### 2.1 DirectX June 2010 (Microsoft, x64 + x86)

18 DLLs extracted from the official DirectX redist cabs (`dxsetup` cab set) into `$W`:

- `system32/` (x64): `d3dx9_43`, `d3dx10_43`, `d3dx11_43`, `d3dcsx_43`, `d3dcompiler_43`, `xaudio2_7`,
  `xactengine3_7`, `xapofx1_5`, `xinput1_3`
- `syswow64/` (x86): the same names

`xinput1_3.dll` must come from `APR2007_xinput_x86.cab` (PE32, 81 768 B) and
`APR2007_xinput_x64.cab` (PE32+, 107 368 B) — the old staging script skipped the x86 copy and the
client reported the wrong DLL. Read back md5 on device for every file.

DllOverrides (see 2.3) must include all names.

### 2.2 VC++ 2010 SP1 runtime (Microsoft, x64 + x86)

From `vcredist_x86.exe` / `vcredist_x64.exe` (10.0.40219) → nested `vc_red.cab` →
`F_CENTRAL_msvcr100_{x86,x64}`, `F_CENTRAL_msvcp100_{x86,x64}`:

| file | tree | bytes | md5 |
|---|---|---|---|
| `msvcr100.dll` | `system32` | 829 264 | `df3ca8d1…` |
| `msvcr100.dll` | `syswow64` | 773 968 | `bf38660a…` |
| `msvcp100.dll` | `system32` | 608 080 | `4f096d96…` |
| `msvcp100.dll` | `syswow64` | 421 200 | `e3c817f7…` |

Before this the prefix had Wine builtins for all four (`"Wine builtin DLL"` strings), even with the
prerequisite registry keys present. Backups: `$PFX/.mabi-vc-backup/`.

Prerequisite keys (already sealed in both registry views; 5/5):

- `HKCU\Software\Nexon Launcher\Prerequisites\directx`
- `HKLM\Software\Classes\Installer\Products\{1926E8D15D0BCE53481466615F760A7F}` (x86, ProductName
  "Microsoft Visual C++ 2010  x86 Redistributable") and
  `{1D5E3C0FEDA1E123187686FED06E995A}` (x64)
- both `Wow6432Node\Classes\Installer\Products` mirrors
- `HKCU\Software\Nexon\NGS\NGService\0` (prerequisite key; see §4)

### 2.3 `DllOverrides` (user.reg `[Software\\Wine\\DllOverrides]`)

Every Microsoft redistributable name must be `"native,builtin"` — Wine prefers its own builtin for
these otherwise, and the game's guarded import check rejects that:

```
d3d8, d3d9, d3d10core, d3d11, dxgi
d3dx9_43, d3dx10_43, d3dx11_43, d3dcsx_43, d3dcompiler_43
xaudio2_7, xactengine3_7, xapofx1_5, xinput1_3
msvcr100, msvcp100
msvcp140, vcruntime140, vcruntime140_1, concrt140, vccorlib140
msvcp80, msvcr80, msvcp90, msvcr90
```

The last three lines are the ones most easily missed: the client's own `appdata/` carries genuine
Microsoft `msvcp140.dll`, `vcruntime140.dll`, `vcruntime140_1.dll`, `concrt140.dll`,
`vccorlib140.dll`, `msvcp80/90.dll`, `msvcr80/90.dll`, `msvcp100/msvcr100.dll`, yet Wine loads its
builtin unless pinned. In the failing run the module table was:

```
appdata\MSVCP140.dll: builtin        appdata\VCRUNTIME140.dll: builtin
appdata\CONCRT140.dll: builtin       appdata\VCRUNTIME140_1.dll: builtin
```

With the pins they load `native`, and the dialog and the `handle_syscall_fault` faults disappear.

### 2.4 DXVK 1.10.3 for both bitnesses

Turnip on Adreno 660 has no `storageBuffer8BitAccess`, so DXVK 3.2.1 finds no adapter.

- rootfs: `$ROOTFS/opt/wine/lib/wine/dxvk/i386-windows-1.10.3/` (x32; existing APK switch
  `mabi_dxvk_old=true`) **and** replace `dxvk/aarch64-windows/` with DXVK 1.10.3 x64
  (`d3d9.dll`, `d3d10core.dll`, `d3d11.dll`, `dxgi.dll`; keep the old 3.2.1 dir as
  `aarch64-windows-3.2.1`).
- prefix: `$W/system32/{d3d9,d3d10core,d3d11,dxgi}.dll` = DXVK 1.10.3 x64
  (`d3d9.dll` `cc03e1ea…`; backup `$PFX/.mabi-dxvk-x64-bak/`), `$W/syswow64/*` = 1.10.3 x32.

**Gotcha:** `XServerDisplayActivity.extractDXWrapperFiles()` early-returns when its `dxwrapper`
cache-id is unchanged (`!changed` → no `copyMabinogiDxvk()`), so replacing files under
`dxvk/aarch64-windows/` alone does **not** update `$W/system32`. Either bump the cache-id or copy
the four DLLs into `$W/system32` yourself (as above) while the session is stopped.

### 2.5 Registry environment (the piece that unblocks NGS)

Run `wineserver` down, then add to `system.reg` under
`[HKEY_LOCAL_MACHINE\System\ControlSet001\Control\Session Manager\Environment]`:

```
"FEX_SMCCHECKS"="none"
"HODLL"="libwow64fex.dll"
```

Why the registry and not the container/prefs: the h5 env patch (`wine-12.0rc1-env.patch`,
`hide_wine_environment()`) **does not import the Unix environment into the Windows env block**, so
values passed as container `envVars` (including `FEX_SMCCHECKS=none`) never reach FEX/Hangover.
`add_registry_environment()` still synthesises the block from the registry, so these two values do
reach the process. (The container env may keep `FEX_SMCCHECKS=none` too; it is harmless.)

What they do:

- `FEX_SMCCHECKS=none` — the FEX self-modifying-code check spin, documented in
  `edge-device-needs.md` §7 as required on the Edge.
- `HODLL=libwow64fex.dll` — 32-bit x86 processes default to Box64 (`wowbox64.dll`) on Hangover;
  `BlackXchg.aes` is PE32 (0x14c) and under Box64 spun at ~200% CPU in user mode for 13+ minutes
  (utime 80 010 vs stime 12) with `BlackXchg.log` frozen and no `BlackCipher64.aes`. With FEX for
  32-bit the helper completes and hands off.

### 2.6 Container / driver settings

- graphics driver `turnip-26.2.0-zink-22.2.5`; container `graphicsDriver="turnip,zink"`.
- `mabi_dxvk_old=true` (APK setting "Use DXVK 1.10.3 (Vulkan 1.1 fallback)").

---

## 3. Driving the session (what "working" looks like)

No UI tapping needed for the launcher page:

1. `adb forward tcp:9222 tcp:9222`; `GET http://127.0.0.1:9222/json` lists the page whose title
   contains `Launcher` (the launcher passes `--remote-debugging-port=9222`).
2. Click Play with **trusted input** through CDP:

```python
# Runtime.evaluate a .click() does NOT trigger the launcher's handler; dispatch mouse events:
b = document.querySelector('button.mainBt.playBt')
# rect centre → Input.dispatchMouseEvent mouseMoved / mousePressed / mouseReleased (button left)
```

3. `client.exe` appears within ~5 s. On a healthy run:
   - ~30 s later `BlackCipher64.aes` (`<game pid> …`) appears and stays resident;
   - `BlackXchg.aes "100"` runs, writes `appdata/BlackCipher/BlackXchg.log`, `NGClient64.log`,
     `CrashReporter.dll.tmp`, then exits (transient helper);
   - the Mabinogi splash + **Login** dialog appears (buttons **Start Mabinogi** / **Exit**).
4. Press **Start Mabinogi** with pointer motion first — a plain `input tap` did not register:

```
input motionevent MOVE 1210 750
input motionevent DOWN 1210 750
input motionevent UP   1210 750     # device coords, 2400x1080
```

5. `Logging in...` → character/in-game loaded (~2–3 min on the Edge).

Panel coordinates used on 2400×1080 (only needed if you drive the APK panel): Prepare/Install
(624,747), Run Game (624,866).

---

## 4. What is NOT needed (contrary to earlier notes)

- **DroidDeck-patched FEX**: stock `libarm64ecfex.dll`/`.so` from Hangover 12.0-rc3 + the
  registry env above reached in-game.
- **`NGService.exe` / `C:\ProgramData\Nexon\NGS` / `Services\NGS`**: absent in the working prefix.
  The anti-cheat chain ran without them (`BlackXchg.aes` → `BlackCipher64.aes`).
- **`identity.env` registry writes / SMBIOS machinery**: the runner's compiled h5 patches were
  enough.

---

## 5. Verification

Run `tools/verify_edge_combo.sh` (read-only, over adb) on a connected device; it checks the file
hashes/sizes, the `DllOverrides` pins, the registry env values, the DXVK dirs and the container
prefs, and prints PASS/FAIL per item.

In-play baseline observed on the Edge (client 2.6 GB, BlackCipher64 0.32–0.47 GB): MemAvailable
~534 MB; SwapTotal 17 825 780 kB with SwapFree 16 064 204 kB (~1.7 GiB used); zram0 orig 1.80 GB,
compr 628 MB, mem_used 667 MB; PSI memory some avg10 0.02, avg60 0.78; no lowmemorykiller kills in
the sampled window.

---

## 6. Failure → fix quick table

| symptom | cause | fix |
|---|---|---|
| `Wrong DLL present` dialog while client stays alive at ~850 MB | any of the Microsoft redistributable names resolves to a Wine builtin | place real Microsoft DLLs (DirectX 18, VC++ 2010 4) and pin all names `native,builtin` incl. app-local VC++ 80/90/100/140 |
| 4 × `handle_syscall_fault code=c0000005` in `mabinogi.log`, client exits | same builtin DLL issue still active (before the VC runtime pins) | same as above |
| client runs ~4–5 min, no window, DXVK log: `storageBuffer8BitAccess` skipped, `No adapters found` | DXVK 3.2.1 on Turnip | DXVK 1.10.3 x64 in `system32` + `aarch64-windows`, x32 in `syswow64` |
| NGS splash, `BlackXchg.aes` at 200% CPU forever, no `BlackCipher64.aes` | 32-bit helper on Box64 (and/or FEX SMC spin) because registry env lacks the values | registry env `FEX_SMCCHECKS=none`, `HODLL=libwow64fex.dll` |
| Play click does nothing from automation | JS click / synthetic tap not delivered as trusted mouse | CDP `Input.dispatchMouseEvent` on `button.mainBt.playBt` |
| Start Mabinogi ignores `input tap` | game window needs pointer move before down/up | `input motionevent MOVE` then DOWN/UP |
