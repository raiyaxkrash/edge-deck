# Edge Deck — Architecture

Документ описывает фактическую архитектуру репозитория (начиная с `v4.0.0`) и целевую модульную декомпозицию к `v5.0.0`.

---

## 1. Фактическая архитектура (`v5.0.0` — Modular Core & Hardware Adapters)

Проект состоит из чётко разделённых слоёв с минимальными системными зависимостями (без Gradle/AndroidX, компиляция через `aapt2` + `javac --release 11` + `d8`):

```text
+---------------------------------------------------------------+
| EDGE UI        assets/index.html (WebView, Graphite/Aluminum) |
|                PerfOverlayService (Native WindowManager HUD)  |
+---------------------------------------------------------------+
          | window.EdgeBridge (@JavascriptInterface)
          v
+---------------------------------------------------------------+
| EDGE CORE      EdgePlatform, EdgeEventBus, SafetyManager,     |
|                FlightRecorder, ProfileEngine, AutomationEngine|
|                StreamLab, BenchmarkLab, AudioDspService       |
+---------------------------------------------------------------+
          | HardwareAdapter Contract + RootShell (su)
          v
+---------------------------------------------------------------+
| EDGE HAL       AdapterRegistry, DigmaProEdgeAdapter,          |
|                GenericAndroidReadOnlyAdapter,MockDeviceAdapter|
| EDGE LINK      EdgeLinkProtocol (:8765 HTTP / :8766 UDP) <->  |
|                windows-companion/ (CLI + WinForms Companion)  |
| EDGE CLI/DAEMON scripts/digma-ctrl, scripts/charge-limit-loop |
+---------------------------------------------------------------+
```

### Ключевые потоки данных
1. **Опрос состояния (`5s` на активной вкладке, `2.5s` на Load)**: `WebView` → `EdgeBridge.getStatus()` → `RootShell.exec("digma-ctrl json-fast")` → обогащение системными `Settings.*` на стороне Java → `SafetyManager.evaluateTelemetry()` → `window.__onStatus(json)`.
2. **Управление параметрами**: кнопка в UI → `EdgeBridge.*` → проверка `SafetyManager` (валидность датчиков, пределы, совместимость) → `digma-ctrl` (запись с проверкой read-after-write) → немедленный опрос состояния и обновление плиток `TileService`.
3. **Фоновый демон**: `98-digma-charge-limit.sh` запускает `charge-limit-loop.sh` через Magisk `service.d`. Цикл раз в 10 секунд проверяет батарею, температуру, ток (Power-Path Hold), обрывы USB-C, сон Wi-Fi LL, автопрофили приложений и термозащиту, обновляя `daemon_heartbeat`.

---

## 2. Целевая архитектура (`v5.0` Edge Platform)

Планируемое разделение слоёв в ходе Phase 1–6:

| Слой | Ответственность | Текущая база |
| :--- | :--- | :--- |
| **EDGE UI** | Визуальный кокпит (Graphite/Aluminum), графики, редакторы профилей/автоправил | `assets/index.html` |
| **EDGE CORE** | Profile Manager, Automation Engine, Telemetry Engine, Safety/Power/Thermal/Performance/Network/Audio Managers, Event Bus, Device Registry, Config Manager | `SafetyManager.java` (Phase 1) + расширение пакетов в Phase 2–5 |
| **EDGE HAL** | Интерфейс `HardwareAdapter`, `DigmaProEdgeAdapter`, `MockDeviceAdapter` | `scripts/digma-ctrl` → адаптеры |
| **EDGE DAEMON** | Фоновый сборщик телеметрии, термозащита, триггеры автоматизации | `charge-limit-loop.sh` |
| **EDGE LINK** | Локальный аутентифицированный API и Windows Companion | Phase 6 |
| **EDGE CLI** | Инструмент командной строки на устройстве и ПК-утилита `digma.ps1` | `scripts/digma-ctrl`, `scripts/digma.ps1` |

---

## 3. Принципы проектирования
- **Zero-bloat build**: приложение должно оставаться компактным (< 150 KB без тяжёлых фреймворков), чтобы не нагружать 6 ГБ ОЗУ и zRAM.
- **No silent failure**: каждая системная запись должна проверять результат или возвращать ошибку в `SafetyManager` / UI.
- **UI never lies**: при недоступности датчика отображается `N/A` и статус `SAFE_FALLBACK`, а не выдуманные значения.
