#!/system/bin/sh
TOOL_DIR="/data/adb/digma-tools"
CONF="$TOOL_DIR/charge_limit.conf"
PIDFILE="$TOOL_DIR/charge_limit.pid"
HB_FILE="$TOOL_DIR/daemon_heartbeat"
TELEM_OK_FILE="$TOOL_DIR/telemetry_ok"
REC_DIR="$TOOL_DIR/recorder"
ANOM_LOG="$REC_DIR/anomalies.log"
LAST_PING_FILE="$TOOL_DIR/last_ping.state"
PRESET_FILE="$TOOL_DIR/preset_state"
HOLD_FLAG="$TOOL_DIR/hold_active"
USB_DROPS_FILE="$TOOL_DIR/usb_drops"
USB_LAST_DROP_FILE="$TOOL_DIR/usb_last_drop"
EVENTS_LOG="$TOOL_DIR/power_events.log"
CMD_NODE="/proc/mtk_battery_cmd/current_cmd"
CAP_NODE="/sys/class/power_supply/battery/capacity"
TEMP_NODE="/sys/class/power_supply/battery/temp"
VBAT_NODE="/sys/class/power_supply/battery/voltage_now"
IBAT_NODE="/sys/class/power_supply/battery/current_now"
ONLINE_NODE="/sys/class/power_supply/charger/online"
MASTER_MAX="/sys/class/power_supply/mtk-master-charger/constant_charge_current_max"
SLAVE_MAX="/sys/class/power_supply/mtk-slave-charger/constant_charge_current_max"
ABCCT_NODE="/proc/driver/thermal/clabcct"

MIN_HOLD_UA=120000
MAX_HOLD_UA=1980000

echo $$ > "$PIDFILE"
mkdir -p "$REC_DIR"
THERM_PAUSED=0
SENSOR_FAIL_LOGGED=0
LOOP_TICK=0
DRAIN_STREAK=0
LAST_PRUNE_DAY=""
PREV_CPU_LINE=""
PREV_USB=$(cat "$ONLINE_NODE" 2>/dev/null)
[ -z "$PREV_USB" ] && PREV_USB=0
[ -f "$USB_DROPS_FILE" ] || echo "0" > "$USB_DROPS_FILE"

is_int() {
  case "$1" in
    ''|'-') return 1 ;;
    -[0-9]*)
      rest=${1#-}
      case "$rest" in ''|*[!0-9]*) return 1 ;; *) return 0 ;; esac
      ;;
    *[!0-9]*) return 1 ;;
    *) return 0 ;;
  esac
}

log_event() {
  ts=$(date '+%H:%M:%S' 2>/dev/null || echo "--:--:--")
  printf "%s|%s|%s\n" "$ts" "$1" "$2" >> "$EVENTS_LOG"
  tail -n 30 "$EVENTS_LOG" > "${EVENTS_LOG}.tmp" 2>/dev/null && mv "${EVENTS_LOG}.tmp" "$EVENTS_LOG" 2>/dev/null
}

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
  is_int "$ibat" || ibat=0

  if ! is_int "$cur_m" || [ "$cur_m" -gt "$MAX_HOLD_UA" ] || [ "$cur_m" -lt "$MIN_HOLD_UA" ] || [ "$cur_cmd" = "0 1" ]; then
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

# Capture stock baseline once before loop touches charger/thermal state
[ -x "$TOOL_DIR/digma-ctrl" ] && "$TOOL_DIR/digma-ctrl" capture-baseline >/dev/null 2>&1

while true; do
  date +%s > "$HB_FILE" 2>/dev/null

  ENABLED=1
  STOP_PCT=80
  RESUME_PCT=70
  MAX_TEMP=450
  BYPASS_FORCE=0
  CHARGE_SPEED=fast
  HOLD_MODE=power_path
  [ -f "$CONF" ] && . "$CONF"

  # Priority to factory thermal protection: clamp MAX_TEMP inside [38.0 .. 45.0 C]
  is_int "$MAX_TEMP" || MAX_TEMP=450
  [ "$MAX_TEMP" -gt 450 ] && MAX_TEMP=450
  [ "$MAX_TEMP" -lt 380 ] && MAX_TEMP=380

  # Keep MediaTek abcct thermal controller from cutting screen-on charge current to 0 mA
  if [ -w "$ABCCT_NODE" ] && grep -q "abcct_min_bat_chr_curr_limit 0$" "$ABCCT_NODE" 2>/dev/null; then
    echo "53000 1000 200000 5 2000 600 0 3000 0 1" > "$ABCCT_NODE" 2>/dev/null
  fi

  cur_cmd=$(cat "$CMD_NODE" 2>/dev/null)
  cap=$(cat "$CAP_NODE" 2>/dev/null | tr -d ' \r\n')
  temp=$(cat "$TEMP_NODE" 2>/dev/null | tr -d ' \r\n')
  vbat=$(cat "$VBAT_NODE" 2>/dev/null | tr -d ' \r\n')
  usb_on=$(cat "$ONLINE_NODE" 2>/dev/null | tr -d ' \r\n')
  hold_on=$(cat "$HOLD_FLAG" 2>/dev/null)
  is_int "$usb_on" || usb_on=0
  [ -z "$hold_on" ] && hold_on=0

  # Strict telemetry validation: NEVER fall back to guessed fake cap=50 / temp=250!
  sensors_ok=1
  if ! is_int "$cap" || [ "$cap" -lt 0 ] || [ "$cap" -gt 100 ]; then sensors_ok=0; fi
  if ! is_int "$temp" || [ "$temp" -lt -100 ] || [ "$temp" -gt 850 ]; then sensors_ok=0; fi
  if ! is_int "$vbat" || [ "$vbat" -lt 2500000 ] || [ "$vbat" -gt 4700000 ]; then sensors_ok=0; fi

  if [ "$sensors_ok" = "0" ]; then
    echo "0" > "$TELEM_OK_FILE"
    set_hold_flag 0
    [ "$cur_cmd" != "0 0" ] && [ -w "$CMD_NODE" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
    if [ "$SENSOR_FAIL_LOGGED" = "0" ]; then
      log_event "SENSOR_FAIL" "Ошибка датчиков -> безопасный штатный режим"
      SENSOR_FAIL_LOGGED=1
    fi
    sleep 10
    continue
  fi
  echo "1" > "$TELEM_OK_FILE"
  SENSOR_FAIL_LOGGED=0

  # Track USB-C cable / adapter micro-disconnects (1 -> 0 transitions) + Dock Auto-USB
  DOCK_CONF="$TOOL_DIR/dock.conf"
  DOCK_ENABLED=0; DOCK_ROLE="monitor"; DOCK_AUTO_USB=0
  [ -f "$DOCK_CONF" ] && . "$DOCK_CONF"
  if [ "$PREV_USB" = "1" ] && [ "$usb_on" = "0" ]; then
    drops=$(cat "$USB_DROPS_FILE" 2>/dev/null)
    is_int "$drops" || drops=0
    echo $((drops + 1)) > "$USB_DROPS_FILE"
    date '+%H:%M' > "$USB_LAST_DROP_FILE"
    log_event "USB_DROP" "Отключение кабеля USB-C (#$((drops + 1)))"
    [ "$DOCK_AUTO_USB" = "1" ] && [ "$DOCK_ENABLED" = "1" ] && "$TOOL_DIR/digma-ctrl" dock off >/dev/null 2>&1
  elif [ "$PREV_USB" = "0" ] && [ "$usb_on" = "1" ]; then
    log_event "USB_PLUG" "Подключён кабель USB-C (${cap}%)"
    [ "$DOCK_AUTO_USB" = "1" ] && "$TOOL_DIR/digma-ctrl" dock on "$DOCK_ROLE" 1 >/dev/null 2>&1
  fi
  PREV_USB="$usb_on"
  cool_temp=$((MAX_TEMP - 30))

  if [ "$BYPASS_FORCE" = "1" ]; then
    if [ "$temp" -ge "$MAX_TEMP" ]; then
      if [ "$THERM_PAUSED" != "1" ]; then
        log_event "THERM_PAUSE" "Перегрев в Bypass $((temp/10)).$((temp%10))°C -> пауза"
      fi
      THERM_PAUSED=1
      set_hold_flag 0
      [ "$cur_cmd" != "0 1" ] && echo "0 1" > "$CMD_NODE" 2>/dev/null
    elif [ "$cap" -le 20 ]; then
      THERM_PAUSED=0
      set_hold_flag 0
      [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
      restore_charge_speed "$CHARGE_SPEED"
    elif [ "$cap" -ge 30 ] || [ "$hold_on" = "1" -a "$cap" -ge 25 ] || [ "$cur_cmd" = "0 1" -a "$cap" -ge 25 ]; then
      THERM_PAUSED=0
      if [ "$HOLD_MODE" != "hard_pause" ] && [ "$usb_on" = "1" ]; then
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
        set_hold_flag 0
        [ "$cur_cmd" != "0 0" ] && echo "0 0" > "$CMD_NODE" 2>/dev/null
        restore_charge_speed "$CHARGE_SPEED"
      fi
    fi
  fi

  # === EDGE DECK LIGHTWEIGHT AUTOMATION (Rules 1, 2, 5) ===
  AUTO_CONF="$TOOL_DIR/auto_rules.conf"
  AUTO_STATE="$TOOL_DIR/auto_state"
  WIFI_LL_FLAG="$TOOL_DIR/wifi_ll"
  AUTO_WIFI_SLEEP=1; AUTO_WIFI_SLEEP_SEC=120; AUTO_APP_PROFILES=1; AUTO_APP_READER_GRAY=0; AUTO_THERM_GUARD=1
  [ -f "$AUTO_CONF" ] && . "$AUTO_CONF"
  SCREEN_OFF_SINCE=0; WIFI_SLEEP_PAUSED=0; APP_ACTIVE="none"; THERM_STEP=0
  APP_SAVED_WIFILL=0; APP_SAVED_PERF="eco"; APP_SAVED_GRAY=0
  [ -f "$AUTO_STATE" ] && . "$AUTO_STATE"

  bl=$(cat /sys/class/leds/lcd-backlight/brightness 2>/dev/null || echo 1)
  is_int "$bl" || bl=1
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
  is_int "$ap_mc" || ap_mc=0
  if [ "$AUTO_THERM_GUARD" = "1" ]; then
    gpu_b=$(cat /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null || echo 0)
    c0_m=$(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null || echo 500000)
    if [ "$THERM_STEP" != "1" ] && { [ "$ap_mc" -ge 52000 ] || [ "$temp" -ge 415 ]; }; then
      if [ "$gpu_b" = "1" ] || [ "${c0_m:-0}" -ge 1000000 ]; then
        echo 774000 > /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null
        echo 850000 > /sys/devices/system/cpu/cpu6/cpufreq/scaling_min_freq 2>/dev/null
        echo 0 > /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null
        echo 1 > /sys/module/ged/parameters/ged_smart_boost 2>/dev/null
        echo 299000 > /sys/module/ged/parameters/gpu_cust_boost_freq 2>/dev/null
        THERM_STEP=1
        log_event "THERM_STEP" "Нагрев AP=$((ap_mc/1000))°C / BAT=$((temp/10))°C -> Стрим"
      fi
    elif [ "$THERM_STEP" = "1" ] && [ "$ap_mc" -le 46000 ] && [ "$temp" -le 390 ]; then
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
      if [ "$APP_ACTIVE" != "none" ]; then
        case "$APP_ACTIVE" in
          artemis|game)
            [ "$APP_SAVED_WIFILL" = "0" ] && "$TOOL_DIR/digma-ctrl" wifi-ll off >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && "$TOOL_DIR/digma-ctrl" perf "${APP_SAVED_PERF:-eco}" >/dev/null 2>&1
            [ "$APP_ACTIVE" = "game" ] && am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.STOP_DSP >/dev/null 2>&1
            ;;
          voice)
            [ "$THERM_STEP" != "1" ] && "$TOOL_DIR/digma-ctrl" perf "${APP_SAVED_PERF:-eco}" >/dev/null 2>&1
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.STOP_DSP >/dev/null 2>&1
            ;;
          cinema)
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.STOP_DSP >/dev/null 2>&1
            ;;
          reader_gray)
            [ "$APP_SAVED_GRAY" = "0" ] && settings put secure accessibility_display_daltonizer_enabled 0
            ;;
        esac
      fi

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
            "$TOOL_DIR/digma-ctrl" wifi-ll on >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && [ "$APP_SAVED_PERF" = "eco" ] && "$TOOL_DIR/digma-ctrl" perf stream >/dev/null 2>&1
            ;;
          game)
            "$TOOL_DIR/digma-ctrl" wifi-ll on >/dev/null 2>&1
            [ "$THERM_STEP" != "1" ] && "$TOOL_DIR/digma-ctrl" perf boost >/dev/null 2>&1
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.SET_DSP --es profile game >/dev/null 2>&1
            ;;
          voice)
            [ "$THERM_STEP" != "1" ] && [ "$APP_SAVED_PERF" = "eco" ] && "$TOOL_DIR/digma-ctrl" perf stream >/dev/null 2>&1
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.SET_DSP --es profile voice >/dev/null 2>&1
            ;;
          cinema)
            am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a com.digma.edgedeck.SET_DSP --es profile cinema >/dev/null 2>&1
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

  # === SMART COCKPIT RULE EVALUATOR (TRIGGER -> CONDITIONS -> ACTIONS) ===
  RULES_TSV="$TOOL_DIR/rules_eval.tsv"
  PROFILES_TSV="$TOOL_DIR/profiles_eval.tsv"
  FIRED_FILE="$TOOL_DIR/rules_fired.state"
  if [ -s "$RULES_TSV" ]; then
    need_wifi=0; need_bt=0; need_disp=0; need_app=0
    grep -q "	WIFI_SSID	" "$RULES_TSV" 2>/dev/null && need_wifi=1
    grep -q "	BLUETOOTH	" "$RULES_TSV" 2>/dev/null && need_bt=1
    grep -q "	EXTERNAL_DISPLAY	" "$RULES_TSV" 2>/dev/null && need_disp=1
    grep -q "	APP_LAUNCH	" "$RULES_TSV" 2>/dev/null && need_app=1

    ev_fg="${fg_pkg:-}"
    [ -z "$ev_fg" ] && [ "$need_app" = "1" ] && [ "$bl" -gt 0 ] 2>/dev/null && \
      ev_fg=$(dumpsys activity activities 2>/dev/null | sed -n 's/.*topResumedActivity=ActivityRecord{[^ ]* u0 \([^/]*\)\/.*/\1/p' | head -n 1)
    ev_ssid=""; ev_wconn=0
    if [ "$need_wifi" = "1" ]; then
      ev_ssid=$(cmd wifi status 2>/dev/null | grep -m1 "WifiInfo: SSID:" | sed -n 's/.*SSID: "\([^"]*\)".*/\1/p')
      [ -n "$ev_ssid" ] && [ "$ev_ssid" != "<unknown ssid>" ] && ev_wconn=1
    fi
    ev_bt=0
    [ "$need_bt" = "1" ] && dumpsys bluetooth_manager 2>/dev/null | grep -qE "ConnectionState: CONNECTED|state=CONNECTED" && ev_bt=1
    ev_disp=0
    [ "$need_disp" = "1" ] && dumpsys display 2>/dev/null | grep -qE "type=EXTERNAL|type=WIFI" && ev_disp=1

    hh_m=$(date '+%H %M' 2>/dev/null || echo "12 0")
    ev_min=$(( ${hh_m% *} * 60 + ${hh_m#* } ))
    prev_fired=$(cat "$FIRED_FILE" 2>/dev/null)
    next_fired=""

    while IFS='	' read -r rid rprio rtype rparam cusb cbmin cbmax ctemp cscr ctime aprof aperf awll adsp alim apkg anotify; do
      [ -z "$rid" ] && continue
      # Trigger check
      trig_ok=0
      case "$rtype" in
        POWER) [ "$rparam" = "unplug" ] && [ "$usb_on" = "0" ] && trig_ok=1; [ "$rparam" != "unplug" ] && [ "$usb_on" = "1" ] && trig_ok=1 ;;
        APP_LAUNCH) [ -n "$rparam" ] && [ "$rparam" = "$ev_fg" ] && trig_ok=1 ;;
        WIFI_SSID)
          if [ "$rparam" = "disconnected" ]; then [ "$ev_wconn" = "0" ] && trig_ok=1
          elif [ "$rparam" = "connected" ] || [ -z "$rparam" ]; then [ "$ev_wconn" = "1" ] && trig_ok=1
          elif [ "$ev_wconn" = "1" ] && [ "$rparam" = "$ev_ssid" ]; then trig_ok=1; fi ;;
        BATTERY_PCT)
          val_cmp=$(echo "$rparam" | tr -cd '0-9')
          case "$rparam" in
            \<=*) [ -n "$val_cmp" ] && [ "$cap" -le "$val_cmp" ] && trig_ok=1 ;;
            \>=*) [ -n "$val_cmp" ] && [ "$cap" -ge "$val_cmp" ] && trig_ok=1 ;;
          esac ;;
        TEMP)
          val_cmp=$(echo "$rparam" | tr -cd '0-9')
          t_src="$temp"; case "$rparam" in ap*) t_src=$((ap_mc / 100)) ;; esac
          case "$rparam" in
            *\>=*) [ -n "$val_cmp" ] && [ "$t_src" -ge "$val_cmp" ] && trig_ok=1 ;;
            *\<=*) [ -n "$val_cmp" ] && [ "$t_src" -le "$val_cmp" ] && trig_ok=1 ;;
          esac ;;
        TIME_OF_DAY)
          ts_hm="${rparam%-*}"; te_hm="${rparam#*-}"
          ts_m=$(( ${ts_hm%:*} * 60 + ${ts_hm#*:} )) 2>/dev/null
          te_m=$(( ${te_hm%:*} * 60 + ${te_hm#*:} )) 2>/dev/null
          if is_int "$ts_m" && is_int "$te_m"; then
            if [ "$ts_m" -le "$te_m" ]; then [ "$ev_min" -ge "$ts_m" ] && [ "$ev_min" -le "$te_m" ] && trig_ok=1
            else { [ "$ev_min" -ge "$ts_m" ] || [ "$ev_min" -le "$te_m" ]; } && trig_ok=1; fi
          fi ;;
        BLUETOOTH) [ "$rparam" = "disconnected" ] && [ "$ev_bt" = "0" ] && trig_ok=1; [ "$rparam" != "disconnected" ] && [ "$ev_bt" = "1" ] && trig_ok=1 ;;
        EXTERNAL_DISPLAY) [ "$rparam" = "disconnected" ] && [ "$ev_disp" = "0" ] && trig_ok=1; [ "$rparam" != "disconnected" ] && [ "$ev_disp" = "1" ] && trig_ok=1 ;;
      esac
      [ "$trig_ok" != "1" ] && continue

      # Conditions check
      [ "$cusb" = "plugged" ] && [ "$usb_on" != "1" ] && continue
      [ "$cusb" = "unplugged" ] && [ "$usb_on" = "1" ] && continue
      is_int "$cbmin" && [ "$cap" -lt "$cbmin" ] && continue
      is_int "$cbmax" && [ "$cap" -gt "$cbmax" ] && continue
      is_int "$ctemp" && [ "$temp" -gt "$ctemp" ] && continue
      [ "$cscr" = "on" ] && [ "$bl" -eq 0 ] 2>/dev/null && continue
      [ "$cscr" = "off" ] && [ "$bl" -gt 0 ] 2>/dev/null && continue

      next_fired="${next_fired:+${next_fired},}${rid}"
      case ",$prev_fired," in
        *,"$rid",*) continue ;; # Already fired on current condition edge
      esac

      # Execute winning rule actions on entry transition
      if [ -n "$aprof" ]; then
        p_row=""
        [ -s "$PROFILES_TSV" ] && p_row=$(awk -F'\t' -v id="$aprof" '$1==id{print; exit}' "$PROFILES_TSV" 2>/dev/null)
        if [ -n "$p_row" ]; then
          IFS='	' read -r pid ppref pwll pstay ptout pautob pbright pnight pntemp pgray pdpi plim pspd phold pbyp paud <<EOF
$p_row
EOF
          "$TOOL_DIR/digma-ctrl" apply-profile "$pid" "auto" "$rprio" "$ppref" "$pwll" "$pstay" "$ptout" "$pautob" "$pbright" "$pnight" "$pntemp" "$pgray" "$pdpi" "$plim" "$pspd" "$phold" "$pbyp" >/dev/null 2>&1
          [ -n "$paud" ] && am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a "$([ "$paud" = "off" ] && echo com.digma.edgedeck.STOP_DSP || echo com.digma.edgedeck.SET_DSP)" --es profile "$paud" >/dev/null 2>&1
        else
          "$TOOL_DIR/digma-ctrl" preset "$aprof" >/dev/null 2>&1
        fi
      fi
      [ -n "$aperf" ] && [ "$THERM_STEP" != "1" ] && "$TOOL_DIR/digma-ctrl" perf "$aperf" >/dev/null 2>&1
      [ -n "$awll" ] && "$TOOL_DIR/digma-ctrl" wifi-ll "$awll" >/dev/null 2>&1
      [ -n "$adsp" ] && am start-foreground-service -n com.digma.edgedeck/.AudioDspService -a "$([ "$adsp" = "off" ] && echo com.digma.edgedeck.STOP_DSP || echo com.digma.edgedeck.SET_DSP)" --es profile "$adsp" >/dev/null 2>&1
      if is_int "$alim" && [ "$alim" -ge 70 ] && [ "$alim" -le 100 ]; then
        [ "$alim" -eq 100 ] && "$TOOL_DIR/digma-ctrl" charge off >/dev/null 2>&1 || "$TOOL_DIR/digma-ctrl" charge on "$alim" $((alim - 10)) >/dev/null 2>&1
      fi
      [ -n "$apkg" ] && monkey -p "$apkg" -c android.intent.category.LAUNCHER 1 >/dev/null 2>&1
      if [ -n "$anotify" ]; then
        am broadcast -n com.digma.edgedeck/.EdgeNotifyReceiver -a com.digma.edgedeck.AUTO_NOTIFY --es title "Edge Deck · $rid" --es msg "$anotify" >/dev/null 2>&1
      fi
      log_event "AUTO_RULE" "Правило $rid ($rtype)"
      break # Highest priority winner wins this cycle
    done < "$RULES_TSV"
    echo "$next_fired" > "$FIRED_FILE"
  fi

  # === FLIGHT RECORDER (Adaptive Telemetry Ring Logger) ===
  LOOP_TICK=$((LOOP_TICK + 1))
  rec_cadence=1
  if [ "$bl" -eq 0 ] 2>/dev/null; then
    [ "$usb_on" = "1" ] && rec_cadence=3 || rec_cadence=6
  fi
  if [ "$LOOP_TICK" -eq 1 ] || [ $((LOOP_TICK % rec_cadence)) -eq 0 ]; then
    cur_stat=$(grep "^cpu" /proc/stat 2>/dev/null | head -n 9 | awk '{ a=$2+$3+$4+$7+$8; t=a+$5+$6; printf "%d:%d ", a, t }')
    if [ -n "$PREV_CPU_LINE" ]; then
      cpu_calc=$(awk -v p="$PREV_CPU_LINE" -v c="$cur_stat" 'BEGIN {
        np=split(p, pa, " "); nc=split(c, ca, " ");
        tot=0; a55_a=0; a55_t=0; a75_a=0; a75_t=0; cstr="";
        for(i=1;i<=9 && i<=np && i<=nc;i++) {
          split(pa[i], pp, ":"); split(ca[i], cc, ":");
          da=cc[1]-pp[1]; dt=cc[2]-pp[2];
          pct=(dt>0)?int((da*100)/dt+0.5):0;
          if(pct<0)pct=0; if(pct>100)pct=100;
          if(i==1) tot=pct;
          else {
            idx=i-2;
            cstr=cstr (idx>0?"/":"") pct;
            if(idx<6){a55_a+=da; a55_t+=dt;} else {a75_a+=da; a75_t+=dt;}
          }
        }
        p55=(a55_t>0)?int((a55_a*100)/a55_t+0.5):0;
        p75=(a75_t>0)?int((a75_a*100)/a75_t+0.5):0;
        printf "%d %d %d %s", tot, p55, p75, (cstr!=""?cstr:"0/0/0/0/0/0/0/0");
      }')
    else
      cpu_calc="0 0 0 0/0/0/0/0/0/0/0"
    fi
    PREV_CPU_LINE="$cur_stat"
    set -- $cpu_calc
    r_cpu=${1:-0}; r_a55=${2:-0}; r_a75=${3:-0}; r_cores=${4:-0/0/0/0/0/0/0/0}

    r_c0mhz=$(( $(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_cur_freq 2>/dev/null || echo 0) / 1000 ))
    r_c6mhz=$(( $(cat /sys/devices/system/cpu/cpu6/cpufreq/scaling_cur_freq 2>/dev/null || echo 0) / 1000 ))
    r_gpubusy=$(awk '{print $1+0}' /sys/kernel/ged/hal/gpu_utilization 2>/dev/null); is_int "$r_gpubusy" || r_gpubusy=0
    r_gpumhz=$(( $(awk '{print $2+0}' /sys/kernel/ged/hal/current_freqency 2>/dev/null || echo 0) / 1000 ))
    r_tcpu=$(( $(cat /sys/class/thermal/thermal_zone5/temp 2>/dev/null || echo 0) / 100 ))
    r_tpmic=$(( $(cat /sys/class/thermal/thermal_zone6/temp 2>/dev/null || echo 0) / 100 ))
    r_tbat=$temp
    r_tap=$((ap_mc / 100))
    r_twifi=$(( $(cat /sys/class/thermal/thermal_zone29/temp 2>/dev/null || echo 0) / 100 ))

    r_mem=$(awk '/MemTotal:/{mt=$2}/MemAvailable:/{ma=$2}END{u=int((mt-ma)/1024); t=int(mt/1024); printf "%d %d", (u>0?u:0), (t>0?t:0)}' /proc/meminfo 2>/dev/null)
    r_ramused=$(echo "$r_mem" | awk '{print $1+0}')
    r_ramtot=$(echo "$r_mem" | awk '{print $2+0}')
    r_zstat=$(cat /sys/block/zram0/mm_stat 2>/dev/null)
    r_zorig=$(echo "$r_zstat" | awk '{printf "%d", $1/1048576}')
    r_zcomp=$(echo "$r_zstat" | awk '{printf "%d", $2/1048576}')

    r_ibat=$(cat "$IBAT_NODE" 2>/dev/null | tr -d ' \r\n'); is_int "$r_ibat" || r_ibat=0
    r_vbus=$(cat /sys/class/power_supply/mtk-master-charger/voltage_now 2>/dev/null | tr -d ' \r\n'); is_int "$r_vbus" || r_vbus=0
    r_hold=$(cat "$HOLD_FLAG" 2>/dev/null); is_int "$r_hold" || r_hold=0
    r_paused=0; [ "$cur_cmd" = "0 1" ] && r_paused=1
    r_rssi=$(awk '/wlan0:/{lvl=int($4); if(lvl>0) print lvl-256; else print -999; exit}' /proc/net/wireless 2>/dev/null)
    is_int "$r_rssi" || r_rssi=-999

    r_ping="na"; r_jit="na"; r_loss="na"
    if [ -f "$LAST_PING_FILE" ]; then
      set -- $(cat "$LAST_PING_FILE" 2>/dev/null)
      pts=${1:-0}
      if is_int "$pts" && [ $((now_s - pts)) -le 300 ]; then
        r_ping=${2:-na}; r_jit=${3:-na}; r_loss=${4:-na}
      fi
    fi

    r_preset=$(cat "$PRESET_FILE" 2>/dev/null | tr -cd 'a-zA-Z0-9_-')
    [ -z "$r_preset" ] && r_preset="custom"
    r_gb=$(cat /sys/module/ged/parameters/boost_gpu_enable 2>/dev/null || echo 0)
    r_c0m=$(cat /sys/devices/system/cpu/cpu0/cpufreq/scaling_min_freq 2>/dev/null || echo 500000)
    if [ "$r_gb" = "1" ]; then r_perf="boost"
    elif [ "${r_c0m:-0}" -ge 700000 ] 2>/dev/null; then r_perf="stream"
    else r_perf="eco"
    fi
    r_flags=""
    [ "$THERM_STEP" = "1" ] && r_flags="THERM_STEP"

    rec_day=$(date +%Y%m%d 2>/dev/null || echo "00000000")
    rec_file="$REC_DIR/rec_${rec_day}.csv"
    printf "%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s,%s\n" \
      "$now_s" "$r_cpu" "$r_a55" "$r_a75" "$r_cores" "$r_c0mhz" "$r_c6mhz" "$r_gpubusy" "$r_gpumhz" \
      "$r_tcpu" "$r_tpmic" "$r_tbat" "$r_tap" "$r_twifi" "$r_ramused" "$r_ramtot" "${r_zorig:-0}" "${r_zcomp:-0}" \
      "$cap" "$r_ibat" "$vbat" "$r_vbus" "$usb_on" "$r_hold" "$r_paused" "$r_rssi" "$r_ping" "$r_jit" "$r_loss" \
      "$r_preset" "$r_perf" "$r_flags" >> "$rec_file" 2>/dev/null

    # Anomaly detection in daemon (USB unexpected drain, daily 7-day retention prune)
    if [ "$usb_on" = "1" ] && [ "$r_paused" = "0" ] && [ "$r_ibat" -lt -200000 ]; then
      DRAIN_STREAK=$((DRAIN_STREAK + 1))
      if [ "$DRAIN_STREAK" -eq 2 ]; then
        printf "%s|USB_UNEXPECTED_DRAIN|WARN|Разряд %.2f А при подключённом USB-C\n" "$now_s" "$(awk "BEGIN{printf \"%.2f\", $r_ibat/1000000}")" >> "$ANOM_LOG" 2>/dev/null
      fi
    else
      DRAIN_STREAK=0
    fi

    if [ "$rec_day" != "$LAST_PRUNE_DAY" ]; then
      LAST_PRUNE_DAY="$rec_day"
      find "$REC_DIR" -name 'rec_*.csv' -mtime +7 -delete 2>/dev/null
      [ -f "$ANOM_LOG" ] && tail -n 500 "$ANOM_LOG" > "${ANOM_LOG}.tmp" 2>/dev/null && mv "${ANOM_LOG}.tmp" "$ANOM_LOG" 2>/dev/null
    fi
  fi

  sleep 10
done
