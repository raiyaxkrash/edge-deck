#!/system/bin/sh
# Restore system packages disabled during Digma Pro Edge safety audit
PKGS="
com.google.mainline.telemetry
com.google.mainline.adservices
com.google.android.gms.location.history
com.android.managedprovisioning
com.android.bookmarkprovider
com.android.cts.ctsshim
com.android.cts.priv.ctsshim
"
for p in $PKGS; do
  pm enable --user 0 "$p" 2>/dev/null || pm enable "$p" 2>/dev/null
done
echo "RESTORE_COMPLETE"
