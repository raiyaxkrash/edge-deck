# Edge Deck — Testing Strategy & Verification

Тестирование разделено на **программные автотесты** (выполняются в JVM/CI без физического устройства с Mock HAL) и **верификацию на физическом устройстве** (`Digma Pro Edge TA2D1M01`). Результаты этих двух уровней никогда не смешиваются.

---

## 1. Программные автотесты (Host JVM & Shell Checks)

Расположение: `tests/`

- **Java Unit Tests (`SafetyManagerTest.java`, `FlightRecorderTest.java`, `SmartCockpitTest.java`, `StreamBenchmarkTest.java`, `ModularCoreHalTest.java`)**:
  - `SafetyManagerTest`: оценка достоверности телеметрии, термозащитные инварианты, валидация параметров и `ping`, детектор конфликтов, `MockHal` отказов sysfs.
  - `FlightRecorderTest`: разбор CSV-самописца, `min/avg/max`, downsampling, сегментация и сравнение сессий, детектор аномалий, расчёт Battery Lab (включая защиту от битого DT `charge_full_design`), экспорт CSV/JSON.
  - `SmartCockpitTest`: парсер `MiniJson`, CRUD/клонирование/приоритеты/конфликты/`previewDiff`/`checkSafety` в `ProfileEngine`, оценка 8 триггеров/условий/ночных окон и TSV-компиляция в `AutomationEngine`.
  - `StreamBenchmarkTest`: маппинг частот/каналов Wi-Fi, формула стабильности стриминга 0–100 и диагностика проблем, сравнение `Stock Wi-Fi vs Low-Latency`, агрегация и A/B-дельты в `BenchmarkLab`.
  - `ModularCoreHalTest`: авто-резолв `AdapterRegistry` (`DigmaProEdgeAdapter` vs `GenericAndroidReadOnlyAdapter` + динамическая регистрация кастомных адаптеров), программируемые сбои в `MockDeviceAdapter`, `EdgeEventBus`, термозащитная и fail-safe блокировка в `EdgePlatform`.
  - `EdgeLinkProtocolTest`: генерация 256-бит pairing-токена, проверка auth (`401`/`X-Edge-Token`/`Bearer`), строгий allowlist (`/api/v1/*`, запрет `/su` и произвольных пакетов `403`, path traversal `400`).
- **Shell Script Syntax & Sanity Checks**:
  - Проверка синтаксиса `sh -n` для всех скриптов в `scripts/` и `magisk-module/`.
  - Проверка корректности JSON-экранирования.

### Запуск тестов локально (Windows, JDK 17)
```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\run-tests.ps1
```

---

## 2. Физическое тестирование на устройстве (`TA2D1M01`)

Выполняется после сборки APK и доставки обновлённых скриптов по ADB:
1. Проверка `digma-ctrl compat` и `digma-ctrl status` / `json-fast` (реальные пути, наличие датчиков, отсутствие `SAFE_FALLBACK` на исправном железе).
2. Проверка снятия `stock_baseline.conf` и read-after-write верификации при переключении `perf`, `charge`, `nightlight`.
3. Проверка `EdgeDeck` APK: запуск в `1920×1200`, отображение статусов безопасности, работа WebView при `AllowFileAccess=false`, отсутствие крашей в `logcat`.
4. Проверка non-destructive отката (или сохранения активного рабочего режима пользователя без срыва воспроизведения).
