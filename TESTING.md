# Edge Deck — Testing Strategy & Verification

Тестирование разделено на **программные автотесты** (выполняются в JVM/CI без физического устройства с Mock HAL) и **верификацию на физическом устройстве** (`Digma Pro Edge TA2D1M01`). Результаты этих двух уровней никогда не смешиваются.

---

## 1. Программные автотесты (Host JVM & Shell Checks)

Расположение: `tests/`

- **Java Unit Tests (`SafetyManagerTest.java`)**:
  - Проверка оценки достоверности телеметрии (`evaluateTelemetry`: нормальные значения, выход `cap`/`temp_d`/`vbat_uv` за границы, отсутствующие поля -> `SAFE_FALLBACK`).
  - Проверка термозащитных инвариантов (блокировка `boost`/`hold`/`bypass` при перегреве >= 45 °C или при `SAFE_FALLBACK`).
  - Проверка валидации параметров (`setChargeLimit`, `setBrightness`, `setNightTemp`, `setDpi`, `setPerfMode`, `pingHost` защита от `-flags` и инъекций).
  - Проверка парсинга и детектора конфликтов (`conflicts` / `daemon_alive` / stale heartbeat).
  - Проверка `MockHal` сценариев (имитация отказа записи sysfs -> read-after-write mismatch).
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
