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

> **APK automation (arm64-v2, 2026-12-25):** everything in §1–§2 (DLLs, `DllOverrides` pins,
> prerequisite/Installer keys, registry environment, DXVK 1.10.3 x64+x32, core fonts + font registry
> cleanup, and the launcher `app.asar` tooltip/shim patches) is applied automatically by
> `MabinogiProvision` / `MabinogiReg` / `MabinogiAsar` on Prepare / Install / Run Game. The manual
> steps below remain the reference for what the app does and for inspecting/fixing an existing prefix
> (see `notes/android-apk-plan.md` §9).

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

In-play memory is measured and analysed in §6 (10-minute run: session PSS 3.8 GB + 2.0 GB swapped,
peak used 6.9 GB of 7.06 GiB, zero LMK kills).

---

## 6. Memory footprint, swap tiers and RAM guidance

Measured on the Edge (7.06 GiB RAM, three-tier 17.0 GiB swap) during a 10-minute in-play run
(05:50–06:00 device clock; `client.exe` + `BlackCipher64.aes` + launcher + character loaded), one
10 s sample per row via `tools/mem_monitor.sh` (host loop) and `tools/memrow.sh` (on device, 75 TSV
columns: `meminfo`, per-swap-device used, `zram0`/`zram1` `mm_stat`, PSI some/full × avg10/60/300,
`vmstat` pswpin/pswpout/pgscan_kswapd/pgsteal_kswapd/pgmajfault, `am_kill` count, and per-class
Rss/Pss/Swap/Anonymous/Private_Dirty/Shared_* for `client.exe`, `*.aes`, `nexon_client.exe`,
`com.winlator`, wineserver/winedevice/explorer).

Needs root adbd (`adb root`) — after a reboot `adb` comes back as uid 2000 and `/proc/swaps`,
`/proc/pressure/memory`, `/sys/block/zram*/mm_stat` return `Permission denied`.

### Swap tiers (17.0 GiB total, 3 tiers)

| device | size | algo | prio | role |
|---|---|---|---|---|
| `zram0` | 4.0 GiB (4,194,300 kB) | lzo-rle | 32758 | first (fast) |
| `zram1` | 3.0 GiB (3,145,724 kB) | zstd | 32757 | second |
| `/data/vendor/swap/swapfile` | 10.0 GiB | file | 100 | last (UFS; untouched in this run) |

Priority order is zram0 → zram1 → swapfile: the UFS file only starts filling once both zram tiers
are full.

### What the workload uses (7.06 GiB device)

| | idle 05:46:58 | peak 05:53:55 (login) | steady 06:00:53 |
|---|---|---|---|
| MemAvailable | 5,335 MB | **144 MB** | 342 MB |
| used = total − avail | 1,898 MB | **7,089 MB** | 6,891 MB |
| swap used | 335 MB | 991 MB | **2,444 MB** |
| zram0 physical (`mem_used`) | 99 MB | 378 MB | 839 MB |

Per-process at 06:00:53 (last full row before the session was stopped):

| process | n | Rss MB | Pss MB | Swap MB | Anon MB | PrivDirty MB |
|---|---|---|---|---|---|---|
| `client.exe` | 1 | 2,175 | **2,169** | **1,274** | 1,818 | 1,945 |
| `nexon_client.exe` (launcher) | 6 | 1,126 | 1,103 | 667 | 1,081 | 122 |
| `BlackCipher64.aes` | 1 | 536 | 529 | 13 | 481 | 477 |
| `com.winlator` (Android app) | 1 | 135 | 59 | 66 | 35 | 38 |
| wineserver/winedevice/explorer | 3 | 45 | 40 | 16 | 38 | 38 |

- Session PSS sum **3,808 MB** + session swap **1,989 MB** = **5,797 MB** footprint.
- zram0 compressed 2,443 MB orig → 799 MB compr ≈ **3.0×** (idle ratio 4.05×) into 839 MB of RAM;
  zram1 (3 GiB zstd) and the 10 GiB swapfile stayed at **0 bytes used**, zram0 ended ~60 % full
  (1.7 GiB headroom).
- Peak PSI some 8.29 / 2.58 / 0.77 and full 4.06 / 1.29 / 0.40 (avg10/60/300); steady some avg60
  0.3–1.0, full avg60 0.2–0.6.
- vmstat over the window: pswpout +990 MB, pswpin +440 MB, pgmajfault +455k, pgscan_kswapd +3.3M
  pages, pgsteal_kswapd +2.7M pages.
- **0 LMK kills, 0 crashes** in the 10-minute window (`am_kill` only our own stop).

### Where the 6.9 GB went

- session resident PSS 3.8 GB (client 2.17, launcher 1.10, anti-cheat 0.53, app+wine 0.10)
- compressed swap in zram0: 0.84 GB physical, holding 2.0 GB of the session's pages (2.44 GB swap
  total incl. other processes)
- Android system + other apps: ~1.9 GB (idle baseline: 7,233 − 5,335 = 1,898 MB)

### RAM guidance

| phone RAM | spare at the 7.09 GB peak | verdict |
|---|---|---|
| 12 GB (12,288 MB) | ~5.2 GB MemAvailable | **golden** — the 2 GB that went to swap stays in RAM, PSI ~0, swap not needed |
| 8 GB | ~0.9 GB | workable, tight |
| 7–8 GB (this Edge) | relies on the 17 GiB swap tiers | verified: 0 LMK kills for 10 min; the login PSI spike (8.3) is absorbed by zram0 |

More RAM removes the swap/LMK/stall risk only; game speed is still FEX emulation (CPU), not RAM.

### Monitor pitfalls (for reuse)

- After a reboot, `adb root` again before sampling (see above).
- Parse `ps -A -o PID,ARGS` with `printf '%s\n'`, **not** `echo`: toybox/ash `echo` interprets
  `\b`/`\f`/`\n` inside Wine paths (`…\bin\…`, `…\Nexon…`) and corrupts the command lines, so
  `client.exe` / `nexon_client.exe` silently stop matching.
- `/proc/<pid>/smaps_rollup` is readable for the Wine processes — that is where the per-class
  Pss/Swap columns come from. `ps -A -o PID,ARGS` (one call) is ~0.1 s; a per-pid `/proc` loop
  with `tr` takes ~14 s on this device — do not do that.

---

## 7. Failure → fix quick table

| symptom | cause | fix |
|---|---|---|
| `Wrong DLL present` dialog while client stays alive at ~850 MB | any of the Microsoft redistributable names resolves to a Wine builtin | place real Microsoft DLLs (DirectX 18, VC++ 2010 4) and pin all names `native,builtin` incl. app-local VC++ 80/90/100/140 |
| 4 × `handle_syscall_fault code=c0000005` in `mabinogi.log`, client exits | same builtin DLL issue still active (before the VC runtime pins) | same as above |
| client runs ~4–5 min, no window, DXVK log: `storageBuffer8BitAccess` skipped, `No adapters found` | DXVK 3.2.1 on Turnip | DXVK 1.10.3 x64 in `system32` + `aarch64-windows`, x32 in `syswow64` |
| NGS splash, `BlackXchg.aes` at 200% CPU forever, no `BlackCipher64.aes` | 32-bit helper on Box64 (and/or FEX SMC spin) because registry env lacks the values | registry env `FEX_SMCCHECKS=none`, `HODLL=libwow64fex.dll` |
| Play click does nothing from automation | JS click / synthetic tap not delivered as trusted mouse | CDP `Input.dispatchMouseEvent` on `button.mainBt.playBt` |
| Start Mabinogi ignores `input tap` | game window needs pointer move before down/up | `input motionevent MOVE` then DOWN/UP |
