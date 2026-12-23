# Nexon launcher patches for ARM64 Wine

These are the patches applied to the unpacked Nexon launcher (`bin/nexon_client/resources/app`)
after its first bootstrap, plus the prefix font-registry cleanup. They are needed on Pixel 6 /
Hangover ARM64; no Nexon binaries are included here.

## 1. Unpack the launcher app

The bootstrap downloads `bin/nexon_client/resources/app.asar`. Electron loads an unpacked
`resources/app` directory in preference to `app.asar`, so extract the archive there (keep
`app.asar` as `app.asar.bak` or leave it) and apply the patches below to `resources/app`.

## 2. Native FFI / ART service

`main/modules/__utils/windows-api.js` loads `ref-napi` / `ffi-napi` and calls Windows DLLs for
registry, disk-space, shell and event operations. On Razer Edge (Hangover/FEX), **the native PE32
addons do work**, and the real `ffi-napi/lib/ffi.js` is required for the ART service:

- `main/modules/sdkapi2/main.js` calls `art.init()`; `node_modules/art/core.js` uses `ffi-napi` to
  load `C:\Program Files (x86)\Nexon\Nexon Launcher\bin\artcore.dll` and call its `init`/`exec` exports.
- `artcore.dll` hosts the local RPC endpoint `1C593865-CF35-40F7-B0AA-B1784067E19C` (`ncalrpc`).
  `Client.exe` → `nexon_api_x64.dll` → `nexon_x64.dll` connects to it. If `artcore.dll` is not loaded,
  `nexon_x64.dll` fails with `rpcrt4_conn_open_pipe connection failed, error=2`, gets unloaded, and
  the client shows **Failed to Init NXALauncher**.
- Keep the original `node_modules/ffi-napi/lib/ffi.js` in `app.asar`; do **not** replace it with the
  pure-JS stub when ART/NEXAL is needed. Keep the earlier `ffi-napi-lib-ffi.js` only as the fallback
  for a stack where the native addons truly cannot load (e.g. the earlier Pixel 6 run); on that path
  ART must be provided another way or the client will fail NXAL init.
- Replace only `main/modules/__utils/windows-api.js` with [`windows-api.js`](windows-api.js) — pure JS
  registry store at `~/.config/nexon_registry_shim.json`; registry reads/writes used by the launcher
  (including `MachineGuid` and `HKCU\SOFTWARE\Nexon Launcher`) work without FFI.
- Current Razer Edge state: `app.asar` has the original `ffi.js` restored plus the `windows-api.js`
  shim; backup of the stub-FFI `app.asar` is `app.asar.stubffi.bak` on the device.
- Diagnostic prerequisite DLLs: `LexianClientWrapper.dll` and `tcUserPolicy.dll` were missing from the
  game prefix and are required before `nxapi_init`. In the current Razer Edge prefix they are copies
  of `nexon_x64.dll` in `appdata`; real replacements are still unresolved.

## 3. Hide the tooltip window

The coreapp creates an 800x300 transparent, always-on-top `tooltip` BrowserWindow on startup.
Winlator's X server has no SHAPE/compositing support (`Xlib: extension "SHAPE" missing on display ":0"`),
so the transparent window is painted opaque black over the middle of the login form.

**Memory-saving variant (used on Pixel 6):** do not create the window at all — in `main.js` remove the
`open_window('tooltip')` call after `open_window('main', { stateName: 'login' })`. That avoids spawning
the ~500 MB tooltip renderer; the `tooltipShow`/`tooltipSend` guards below keep IPC safe when the page
tries to show a hover tooltip.

Otherwise, in `main/windows-handler.js` change the `did-finish-load` block:

```js
if (show && name !== 'tooltip') {
    win.show()
}
```

In `main/modules/nxl-api/handler/main-handler.js` make `tooltipShow` a no-op and guard
`tooltipSend`:

```js
ipcMain.on('tooltipShow', () => {
    // tooltip window is kept hidden: this X server has no SHAPE/transparency support
});

ipcMain.on('tooltipSend', (event, eventName, params) => {
    const w = global.windows['tooltip'];
    if (w && !w.isDestroyed()) w.webContents.send(eventName, params);
});
```

## 4. Fonts and font registry

The login page asks for Arial, Times New Roman, Courier New and Georgia by family name. The prefix
needs the real Microsoft faces in `drive_c/windows/Fonts` (30 files, e.g. `arial.ttf` 275572 B,
`times.ttf` 330412 B, `cour.ttf` 302688 B, `georgia.ttf` 142964 B) plus the Wine TTF faces copied
from `opt/wine/share/wine/fonts` (`marlett.ttf`, `symbol.ttf`, `tahoma.ttf`, `tahomabd.ttf`,
`wingding.ttf`).

After wineboot the registry contains 267 font entries per HKLM table plus 234 under
`Software\Wine\Fonts\External Fonts`, most pointing at missing host paths
(`\??\unix\system\fonts\...` and `Z:\opt\wine\...`). With the prefix stopped, run:

```bash
python3 clean-font-registry.py /data/data/com.winlator/files/rootfs/home/xuser-1/.wine
```

It keeps only entries whose font file exists in `drive_c/windows/Fonts` and normalizes them to
relative basenames (observed: system.reg kept 70 / dropped 462, user.reg kept 6 / dropped 227).
On this device that, together with the fonts above, let the login page paint.

## 5. Electron flags

`MabinogiActivity.PLAY_ARGS` carries the on-device flags:

- `--disable-gpu` — Hangover's `winevulkan` does not expose `VK_KHR_win32_surface`, so Electron's
  DXVK GPU path presents a white window. Software compositing paints the page. (This differs from
  the x86_64 Linux notes, where `--disable-gpu` was the failure mode.)
- `--js-flags=--jitless` — without it the renderer main thread is stuck (~100% of one core) a few
  seconds after preload and `did-finish-load main` never fires. `--jitless` completes the load in
  ~27–34 s, at the cost of a sluggish UI (~0.5 core). A lighter V8 flag or Box64 option is still
  to be found.
- `--remote-debugging-port=9222` — keeps CDP available (`adb forward tcp:9222 tcp:9222`) for
  debugging; harmless for normal play.
