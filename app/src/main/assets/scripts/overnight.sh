#!/system/bin/sh
# Overnight drain check. Usage: overnight.sh start | report | clear
# start : snapshot battery %, boot time, suspend counter and every kernel wakeup source
# report: compare with the snapshot -> %/h, deep sleep %, top wakeup sources
D="${BP_DIR:-/data/adb/batterypulse}/overnight"
B="${BP_BATT:-/sys/class/power_supply/battery}"
WU="${BP_WAKEUP:-/sys/class/wakeup}"
PROC="${BP_PROC:-/proc}"
SUSP="${BP_SUSP:-/sys/power/suspend_stats/success}"
mkdir -p "$D"
BASE="$D/base"

rd(){ [ -r "$1" ] && read -r _v < "$1" && echo "$_v"; }
num(){ case "$1" in ""|*[!0-9]*) echo 0 ;; *) echo "$1" ;; esac; }

snap() { # prints key=value lines describing now
  bat="$(num "$(rd "$B/capacity")")"
  chg="$(rd "$B/status")"; chg="$(echo "$chg" | tr ' ' _)"
  up="$(rd "$PROC/uptime")"; boot="$(num "${up%%.*}")"
  mono=0
  if [ -r "$PROC/timer_list" ]; then
    while read -r a b c _; do
      if [ "$a" = "now" ] && [ "$b" = "at" ]; then mono=$(( c / 1000000000 )); break; fi
    done < "$PROC/timer_list"
  fi
  susp="$(num "$(rd "$SUSP")")"
  echo "epoch=$(date +%s)"; echo "bat=$bat"; echo "chg=$chg"
  echo "boot=$boot"; echo "mono=$mono"; echo "susp=$susp"
  for d in "$WU"/wakeup*; do
    [ -r "$d/name" ] || continue
    n="$(rd "$d/name")"; t="$(num "$(rd "$d/total_time_ms")")"
    n="$(echo "$n" | sed 's/[^A-Za-z0-9_]/_/g')"
    echo "W|$n|$t"
  done
}

case "$1" in
  start)
    snap > "$BASE.new" && mv "$BASE.new" "$BASE"
    echo ok ;;
  clear)
    rm -f "$BASE"; echo ok ;;
  report)
    [ -s "$BASE" ] || { echo "nobase=1"; exit 0; }
    b_epoch=0; b_bat=0; b_chg=""; b_boot=0; b_mono=0; b_susp=0
    while IFS='=|' read -r k v rest; do
      case "$k" in
        epoch) b_epoch=$v ;; bat) b_bat=$v ;; chg) b_chg=$v ;;
        boot) b_boot=$v ;; mono) b_mono=$v ;; susp) b_susp=$v ;;
        W) eval "BW_$(echo "$v" | sed 's/[^A-Za-z0-9_]/_/g')=$rest" ;;
      esac
    done < "$BASE"
    now="$(snap)"
    e_epoch=0; e_bat=0; e_chg=""; e_boot=0; e_mono=0; e_susp=0
    while IFS='=' read -r k v; do
      case "$k" in
        epoch) e_epoch=$v ;; bat) e_bat=$v ;; chg) e_chg=$v ;;
        boot) e_boot=$v ;; mono) e_mono=$v ;; susp) e_susp=$v ;;
      esac
    done <<EOT
$(echo "$now" | grep -v '^W|')
EOT
    echo "bat_start=$b_bat"; echo "bat_end=$e_bat"
    echo "chg_start=$b_chg"; echo "chg_end=$e_chg"
    if [ "$e_boot" -lt "$b_boot" ]; then
      # phone rebooted inside the window: the counters restarted, numbers would be wrong
      echo "window_s=0"; echo "rebooted=1"; echo "deep=-1"; echo "susp=0"
    else
      dboot=$(( e_boot - b_boot ))
      [ "$dboot" -gt 0 ] || dboot=$(( e_epoch - b_epoch ))
      deep=-1
      if [ "$e_mono" -gt 0 ] && [ "$b_mono" -gt 0 ] && [ "$dboot" -gt 0 ]; then
        dm=$(( e_mono - b_mono ))
        deep=$(( (dboot - dm) * 100 / dboot ))
        [ "$deep" -lt 0 ] && deep=0; [ "$deep" -gt 100 ] && deep=100
      fi
      ds=$(( e_susp - b_susp )); [ "$ds" -lt 0 ] && ds=0
      echo "window_s=$dboot"; echo "rebooted=0"; echo "deep=$deep"; echo "susp=$ds"
    fi
    echo "---"
    echo "$now" | while IFS='|' read -r tag n t; do
      [ "$tag" = "W" ] || continue
      eval "bb=\${BW_$n:-0}"
      d=$(( t - bb )); [ "$d" -gt 0 ] && echo "$d|$n"
    done | sort -n -r | head -12
    ;;
  *) echo "usage: overnight.sh start|report|clear"; exit 1 ;;
esac
