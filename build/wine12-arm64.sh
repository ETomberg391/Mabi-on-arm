#!/usr/bin/env bash
# build/wine12-arm64.sh -- build the ARM64 runner: Hangover Wine 12.0-rc3 + the h5 patch set + DXVK.
#
#   ./build/wine12-arm64.sh                    build ~/Games/runners/wine-12.0rc3-arm64-h1
#   ./build/wine12-arm64.sh --name NAME        install as ~/Games/runners/NAME
#   ./build/wine12-arm64.sh --build-prefix P   baked prefix (default /opt/mabinogi-runner)
#   MABI_RUNNERS=/path ./build/wine12-arm64.sh different runners folder
#   MABI_BUILDDIR=/path ./build/wine12-arm64.sh build root (cache + scratch; use /var/tmp/... to publish)
#
# What it builds:
#   - Wine: AndreRH/wine branch arm64ec at 4ddf1ba (Wine 12.0-rc3 + Hangover's 5-file diff that loads
#     libarm64ecfex.dll for x86_64 and wowbox64.dll/libwow64fex.dll for i386) + the project's h5 patches
#     (identity, SMBIOS, env, LFH). Upstream Wine 12 has no x86 emulator (xtajit64 is a stub); Hangover is
#     the Wine 12 ARM64 path that runs PE32/x86_64 Windows apps on AArch64 Linux.
#   - Emulator DLLs: from the Hangover 12.0-rc3 Ubuntu 24.04 arm64 release packages
#     (libarm64ecfex.dll/.so, libwow64fex.dll/.so, wowbox64.dll).
#   - GPU: DXVK 3.2.1 x32 (official release tarball, for syswow64 / the 32-bit client) and DXVK 3.2.1
#     arm64x (built from source with llvm-mingw, for system32 / 64-bit processes).
#
# Needs on the x86_64 host: docker. The build itself runs in build/Dockerfile.wine-arm64 (Ubuntu 24.04
# with arm64 multiarch dev packages, aarch64-linux-gnu-gcc and llvm-mingw 20261202). ~12 GB scratch, ~30-60 min.
set -uo pipefail

HERE=$(cd -- "$(dirname -- "$(readlink -f -- "$0")")" && pwd)
ROOT=$(cd "$HERE/.." && pwd)
HOME_DIR=${HOME:-/home/$(id -un)}
RUNNERS=${MABI_RUNNERS:-$HOME_DIR/Games/runners}
BUILDROOT=${MABI_BUILDDIR:-$HOME_DIR/Games/build}
CACHE=$BUILDROOT/cache
NAME=wine-12.0rc3-arm64-h1
BAKE=/opt/mabinogi-runner
IMAGE=mabi-wine-arm64-build

WINE_COMMIT=4ddf1ba125d126a583e064172e1c114a3f0e6de0
WINE_URL=https://github.com/AndreRH/wine/archive/$WINE_COMMIT.tar.gz
WINE_SHA512=2e9ba04a7c265d31479e14394691c8c52c48b4d9e6cbe6dd9c53a08af99f16ff9d4771b653e577fb0c055e50e5853a5ce9b26be37f61979bea110f1c236c3835

HANGOVER_TAG=hangover-12.0-rc3
HANGOVER_URL=https://github.com/AndreRH/hangover/releases/download/$HANGOVER_TAG/hangover_12.0-rc3_ubuntu2404_noble_arm64.tar
HANGOVER_SHA512=a004fce9b27954dadc59467230813797bedf6894b8a6ea14e1e508553ff10bf580e6a9bb314f17c99a9861c70ce9bee8ac2c7154efa18ca9d40801b9a8b38686

DXVK_VERSION=3.2.1
DXVK_COMMIT=83247ae03db742faee609d31619a86dcdbfe0a3e
DXVK_URL=https://github.com/doitsujin/dxvk/releases/download/v$DXVK_VERSION/dxvk-$DXVK_VERSION.tar.gz
DXVK_SHA512=b3c07363f8d38d1bef270b3a0b58769eb2ae544d987f6cc573a63f28375903939537e0204990a0a42df3bc5fc21bb5475c7e5ccedce6e9104d439ed5b8d7200

PATCHES=(wine-12.0rc1-identity.patch wine-12.0rc1-smbios.patch wine-12.0rc1-env.patch wine-12.0rc1-lfh.patch
         wine-12.0rc3-smbios-compat.patch wine-12.0rc3-android-tmp.patch)

die() { printf 'wine12-arm64.sh: %s\n' "$*" >&2; exit 1; }
note() { printf '  %-6s %s\n' "$1" "$2"; }

while [ $# -gt 0 ]; do
  case $1 in
    --name)         [ $# -ge 2 ] || die "--name needs a value"; NAME=$2; shift 2 ;;
    --build-prefix) [ $# -ge 2 ] || die "--build-prefix needs a path"; BAKE=$2; shift 2 ;;
    -h|--help)      sed -n '2,29p' "$0"; exit 0 ;;
    *)              die "unknown argument: $1" ;;
  esac
done

[ "$(uname -m)" = x86_64 ] || die "this build script cross-builds on an x86_64 host with docker"
command -v docker >/dev/null || die "docker missing (the cross build runs in build/Dockerfile.wine-arm64)"
docker info >/dev/null 2>&1 || die "docker daemon not reachable"
for p in "${PATCHES[@]}"; do [ -f "$HERE/$p" ] || die "missing build/$p"; done
command -v curl >/dev/null || die "curl missing"
command -v tar >/dev/null || die "tar missing"
command -v git >/dev/null || die "git missing"

mkdir -p "$CACHE" "$BUILDROOT"
free=$(df -Pk "$BUILDROOT" 2>/dev/null | awk 'NR==2{print $4}')
[ "${free:-0}" -ge 12582912 ] ||
  die "not enough room: $(awk -v k="${free:-0}" 'BEGIN{printf "%.1f", k/1048576}') GiB free under $BUILDROOT (need ~12 GiB)"

fetch_pinned() { # fetch_pinned <url> <dest> <sha512>
  local url=$1 dest=$2 want=$3 have
  if [ ! -s "$dest" ]; then
    printf '  ..     downloading %s\n' "${url##*/}"
    curl -fsSL --retry 3 -o "$dest.part" "$url" && mv "$dest.part" "$dest" || { rm -f "$dest.part"; die "download failed: $url"; }
  fi
  have=$(sha512sum "$dest" | awk '{print $1}')
  [ "$have" = "$want" ] || die "sha512 mismatch for $dest
    expected $want
    got      $have"
  note ok "$(basename "$dest"): sha512 matches"
}

# ---- 1. Wine source + patches ------------------------------------------------
WINE_TAR=$CACHE/hangover-wine-12.0-rc3.tar.gz
fetch_pinned "$WINE_URL" "$WINE_TAR" "$WINE_SHA512"
SRC=$BUILDROOT/wine-12.0-rc3-arm64
if [ ! -f "$SRC/VERSION" ]; then
  printf '  ..     extracting Hangover Wine 12.0-rc3\n'
  tmp=$(mktemp -d "$BUILDROOT/wine-extract.XXXXXX") || die "cannot make scratch dir"
  tar xzf "$WINE_TAR" -C "$tmp" || { rm -rf "$tmp"; die "extract failed"; }
  sub=$(find "$tmp" -mindepth 1 -maxdepth 1 -type d | head -1)
  [ -n "$sub" ] && [ -f "$sub/VERSION" ] || { rm -rf "$tmp"; die "unexpected Wine archive layout"; }
  rm -rf "$SRC"; mv "$sub" "$SRC"; rm -rf "$tmp"
fi
cp "$SRC/VERSION" "$SRC/VERSION.orig" 2>/dev/null || true
[ -f "$SRC/VERSION.orig" ] && mv "$SRC/VERSION.orig" "$SRC/VERSION"
for p in "${PATCHES[@]}"; do
  if patch -d "$SRC" -p1 --dry-run --forward --silent < "$HERE/$p" >/dev/null 2>&1; then
    patch -d "$SRC" -p1 --forward --silent < "$HERE/$p" || die "$p failed to apply"
    note ok "$p applied"
  elif patch -d "$SRC" -p1 --dry-run --reverse --silent < "$HERE/$p" >/dev/null 2>&1; then
    note ok "$p already applied"
  else
    die "$SRC does not accept build/$p"
  fi
done

# ---- 2. DXVK x32 + arm64x source --------------------------------------------
DXVK_TAR=$CACHE/dxvk-$DXVK_VERSION.tar.gz
fetch_pinned "$DXVK_URL" "$DXVK_TAR" "$DXVK_SHA512"
DXVK_X32=$CACHE/dxvk-$DXVK_VERSION-x32
if [ ! -f "$DXVK_X32/d3d9.dll" ]; then
  rm -rf "$DXVK_X32"; mkdir -p "$DXVK_X32"
  tar xzf "$DXVK_TAR" -C "$DXVK_X32" --strip-components=1 dxvk-$DXVK_VERSION/x32
  [ -f "$DXVK_X32/d3d9.dll" ] || die "dxvk x32 extraction failed"
fi
note ok "DXVK $DXVK_VERSION x32 ready"

DXVK_SRC=${MABI_DXVK_SRC:-$CACHE/dxvk-v$DXVK_VERSION-src}
if [ ! -d "$DXVK_SRC/.git" ]; then
  rm -rf "$DXVK_SRC"
  printf '  ..     cloning DXVK v%s source with submodules\n' "$DXVK_VERSION"
  git clone --depth 1 --branch "v$DXVK_VERSION" --recurse-submodules https://github.com/doitsujin/dxvk.git "$DXVK_SRC" ||
    die "DXVK source clone failed"
  git -C "$DXVK_SRC" submodule update --init --recursive || die "DXVK submodule init failed"
fi
have=$(git -C "$DXVK_SRC" rev-parse HEAD 2>/dev/null)
[ "$have" = "$DXVK_COMMIT" ] || die "DXVK source is $have, expected $DXVK_COMMIT"

# ---- 3. Hangover emulator DLLs ----------------------------------------------
HANGOVER_TAR=$CACHE/hangover-$HANGOVER_TAG-ubuntu2404-arm64.tar
fetch_pinned "$HANGOVER_URL" "$HANGOVER_TAR" "$HANGOVER_SHA512"
EMU=$CACHE/hangover-$HANGOVER_TAG-emulators
if [ ! -f "$EMU/aarch64-windows/libarm64ecfex.dll" ]; then
  tmp=$(mktemp -d "$BUILDROOT/hangover-extract.XXXXXX") || die "cannot make scratch dir"
  for deb in hangover-libarm64ecfex hangover-libwow64fex hangover-wowbox64; do
    member=$(tar tf "$HANGOVER_TAR" | grep -E "^${deb}_.*arm64\.deb$" | head -1)
    [ -n "$member" ] || { rm -rf "$tmp"; die "missing $deb in Hangover release"; }
    tar xf "$HANGOVER_TAR" -C "$tmp" "$member" || { rm -rf "$tmp"; die "extract $member failed"; }
    dpkg-deb -x "$tmp/$member" "$tmp/root" || { rm -rf "$tmp"; die "dpkg-deb failed on $member"; }
  done
  rm -rf "$EMU"; mkdir -p "$EMU/aarch64-windows" "$EMU/aarch64-unix"
  cp "$tmp/root/usr/lib/wine/aarch64-windows/"{libarm64ecfex.dll,libwow64fex.dll,wowbox64.dll} "$EMU/aarch64-windows/" ||
    { rm -rf "$tmp"; die "emulator DLLs not found in Hangover packages"; }
  cp "$tmp/root/usr/lib/wine/aarch64-unix/"{libarm64ecfex.so,libwow64fex.so} "$EMU/aarch64-unix/" ||
    { rm -rf "$tmp"; die "FEX unix libraries not found in Hangover packages"; }
  rm -rf "$tmp"
fi
note ok "Hangover emulator DLLs ready (FEX arm64ec + FEX i386 + Box64 i386)"

# ---- 4. build Wine + DXVK arm64x in the container ----------------------------
if [ "${MABI_REBUILD_IMAGE:-0}" = 1 ] || ! docker image inspect "$IMAGE" >/dev/null 2>&1; then
  printf '  ..     building cross-build image %s (one time, a few minutes)\n' "$IMAGE"
  docker build -t "$IMAGE" -f "$HERE/Dockerfile.wine-arm64" "$HERE" || die "docker build failed"
fi
OUTROOT=$BUILDROOT/out-arm64
rm -rf "$OUTROOT"; mkdir -p "$OUTROOT"
printf '  ..     cross-compiling Wine 12.0-rc3 aarch64 + DXVK arm64x (30-60 min)\n'
docker run --rm \
  -v "$SRC:/src:ro" \
  -v "$DXVK_SRC:/dxvk-src:ro" \
  -v "$OUTROOT:/out" \
  -v "$HERE/wine12-arm64-build.sh:/build.sh:ro" \
  -e MABI_BAKE="$BAKE" \
  "$IMAGE" bash /build.sh >"$BUILDROOT/arm64-build.log" 2>&1 ||
  { tail -40 "$BUILDROOT/arm64-build.log"; die "build failed, full log: $BUILDROOT/arm64-build.log"; }
grep -q '^=== done' "$BUILDROOT/arm64-build.log" || { tail -40 "$BUILDROOT/arm64-build.log"; die "build did not finish"; }
# The container runs as root; hand the output back to the invoking user before copying.
docker run --rm -u 0 -v "$OUTROOT:/out" "$IMAGE" chown -R "$(id -u):$(id -g)" /out || true
[ -x "$OUTROOT/files/bin/wine" ] || die "build produced no files/bin/wine"
[ -d "$OUTROOT/files/lib/wine/aarch64-unix" ] || die "build produced no aarch64-unix tree"
[ -d "$OUTROOT/files/lib/wine/i386-windows" ] || die "build produced no i386-windows tree"
[ -f "$OUTROOT/dxvk/dxvk-$DXVK_VERSION/arm64x/d3d9.dll" ] || die "build produced no DXVK arm64x"

# ---- 5. assemble the runner --------------------------------------------------
STAGE=$BUILDROOT/$NAME.stage
rm -rf "$STAGE"; mkdir -p "$STAGE"
cp -a "$OUTROOT/files" "$STAGE/files" || die "copy staged files failed"
cp -a "$EMU/aarch64-windows/." "$STAGE/files/lib/wine/aarch64-windows/" || die "copy emulator DLLs failed"
cp -a "$EMU/aarch64-unix/." "$STAGE/files/lib/wine/aarch64-unix/" || die "copy FEX unix libs failed"
mkdir -p "$STAGE/files/lib/wine/dxvk/aarch64-windows" "$STAGE/files/lib/wine/dxvk/i386-windows"
for d in d3d8 d3d9 d3d10core d3d11 dxgi; do
  cp "$OUTROOT/dxvk/dxvk-$DXVK_VERSION/arm64x/$d.dll" "$STAGE/files/lib/wine/dxvk/aarch64-windows/$d.dll" || die "missing dxvk arm64x $d.dll"
  cp "$DXVK_X32/$d.dll" "$STAGE/files/lib/wine/dxvk/i386-windows/$d.dll" || die "missing dxvk x32 $d.dll"
done
printf '%s dxvk (v%s)\n' "$DXVK_COMMIT" "$DXVK_VERSION" > "$STAGE/files/lib/wine/dxvk/version"

{
  printf '%s\n' "built $(date -Is) from hangover-wine-12.0-rc3 (AndreRH/wine $WINE_COMMIT) sha512 $WINE_SHA512"
  for p in "${PATCHES[@]}"; do printf '%s\n' "patch $p md5 $(md5sum "$HERE/$p" | cut -d' ' -f1)"; done
  printf '%s\n' "flags CFLAGS=-O2 -g0 -fno-ident -ffile-prefix-map=/src=. CROSSCFLAGS=-O2 -g0 -fno-ident --enable-archs=arm64ec,aarch64,i386 --with-mingw=clang"
  printf '%s\n' "baked_prefix $BAKE/files (a fallback only: wine loads from its own location)"
  printf '%s\n' "toolchain llvm-mingw 20261202 + aarch64-linux-gnu-gcc $(aarch64-linux-gnu-gcc --version 2>/dev/null | head -1 || echo cross-gcc)"
  printf '%s\n' "hangover_shared $HANGOVER_TAG sha512 $HANGOVER_SHA512"
  printf '%s\n' "dxvk $DXVK_VERSION (x32 official + arm64x source build)"
} > "$STAGE/.mabi-build"

[ -x "$STAGE/files/bin/wine" ] || die "staged runner has no files/bin/wine"
[ -f "$STAGE/files/lib/wine/aarch64-windows/libarm64ecfex.dll" ] || die "staged runner has no FEX emulator DLL"
[ -f "$STAGE/files/lib/wine/aarch64-windows/wowbox64.dll" ] || die "staged runner has no Box64 emulator DLL"
if ! grep -qaP 'W\0i\0n\0e\0\\\0I\0d\0e\0n\0t\0i\0t\0y' "$STAGE/files/lib/wine/aarch64-windows/iphlpapi.dll"; then
  die "identity patch marker missing from aarch64-windows/iphlpapi.dll"
fi
if ! grep -qaP 'W\0i\0n\0e\0\\\0I\0d\0e\0n\0t\0i\0t\0y' "$STAGE/files/lib/wine/i386-windows/iphlpapi.dll"; then
  die "identity patch marker missing from i386-windows/iphlpapi.dll"
fi
if ! grep -qa 'WINE_HIDE_ENV' "$STAGE/files/lib/wine/aarch64-unix/ntdll.so"; then
  die "environment patch marker missing from aarch64-unix/ntdll.so"
fi

mkdir -p "$RUNNERS"
rm -rf "$RUNNERS/$NAME"
mv "$STAGE" "$RUNNERS/$NAME" || die "could not move runner into $RUNNERS/$NAME"

echo
"$RUNNERS/$NAME/files/bin/wine" --version 2>/dev/null | sed 's/^/  wine    /' || true
du -sh "$RUNNERS/$NAME" 2>/dev/null | sed 's/^/  size    /'
echo "  record  $RUNNERS/$NAME/.mabi-build"
echo "  run     $RUNNERS/$NAME/files/lib/wine/aarch64-unix/wine --version (on an aarch64 host)"
echo
echo "make it the runner for a prefix:"
echo "  MABI_RUNNER=$NAME core/start_mabi.sh runner $NAME && MABI_RUNNER=$NAME core/start_mabi.sh play"
echo "or package it for transfer:"
echo "  build/runner-tarball.sh --runner $NAME --gpu none"
