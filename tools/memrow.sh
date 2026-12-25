#!/system/bin/sh
# One TSV row of memory state for the Mabinogi/Winlator in-play monitor.
# Run on device: adb shell sh /data/local/tmp/memrow.sh
ts=$(date +%s)

mi=$(awk '/^MemTotal:/{t=$2} /^MemFree:/{f=$2} /^MemAvailable:/{a=$2} /^Buffers:/{b=$2} /^Cached:/{c=$2} /^SwapCached:/{s=$2} /^SwapTotal:/{T=$2} /^SwapFree:/{F=$2} /^Shmem:/{h=$2} /^Dirty:/{d=$2} /^Writeback:/{w=$2} END{printf "%s %s %s %s %s %s %s %s %s %s %s", t,f,a,b,c,s,T,F,h,d,w}' /proc/meminfo 2>/dev/null)

# /proc/swaps: Filename Type Size Used Priority
sw=$(awk 'NR>1{printf "%s:%s,", $1, $4}' /proc/swaps 2>/dev/null)
[ -n "$sw" ] || sw=none

# zram mm_stat: orig compr mem_used mem_limit mem_used_max  (prints zeros if absent)
z0=$(awk '{printf "%s %s %s %s %s", $1,$2,$3,$4,$5}' /sys/block/zram0/mm_stat 2>/dev/null)
z1=$(awk '{printf "%s %s %s %s %s", $1,$2,$3,$4,$5}' /sys/block/zram1/mm_stat 2>/dev/null)

# PSI: some avg10/60/300 full avg10/60/300
psi=$(awk '/^some/{split($2,a,"=");s10=a[2];split($3,b,"=");s60=b[2];split($4,c,"=");s300=c[2]} /^full/{split($2,d,"=");f10=d[2];split($3,e,"=");f60=e[2];split($4,f,"=");f300=f[2]} END{printf "%s %s %s %s %s %s", s10,s60,s300,f10,f60,f300}' /proc/pressure/memory 2>/dev/null)

vm=$(awk '/^pswpin /{p=$2} /^pswpout /{o=$2} /^pgscan_kswapd /{k=$2} /^pgsteal_kswapd /{g=$2} /^pgmajfault /{m=$2} END{printf "%s %s %s %s %s", p,o,k,g,m}' /proc/vmstat 2>/dev/null)

kills=$(logcat -b events -d 2>/dev/null | grep -c am_kill)

psout=$(ps -A -o PID,ARGS 2>/dev/null)

# aggregate smaps_rollup over processes whose ARGS matches regex $1 (case-insensitive)
agg() {
  pat=$(printf '%s' "$1" | tr 'A-Z' 'a-z')
  n=0; rss=0; pss=0; swp=0; anon=0; pd=0; shc=0; shd=0
  pids=$(printf '%s\n' "$psout" | awk -v p="$pat" '{
      line = $0
      sub(/^ *[0-9]+ +/, "", line)
      if (line ~ /memrow\.sh|^awk |^sh -c/) next
      if (tolower(line) ~ p) print $1
  }' 2>/dev/null)
  for p in $pids; do
    [ -r "/proc/$p/smaps_rollup" ] || continue
    n=$((n + 1))
    v=$(awk '/^Rss:/{r=$2} /^Pss:/{p=$2} /^Swap:/{s=$2} /^Anonymous:/{a=$2} /^Private_Dirty:/{d=$2} /^Shared_Clean:/{c=$2} /^Shared_Dirty:/{h=$2} END{print r+0, p+0, s+0, a+0, d+0, c+0, h+0}' "/proc/$p/smaps_rollup" 2>/dev/null)
    set -- $v
    rss=$((rss + $1)); pss=$((pss + $2)); swp=$((swp + $3)); anon=$((anon + $4))
    pd=$((pd + $5)); shc=$((shc + $6)); shd=$((shd + $7))
  done
  printf '%s %s %s %s %s %s %s %s' "$n" "$rss" "$pss" "$swp" "$anon" "$pd" "$shc" "$shd"
}

CL=$(agg 'appdata.client\.exe')                 # game client (x64)
AC=$(agg '\.aes( |$)')                           # anti-cheat processes (BlackCipher64.aes, BlackXchg.aes, NGClient64.aes)
NL=$(agg 'nexon_client\.exe')                   # launcher (Electron, several procs)
AP=$(agg '^com\.winlator')                      # Android app process
WS=$(agg 'wineserver|winedevice|explorer\.exe') # wine infrastructure

echo "$ts $mi $sw $z0 $z1 $psi $vm $kills $CL $AC $NL $AP $WS"
