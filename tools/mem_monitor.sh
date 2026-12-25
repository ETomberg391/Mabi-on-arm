#!/usr/bin/env bash
# mem_monitor.sh -- continuous memory monitor for the Razer Edge Winlator/Mabinogi session.
#
# Usage: tools/mem_monitor.sh [outfile] [interval_s] [max_samples (0 = forever)]
# Writes one TSV row per interval (see tools/memrow.sh for the columns) and logs any new
# am_kill events (lmkd/AMS kills) to <outfile>.kills when the cumulative count changes.
set -uo pipefail

ROOT="$(cd "$(dirname "$0")/.." && pwd)"
ADB="${ADB:-$ROOT/platform-tools/adb}"
[ -x "$ADB" ] || ADB="$(command -v adb)"
OUT="${1:-$ROOT/logs/mem-monitor.tsv}"
INT="${2:-10}"
MAX="${3:-0}"

mkdir -p "$(dirname "$OUT")"
$ADB push "$ROOT/tools/memrow.sh" /data/local/tmp/memrow.sh >/dev/null 2>&1

if [ ! -s "$OUT" ]; then
  {
    printf 'ts memTotal memFree memAvail buffers cached swapCached swapTotal swapFree shmem dirty writeback'
    printf ' swapsUsed'
    printf ' z0_orig z0_compr z0_memused z0_limit z0_memused_max'
    printf ' z1_orig z1_compr z1_memused z1_limit z1_memused_max'
    printf ' psi_some10 psi_some60 psi_some300 psi_full10 psi_full60 psi_full300'
    printf ' pswpin pswpout pgscan_kswapd pgsteal_kswapd pgmajfault'
    printf ' amkill_total'
    for c in client ac launcher app wine; do
      printf ' %s_n %s_rss %s_pss %s_swap %s_anon %s_pdirty %s_shclean %s_shdirty' $c $c $c $c $c $c $c $c
    done
    printf '\n'
  } >> "$OUT"
fi

prev_kills=""
i=0
while :; do
  row=$($ADB shell sh /data/local/tmp/memrow.sh 2>/dev/null | tr -d '\r')
  if [ -n "$row" ]; then
    echo "$row" >> "$OUT"
    kills=$(echo "$row" | awk '{print $35}')  # amkill_total column
    if [ -n "$prev_kills" ] && [ "$kills" != "$prev_kills" ]; then
      $ADB logcat -b events -d 2>/dev/null | grep am_kill | tail -5 >> "$OUT.kills"
    fi
    prev_kills="$kills"
  fi
  i=$((i + 1))
  [ "$MAX" -gt 0 ] && [ "$i" -ge "$MAX" ] && break
  sleep "$INT"
done
