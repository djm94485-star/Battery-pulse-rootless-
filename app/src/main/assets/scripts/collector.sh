#!/system/bin/sh
# Samples battery every 15s -> /data/adb/batterypulse/history.csv
# ts,level,status,mV,mA(signed),tempC*10,screen,app
D=${BP_DIR:-/data/adb/batterypulse}; F=$D/history.csv; mkdir -p $D
B=""
for p in /sys/class/power_supply/*; do
  [ "$(cat $p/type 2>/dev/null)" = "Battery" ] && { B=$p; break; }
done
[ -z "$B" ] && B=/sys/class/power_supply/battery
r(){ cat $B/$1 2>/dev/null; }
pc=0; pt=0; n=0
while true; do
  ts=$(date +%s); lvl=$(r capacity); st=$(r status)
  mv=$(r voltage_now); ma=$(r current_now); tc=$(r temp); cc=$(r charge_counter)
  if [ -z "$lvl" ] || [ -z "$ma" ] || [ -z "$cc" ]; then
    d=$(dumpsys battery 2>/dev/null)
    g(){ echo "$d" | sed -n "s/^ *$1: *\([0-9-]*\).*/\1/p" | head -1; }
    [ -z "$lvl" ] && lvl=$(g level)
    [ -z "$mv" ] && mv=$(g voltage)
    [ -z "$tc" ] && tc=$(g temperature)
    [ -z "$cc" ] && cc=$(g "Charge counter")
    if [ -z "$st" ]; then
      case "$(g status)" in 2) st=Charging;; 3) st=Discharging;; 4) st="Not charging";; 5) st=Full;; esac
    fi
  fi
  if [ -n "$ma" ]; then
    ma=${ma#-}; [ "$ma" -gt 10000 ] && ma=$((ma/1000))
    [ "$st" = "Discharging" ] && ma=-$ma
  elif [ -n "$cc" ] && [ "$pt" -gt 0 ] && [ $((ts-pt)) -gt 0 ]; then
    ma=$(( (cc-pc)*3600/1000/(ts-pt) ))
  else ma=0; fi
  [ -n "$cc" ] && { pc=$cc; pt=$ts; }
  mv=${mv:-0}; tc=${tc:-0}; [ "$mv" -gt 100000 ] && mv=$((mv/1000))
  w=$(dumpsys power 2>/dev/null | grep -m1 -o 'mWakefulness=[A-Za-z]*')
  case "$w" in *Awake*) scr=1;; "") scr=1;; *) scr=0;; esac   # empty = no root, state unknown
  pkg=screen-off
  if [ $scr = 1 ]; then
    pkg=$(dumpsys window 2>/dev/null | grep -m1 mCurrentFocus | sed -n 's/.* \([A-Za-z0-9_.]*\)\/.*/\1/p')
    [ -z "$pkg" ] && pkg=system
  fi
  [ -n "$lvl" ] && echo "$ts,$lvl,$st,$mv,$ma,$tc,$scr,$pkg" >> $F
  n=$((n+1))
  if [ $n -ge 240 ]; then n=0; tail -n 20000 $F > $F.t && mv $F.t $F; fi
  sleep 15
done
