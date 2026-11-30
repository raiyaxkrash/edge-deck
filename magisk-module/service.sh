#!/system/bin/sh
# Ensure Edge Deck boot scripts are running if service.d has not launched them yet
TOOL_DIR="/data/adb/digma-tools"
[ -x /data/adb/service.d/99-digma-optimize.sh ] && sh /data/adb/service.d/99-digma-optimize.sh &
[ -x /data/adb/service.d/98-digma-charge-limit.sh ] && {
  pid=$(cat "$TOOL_DIR/charge_limit.pid" 2>/dev/null)
  if [ -z "$pid" ] || ! kill -0 "$pid" 2>/dev/null; then
    sh /data/adb/service.d/98-digma-charge-limit.sh &
  fi
}
