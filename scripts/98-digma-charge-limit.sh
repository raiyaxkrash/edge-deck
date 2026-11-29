#!/system/bin/sh
# Start Digma Pro Edge hardware charging limit daemon at boot
PIDFILE="/data/adb/digma-tools/charge_limit.pid"
CONF="/data/adb/digma-tools/charge_limit.conf"
LOOP="/data/adb/digma-tools/charge-limit-loop.sh"

i=0
while [ "$(getprop sys.boot_completed)" != "1" ] && [ $i -lt 60 ]; do
  sleep 1
  i=$((i + 1))
done

mkdir -p /data/adb/digma-tools
if [ ! -f "$CONF" ]; then
  printf "ENABLED=1\nSTOP_PCT=80\nRESUME_PCT=70\nMAX_TEMP=450\nBYPASS_FORCE=0\nCHARGE_SPEED=fast\nHOLD_MODE=power_path\n" > "$CONF"
fi

# Prevent stock MediaTek abcct thermal PID from dropping charge current to 0 mA while screen is on
if [ -w /proc/driver/thermal/clabcct ]; then
  echo "53000 1000 200000 5 2000 600 0 3000 0 1" > /proc/driver/thermal/clabcct 2>/dev/null
fi

if [ -f "$PIDFILE" ]; then
  oldpid=$(cat "$PIDFILE" 2>/dev/null)
  [ -n "$oldpid" ] && kill -9 "$oldpid" 2>/dev/null
fi
pkill -9 -f "charge-limit-loop.sh" 2>/dev/null
sleep 1

if [ -x "$LOOP" ]; then
  nohup sh "$LOOP" </dev/null >/dev/null 2>&1 &
fi