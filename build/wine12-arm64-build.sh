#!/usr/bin/env bash
# build/wine12-arm64-build.sh -- runs INSIDE build/Dockerfile.wine-arm64 (mounted at /build.sh).
#
# Inputs (mounted by build/wine12-arm64.sh):
#   /src         Hangover Wine 12.0-rc3 source with the h5 patches already applied (read-only)
#   /dxvk-src    doitsujin/dxvk v3.2.1 source with submodules (read-only)
#   /out         output directory (writable)
# Env:
#   MABI_BAKE    install prefix baked into the binaries (default /opt/mabinogi-runner)
set -euo pipefail
BAKE=${MABI_BAKE:-/opt/mabinogi-runner}
export PATH=/opt/llvm-mingw-20261202-ucrt-ubuntu-22.04-x86_64/bin:/opt/llvm-mingw/bin:$PATH
export PKG_CONFIG_LIBDIR=/usr/lib/aarch64-linux-gnu/pkgconfig:/usr/share/pkgconfig

mkdir -p /build/tools /build/obj /out

echo "=== native tooldeps"
cd /build/tools
/src/configure --enable-win64 --disable-tests > /build/tools/configure.log 2>&1 || { tail -40 /build/tools/configure.log; exit 1; }
make -j"$(nproc)" __tooldeps__ > /build/tools/make.log 2>&1 || { tail -40 /build/tools/make.log; exit 1; }
make -j"$(nproc)" -C nls >> /build/tools/make.log 2>&1 || { tail -40 /build/tools/make.log; exit 1; }

echo "=== cross configure"
cd /build/obj
/src/configure \
  --prefix="$BAKE/files" \
  --host=aarch64-linux-gnu --build=x86_64-linux-gnu \
  CC=aarch64-linux-gnu-gcc CXX=aarch64-linux-gnu-g++ \
  --with-mingw=clang \
  --enable-archs=arm64ec,aarch64,i386 \
  --enable-tools --disable-tests \
  --with-wine-tools=/build/tools \
  CFLAGS="-O2 -g0 -fno-ident -ffile-prefix-map=/src=. -ffile-prefix-map=/build/obj=." \
  CXXFLAGS="-O2 -g0 -fno-ident -ffile-prefix-map=/src=. -ffile-prefix-map=/build/obj=." \
  CROSSCFLAGS="-O2 -g0 -fno-ident" \
  LDFLAGS="-Wl,--build-id=none" \
  > /build/obj/configure.log 2>&1 || { grep -iE 'error|not found' /build/obj/configure.log | tail -30; exit 1; }
echo "configured"

echo "=== make"
make -j"$(nproc)" > /build/obj/make.log 2>&1 || { tail -60 /build/obj/make.log; exit 1; }

echo "=== install"
make install DESTDIR=/stage > /build/obj/install.log 2>&1 || { tail -40 /build/obj/install.log; exit 1; }
rm -rf /out/files
cp -a "/stage$BAKE/files" /out/files

echo "=== strip images"
# Host binutils cannot strip AArch64 ELF or AArch64 PE; use the cross binutils and llvm-strip here.
find /out/files -type f \( -name '*.so' -o -name '*.drv' \) -print0 |
  xargs -0 -r -P"$(nproc)" -I{} sh -c 'aarch64-linux-gnu-strip --strip-all "$1" 2>/dev/null || true' _ {}
# ELF executables (bin/wine, aarch64-unix/wine, wine-preloader) have no .so suffix.
find /out/files/bin /out/files/lib/wine/aarch64-unix -maxdepth 1 -type f -print0 2>/dev/null |
  xargs -0 -r -I{} sh -c 'aarch64-linux-gnu-strip --strip-all "$1" 2>/dev/null || true' _ {}
find /out/files -type f \( -name '*.dll' -o -name '*.exe' -o -name '*.sys' -o -name '*.cpl' -o -name '*.acm' -o -name '*.ocx' \) -print0 |
  xargs -0 -r -P"$(nproc)" -I{} sh -c 'llvm-strip --strip-all "$1" 2>/dev/null || true' _ {}

echo "=== dxvk arm64x"
if [ -d /dxvk-src/.git ]; then
  rm -rf /work/dxvk /out/dxvk
  mkdir -p /work
  cp -a /dxvk-src /work/dxvk
  cd /work/dxvk
  ./package-release.sh 3.2.1 /out/dxvk --arm64x-only > /out/dxvk-build.log 2>&1 ||
    { tail -40 /out/dxvk-build.log; exit 1; }
  tar xzf /out/dxvk/dxvk-3.2.1.tar.gz -C /out/dxvk
  rm -f /out/dxvk/dxvk-3.2.1.tar.gz
fi

echo "=== done"
ls -la /out/files/lib/wine/
ls -la /out/dxvk/dxvk-3.2.1/arm64x/ 2>/dev/null || true
