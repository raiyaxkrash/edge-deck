#!/system/bin/sh
CONF="/data/adb/digma-tools/charge_limit.conf"
PIDFILE="/data/adb/digma-tools/charge_limit.pid"
HOLD_FLAG="/data/adb/digma-tools/hold_active"
USB_DROPS_FILE="/data/adb/digma-tools/usb_drops"
USB_LAST_DROP_FILE="/data/adb/digma-tools/usb_last_drop"
EVENTS_LOG="/data/adb/digma-tools/power_events.log"
CMD_NODE="/proc/mtk_battery_cmd/current_cmd"
CAP_NODE="/sys/class/power_supply/battery/capacity"
TEMP_NODE="/sys/class/power_supply/battery/temp"
IBAT_NODE="/sys/class/power_supply/battery/current_now"
ONLINE_NODE="/sys/class/power_supply/charger/online"
MASTER_MAX="/sys/class/power_supply/mtk-master-charger/constant_charge_current_max"
SLAVE_MAX="/sys/class/power_supply/mtk-slave-charger/constant_charge_current_max"
ABCCT_NODE="/proc/driver/thermal/clabcct"

MIN_HOLD_UA=120000
MAX_HOLD_UA=1980000

echo $$ > "$PIDFILE"
THERM_PAUSED=0
PREV_USB=$(cat "$ONLINE_NODE" 2>/dev/null)
[ -z "$PREV_USB" ] && PREV_USB=0
[ -f "$USB_DROPS_FILE" ] || echo "0" > "$USB_DROPS_FILE"

set_hold_flag() {
  cur_h=$(cat "$HOLD_FLAG" 2>/dev/null)
  if [ "$cur_h" != "$1" ]; then
    echo "$1" > "$HOLD_FLAG"
    if [ "$1" = "1" ]; then
      log_event "HOLD_ON" "Power-Path удержание (~0 мА)"
    else
      log_event "HOLD_OFF" "Выход из Power-Path"
    fi
  fi
}

log_event() {
  ts=$(date '+%H:%M:%S')
  printf "%s|%s|%s\n" "$ts" "$1" "$2" >> "$EVENTS_LOG"
  tail -n 30 "$EVENTS_LOG" > "${EVENTS_LOG}.tmp" 2>/dev/null && mv "${EVENTS_LOG}.tmp" "$EVENTS_LOG" 2>/dev/null
}

restore_charge_speed() {
  spd="${1:-fast}"
  cur_m=$(cat "$MASTER_MAX" 2>/dev/null)
  cur_s=$(cat "$SLAVE_MAX" 2>/dev/null)
  if [ "$spd" = "gentle" ]; then
    [ "$cur_m" != "1500000" ] && echo 1500000 > "$MASTER_MAX" 2>/dev/null
    [ "$cur_s" != "500000" ] && echo 500000 > "$SLAVE_MAX" 2>/dev/null
  else
    [ "$cur_m" -lt 2000000 ] 2>/dev/null && echo 3000000 > "$MASTER_MAX" 2>/dev/null
    [ "$cur_s" -lt 1000 ] 2>/dev/null && echo 2200000 > "$SLAVE_MAX" 2>/dev/null
  fi
}

run_power_path_hold() {
  set_hold_flag 1
  [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
  cur_s=$(cat "$SLAVE_MAX" 2>/dev/null)
  [ "$cur_s" != "500000" ] && [ "$cur_s" != "450" ] && echo 500000 > "$SLAVE_MAX" 2>/dev/null

  cur_m=$(cat "$MASTER_MAX" 2>/dev/null)
  ibat=$(cat "$IBAT_NODE" 2>/dev/null)
  [ -z "$ibat" ] && ibat=0

  if [ -z "$cur_m" ] || [ "$cur_m" -gt "$MAX_HOLD_UA" ] || [ "$cur_m" -lt "$MIN_HOLD_UA" ] || [ "$cur_cmd" = "0 1" ]; then
    echo 660000 > "$MASTER_MAX" 2>/dev/null
    return
  fi

  # Keep Ibat inside [-40 mA .. +60 mA] deadband so USB-C powers the tablet without battery drain
  if [ "$ibat" -lt -40000 ] || [ "$ibat" -gt 60000 ]; then
    target=$((cur_m - ibat))
    target=$(( ((target + 30000) / 60000) * 60000 ))
    [ "$target" -lt "$MIN_HOLD_UA" ] && target=$MIN_HOLD_UA
    [ "$target" -gt "$MAX_HOLD_UA" ] && target=$MAX_HOLD_UA
    [ "$target" != "$cur_m" ] && echo "$target" > "$MASTER_MAX" 2>/dev/null
  fi
}

while true; do
  ENABLED=1
  STOP_PCT=80
  RESUME_PCT=70
  MAX_TEMP=450
  BYPASS_FORCE=0
  CHARGE_SPEED=fast
  HOLD_MODE=power_path
  [ -f "$CONF" ] && . "$CONF"

  # Keep MediaTek abcct thermal controller from cutting screen-on charge current to 0 mA
  if [ -w "$ABCCT_NODE" ] && grep -q "abcct_min_bat_chr_curr_limit 0$" "$ABCCT_NODE" 2>/dev/null; then
    echo "53000 1000 200000 5 2000 600 0 3000 0 1" > "$ABCCT_NODE" 2>/dev/null
  fi

  cur_cmd=$(cat "$CMD_NODE" 2>/dev/null)
  cap=$(cat "$CAP_NODE" 2>/dev/null)
  temp=$(cat "$TEMP_NODE" 2>/dev/null)
  usb_on=$(cat "$ONLINE_NODE" 2>/dev/null)
  hold_on=$(cat "$HOLD_FLAG" 2>/dev/null)
  [ -z "$cap" ] && cap=50
  [ -z "$temp" ] && temp=250
  [ -z "$usb_on" ] && usb_on=0
  [ -z "$hold_on" ] && hold_on=0

  # Track USB-C cable / adapter micro-disconnects (1 -> 0 transitions)
  if [ "$PREV_USB" = "1" ] && [ "$usb_on" = "0" ]; then
    drops=$(cat "$USB_DROPS_FILE" 2>/dev/null)
    case "$drops" in ''|*[!0-9]*) drops=0 ;; esac
    echo $((drops + 1)) > "$USB_DROPS_FILE"
    date '+%H:%M' > "$USB_LAST_DROP_FILE"
    log_event "USB_DROP" "Отключение кабеля USB-C (#$((drops + 1)))"
  elif [ "$PREV_USB" = "0" ] && [ "$usb_on" = "1" ]; then
    log_event "USB_PLUG" "Подключён кабель USB-C (${cap}%)"
  fi
  PREV_USB="$usb_on"
  cool_temp=$((MAX_TEMP - 30))

  if [ "$BYPASS_FORCE" = "1" ]; then
    THERM_PAUSED=0
    if [ "$cap" -le 20 ]; then
      set_hold_flag 0
      [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
      restore_charge_speed "$CHARGE_SPEED"
    elif [ "$cap" -ge 30 ] || [ "$hold_on" = "1" -a "$cap" -ge 25 ] || [ "$cur_cmd" = "0 1" -a "$cap" -ge 25 ]; then
      if [ "$HOLD_MODE" != "hard_pause" ] && [ "$usb_on" = "1" ] && [ "$temp" -lt "$MAX_TEMP" ]; then
        run_power_path_hold
      else
        set_hold_flag 0
        [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
      fi
    fi
  elif [ "$ENABLED" != "1" ]; then
    THERM_PAUSED=0
    set_hold_flag 0
    [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
    restore_charge_speed "$CHARGE_SPEED"
  else
    if [ "$temp" -ge "$MAX_TEMP" ]; then
      if [ "$THERM_PAUSED" != "1" ]; then
        log_event "THERM_PAUSE" "Перегрев батареи $((temp/10)).$((temp%10))°C -> пауза"
      fi
      THERM_PAUSED=1
      set_hold_flag 0
      [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
    elif [ "$THERM_PAUSED" = "1" ]; then
      if [ "$temp" -le "$cool_temp" ]; then
        THERM_PAUSED=0
        log_event "THERM_RESUME" "Остыла до $((temp/10)).$((temp%10))°C -> заряд"
      else
        set_hold_flag 0
        [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
      fi
    fi

    if [ "$THERM_PAUSED" != "1" ]; then
      over_cap=$((STOP_PCT + 2))
      near_stop=$((STOP_PCT - 1))
      if [ "$HOLD_MODE" = "hard_pause" ]; then
        set_hold_flag 0
        if [ "$cap" -ge "$STOP_PCT" ]; then
          [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
        elif [ "$cap" -le "$RESUME_PCT" ]; then
          [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
          restore_charge_speed "$CHARGE_SPEED"
        elif [ "$cur_cmd" != "0 1" ]; then
          restore_charge_speed "$CHARGE_SPEED"
        fi
      elif [ "$cap" -ge "$over_cap" ]; then
        # Safety ceiling in deep sleep (when min 120mA exceeds sleep load)
        set_hold_flag 1
        [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
      elif [ "$cap" -ge "$STOP_PCT" ] || [ "$hold_on" = "1" -a "$cap" -ge "$near_stop" ]; then
        if [ "$usb_on" = "1" ]; then
          run_power_path_hold
        else
          set_hold_flag 0
        fi
      elif [ "$cap" -le "$RESUME_PCT" ] || [ "$hold_on" = "1" -a "$cap" -lt "$near_stop" ]; then
        set_hold_flag 0
        [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
        restore_charge_speed "$CHARGE_SPEED"
      else
        # Between RESUME_PCT and STOP_PCT while not holding (e.g. after unplug/replug): charge normally
        set_hold_flag 0
        [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
        restore_charge_speed "$CHARGE_SPEED"
      fi
    fi
  fi

  # === EDGE DECK LIGHTWEIGHT AUTOMATION (Rules 1, 2, 5) ===
  AUTO_CONF="/data/adb/digma-tools/auto_rules.conf"
  AUTO_STATE="/data/adb/digma-tools/auto_state"
  WIFI_LL_FLAG="/data/adb/digma-tools/wifi_ll"
  AUTO_WIFI_SLEEP=1; AUTO_WIFI_SLEEP_SEC=120; AUTO_APP_PROFILES=1; AUTO_APP_READER_GRAY=0; AUTO_THERM_GUARD=1
  [ -f "$AUTO_CONF" ] && . "$AUTO_CONF"
  SCREEN_OFF_SINCE=0; WIFI_SLEEP_PAUSED=0; APP_ACTIVE="none"; THERM_STEP=0
  APP_SAVED_WIFILL=0; APP_SAVED_PERF="eco"; APP_SAVED_GRAY=0
  [ -f "$AUTO_STATE" ] && . "$AUTO_STATE"

  bl=$(cat /sys/class/leds/lcd-backlight/brightness 2>/dev/null || echo 1)
  [ -z "$bl" ] && bl=1
  now_s=$(date +%s 2>/dev/null || echo 0)

  # Rule 1: Screen-off Wi-Fi Low-Latency Guard
  if [ "$AUTO_WIFI_SLEEP" = "1" ]; then
    wflag=$(cat "$WIFI_LL_FLAG" 2>/dev/null || echo 0)
    if [ "$bl" -eq 0 ] 2>/dev/null; then
      [ "$SCREEN_OFF_SINCE" -eq 0 ] 2>/dev/null && SCREEN_OFF_SINCE="$now_s"
      off_dur=$((now_s - SCREEN_OFF_SINCE))
      if [ "$wflag" = "1" ] && [ "$WIFI_SLEEP_PAUSED" != "1" ] && [ "$off_dur" -ge "${AUTO_WIFI_SLEEP_SEC:-120}" ]; then
        cmd wifi force-low-latency-mode disabled >/dev/null 2>&1
        [ -w /proc/net/wlan/autoPerfCfg ] && echo "ForceEnable:0" > /proc/net/wlan/autoPerfCfg 2>/dev/null
        [ -w /proc/net/wlan/setCAM ] && echo 0 > /proc/net/wlan/setCAM 2>/dev/null
        WIFI_SLEEP_PAUSED=1
        log_event "WIFI_SLEEP" "Экран выключен -> сон Wi-Fi LL"
      fi
    else
      SCREEN_OFF_SINCE=0
      if [ "$WIFI_SLEEP_PAUSED" = "1" ]; then
        if [ "$wflag" = "1" ]; then
          cmd wifi force-low-latency-mode enabled >/dev/null 2>&1
          [ -w /proc/net/wlan/autoPerfCfg ] && echo "ForceEnable:1" > /proc/net/wlan/autoPerfCfg 2>/dev/null
          [ -w /proc/net/wlan/setCAM ] && echo 1 > /proc/net/wlan/setCAM 2>/dev/null
          log_event "WIFI_WAKE" "Экран включён -> возврат Wi-Fi LL"
        fi
        WIFI_SLEEP_PAUSED=0
      fi
    fi
  else
    SCREEN_OFF_SINCE=0
    WIFI_SLEEP_PAUSED=0
  fi

  # Rule 5: Thermal Step-Down (AP >= 52C or Battery >= 41.5C)
  ap_mc=$(cat /sys/class/thermal/thermal_zone11/temp 2>/dev/null || echo 0)
  if [ "$AUTO_THERM_GUARD" = "1" ]; then
    gpu_b=$(cat /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null || echo 0)
    c0_m=$(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null || echo 500000)
    if [ "$THERM_STEP" != "1" ] && { [ "${ap_mc:-0}" -ge 52000 ] || [ "$temp" -ge 415 ]; }; then
      if [ "$gpu_b" = "1" ] || [ "${c0_m:-0}" -ge 1000000 ]; then
        echo 774000 > /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null
        echo 850000 > /sys/devices/system/cpu/cpu6/cpufreq/scaling_min_freq 2>/dev/null
        echo 0 > /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null
        echo 1 > /sys/module/ged/parameters/ged_smart_boost 2>/dev/null
        echo 299000 > /sys/module/ged/parameters/gpu_cust_boost_freq 2>/dev/null
        THERM_STEP=1
        log_event "THERM_STEP" "Нагрев AP=$((ap_mc/1000))°C / BAT=$((temp/10))°C -> Стрим"
      fi
    elif [ "$THERM_STEP" = "1" ] && [ "${ap_mc:-0}" -le 46000 ] && [ "$temp" -le 390 ]; then
      THERM_STEP=0
    fi
  else
    THERM_STEP=0
  fi

  # Rule 2: App-Aware Profiles (ONLY while screen is ON; 0% overhead when asleep)
  if [ "$AUTO_APP_PROFILES" = "1" ] && [ "$bl" -gt 0 ] 2>/dev/null; then
    fg_pkg=$(dumpsys activity activities 2>/dev/null | sed -n 's/.*topResumedActivity=ActivityRecord{[^ ]* u0 \([^/]*\)\/.*/\1/p' | head -n 1)
    target_kind="none"
    case "$fg_pkg" in
      com.limelight.noir|com.limelight) target_kind="artemis" ;;
      com.tencent.ig) target_kind="game" ;;
      InfinityLoop1309.NewPipeEnhanced|app.morphe.android.youtube|com.google.android.youtube) target_kind="voice" ;;
      ru.kinopoisk|org.videolan.vlc) target_kind="cinema" ;;
      com.android.chrome) [ "$AUTO_APP_READER_GRAY" = "1" ] && target_kind="reader_gray" ;;
    esac

    if [ -n "$fg_pkg" ] && [ "$fg_pkg" != "com.digma.edgedeck" ] && [ "$target_kind" != "$APP_ACTIVE" ]; then
      # Restore previous app override first
      if [ "$APP_ACTIVE" != "none" ]; then
        case "$APP_ACTIVE" in
          artemis|game)
            [ "$APP_SAVED_WIFILL" = "0" ] && /data/adb/digma-tools/digma-ctrl wifi-ll off >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && /data/adb/digma-tools/digma-ctrl perf "${APP_SAVED_PERF:-eco}" >/dev/null 2>&1
            [ "$APP_ACTIVE" = "game" ] && am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.STOP_DSP >/dev/null 2>&1
            ;;
          voice|cinema)
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.STOP_DSP >/dev/null 2>&1
            ;;
          reader_gray)
            [ "$APP_SAVED_GRAY" = "0" ] && settings put secure accessibility_display_daltonizer_enabled 0
            ;;
        esac
      fi

      # Apply new target profile
      if [ "$target_kind" != "none" ]; then
        APP_SAVED_WIFILL=$(cat "$WIFI_LL_FLAG" 2>/dev/null || echo 0)
        cur_gb=$(cat /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null || echo 0)
        cur_c0=$(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null || echo 500000)
        if [ "$cur_gb" = "1" ]; then APP_SAVED_PERF="boost"
        elif [ "${cur_c0:-0}" -ge 700000 ] 2>/dev/null; then APP_SAVED_PERF="stream"
        else APP_SAVED_PERF="eco"
        fi
        APP_SAVED_GRAY=$(settings get secure accessibility_display_daltonizer_enabled 2>/dev/null)
        [ "$APP_SAVED_GRAY" = "null" ] || [ -z "$APP_SAVED_GRAY" ] && APP_SAVED_GRAY=0

        case "$target_kind" in
          artemis)
            /data/adb/digma-tools/digma-ctrl wifi-ll on >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && [ "$APP_SAVED_PERF" = "eco" ] && /data/adb/digma-tools/digma-ctrl perf stream >/dev/null 2>&1
            ;;
          game)
            /data/adb/digma-tools/digma-ctrl wifi-ll on >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && /data/adb/digma-tools/digma-ctrl perf boost >/dev/null 2>&1
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.SET_DSP --es profile game >/dev/null 2>&1
            ;;
          voice|cinema)
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.SET_DSP --es profile "$target_kind" >/dev/null 2>&1
            ;;
          reader_gray)
            settings put secure accessibility_display_daltonizer 0
            settings put secure accessibility_display_daltonizer_enabled 1
            ;;
        esac
        log_event "APP_${target_kind}" "Профиль для $fg_pkg"
      fi
      APP_ACTIVE="$target_kind"
    fi
  elif [ "$AUTO_APP_PROFILES" != "1" ] && [ "$APP_ACTIVE" != "none" ]; then
    APP_ACTIVE="none"
  fi

  printf "SCREEN_OFF_SINCE=%s\nWIFI_SLEEP_PAUSED=%s\nAPP_ACTIVE=%s\nTHERM_STEP=%s\nAPP_SAVED_WIFILL=%s\nAPP_SAVED_PERF=%s\nAPP_SAVED_GRAY=%s\n" \
    "$SCREEN_OFF_SINCE" "$WIFI_SLEEP_PAUSED" "$APP_ACTIVE" "$THERM_STEP" "$APP_SAVED_WIFILL" "$APP_SAVED_PERF" "$APP_SAVED_GRAY" > "$AUTO_STATE"

  sleep 10
done
