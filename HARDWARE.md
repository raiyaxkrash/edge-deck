# Hardware Specification & Compatibility — Edge HAL

Документ фиксирует **только проверенные на физическом устройстве** аппаратные узлы, системные пути и известные ограничения. Непроверенные пути и устройства в список совместимости не добавляются.

---

## 1. Эталонное устройство: Digma Pro Edge (`TA2D1M01`)

| Параметр | Проверенное значение | Источник проверки |
| :--- | :--- | :--- |
| **SoC / CPU** | MediaTek Helio G85 (6× Cortex-A55 `cpu0..5`, 2× Cortex-A75 `cpu6..7`) | `/proc/stat`, `cpufreq` |
| **GPU** | ARM Mali-G52 (MediaTek GED HAL) | `/sys/kernel/ged/hal/*`, `/sys/module/ged/*` |
| **Дисплей** | 10.5" IPS, физически `1200×1920`, сток `280 dpi` (`60 Hz`, `VSYNC 16.67 ms`) | `wm size`, `wm density`, `dumpsys SurfaceFlinger` |
| **Тачскрин** | FocalTech `fts_ts` (`IC ID 0x82c5`, драйвер `V4.2`, FW `0xa6`, I2C `0-0038`, 10 касаний, без `ABS_MT_PRESSURE` / USI / Tilt) | `getevent -il`, `dumpsys input`, `fts_driver_info` |
| **Контроллер заряда** | MediaTek master/slave charger (`upm6910` + `upm6915`, `mtk-master-charger`, `mtk-slave-charger`, переключатель `/proc/mtk_battery_cmd/current_cmd`) | `/sys/class/power_supply/*`, `digma-ctrl` |
| **Память / Хранилище** | 6 ГБ RAM, 2.5 ГБ LZ4 zRAM (`/dev/block/zram0`), eMMC (`mmcblk0`, scheduler `kyber`/`bfq`) | `/proc/meminfo`, `/proc/swaps`, `99-digma-optimize.sh` |
| **ОС / Root** | Android 14 (`SDK 34`), прошивка `DIGMA_PRO_Edge_TA2D1M01_10.07.2026`, Magisk (`su`) | `README.md`, `dumpsys`, ADB |

---

## 2. Используемые системные интерфейсы (`EDGE HAL`)

### Питание и термоконтроль
- `/sys/class/power_supply/battery/capacity` — уровень заряда `%` (`0..100`)
- `/sys/class/power_supply/battery/voltage_now` — напряжение ячейки (мкВ)
- `/sys/class/power_supply/battery/current_now` — ток батареи (мкА; `+` заряд, `-` разряд на данном ядре)
- `/sys/class/power_supply/battery/temp` — температура батареи (`десятые доли °C`, например `290` = `29.0 °C`)
- `/sys/class/power_supply/charger/online` — наличие питания на USB (`0` / `1`)
- `/sys/class/power_supply/mtk-master-charger/voltage_now` — напряжение шины `VBUS` (мВ)
- `/sys/class/power_supply/mtk-master-charger/constant_charge_current_max` — предел тока заряда master-контроллера (мкА)
- `/sys/class/power_supply/mtk-master-charger/input_current_limit` — входной лимит тока по USB (мкА)
- `/sys/class/power_supply/mtk-slave-charger/constant_charge_current_max` — предел slave-контроллера (мкА)
- `/sys/devices/platform/charger/pd_type` — тип адаптера (`PD` / `USB`)
- `/proc/mtk_battery_cmd/current_cmd` — аппаратная пауза заряда (`0 0` = заряд разрешён, `0 1` = пауза)
- `/proc/driver/thermal/clabcct` — таблица термоограничения тока зарядки MediaTek (`abcct`)

### Термодатчики
- `/sys/class/thermal/thermal_zone5/temp` — CPU (милли-°C)
- `/sys/class/thermal/thermal_zone6/temp` — PMIC (милли-°C)
- `/sys/class/thermal/thermal_zone10/temp` — батарея (милли-°C)
- `/sys/class/thermal/thermal_zone11/temp` — плата / AP (милли-°C)
- `/sys/class/thermal/thermal_zone29/temp` — Wi-Fi RF (милли-°C)

### CPU / GPU / Память / Сеть
- `/sys/devices/system/cpu/cpu0/cpufreq/scaling_{min,cur}_freq` — кластер Cortex-A55
- `/sys/devices/system/cpu/cpu6/cpufreq/scaling_{min,cur}_freq` — кластер Cortex-A75
- `/sys/module/ged/parameters/{boost_gpu_enable,ged_smart_boost,gpu_cust_boost_freq}` — разгон и smart-boost GPU Mali-G52
- `/sys/kernel/ged/hal/{gpu_utilization,current_freqency,loading_window_size}` — телеметрия загрузки и частоты GPU
- `/proc/net/wlan/autoPerfCfg`, `/proc/net/wlan/setCAM`, `cmd wifi force-low-latency-mode` — режим низкой задержки Wi-Fi

---

## 3. Подтверждённые факты vs инференции

> **Важно (правило честности документации):**
> - **Подтверждено**: запись `0 1` в `/proc/mtk_battery_cmd/current_cmd` останавливает заряд (`charger current = 0`, система питается от батареи, `Ibat < 0`).
> - **Подтверждено**: в режиме `Power-Path Hold` цикл оставляет `current_cmd = 0 0` и динамически подстраивает `constant_charge_current_max` в диапазоне `120..1980 мА` (шаг `60 мА`), удерживая измеренный `battery/current_now` внутри мёртвой зоны `[-40 .. +60 мА]`.
> - **Не следует путать с настоящим физическим `Bypass`**: это управляемое выравнивание шины `VSYS` через лимитер тока зарядного IC (`upm6910`), а не аппаратный переключатель обхода контроллера батареи. При слишком малом потреблении (глубокий сон, ниже порога `120 мА`) батарея может дозаряжаться, поэтому на `STOP_PCT + 2%` срабатывает защитная пауза `0 1`.
