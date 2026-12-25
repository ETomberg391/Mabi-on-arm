# Bundled assets for the arm64-v2 APK prefix automation

All files here are copied into the Wine prefix by `MabinogiProvision` (or used by `MabinogiAsar`).
Nothing here is Nexon material.

| path | origin | license / note |
|---|---|---|
| `redist/directx/{x64,x86}/` | Microsoft DirectX June 2010 End-User Runtime (`directx_Jun2010_redist.exe` cabs; 9 runtime DLLs per bitness, including `xinput1_3` from `APR2007_xinput_{x86,x64}.cab`) | Microsoft redistributable |
| `redist/vc2010/{x64,x86}/` | Microsoft Visual C++ 2010 SP1 redistributable (`vcredist_x64.exe`/`vcredist_x86.exe` 10.0.40219 → `vc_red.cab`: `msvcr100`, `msvcp100`, `vcomp100`, `mfc100`, `mfc100u`, `mfcm100`, `mfcm100u`, `atl100`) | Microsoft redistributable |
| `dxvk/{x64,x86}/` | DXVK 1.10.3 release (`d3d9`, `d3d10core`, `d3d10`, `d3d10_1`, `d3d11`, `dxgi`; x64 `d3d9.dll` md5 `cc03e1ea…`, x32 `d1b890a1…`) | zlib |
| `launcher/windows-api.js` | project shim (`android/nexon-launcher-patches/windows-api.js`) | project code |
| `fonts/registry.reg` | 35 display-name → filename entries for the 30 Microsoft corefonts faces + 5 Wine TTF faces, extracted from the cleaned `HKLM\Software\Microsoft\Windows NT\CurrentVersion\Fonts` of the verified Edge prefix | registry names only; **no font file is bundled** |
| `bin/cabextract` | Ubuntu 24.04 (`noble`) `cabextract_1.11-2build1_arm64.deb` | GPLv2; source: Ubuntu ports (`pool/universe/c/cabextract`) |
| `bin/libmspack.so.0` | Ubuntu 24.04 (`noble`) `libmspack0t64_0.11-1.1build2_arm64.deb` | LGPL; source: Ubuntu ports (`pool/main/libm/libmspack`) |

Core fonts are not bundled. `MabinogiProvision.ensureCoreFonts` downloads the same Microsoft corefonts
self-extracting packages that winetricks uses (`https://downloads.sourceforge.net/corefonts/*32.exe`) on the
device, then unpacks them into `drive_c/windows/Fonts` with the bundled arm64 `cabextract` (run through the
rootfs glibc loader `usr/lib/ld-linux-aarch64.so.1`). The Microsoft font EULA is accepted by whoever runs the
app, exactly as with winetricks.
