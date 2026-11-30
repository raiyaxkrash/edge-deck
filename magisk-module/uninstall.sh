#!/system/bin/sh
# Clean and complete removal of Edge Deck HAL, daemons, configs, and baseline restore
TOOL_DIR="/data/adb/digma-tools"
CTRL="$TOOL_DIR/digma-ctrl"

if [ -x "$CTRL" ]; then
  "$CTRL" rollback-all >/dev/null 2>&1
fi

pkill -9 -f "charge-limit-loop.sh" 2>/dev/null
rm -f /data/adb/service.d/98-digma-charge-limit.sh /data/adb/service.d/99-digma-optimize.sh
rm -rf "$TOOL_DIR"
