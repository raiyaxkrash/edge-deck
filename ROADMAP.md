# Edge Deck — Development Roadmap 5.0

План развития **Edge Deck** от специализированного пульта для Digma Pro Edge (`TA2D1M01`) до модульной open-source платформы управления Android-устройствами с root-доступом (`EDGE UI`, `EDGE CORE`, `EDGE HAL`, `EDGE DAEMON`, `EDGE LINK`, `EDGE CLI`).

> **Правило приёмки:** задача отмечается выполненной только после реализации на реальной подсистеме (либо с явной пометкой экспериментального статуса), обработки ошибок, прохождения доступных автотестов, обновления документации и проверки аппаратных операций на физическом устройстве.

---

## Текущий статус фаз

| Фаза | Версия | Название | Статус | Зависимости |
| :--- | :--- | :--- | :--- | :--- |
| **Phase 0** | `4.0.0` | Repository Audit & Documentation Baseline | **DONE** | — |
| **Phase 1** | `4.1.0` | Safety & Reliability Update | **DONE** | Phase 0 |
| **Phase 2** | `4.2.0` | Flight Recorder & Battery Lab | **DONE** | Phase 1 |
| **Phase 3** | `4.3.0` | Smart Cockpit (Profile & Automation Engine, Dock Mode) | **DONE** | Phase 1, 2 |
| **Phase 4** | `4.4.0` | Stream Lab, Performance Overlay & Benchmark Lab | **DONE** | Phase 1, 2, 3 |
| **Phase 5** | `5.0.0` | Modular Core & Hardware Adapters (`EDGE HAL` / `EDGE CORE`) | **DONE** | Phase 1–4 |
| **Phase 6** | `5.1.0` | `EDGE LINK` — Windows Companion & Local API | **DONE** | Phase 5 |
| **Phase 7** | `5.2.0` | UI/UX Cockpit Refinement & Adaptive Layouts | **DONE** | Phase 2–6 |
| **Phase 8** | `5.3.0` | Full Regression Testing & Public Release | **DONE** | Phase 1–7 |

---

## Phase 0 — Repository Audit (`DONE`)

**Выявлено в аудите `v4.0.0`:**
1. **Сборка и CI**: `build.ps1` жёстко привязан к `C:\Projects\edge-deck` и `C:\Projects\android-toolchain`; отсутствуют автотесты, `.github/workflows` и установочный Magisk-модуль.
2. **Дрейф скриптов**: `charge-limit-loop.sh` на физическом планшете (`md5 28e3e5...`) отличается от версии в Git (`md5 391006...`) веткой восстановления аудио/перфа для `voice`/`cinema`.
3. **Надёжность shell и root**:
   - `RootShell.exec()` в persistent-режиме игнорирует `timeoutSeconds` (`readLine()` может зависнуть навсегда при клине дочерней команды).
   - `MainActivity` использует `Executors.newSingleThreadExecutor()`, из-за чего одна долгая команда блокирует весь мост и UI.
   - `digma-ctrl` и `charge-limit-loop.sh` не проверяют успешность записи в sysfs/proc (нет read-after-write verification) и подставляют тихие дефолты (`cap=50`, `temp=250`) при сбое чтения датчиков.
   - `rollback-all` восстанавливает захардкоженную строку `clabcct` (`51000 ...`), не сохраняя реальный заводской профиль до первого изменения.
4. **Безопасность WebView и Bridge**:
   - В `MainActivity` включён `setAllowFileAccess(true)`, отсутствует ограничение навигации `shouldOverrideUrlLoading`, а `onNewIntent` принимает внешний extra `set_wallpaper`.
   - `digma-ctrl ping` не защищён от аргументов, начинающихся с `-`, а строковые поля JSON (`gms_ver`, `pd_type` и т.д.) подставляются без экранирования.
   - Плитки шторки (`MonitorTileService`, `GamingTileService`, `ChargeLimitTileService`) дёргают медленный `digma-ctrl json` вместо `json-fast`.

---

## Phase 1 — Edge Deck 4.1: Safety Update (`DONE`)

**Цель:** исключить тихие отказы, гарантировать приоритет аппаратной термозащиты, обеспечить безопасную деградацию и полную обратимость.

**Задачи:**
- [x] Централизованный `SafetyManager` (Java + shell/HAL) с проверкой достоверности датчиков (температура, заряд, напряжение) и переводом в `SAFE_FALLBACK` при сбоях телеметрии.
- [x] Read-after-write верификация критических записей (`current_cmd`, зарядные токи, CPU/GPU, `clabcct`, display settings).
- [x] Снятие снимка оригинальных системных параметров (`stock_baseline.conf`) перед первым изменением и точный откат по снимку.
- [x] Watchdog состояния демона (`daemon_heartbeat`, проверка stale PID) и детектор конфликтующих приложений/Magisk-модулей/DuraSpeed.
- [x] Проверка совместимости устройства и прошивки (таблица capabilities вместо слепых записей).
- [x] Защита `RootShell` (реальный таймаут в persistent-сессии), `WebView` (`AllowFileAccess=false`, origin guard), `MainActivity` Intent-фильтров, `EdgeBridge` и CLI (`ping` flag guard, JSON escaping).
- [x] Оптимизация `TileService` на `json-fast` + индикация `SAFE_FALLBACK` / конфликтов в UI.
- [x] Шаблон Magisk-модуля (`magisk-module/`) с безопасным `uninstall.sh` и скриптом упаковки.
- [x] Автотесты Java бизнес-логики (Mock HAL, парсинг, валидация, fail-safe) + GitHub Actions CI.

**Критерии готовности Phase 1:**
- При недоступных/невалидных датчиках опасные операции (bypass, limit hold, boost) блокируются с возвратом контроллера в `0 0`.
- Все unit-тесты и shell syntax checks проходят локально и в CI; APK собирается в GitHub Actions.
- APK и скрипты проверены на физическом `TA2D1M01` без регрессий v4.0.0.

---

## Phase 2 — Edge Deck 4.2: Flight Recorder & Battery Lab (`DONE`)

**Зависимости:** Phase 1 (`SafetyManager` и достоверные метрики).

- [x] Кольцевой компактный сборщик телеметрии в демоне (`recorder/rec_YYYYMMDD.csv`, 7 дней хранения, ротация и авто-очистка) с адаптивным периодом опроса (экран вкл: 10 с; экран выкл + USB: 30 с; экран выкл + батарея: 60 с).
- [x] Полный набор метрик: per-core CPU `cpu0..7`, частоты CPU/GPU, все доступные термодатчики, RAM/zRAM, заряд/ток/напряжение/мощность, Power-Path, Wi-Fi RSSI через `/proc/net/wireless`, активный ping/jitter/loss (`N/A` при отсутствии свежего замера), профиль и события.
- [x] Детектор аномалий (`OVERHEAT`, `THERMAL_THROTTLE`, `USB_UNEXPECTED_DRAIN`, `PING_SPIKE`, `DAEMON_ERR`).
- [x] Интерактивный график в UI (окна `15м`, `1ч`, `6ч`, `24ч`, `7д`, zoom/pan шкалы, crosshair-инспектор, min/avg/max, маркеры аномалий), сравнение сессий и экспорт CSV/JSON.
- [x] Вкладка **Battery Lab** (время Power-Path, мощность, условные циклы, термонагрузка и честный вывод `mt6358-gauge` с `N/A` при некорректном DT `charge_full_design`).

---

## Phase 3 — Edge Deck 4.3: Smart Cockpit (`DONE`)

**Зависимости:** Phase 1, Phase 2.

- [x] `Profile Engine`: CRUD профилей, клонирование M1–M6, JSON импорт/экспорт, приоритеты, разрешение конфликтов, preview diff перед применением, атомарное применение с автооткатом при ошибке, журнал переключений.
- [x] `Automation Engine` (`TRIGGER → CONDITIONS → ACTIONS`): питание, foreground app, Wi-Fi SSID/состояние, температура, % батареи, расписание, Bluetooth, внешний дисплей.
- [x] `Dock Mode`: автоматическая адаптация под стационарный монитор/ПК-дашборд.

---

## Phase 4 — Edge Deck 4.4: Stream Lab & Benchmark Lab (`DONE`)

**Зависимости:** Phase 1–3.

- [x] Мониторинг задержки, jitter, потерь, RSSI, канала/стандарта Wi-Fi для Artemis/Moonlight/Apollo/Sunshine; сравнение Stock Wi-Fi vs Low-Latency; прозрачный скоринг стабильности (0–100) и история стриминговых сессий, плюс реальная статистика декодеров `MediaCodec` (`dumpsys media.metrics`) и `gfxinfo`.
- [x] Нативный `Performance Overlay` (`PerfOverlayService`, `SYSTEM_ALERT_WINDOW`) с выбором метрик, позиции, прозрачности, размера и частоты.
- [x] `Benchmark Lab` для A/B-сравнения Stock vs Edge Deck (температура, ватты, стабильность частот, RTT/jitter, P50/P95) с отказом от недоказанных «чистильщиков ОЗУ» по умолчанию.

---

## Phase 5 — Edge Deck 5.0: Modular Core & Hardware Adapters (`DONE`)

**Зависимости:** Phase 1–4.

- [x] Чёткое разделение на слои `EDGE UI`, `EDGE CORE`, `EDGE HAL`, `EDGE DAEMON`, `EDGE LINK`, `EDGE CLI`.
- [x] Контракт `HardwareAdapter` (`src/com/digma/edgedeck/hal/HardwareAdapter.java`: идентификация, проверка прошивки, `SysfsPaths`, `HardwareLimits`, `CapabilitySet`, `readTelemetry`, `writeAndVerify`, `restoreStock`).
- [x] Эталонный `DigmaProEdgeAdapter`, `GenericAndroidReadOnlyAdapter` (безопасный fallback для неизвестных устройств), `MockDeviceAdapter` для тестов, `AdapterRegistry`, `EdgeEventBus` и `EdgePlatform` (`src/com/digma/edgedeck/core/`).

---

## Phase 6 — EDGE LINK: Windows Companion (`DONE`)

**Зависимости:** Phase 5.

- [x] Версионируемый локальный HTTP API (`/api/v1/*`, `EdgeLinkProtocol` + `EdgeLinkService` на порту `8765`) с постоянным 256-бит pairing-токеном (`X-Edge-Token`/`Bearer`), защитой от брутфорса и строгим allowlist команд (без произвольного `su`).
- [x] Лёгкий Windows-клиент (`windows-companion/edge-link.ps1` CLI и `EdgeLinkCompanion.ps1` WinForms-пульт в стиле Graphite с UDP discovery `:8766`, живой телеметрией, переключением M1–M6/Dock, запуском Artemis и экспортом диагностики).

---

## Phase 7 — UI/UX Cockpit Refinement (`DONE`)

**Зависимости:** Phase 2–6.

- [x] Доводка визуальной системы Graphite / Aluminum: адаптивность портрет/ландшафт (`1200×1920` и `1920×1200`), компактная док-капсула на узких экранах, увеличение отступа прокрутки (`86px`), focus/placeholder контраст и исправление обрезаний полей ввода.

---

## Phase 8 — Testing & Release (`DONE`)

**Зависимости:** Phase 1–7.

- [x] Полный прогон `113/113` JVM-тестов + PowerShell AST + shell `sh -n` + проверка на физическом устройстве (обе темы + портрет/ландшафт + живой EDGE LINK).
- [x] Финализация документации (`README.md`, `ARCHITECTURE.md`, `SAFETY.md`, `HARDWARE.md`, `TESTING.md`, `CHANGELOG.md`) и сборки `v5.3.0`.
