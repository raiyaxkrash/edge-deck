# Changelog

Все заметные изменения в **Edge Deck** фиксируются в этом файле.

## [5.3.0] — 2026-11-30 (Full Regression & Public Release — Phase 8)
### Added & Verified
- Полный регрессионный прогон: 6 наборов JVM-тестов (`SafetyManagerTest` 37, `FlightRecorderTest` 16, `SmartCockpitTest` 23, `StreamBenchmarkTest` 12, `ModularCoreHalTest` 12, `EdgeLinkProtocolTest` 13 — итого 113/113), AST-валидация PowerShell-скриптов `windows-companion/` в `run-tests.ps1`, синтаксическая проверка `sh -n` и живые тесты на `Digma Pro Edge (TA2D1M01)`.
- Актуализирована вся документация репозитория: [README.md](README.md), [ROADMAP.md](ROADMAP.md), [ARCHITECTURE.md](ARCHITECTURE.md), [SAFETY.md](SAFETY.md), [HARDWARE.md](HARDWARE.md), [TESTING.md](TESTING.md).

## [5.2.0] — 2026-11-30 (UI/UX Cockpit Refinement — Phase 7)
### Changed
- Доработана адаптивность портретной ориентации (`1200×1920`) в [assets/index.html](assets/index.html): плавающая док-капсула на 6 вкладок получила `overflow-x: auto` и компактный режим при ширине <= 900px, увеличен нижний отступ прокрутки (`86px`), усилен контраст `placeholder`/`focus-visible` в обеих темах **Graphite** и **Aluminum**, расширено поле ввода хоста в Stream Lab.

## [5.1.0] — 2026-11-30 (EDGE LINK — Windows Companion & Local API — Phase 6)
### Added
- `EdgeLinkProtocol.java` и `EdgeLinkService.java`: локальный HTTP/1.1 API (`/api/v1/health`, `/status`, `/load`, `/recorder`, `/profiles`, `/profile`, `/dock`, `/stream-probe`, `/launch`, `/diagnostics`) на порту `8765` и UDP Discovery на порту `8766` (`EDGE_DISCOVER_V1`) с 256-битным pairing-токеном (`SecureRandom`, constant-time verify, rate-limit `429`), без произвольного `su`.
- Вкладка **«Стрим → EDGE LINK (ПК)»** в [assets/index.html](assets/index.html) и методы моста в [MainActivity.java](file:///C:/Projects/edge-deck/src/com/digma/edgedeck/MainActivity.java) (`getEdgeLinkState`, `setEdgeLinkEnabled`, `rotateEdgeLinkToken`).
- Windows-клиент `windows-companion/`: CLI `edge-link.ps1` (UDP discovery, телеметрия, профили, диагностика) и нативное окно `EdgeLinkCompanion.ps1` + `Start_Edge_Link_Companion.bat`.
- Автотесты `tests/EdgeLinkProtocolTest.java` (11 проверок) и интеграция в `run-tests.ps1` и CI.

## [5.0.0] — 2026-11-30 (Modular Core & Hardware Adapters — Phase 5)
### Added
- Пакет `EDGE HAL` (`src/com/digma/edgedeck/hal/`): контракт `HardwareAdapter`, `DigmaProEdgeAdapter`, безопасный fallback `GenericAndroidReadOnlyAdapter` для неизвестных устройств, `MockDeviceAdapter` с инъекцией сбоев датчиков/верификации, и расширяемый реестр `AdapterRegistry`.
- Пакет `EDGE CORE` (`src/com/digma/edgedeck/core/`): типизированная шина `EdgeEventBus` и фасад `EdgePlatform` (объединение `HardwareAdapter`, `SafetyManager` и `EdgeEventBus`).
- Интеграция `EdgePlatform` в `MainActivity.java` (`getHardwareAdapterInfo`, `getCoreEvents`, поля `adapter_id` / `adapter_compat` в статусе), вывод активного HAL-адаптера во вкладке **«Нагрузка»**, а также команды `digma-ctrl compat` (с `adapter_id`/`soc_platform`) и `list-adapters`.
- Набор unit-тестов `tests/ModularCoreHalTest.java` и включение всех `hal/*.java` / `core/*.java` в `run-tests.ps1` и CI.

## [4.4.0] — 2026-11-30 (Stream Lab, Overlay HUD & Benchmark Lab — Phase 4)
### Added
- `StreamLab.java`: расчёт диапазона/канала Wi-Fi, прозрачный скоринг стабильности стриминга (`0–100` или `N/A`), диагностика узких мест (`2.4 GHz`, слабый `RSSI`, высокий `jitter`, `packet loss`, выключенный `Wi-Fi LL`, `DuraSpeed`, нагрев Wi-Fi RF), сравнение **Stock Wi-Fi vs Low-Latency** по истории сессий, вывод реальных декодеров `MediaCodec` (`dumpsys media.metrics`) и `gfxinfo`.
- `PerfOverlayService.java`: нативный системный оверлей (`TYPE_APPLICATION_OVERLAY`, `SYSTEM_ALERT_WINDOW`) поверх игр/Artemis с перетаскиванием, выбором метрик (`CPU`, `GPU`, `TEMP`, `PWR`, `NET`, `FPS/FRM`, `PROF`), позиции, размера, прозрачности (`40–95%`) и частоты обновления (`1с/2с/5с`).
- `BenchmarkLab.java`: временные аппаратные замеры (`10–24 с`) и A/B-сравнение Stock vs Edge Deck (`Δ AP °C`, `Δ Ватт`, стабильность частот A75/GPU, `Ping/Jitter`, `P50/P95`) без недоказанных «чистильщиков ОЗУ».
- В HAL `scripts/digma-ctrl`: команды `stream-probe`, `overlay-tick`, `grant-overlay`.
- Новая вкладка **«Стрим»** в [assets/index.html](assets/index.html) с под-экранами **Stream Lab**, **Performance Overlay** и **Benchmark Lab (A/B)**.
- Набор unit-тестов `tests/StreamBenchmarkTest.java` и интеграция в `run-tests.ps1` и CI.

## [4.3.0] — 2026-11-30 (Smart Cockpit — Phase 3)
### Added
- `ProfileEngine.java` + `MiniJson.java`: CRUD профилей M1–M6 и пользовательских профилей, клонирование, JSON-импорт/экспорт, приоритеты и разрешение конфликтов (`user`/`auto`/`safety`), `previewDiff` перед применением, проверка `SafetyManager` перед запуском.
- Атомарное применение профиля и безопасный откат в `scripts/digma-ctrl` (`apply-profile`, `pre_apply.snap`, авто-откат `ROLLBACK` при ошибке верификации шага) + журнал переключений `profile_history.log` (`profile-history`).
- `AutomationEngine.java`: модель `TRIGGER → CONDITIONS → ACTIONS` для 8 триггеров (`POWER`, `APP_LAUNCH`, `WIFI_SSID`, `TEMP`, `BATTERY_PCT`, `TIME_OF_DAY`, `BLUETOOTH`, `EXTERNAL_DISPLAY`), разрешение конфликтов по приоритету, dry-run тестирование в UI и компиляция в `rules_eval.tsv` для нулевой JVM-нагрузки в демоне `charge-limit-loop.sh`.
- **Dock Mode**: ручной/авто по USB переход (`digma-ctrl dock`, `dock_role`: `monitor`/`streaming`/`dashboard`), принудительное поддержание Power-Path, Wi-Fi Low-Latency и блокировка сна.
- `EdgeNotifyReceiver.java`: внутренний `BroadcastReceiver` для локальных уведомлений автоматизации (`com.digma.edgedeck.AUTO_NOTIFY`).
- UI-конструктор правил во вкладке **«Авто и DSP»** и редактор профилей + история в **«Пульт»** (`assets/index.html`).
- Набор автотестов `tests/SmartCockpitTest.java` и интеграция в `run-tests.ps1` и CI.

## [4.2.0] — 2026-11-30 (Flight Recorder & Battery Lab — Phase 2)
### Added
- `FlightRecorder.java`: парсер кольцевого CSV-журнала, агрегатор `min/avg/max`, downsampling графиков, сегментация и сравнение сессий, детектор аномалий (`OVERHEAT`, `THERMAL_THROTTLE`, `USB_UNEXPECTED_DRAIN`, `PING_SPIKE`), расчёт аналитики Battery Lab и экспорт CSV/JSON.
- Адаптивный сборщик телеметрии в `scripts/charge-limit-loop.sh` (10 с при активном экране / 30 с зарядка в сне / 60 с автономный сон, 7-дневная ротация в `/data/adb/digma-tools/recorder/`).
- Поядерный опрос `cpu0..cpu7` (`cores_raw`) в `digma-ctrl json-load` и живой матрице ядер в UI.
- Команды `digma-ctrl recorder-dump`, `battery-health`, `recorder-prune`, `log-anomaly`.
- Вкладка **«Самописец»** в [assets/index.html](assets/index.html) с интерактивным SVG-графиком (`15м/1ч/6ч/24ч/7д`, zoom/pan, crosshair, маркеры аномалий), экраном **Battery Lab**, сравнением сессий и экспортом CSV/JSON.
- Набор автотестов `tests/FlightRecorderTest.java` (12 тестов) и включение в CI.

## [4.1.0-phase1] — 2026-11-30 (Safety Update — Phase 1)
### Added
- Документация проекта: `ROADMAP.md`, `ARCHITECTURE.md`, `HARDWARE.md`, `SAFETY.md`, `TESTING.md`, `CHANGELOG.md`.
- Централизованный `SafetyManager.java` (валидация достоверности датчиков, `SAFE_FALLBACK` при отказах телеметрии, проверка совместимости устройства, детектор конфликтов и протухшего watchdog, фильтрация опасных операций).
- Индикация состояния безопасности (`SAFE_FALLBACK`, конфликты, статус watchdog, проверка совместимости) в `EdgeBridge` и UI `assets/index.html`.
- В `scripts/digma-ctrl`: `write_and_verify` (read-after-write), сохранение реального снимка `stock_baseline.conf`, `compat`-диагностика, `conflicts`-детекция, JSON-экранирование строк, защита `ping` от `-flag` инъекций, защита от невалидных датчиков.
- Heartbeat-мониторинг в `scripts/charge-limit-loop.sh` и аварийный переход в `0 0` при сбое чтения датчиков температуры/заряда.
- Шаблон установочного Magisk-модуля `magisk-module/` (`module.prop`, `service.sh`, `customize.sh`, `uninstall.sh`) и `build-module.ps1`.
- Набор unit-тестов (`tests/SafetyManagerTest.java`, `run-tests.ps1`) и workflow `.github/workflows/ci.yml` для автотестов и сборки APK.

### Changed
- Синхронизирован `scripts/charge-limit-loop.sh` с проверенной логикой восстановления `voice`/`cinema` с физического устройства.
- `RootShell.exec()` в persistent-режиме получил реальный контроль `timeoutSeconds` с принудительным сбросом зависшей `su`-сессии.
- `MainActivity`: пул из 2 потоков вместо 1, `WebView` усилен (`AllowFileAccess=false`, `AllowContentAccess=false`, `shouldOverrideUrlLoading` lock на локальный asset), удалён небезопасный внешний extra `set_wallpaper`.
- `MonitorTileService`, `GamingTileService`, `ChargeLimitTileService` переведены на быстрый `json-fast`.

## [4.0.0] — 2026-11-29 (Flagship Cockpit)
- Полный редизайн UI (`Graphite` / `Aluminum`, 240° циферблат, плавающая капсула навигации, Power-Path SVG, 8-ядерная телеметрия CPU/GPU/zRAM, 10-полосный интерактивный EQ + MBC).
- Добавлен `window.applyTheme`, `set_tab`, `consumeLaunchTab()` в `MainActivity.java`.

## [3.0.0] — 2026-11-29
- Режим читалки (`reader`), умная автоматика (сон Wi-Fi LL, автопрофили приложений, термозащита), настройки экрана (Extra Dim, ЧБ, температура ночи, таймаут, автоповорот), системный `ping` и журнал событий питания.

## [2.1.0] — 2026-11-28
- Power-Path Hold (~0 мА на 70–90%), мониторинг нагрузки, 10-полосный `AudioDspService` и 4 плитки быстрых настроек.
