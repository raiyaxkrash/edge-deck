# Edge Deck — Safety & Security Model

Документ определяет инварианты безопасности аппаратного управления, границы доверия WebView/Bridge и поведение системы при сбоях.

---

## 1. Инварианты аппаратной безопасности

1. **Приоритет заводской термозащиты**:
   - Edge Deck **никогда** не отключает аппаратную термозащиту SoC или контроллера заряда.
   - Порог термопаузы зарядки `MAX_TEMP` жёстко ограничен допустимым коридором (`38.0 °C .. 45.0 °C`).
   - При достижении порога (`>= MAX_TEMP`) принудительно выставляется `0 1` (пауза заряда) независимо от пресета (`gaming`, `monitor`, `bypass_force`).
   - При перегреве AP (`>= 52.0 °C`) или батареи (`>= 41.5 °C`) демон/Safety Manager понижает SoC с `Boost` в `Stream/Eco`.
2. **Безопасная деградация при ошибках телеметрии (`SAFE_FALLBACK`)**:
   - Если `battery/capacity`, `battery/temp`, `thermal_zone11/temp` или `voltage_now` недоступны, нечитаемы или выходят за физически возможные пределы (`cap` вне `0..100`, `temp_d` вне `-100..900`, `vbat_uv` вне `2.5..4.7 В`):
     - Запрещаются потенциально опасные операции (`setChargeLimit`, `setChargeSpeed`, `setHoldMode`, `setPerfMode("boost")`, пресеты `monitor`/`gaming`).
     - Контроллер заряда немедленно возвращается в штатный режим (`0 0`, без принудительного hold/bypass) — управление берёт заводская прошивка.
   - В критическом цикле `charge-limit-loop.sh` запрещены тихие дефолты вида `cap=50, temp=250`: ошибка чтения датчика считается аварией чтения и включает паузу удержания / переход в `SAFE_FALLBACK`.
3. **Проверка результата команд (`Read-After-Write Verification`)**:
   - Каждая критическая запись в `sysfs`/`proc` (`current_cmd`, `constant_charge_current_max`, `scaling_min_freq`, `boost_gpu_enable`, `clabcct`) перечитывается после записи. Несовпадение фиксируется в логе событий и ответе `SafetyManager`.
4. **Сохранение оригинального состояния и откат (`stock_baseline.conf`)**:
   - Перед первым изменением `digma-ctrl` / boot-скрипты сохраняют **фактические** заводские значения (`clabcct`, частоты CPU/GPU, параметры экрана и `DuraSpeed`) в `/data/adb/digma-tools/stock_baseline.conf`.
   - `reset-stock` и `rollback-all` восстанавливают сохранённый снимок, а не жёстко зашитые константы.

---

## 2. Надёжность демонов и конфликты

- **Watchdog**: `charge-limit-loop.sh` на каждой итерации обновляет timestamp-файл `/data/adb/digma-tools/daemon_heartbeat`. Если PID не отвечает или heartbeat просрочен (> 45 с), `digma-ctrl` и `SafetyManager` помечают демона как `stale/dead`, перезапускают сервис при включённом лимите либо уводят `current_cmd` в `0 0`.
- **Обнаружение конфликтов**: проверяются известные конфликтующие Magisk-модули (`acc`, `fde`, `lkt`, сторонние thermal/battery модули), пакеты (`com.franco.kernel`, `com.smartpack.kernelmanager`, `com.paget96.lspeed`) и активный `DuraSpeed`. При обнаружении конфликтов UI выводит предупреждение.

---

## 3. Безопасность WebView, Intent и RootShell

- **WebView**: загружается только локальный `file:///android_asset/index.html`; `setAllowFileAccess(false)`, `setAllowContentAccess(false)`, `setGeolocationEnabled(false)`, перехватчик `shouldOverrideUrlLoading` блокирует переходы на любые внешние/сторонние URI.
- **Intent-фильтры**: `MainActivity` (`exported="true"`) принимает только строго валидированные значения `set_theme` (`dark|light`) и `set_tab` (`deck|power|load|audio|recorder|stream`); загрузка произвольных файлов через внешний Intent отключена.
- **EdgeBridge + RootShell + EDGE LINK**:
  - Все входные аргументы проверяются по строгим allowlist/диапазонам (как в `SafetyManager`, так и в `digma-ctrl`).
  - `RootShell.exec()` обеспечивает реальный таймаут ожидания в persistent `su`-сессии (зависший процесс принудительно уничтожается).
  - `pingHost` и `stream-probe` отклоняют значения с ведущим `-` (защита от flag injection) и невалидные хосты.
  - В локальном API `EdgeLinkService` (`EdgeLinkProtocol`) запрещён произвольный вызов `su`; все маршруты `/api/v1/*` защищены 256-битным pairing-токеном (`MessageDigest.isEqual`, rate-limit `429`), path traversal блокируется `400`, а запуск приложений ограничен `artemis|youtube`.
  - В `apply_charge_speed` проверка записи зарядных токов `mtk-master-charger` / `mtk-slave-charger` выполняется при наличии VBUS (`charger/online=1`), чтобы исключить ложные откаты на батарее.

---

## 4. Удаление и обратимость

- Magisk-модуль (`magisk-module/uninstall.sh`) и команда `digma-ctrl rollback-all` гарантируют полный возврат к `stock_baseline.conf`, остановку демонов и удаление `/data/adb/digma-tools` и `/data/adb/service.d/98-*`, `99-*`.
