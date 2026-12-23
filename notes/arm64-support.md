# ARM64 support research — 2026-12-20

Working notes for porting the Mabinogi Linux runner to aarch64. Evidence gathered from the cloned
repository, the published releases, upstream Wine 12 source, Hangover 12.0-rc3 packages, FEX/Box64
DLLs and DXVK 3.2.1 source. All commands were run on the x86_64 workstation; ARM64 runtime behavior
is **not** verified here (no ARM64 test box).

## 1. What the existing stack is

Published releases (all x86_64):

| release | date | contents |
|---|---|---|
| `v1.0.30.1r3` (latest launcher) | 2026-12-20 | `Mabinogi-Launcher-x86_64.AppImage` / `.tar.gz` |
| `v1.0.30.1r2` | 2026-12-20 | default runner `wine-12.0rc1-h5` |
| `runner-wine-12.0rc1-h5` | 2026-12-20 | `wine-12.0rc1-h5.tar.xz` (128,815,200 B), GE-Proton11-17 GPU set folded in |
| `runner-wine-12.0rc1-h4` | 2026-12-09 | previous verified default |
| `v1.0.30` … `v1.0.0` | 2026-12-02 … 2026-12-13 | earlier launcher/runner builds |

Repo clone `main` HEAD is `834ba88` (2026-12-13), i.e. **behind** the h5 release: the h5 recipe
(`wine-12.0rc1-lfh.patch`, `xcomposite` as hard dep, `d3d9.maxFrameLatency = 2`,
`dxvk.numCompilerThreads = 2`, `NAME=wine-12.0rc1-h5`) exists only in the `BUILD/` directory of the
`runner-wine-12.0rc1-h5` release tarball, not in the git tree. The h4/h5 Wine tree is upstream
`12.0-rc1` + 4 patches:

- `wine-12.0rc1-identity.patch` (iphlpapi, mountmgr, ntdll, wineboot, …)
- `wine-12.0rc1-smbios.patch` (ntdll GetSystemFirmwareTable)
- `wine-12.0rc1-env.patch` (ntdll/unix/env.c, no Unix environment imported into the Windows block)
- `wine-12.0rc1-lfh.patch` (ntdll/heap.c, Wine bug 60589 / MR 12472)

Game stack relevant to ARM64:

- `NexonLauncherSetup.exe`, `nexon_launcher.exe`, `Mabinogi.exe`, `client.exe` are **PE32 (i386)**
- `Client.exe` is **PE32+ (x86_64)**
- Launcher UI is Nexon's Electron `nexon_client.exe` (**PE32**), rendering through D3D11/DXVK
- Game client is native D3D9; DXVK v3.2-24 (GE-Proton11-17) is pinned for `d3d8 d3d9 d3d10core d3d11 dxgi`
  in both `system32` and `syswow64`
- Published x86_64 runner layout: `files/lib/wine/{x86_64-unix,x86_64-windows,i386-windows}`,
  `files/lib/wine/{dxvk,vkd3d-proton,nvapi,icu}/{x86_64,i386}-windows`,
  `files/lib/wine/dxvk/dxvk/{x86_64,i386}-windows`, `files/lib/vkd3d/{x86_64,i386}-windows`.
  No `default_pfx` in h5 (installer bootstraps prefix with wineboot).

## 2. Wine 12 on ARM64 — what exists

### Upstream Wine 12
- Wine 12.0-rc1/rc2/rc3 (2026-12-04/11/18) and 11.22/11.23 have ARM64 work: Wayland, ARM64 macOS,
  "AVX support in x86 emulation on ARM64", ARM64EC improvements, WoW64.
- **Upstream Wine 12 does not emulate x86/x86_64 on ARM64 itself.** `dlls/xtajit64/cpu.c` in
  `wine-12.0-rc1` is a stub ("x64 emulation not implemented"). The "x86 emulation on ARM64" release
  note refers to ARM64EC Wine supporting Windows' x64 emulator (xtajit) ABI — i.e. Windows 11 ARM64
  hosts, not Linux.
- `configure.ac` accepts `--enable-archs={i386,x86_64,arm,aarch64,arm64ec,none}`; a Linux ARM64
  build can run native ARM64 Windows PE (`aarch64-windows`) and ARM64EC, but cannot run Mabinogi's
  x86 PE binaries without an emulator integration.
- `dlls/wow64` + `dlls/wow64cpu` is the WoW64 syscall layer; on x86_64 hosts `wow64cpu.dll` executes
  32-bit x86 code natively. On ARM64 it needs an emulator backend.

### Hangover (the only practical Wine 12 ARM64 + x86 solution)
- https://github.com/AndreRH/hangover — Wine patched to load **emulator DLLs** for WoW64/ARM64EC:
  - x86_64 Windows apps: ARM64EC ABI + `libarm64ecfex.dll` (FEX; default since Hangover 11)
  - 32-bit x86 Windows apps: `wowbox64.dll` (Box64, default) or `libwow64fex.dll` (FEX)
  - Unix side is native AArch64; only the Windows PE code is emulated; syscalls break out to native
    Wine unix libs.
- **Hangover 12.0-rc3 published 2026-12-20** — built on **Wine 12.0-rc3**, bundles FEX 2612.1 +
  FEX unixlibs 2607, plus Box64. Assets include Ubuntu 24.04 (`hangover_12.0-rc3_ubuntu2404_noble_arm64.tar`),
  Ubuntu 22.04/26.04, Debian 12/13, and `hangover_12.0-rc3_dlls.tar` (emulator DLLs + DXVK 2.7.1).
  `hangover-wine_12.0-rc3~noble_arm64.deb` is 289 MB (2.4 GB installed), depends on `libc6 (>= 2.38)`,
  plus libasound/glib/gstreamer/wayland/x11/etc.
- Emulator selection is by environment variable read inside the Windows process:
  `HODLL64` (default `libarm64ecfex.dll`) and `HODLL` (default `wowbox64.dll`; `libwow64fex.dll`
  for FEX i386). **Conflict with this project's env patch:** `wine-12.0rc1-env.patch` hides the Unix
  environment from the Windows env block, so `HODLL`/`HODLL64` will not reach the app unless
  allowlisted in env.c or written into the registry environment. Defaults still work.
- Hangover's Wine tree vs pristine Wine 12.0-rc3 differs in **only 5 files**:
  `configure.ac`/`configure` (version banner), `dlls/ntdll/loader.c` (HODLL64 + default
  libarm64ecfex.dll), `dlls/ntdll/unix/virtual.c` (wow64 allocations below 4 GB),
  `dlls/wow64/syscall.c` (HODLL + default wowbox64.dll). Source: `AndreRH/wine` branch `arm64ec`,
  commit `4ddf1ba` (submodule pin of Hangover tag `hangover-12.0-rc3`, VERSION says `12.0-rc3`).
- **Verified:** all three h4 patches (`identity`, `smbios`, `env`) and h5's `lfh` patch apply cleanly
  (`patch -p1 --dry-run`) to the Hangover Wine 12.0-rc3 tree. No rebase work needed for them.
- Hangover's `winex11.so` is built with XComposite (`XCompositeQueryVersion` strings present,
  warns "XComposite disabled" if `libXcomposite.so.1` is missing), so the h5 Electron black-window
  fix carries over. Host needs `libxcomposite1`.
- Hangover deb layout: `/usr/bin/wine`, `/usr/bin/wineserver`, `/usr/lib/wine/aarch64-unix/`,
  `/usr/lib/wine/aarch64-windows/` (AArch64 PE builtins + emulator DLLs),
  `/usr/lib/wine/i386-windows/`. Maximum glibc symbol observed: `GLIBC_2.38` (matches project floor).

### Other options considered

| option | verdict |
|---|---|
| Upstream Wine 12 ARM64 alone | Cannot run PE32/x86_64 Mabinogi (xtajit64 stub). Only ARM64-native Windows apps |
| Existing x86_64 runner under Box64/FEX | Already tried by project: launcher frame/HUD paint, login page never loads (README/NON_DEBIAN). Whole Wine + DXVK + Electron emulated. Rejected |
| Valve Proton ARM64 / Steam Frame (FEX + ARM64EC) | Experimental, Steam-bound, project deliberately avoids Proton; useful only as reference for FEX/ARM64EC |
| QEMU user-mode full x86 Wine | Not viable for 3D game performance/integration |
| Hangover 12.0-rc3 as prebuilt deb | Fastest smoke test, but lacks this project's identity/SMBIOS/env patches → must rebuild for parity (patches apply cleanly) |

## 3. Recommended architecture for the ARM64 port

Use **Hangover Wine 12.0-rc3 + project patches** rebuilt as a self-contained runner; reuse Hangover's
FEX/Box64 emulator DLLs for the matching Wine base; build DXVK/GPU DLLs for ARM64EC + x32.

### 3.1 Wine runner (AArch64)
- Source: `AndreRH/wine` branch `arm64ec` @ `4ddf1ba` (Wine 12.0-rc3 + Hangover 5-file diff).
  Apply project patches `identity`, `smbios`, `env`, `lfh` (all dry-run clean).
- Toolchain (Hangover packaging recipe, reproducible in Docker on this x86_64 box):
  - `gcc-aarch64-linux-gnu` / `binutils-aarch64-linux-gnu` / `libstdc++-13-dev-arm64-cross`
  - `llvm-mingw 20261202` (`aarch64-w64-mingw32-clang`, `arm64ec-w64-mingw32-clang`, i686/x86_64)
  - arm64 multiarch dev libs via `dpkg --add-architecture arm64` + ports.ubuntu.com:
    x11, xcb, xcursor, xi, xrandr, xcomposite, xinerama, xfixes, xrender, xshmfence, xxf86vm,
    gl, vulkan, gnutls, gstreamer + plugins-base, wayland, dbus, alsa, pulse, udev, usb, freetype,
    fontconfig, krb5, sdl2, sane, cups, v4l, epoxy, libunwind, etc.
  - Native x86_64 Wine tools build for `--with-wine-tools` (`--enable-win64`; `make __tooldeps__`).
- Configure (from Hangover's `ubuntu2404/wine/debian/rules`):
  ```
  ./configure --prefix=<runner>/files \
    --host=aarch64-linux-gnu --build=x86_64-linux-gnu CC=aarch64-linux-gnu-gcc \
    --with-mingw=clang --enable-archs=arm64ec,aarch64,i386 \
    --enable-tools --disable-tests \
    --with-wine-tools=../wine64/amd64
  ```
  Project flags: `-g0 -fno-ident -ffile-prefix-map=... -Wl,--build-id=none`; keep XComposite as a
  hard configure check (h5).
- Emulator DLLs (copy from Hangover 12.0-rc3 packages, matching Wine 12.0-rc3 + FEX commit):
  `files/lib/wine/aarch64-windows/{libarm64ecfex.dll,libwow64fex.dll,wowbox64.dll}` and
  `files/lib/wine/aarch64-unix/{libarm64ecfex.so,libwow64fex.so}`.
- Verify: `wine --version`; `wineboot -i -u`; `cmd /c ver`; 32-bit `syswow64\cmd.exe` under
  `wowbox64.dll`; identity marker in `aarch64-windows/iphlpapi.dll` and `i386-windows/iphlpapi.dll`;
  env marker in `aarch64-unix/ntdll.so`.

### 3.2 GPU stack (ARM64)
Mabinogi client is **32-bit D3D9**, launcher Electron is 32-bit D3D11 → primary need is DXVK for both
arch trees:
- `syswow64` / i386 tree: **DXVK 3.2.1 x32** (upstream release ships `x32` + `x64` only).
- `system32` / 64-bit tree (probe EXEs, 64-bit Windows processes): **ARM64X/ARM64EC DXVK** built from
  source (`package-release.sh v --build-arm64x`, uses `llvm-mingw` `-marm64x`; official 3.2.1 release
  does **not** include it). DXVK CI builds this target on every push.
- **Verified 2026-12-20:** `package-release.sh 3.2.1 <out> --arm64x-only` with `llvm-mingw
  20260908` in a `ubuntu:24.04` container built all five DLLs cleanly (143 s):
  `d3d8/d3d9/d3d10core/d3d11/dxgi.dll`, each `PE32+ ... Aarch64`. Output kept at
  `buildtest/dxvk-arm64x/arm64x/`. Official `dxvk-3.2.1.tar.gz` x32 extracted at `src/dxvk-x32/x32/`
  (`PE32 ... Intel 80386`).
- vkd3d-proton 3.2: source has `build-arm64x.txt` too; not needed for Mabinogi's D3D9 but needed if
  we keep parity with the h5 GPU set. dxvk-nvapi / GE-Proton ICU copies are x86-only; Wine's own
  `aarch64-windows` has `icu.dll`/`icuin.dll`/`icuuc.dll`; `icu68` extras can be omitted initially
  (`link_src` tolerates missing extras).
- Runtime/VC++ DLLs: Wine's aarch64-windows build ships its own `ucrtbase`, `msvcp140*`,
  `vcruntime140*`, `msvcr*` (in `files/lib/wine/aarch64-windows/`), so the existing runtime pin
  logic needs the arch dir mapped.

### 3.3 Launcher / AppImage
- `mabi-webview` is dlopen-only glibc C: cross-compile with `aarch64-linux-gnu-gcc` (or compile on
  the ARM box).
- AppImage: `appimagetool-aarch64.AppImage` exists (AppImage releases 1.9.1 / continuous); must bundle
  **aarch64 static busybox** (the build script currently copies the host's busybox) and set
  `ARCH=aarch64`.
- Prebuilt probes `core/probe/*.exe` (PE32 / x86_64) still work under Hangover's emulators; optional
  to cross-build arm64ec/aarch64 probes later.
- Host packages: same concept as x86_64, arch names unchanged (`libvulkan1`, `mesa-vulkan-drivers`,
  `vulkan-tools`, `busybox`, `libwebkit2gtk-4.1-0`, `libgtk-3-0`, `libxcomposite1`, `cabextract`,
  `curl`, `tar`, `xz-utils`, `zstd`). ARM64 GPU driver varies by SoC/board.

## 4. Script changes needed (start_mabi.sh / install_mabi_debian.sh / runner-tarball.sh)

1. **Arch detection**: accept `aarch64` alongside `x86_64` (installer stage 1 and
   `start_mabi.sh` warning). Select runner default / GPU build per host arch.
2. **Arch dirs**: all hardcoded `x86_64-unix` / `x86_64-windows` become host-dependent
   (`aarch64-unix` / `aarch64-windows` on arm64; `i386-windows` unchanged as syswow64 side).
   Role name in script can stay "64-bit" with a helper (`PE64_DIR=x86_64|aarch64`,
   `UNIX64_DIR=x86_64|aarch64`). Affects: `link_src`/`link_dxvk`/`dxvk_stale`/`runtime_src`/
   `runtime_stale`/`link_runtime`/identity marker greps/default_pfx symlink rewrite/multilib_check/
   installer verdict lines.
3. **GPU layout**: on arm64, system32 gets arm64x/arm64ec DLLs stored in a `aarch64-windows`-named
   dir (or `arm64x-windows` — pick one convention and update both scripts); syswow64 keeps
   `i386-windows` (x32 DXVK).
4. **Runner fetch**: `fetch_runner` case pattern `wine-12.0rc1-h*` must learn the arm64 build name
   (e.g. `wine-12.0rc3-arm64-h1`) and the build script to invoke. Archive/asset naming: `AppImage`/
   `tar.gz` arch suffix `aarch64`.
5. **HODLL/HODLL64**: if runtime emulator switching is wanted, extend `wine-12.0rc1-env.patch`
   allowlist (or write the registry env) so `HODLL`/`HODLL64` reach ntdll; defaults are
   `wowbox64.dll` (i386) and `libarm64ecfex.dll` (x86_64).
6. **Identity/CPU surface**: Wine ARM64 builds report ARM CPU:
   - `HARDWARE\DESCRIPTION\System\CentralProcessor\0\Identifier` = `ARMv8 (64-bit) Family 8 Model X`
   - SMBIOS type 4 vendor = `ARM`/`Qualcomm`/`Apple`, version from ARM MIDR/`cpu_name`
   - env block `PROCESSOR_ARCHITECTURE=ARM64`, `PROCESSOR_IDENTIFIER=ARMv8..., ARM`
   The existing identity patch masks SMBIOS types 0-3 and storage/network, not the CPU (x86 hosts
   agreed with `/proc/cpuinfo`). On ARM64 this contradicts every shipped x86 profile (`MATCH_CPU`
   refuses; `identity use` requires `MABI_IDENTITY_FORCE=1`). Needs an ARM64 identity-patch
   extension: override SMBIOS processor (type 4) and wineboot's CentralProcessor registry + env
   (`PROCESSOR_ARCHITECTURE`/`PROCESSOR_IDENTIFIER`) from chosen profile, or mask as the profile's
   x86 CPU. Also check FEX/Box64 CPUID output seen by the 32-bit client.
7. **Docs/guide/README/NON_DEBIAN**: replace "no arm64 build is published" with ARM64 support and
   requirements (Vulkan 1.3 hardware driver, libxcomposite1, Hangover base provenance).

## 5. Risks / open questions

- **No ARM64 hardware on this workstation.** Cannot verify game launch, DXVK rendering, Electron
  page paint, performance, or NGS under FEX/Box64. Docker/qemu-user ARM64 is not enabled
  (`/proc/sys/fs/binfmt_misc` has no qemu-aarch64; arm64 container gives `exec format error`) and
  would not be meaningful for Vulkan/anti-cheat regardless. Needs a real ARM64 Linux device.
- **Vulkan driver**: DXVK 3.x requires Vulkan 1.3 + features. ARM64 devices differ wildly (NVIDIA
  Grace/Jetson/Thor proprietary Vulkan is fine; Qualcomm X Elite uses Mesa Turnip; Apple needs
  Asahi/krunkit; RK3588 Mali PanVK is weak). Hangover itself warns DXVK on ARM64 requires a
  conformant Vulkan 1.3 driver. Project has only NVIDIA x86 data.
- **Anti-cheat (NGS)** is the largest unknown. Its PE32/x64 helpers (`NGService.exe`,
  `BlackCall*.aes`, `BlackCipher*.aes`) are timing-sensitive and self-checking, and under FEX/Box64 the
  translated clock, the CPU identification a guest sees, and the ARM CPU strings in the registry are all
  new surfaces a Windows process can notice. The runner's identity/SMBIOS/env patches cover the machine
  surface; CPU identification is not yet addressed.
- **Performance**: Mabinogi's client is single-thread CPU-bound (project notes: ~1.2 cores). 32-bit
  client + Electron + DXVK x32 run through x86 translation; FEX (`libwow64fex.dll`) vs Box64
  (`wowbox64.dll`) speed differs per workload. Expect overhead, try both emulators.
- **Hangover is third-party** (not upstream Wine); pinned to Wine 12.0-rc3 + FEX 2612.1. Project
  currently builds from upstream 12.0-rc1; moving base to 12.0-rc3 (or backporting Hangover's
  5-file diff to rc1) must be a deliberate choice. h5's `lfh.patch` applies to rc3 too.
- **Repo HEAD vs releases**: h5 recipe changes are not in `git` — take them from the
  `runner-wine-12.0rc1-h5` release `BUILD/` directory before porting/rebuild.
- **XComposite**: hangover winex11.so has XComposite support; host must ship `libXcomposite1`
  (Debian/Ubuntu `Recommends`, not `Depends` on the Hangover package).

## 6. Suggested first build/test steps

1. Take h5 recipe files (`wine12-h1.sh`, `runner-tarball.sh`, `lfh.patch`) from the h5 asset; decide
   branch base: Hangover Wine 12.0-rc3 + 4 project patches (recommended) vs upstream rc1.
2. Create a cross-build container (Ubuntu 24.04 x86_64 + arm64 multiarch):
   install toolchain + llvm-mingw 20261202; build native wine tooldeps; configure/make/install
   AArch64 Wine with `--enable-archs=arm64ec,aarch64,i386`; install into runner `files/`.
3. Copy Hangover 12.0-rc3 emulator DLLs into `files/lib/wine/aarch64-{windows,unix}/`.
4. Build DXVK 3.2.1: take x32 from official release; build arm64x with
   `package-release.sh 3.2.1 <out> --arm64x-only` + llvm-mingw; layout as
   `files/lib/wine/dxvk/{aarch64,i386}-windows/`. Optional: vkd3d-proton 3.2 arm64x.
5. Build arm64 busybox static + `mabi-webview` (cross gcc), package AppImage with
   `appimagetool-aarch64`, update scripts as in §4.
6. Run smoke checks on an ARM64 box: `wine --version`, `wineboot`, 32-bit cmd, DXVK HUD with
   `d3d9info32/64`, launcher page paint, then game + NGS session timing.

## References
- Hangover 12.0-rc3 release + README + docs/COMPILE.md: https://github.com/AndreRH/hangover/releases/tag/hangover-12.0-rc3
- Hangover packaging Dockerfile/rules: `.packaging/ubuntu2404/` in the Hangover repo
- Wine 12.0-rc3 release notes: https://gitlab.winehq.org/wine/wine/-/releases/wine-12.0-rc3
- Wine 11.22/11.23 ARM64 x86-emulation notes: https://www.winehq.org/news/2026112701
- DXVK 3.2.1 source/targets (`build-arm64x.txt`, `package-release.sh --build-arm64x`)
- vkd3d-proton 3.2 (`build-arm64x.txt`, README aarch64 cross section)
- Project releases: https://github.com/ETomberg391/Mabi-on-Linux/releases
