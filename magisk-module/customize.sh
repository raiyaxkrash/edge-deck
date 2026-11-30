#!/system/bin/sh
SKIPUNZIP=1

ui_print "- Installing Edge Deck Control Platform v4.1.0..."
TOOL_DIR="/data/adb/digma-tools"
SERVICE_DIR="/data/adb/service.d"

unzip -o "$ZIPFILE" "module.prop" "service.sh" "uninstall.sh" -d "$MODPATH" >&2
mkdir -p "$MODPATH/system/bin" "$TOOL_DIR" "$SERVICE_DIR"

unzip -o "$ZIPFILE" "tools/*" -d "$TMPDIR" >&2
if [ ! -f "$TMPDIR/tools/digma-ctrl" ]; then
  abort "! Missing tools/digma-ctrl in module zip"
fi

# Compatibility probe (non-fatal if partial; warns user transparently)
MDL=$(getprop ro.product.model)
ui_print "- Device: ${MDL:-unknown} (ABI: $ARCH)"
if [ -e /proc/mtk_battery_cmd/current_cmd ]; then
  ui_print "- MTK charger switch detected: OK"
else
  ui_print "! Warning: /proc/mtk_battery_cmd/current_cmd missing (partial compatibility)"
fi

cp -f "$TMPDIR/tools/digma-ctrl" "$TOOL_DIR/digma-ctrl"
cp -f "$TMPDIR/tools/charge-limit-loop.sh" "$TOOL_DIR/charge-limit-loop.sh"
cp -f "$TMPDIR/tools/98-digma-charge-limit.sh" "$SERVICE_DIR/98-digma-charge-limit.sh"
cp -f "$TMPDIR/tools/99-digma-optimize.sh" "$SERVICE_DIR/99-digma-optimize.sh"

chmod 0755 "$TOOL_DIR/digma-ctrl" "$TOOL_DIR/charge-limit-loop.sh" \
  "$SERVICE_DIR/98-digma-charge-limit.sh" "$SERVICE_DIR/99-digma-optimize.sh" \
  "$MODPATH/service.sh" "$MODPATH/uninstall.sh"

# Capture baseline before any daemon mutation (if not already saved)
"$TOOL_DIR/digma-ctrl" capture-baseline >/dev/null 2>&1 || true

ui_print "- Done. Reboot or start daemon via Edge Deck app."
