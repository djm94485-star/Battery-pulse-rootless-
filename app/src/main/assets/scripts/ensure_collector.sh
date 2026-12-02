#!/system/bin/sh
# Starts the BatteryPulse sampler if it is not already running.
# Called by the app. "restart" forces a fresh sampler.
S=${0%/*}
[ "$1" = "restart" ] && pkill -f batterypulse_collector 2>/dev/null
pgrep -f batterypulse_collector >/dev/null 2>&1 && exit 0
nohup sh "$S/collector.sh" batterypulse_collector >/dev/null 2>&1 </dev/null &
exit 0
