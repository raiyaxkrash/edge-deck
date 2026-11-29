#!/system/bin/sh
# Digma Pro Edge TA2D1M01 (Helio G85, 6GB RAM) safe performance, zRAM & log-spam tuning
# Reversible: delete this file and reboot.

PATH=/system/bin:/system/xbin:/vendor/bin:$PATH
export PATH

# Wait for Android boot completion (max 60s)
i=0
while [ "$(/system/bin/getprop sys.boot_completed)" != "1" ] && [ $i -lt 60 ]; do
  /system/bin/sleep 1
  i=$((i + 1))
done
/system/bin/sleep 5

# 1. Enable 2.5 GB lz4 zRAM if not already mounted
if [ -b /dev/block/zram0 ] && ! /system/bin/grep -q zram0 /proc/swaps 2>/dev/null; then
  /system/bin/swapoff /dev/block/zram0 2>/dev/null
  echo 1 > /sys/block/zram0/reset 2>/dev/null
  echo lz4 > /sys/block/zram0/comp_algorithm 2>/dev/null
  echo 2684354560 > /sys/block/zram0/disksize 2>/dev/null
  /system/bin/mkswap /dev/block/zram0 >/dev/null 2>&1
  /system/bin/swapon -p 100 /dev/block/zram0 >/dev/null 2>&1 || /system/bin/swapon /dev/block/zram0 >/dev/null 2>&1
fi

# 2. Balanced VM tuning for 6 GB RAM + 2.5 GB lz4 zRAM
/system/bin/sysctl -w vm.swappiness=80 >/dev/null 2>&1
/system/bin/sysctl -w vm.page-cluster=0 >/dev/null 2>&1
/system/bin/sysctl -w vm.vfs_cache_pressure=80 >/dev/null 2>&1
/system/bin/sysctl -w vm.dirty_background_ratio=5 >/dev/null 2>&1
/system/bin/sysctl -w vm.dirty_ratio=15 >/dev/null 2>&1

# 3. Keep MediaTek DuraSpeed background killer disabled & suppress MicroG/Cast log spam
if [ -x /system_ext/bin/resetprop ]; then
  /system_ext/bin/resetprop persist.vendor.duraspeed.app.on 0
  /system_ext/bin/resetprop persist.vendor.duraspeed.lowmemory.enable 0
  /system_ext/bin/resetprop persist.traced.enable 0
  for tag in MDX.CastSdkClient GmsDynamiteLoaderImpl DynamiteContextFactory DynamiteModule GmsClient GoogleApiManager; do
    /system_ext/bin/resetprop "persist.log.tag.$tag" S
    /system_ext/bin/resetprop "log.tag.$tag" S
  done
fi

# 4. Stop Perfetto system tracing & MediaTek background debug loggers
for svc in traced traced_probes emdlogger connsyslogger mobile_log_d netdiag; do
  /system/bin/stop "$svc" 2>/dev/null
done

# 5. Responsive 60fps UI/Freeform GPU ramp without raising idle clocks (idle stays 299 MHz / 0%)
[ -w /sys/module/ged/parameters/ged_smart_boost ] && echo 1 > /sys/module/ged/parameters/ged_smart_boost 2>/dev/null
[ -w /sys/kernel/ged/hal/loading_window_size ] && echo 4 > /sys/kernel/ged/hal/loading_window_size 2>/dev/null

# 6. eMMC & zRAM I/O tuning (kyber reduces read latency spikes under background writes)
if [ -d /sys/block/mmcblk0/queue ]; then
  echo kyber > /sys/block/mmcblk0/queue/scheduler 2>/dev/null || echo bfq > /sys/block/mmcblk0/queue/scheduler 2>/dev/null
  echo 256 > /sys/block/mmcblk0/queue/read_ahead_kb 2>/dev/null
  echo 0 > /sys/block/mmcblk0/queue/iostats 2>/dev/null
  echo 0 > /sys/block/mmcblk0/queue/add_random 2>/dev/null
fi
if [ -d /sys/block/zram0/queue ]; then
  echo 0 > /sys/block/zram0/queue/iostats 2>/dev/null
  echo 0 > /sys/block/zram0/queue/add_random 2>/dev/null
fi

# 7. Low-latency frame latching for 60fps streaming (Artemis) & USAP app-launch pool
if [ -x /system_ext/bin/resetprop ]; then
  /system_ext/bin/resetprop debug.sf.auto_latch_unsignaled true
  /system_ext/bin/resetprop persist.device_config.runtime_native.usap_pool_enabled true
fi

# 8. Gentle background fstrim once after boot to keep eMMC write speed healthy
(sleep 45; /system/bin/sm fstrim >/dev/null 2>&1 || /system/bin/fstrim /data >/dev/null 2>&1) &
