# Edge Deck — Development Roadmap 5.0

План развития **Edge Deck** от специализированного пульта для Digma Pro Edge (`TA2D1M01`) до модульной open-source платформы управления Android-устройствами с root-доступом (`EDGE UI`, `EDGE CORE`, `EDGE HAL`, `EDGE DAEMON`, `EDGE LINK`, `EDGE CLI`).

> **Правило приёмки:** задача отмечается выполненной только после реализации на реальной подсистеме (либо с явной пометкой экспериментального статуса), обработки ошибок, прохождения доступных автотестов, обновления документации и проверки аппаратных операций на физическом устройстве.

---

## Текущий статус фаз

| Фаза | Версия | Название | Статус | Зависимости |
| :--- | :--- | :--- | :--- | :--- |
| **Phase 0** | `4.0.0` | Repository Audit & Documentation Baseline | **DONE** | — |
| **Phase 1** | `4.1.0` | Safety & Reliability Update | **IN PROGRESS** | Phase 0 |
| **Phase 2** | `4.2.0` | Flight Recorder & Battery Lab | **PLANNED** | Phase 1 |
| **Phase 3** | `4.3.0` | Smart Cockpit (Profile & Automation Engine, Dock Mode) | **PLANNED** | Phase 1, 2 |
| **Phase 4** | `4.4.0` | Stream Lab, Performance Overlay & Benchmark Lab | **PLANNED** | Phase 1, 2, 3 |
| **Phase 5** | `5.0.0` | Modular Core & Hardware Adapters (`EDGE HAL` / `EDGE CORE`) | **PLANNED** | Phase 1–4 |
| **Phase 6** | `5.1.0` | `EDGE LINK` — Windows Companion & Local API | **PLANNED** | Phase 5 |
| **Phase 7** | `5.2.0` | UI/UX Cockpit Refinement & Adaptive Layouts | **PLANNED** | Phase 2–6 |
| **Phase 8** | `5.3.0` | Full Regression Testing & Public Release | **PLANNED** | Phase 1–7 |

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

## Phase 1 — Edge Deck 4.1: Safety Update (`IN PROGRESS`)

**Цель:** исключить тихие отказы, гарантировать приоритет аппаратной термозащиты, обеспечить безопасную деградацию и полную обратимость.

**Задачи:**
- [ ] Централизованный `SafetyManager` (Java + shell/HAL) с проверкой достоверности датчиков (температура, заряд, напряжение) и переводом в `SAFE_FALLBACK` при сбоях телеметрии.
- [ ] Read-after-write верификация критических записей (`current_cmd`, зарядные токи, CPU/GPU, `clabcct`, display settings).
- [ ] Снятие снимка оригинальных системных параметров (`stock_baseline.conf`) перед первым изменением и точный откат по снимку.
- [ ] Watchdog состояния демона (`daemon_heartbeat`, проверка stale PID) и детектор конфликтующих приложений/Magisk-модулей/DuraSpeed.
- [ ] Проверка совместимости устройства и прошивки (таблица capabilities вместо слепых записей).
- [ ] Защита `RootShell` (реальный таймаут в persistent-сессии), `WebView` (`AllowFileAccess=false`, origin guard), `MainActivity` Intent-фильтров, `EdgeBridge` и CLI (`ping` flag guard, JSON escaping).
- [ ] Оптимизация `TileService` на `json-fast` + индикация `SAFE_FALLBACK` / конфликтов в UI.
- [ ] Шаблон Magisk-модуля (`magisk-module/`) с безопасным `uninstall.sh` и скриптом упаковки.
- [ ] Автотесты Java бизнес-логики (Mock HAL, парсинг, валидация, fail-safe) + GitHub Actions CI.

**Критерии готовности Phase 1:**
- При недоступных/невалидных датчиках опасные операции (bypass, limit hold, boost) блокируются с возвратом контроллера в `0 0`.
- Все unit-тесты и shell syntax checks проходят локально и в CI; APK собирается в GitHub Actions.
- APK и скрипты проверены на физическом `TA2D1M01` без регрессий v4.0.0.

---

## Phase 2 — Edge Deck 4.2: Flight Recorder & Battery Lab (`PLANNED`)

**Зависимости:** Phase 1 (`SafetyManager` и достоверные метрики).

- Кольцевой компактный сборщик телеметрии в демоне/сервисе с адаптивным периодом опроса (экран вкл/выкл, активный заряд, простой).
- Хранилище (SQLite / компактный бинарный или NDJSON-журнал с ротацией и TTL) с окнами `15m`, `1h`, `6h`, `24h`, `7d`.
- Детектор аномалий (thermal throttling, перегрев, неожиданный разряд на кабеле, скачки ping/jitter, падения демона, ошибки применения профилей).
- Интерактивные графики (масштаб, min/avg/max, маркеры событий, сравнение двух сессий) и экспорт CSV/JSON.
- Вкладка/панель **Battery Lab** (история температуры, время в Power-Path, оценка циклов, `N/A` для недоступных регистров без выдумок).

---

## Phase 3 — Edge Deck 4.3: Smart Cockpit (`PLANNED`)

**Зависимости:** Phase 1, Phase 2.

- `Profile Engine`: CRUD профилей, клонирование M1–M6, JSON импорт/экспорт, приоритеты, разрешение конфликтов, preview diff перед применением, атомарное применение с автооткатом при ошибке, журнал переключений.
- `Automation Engine` (`TRIGGER → CONDITIONS → ACTIONS`): питание, foreground app, Wi-Fi SSID/состояние, температура, % батареи, расписание, Bluetooth, внешний дисплей.
- `Dock Mode`: автоматическая адаптация под стационарный монитор/ПК-дашборд.

---

## Phase 4 — Edge Deck 4.4: Stream Lab & Benchmark Lab (`PLANNED`)

**Зависимости:** Phase 1–3.

- Мониторинг задержки, jitter, потерь, RSSI, канала/ширины Wi-Fi для Artemis/Moonlight/Apollo/Sunshine; сравнение Stock Wi-Fi vs Low-Latency; прозрачный скоринг стабильности и история стриминговых сессий.
- Нативный `Performance Overlay` (`SYSTEM_ALERT_WINDOW`) с выбором метрик, позиции, прозрачности, размера и частоты.
- `Benchmark Lab` для A/B-сравнения Stock vs Edge Deck (температура, ватты, стабильность частот, FPS/frame time) с отказом от недоказанных «чистильщиков ОЗУ» по умолчанию.

---

## Phase 5 — Edge Deck 5.0: Modular Core & Hardware Adapters (`PLANNED`)

**Зависимости:** Phase 1–4.

- Чёткое разделение на слои `EDGE UI`, `EDGE CORE`, `EDGE HAL`, `EDGE DAEMON`, `EDGE LINK`, `EDGE CLI`.
- Контракт `HardwareAdapter` (идентификация, проверка прошивки, карта sysfs-путей, лимиты, read/write/verify/restore).
- Эталонный `DigmaProEdgeAdapter`, `MockDeviceAdapter` для тестов и каркас добавления других MTK/Snapdragon-планшетов без правки ядра.

---

## Phase 6 — EDGE LINK: Windows Companion (`PLANNED`)

**Зависимости:** Phase 5.

- Версионируемый локальный REST/WebSocket API на Android с TLS/pairing-токеном и строгим allowlist команд (без произвольного `su`).
- Лёгкий Windows-клиент (mDNS/UDP discovery, телеметрия, графики Flight Recorder, переключение профилей, запуск стриминга, экспорт диагностики).

---

## Phase 7 — UI/UX Cockpit Refinement (`PLANNED`)

**Зависимости:** Phase 2–6.

- Доводка визуальной системы Graphite / Aluminum (Braun / Teenage Engineering / авиационные приборы): адаптивность портрет/ландшафт, ноль декоративного мусора, единые компоненты новых лабораторий.

---

## Phase 8 — Testing & Release (`PLANNED`)

**Зависимости:** Phase 1–7.

- Полный прогон unit/integration/mock-HAL тестов и полевое тестирование на физическом устройстве.
- Финализация документации, релизных заметок и сборки `v5.0.0`.
