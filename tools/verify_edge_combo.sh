#!/usr/bin/env bash
# verify_edge_combo.sh -- read-only PASS/FAIL check of the Razer Edge working combo.
#
# Companion to docs/razer-edge-working-combo.md. Nothing is written to the device.
# Usage: tools/verify_edge_combo.sh [--serial SERIAL]
set -uo pipefail

ADB="${ADB:-$(cd "$(dirname "$0")/.." && pwd)/platform-tools/adb}"
[ -x "$ADB" ] || ADB="$(command -v adb || true)"
if [ ! -x "$ADB" ]; then echo "adb not found (set ADB=/path/to/adb)" >&2; exit 2; fi
if [ "${1:-}" = "--serial" ] && [ -n "${2:-}" ]; then ADB="$ADB -s $2"; fi

ROOTFS=/data/data/com.winlator/files/rootfs
PFX="$ROOTFS/home/xuser-1/.wine"
W="$PFX/drive_c/windows"
APP="$PFX/drive_c/Nexon/Library/mabinogi/appdata"
DX="$ROOTFS/opt/wine/lib/wine/dxvk"
PREF=/data/data/com.winlator/shared_prefs/com.winlator_preferences.xml

PASS=0; FAIL=0; NOTE=0
pass(){ PASS=$((PASS+1)); printf 'PASS  %s\n' "$1"; }
fail(){ FAIL=$((FAIL+1)); printf 'FAIL  %s\n' "$1"; }
note(){ NOTE=$((NOTE+1)); printf 'note  %s\n' "$1"; }
sh(){ $ADB shell "$1" 2>/dev/null | tr -d '\r'; }

TMP="$(mktemp -d)"; trap 'rm -rf "$TMP"' EXIT

echo "== device =="
MODEL="$(sh 'getprop ro.product.model')"
echo "model: ${MODEL:-unknown}  state: $($ADB get-state 2>/dev/null | tr -d '\r')"
sh "test -d '$PFX' && echo y" | grep -q y || { fail "prefix not found: $PFX"; exit 1; }

echo "== 1. DirectX June 2010 (Microsoft DLLs, both trees) =="
DX_NAMES="d3dx9_43 d3dx10_43 d3dx11_43 d3dcsx_43 d3dcompiler_43 xaudio2_7 xactengine3_7 xapofx1_5 xinput1_3"
for tree in system32 syswow64; do
  for n in $DX_NAMES; do
    f="$W/$tree/$n.dll"
    sz="$(sh "stat -c %s '$f' 2>/dev/null")"
    if [ -z "$sz" ]; then fail "missing $tree/$n.dll"; continue; fi
    if sh "grep -aq 'Wine builtin DLL' '$f' 2>/dev/null && echo y" | grep -q y; then
      fail "$tree/$n.dll is a Wine builtin ($sz B)"
    else
      pass "$tree/$n.dll Microsoft ($sz B)"
    fi
  done
done

echo "== 2. VC++ 2010 SP1 runtime =="
vc_check(){ # file expected-size
  local f="$1" exp="$2" sz
  sz="$(sh "stat -c %s '$f' 2>/dev/null")"
  if [ "$sz" = "$exp" ] && ! sh "grep -aq 'Wine builtin DLL' '$f' 2>/dev/null && echo y" | grep -q y; then
    pass "$f = Microsoft VC++ 2010 ($sz B)"
  else
    fail "$f expected $exp B Microsoft (got ${sz:-missing})"
  fi
}
vc_check "$W/system32/msvcr100.dll" 829264
vc_check "$W/syswow64/msvcr100.dll" 773968
vc_check "$W/system32/msvcp100.dll" 608080
vc_check "$W/syswow64/msvcp100.dll" 421200
for n in msvcp140 vcruntime140 vcruntime140_1 concrt140 vccorlib140 msvcp80 msvcr80 msvcp90 msvcr90 msvcp100 msvcr100; do
  f="$APP/$n.dll"
  if sh "test -s '$f' && ! grep -aq 'Wine builtin DLL' '$f' && echo y" | grep -q y; then
    pass "appdata/$n.dll Microsoft present"
  elif sh "test -s '$f' && echo y" | grep -q y; then
    fail "appdata/$n.dll present but Wine builtin"
  else
    fail "appdata/$n.dll missing"
  fi
done

echo "== 3. DllOverrides pins =="
$ADB pull "$PFX/user.reg" "$TMP/user.reg" >/dev/null 2>&1
if [ -s "$TMP/user.reg" ]; then
  awk '/^\[Software\\\\Wine\\\\DllOverrides\]/{f=1;next} /^\[/{f=0} f' "$TMP/user.reg" > "$TMP/ovr"
  for n in d3d8 d3d9 d3d10core d3d11 dxgi d3dx9_43 d3dx10_43 d3dx11_43 d3dcsx_43 d3dcompiler_43 \
           xaudio2_7 xactengine3_7 xapofx1_5 xinput1_3 msvcr100 msvcp100 \
           msvcp140 vcruntime140 vcruntime140_1 concrt140 vccorlib140 \
           msvcp80 msvcr80 msvcp90 msvcr90; do
    if grep -qiE "^\"$n\"=\"native" "$TMP/ovr"; then pass "DllOverrides $n native"
    else fail "DllOverrides $n missing/not native"; fi
  done
else
  fail "could not read user.reg"
fi

echo "== 4. DXVK 1.10.3 (both bitnesses) =="
x64_expected=cc03e1eae8c56c014215d41a830eb1d3   # DXVK 1.10.3 x64 d3d9.dll
x32_expected=d1b890a158aae2c0f68f347a063b9917   # DXVK 1.10.3 x32 d3d9.dll
m_sys32="$(sh "md5sum '$W/system32/d3d9.dll' 2>/dev/null | cut -d' ' -f1")"
m_a64="$(sh "md5sum '$DX/aarch64-windows/d3d9.dll' 2>/dev/null | cut -d' ' -f1")"
m_wow="$(sh "md5sum '$W/syswow64/d3d9.dll' 2>/dev/null | cut -d' ' -f1")"
m_x32="$(sh "md5sum '$DX/i386-windows-1.10.3/d3d9.dll' 2>/dev/null | cut -d' ' -f1")"
[ "$m_sys32" = "$x64_expected" ] && pass "system32/d3d9.dll is DXVK 1.10.3 x64" || fail "system32/d3d9.dll md5=$m_sys32 (want $x64_expected)"
if [ "$m_a64" = "$x64_expected" ]; then pass "dxvk/aarch64-windows/d3d9.dll is DXVK 1.10.3 x64"
elif [ -n "$m_a64" ]; then note "dxvk/aarch64-windows/d3d9.dll md5=$m_a64 (arm64-v2 uses bundled assets and leaves the rootfs DXVK 3.2.1 dir alone)"
fi
if [ "$m_wow" = "$x32_expected" ] || { [ -n "$m_x32" ] && [ "$m_wow" = "$m_x32" ]; }; then pass "syswow64/d3d9.dll is DXVK 1.10.3 x32"
else fail "syswow64/d3d9.dll ($m_wow) is not DXVK 1.10.3 x32 (want $x32_expected)"; fi

echo "== 5. registry environment + prereq keys =="
$ADB pull "$PFX/system.reg" "$TMP/system.reg" >/dev/null 2>&1
if [ -s "$TMP/system.reg" ]; then
  ENV_SEC="$(awk '/Session Manager\\\\Environment\]/{f=1} f{print} f&&/^$/{exit}' "$TMP/system.reg")"
  echo "$ENV_SEC" | grep -qE '^"FEX_SMCCHECKS"="none"' && pass "registry env FEX_SMCCHECKS=none" || fail "registry env FEX_SMCCHECKS=none missing"
  echo "$ENV_SEC" | grep -qE '^"HODLL"="libwow64fex.dll"' && pass "registry env HODLL=libwow64fex.dll" || fail "registry env HODLL=libwow64fex.dll missing"
  for k in 1926E8D15D0BCE53481466615F760A7F 1D5E3C0FEDA1E123187686FED06E995A; do
    n="$(grep -c "$k" "$TMP/system.reg")"
    [ "$n" -ge 2 ] && pass "Installer\\Products $k present in both views ($n hits)" || fail "Installer\\Products $k only $n hit(s) (need plain + Wow6432Node)"
  done
else
  fail "could not read system.reg"
fi
if [ -s "$TMP/user.reg" ]; then
  grep -q 'Nexon Launcher\\\\Prerequisites' "$TMP/user.reg" && pass "HKCU Prerequisites key present" || fail "HKCU\\Software\\Nexon Launcher\\Prerequisites missing"
fi

echo "== 6. container preference =="
if sh "grep -q 'name=\"mabi_dxvk_old\" value=\"true\"' '$PREF' && echo y" | grep -q y; then
  pass "pref mabi_dxvk_old=true"
else
  fail "pref mabi_dxvk_old not true in $PREF"
fi

echo "== live session (informational) =="
RUN="$(sh "ps -A -o PID,NAME | grep -iE 'appdata.client\.exe|\.aes' | awk '{print \$1\":\"\$2}' | tr '\n' ' '")"
[ -n "$RUN" ] && echo "  running: $RUN" || note "no client/aes process running right now"
echo "$RUN" | grep -q 'BlackCipher64' && pass "BlackCipher64.aes running" || note "BlackCipher64.aes not running (session not in NGS stage / not launched)"

echo
echo "summary: $PASS pass, $FAIL fail, $NOTE note"
[ "$FAIL" -eq 0 ]
