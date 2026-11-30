<div align="center">

<img src="docs/banner.png" alt="Edge Deck — модульный аппаратный центр управления Android-устройством" width="100%" />

<br />

[![Release](https://img.shields.io/github/v/release/raiyaxkrash/edge-deck?style=flat-square&logo=github&label=Релиз&color=38BDF8)](https://github.com/raiyaxkrash/edge-deck/releases/latest)
![Platform](https://img.shields.io/badge/Android-14%20(SDK%2034)-181C23?style=flat-square&logo=android&logoColor=34D399)
![SoC](https://img.shields.io/badge/SoC-Helio%20G85%20%7C%20Edge%20HAL-181C23?style=flat-square)
![Root](https://img.shields.io/badge/Root-Magisk-181C23?style=flat-square)
![Version](https://img.shields.io/badge/Version-5.3.0-0E7C5B?style=flat-square)

[ROADMAP](ROADMAP.md) · [Архитектура](ARCHITECTURE.md) · [Безопасность](SAFETY.md) · [Аппаратный HAL](HARDWARE.md) · [Тестирование](TESTING.md) · [Changelog](CHANGELOG.md)

</div>

<br />

<table>
  <tr>
    <td width="25%" valign="top">
      <b>🛡 Safety Manager & HAL</b><br />
      <sub>Валидация датчиков, read-after-write верификация, реальный <code>stock_baseline.conf</code> и автоматический <code>SAFE_FALLBACK</code> в <code>0 0</code>.</sub>
    </td>
    <td width="25%" valign="top">
      <b>📈 Flight Recorder</b><br />
      <sub>Кольцевая телеметрия за <code>15м..7д</code>, детектор аномалий, Battery Lab (честный <code>mt6358-gauge</code> / <code>N/A</code>), экспорт CSV/JSON.</sub>
    </td>
    <td width="25%" valign="top">
      <b>🎛 Smart Cockpit & Stream Lab</b><br />
      <sub>Профили <b>M1–M6+</b>, <code>TRIGGER → ACTIONS</code> автоматика, Dock Mode, HUD-оверлей <code>SYSTEM_ALERT_WINDOW</code> и A/B Benchmark Lab.</sub>
    </td>
    <td width="25%" valign="top">
      <b>💻 EDGE LINK (ПК)</b><br />
      <sub>Локальный API (<code>:8765</code>) с 256-бит pairing-токеном и строгим allowlist + UDP discovery <code>:8766</code> для <b>Windows Companion</b>.</sub>
    </td>
  </tr>
</table>

---

## Модульная архитектура (`v5.3.0`)

```text
EDGE UI     ──▶ assets/index.html (6 вкладок, Graphite / Aluminum) + PerfOverlayService (HUD)
EDGE CORE   ──▶ EdgePlatform, EdgeEventBus, SafetyManager, FlightRecorder, ProfileEngine,
                AutomationEngine, StreamLab, BenchmarkLab, AudioDspService
EDGE HAL    ──▶ AdapterRegistry, HardwareAdapter (DigmaProEdgeAdapter, GenericReadOnly, Mock)
EDGE LINK   ──▶ EdgeLinkProtocol (:8765 HTTP / :8766 UDP) ◀──▶ windows-companion/ (CLI + GUI)
EDGE DAEMON ──▶ scripts/digma-ctrl & scripts/charge-limit-loop.sh (Magisk service.d + module)
```

Подробнее в [ARCHITECTURE.md](ARCHITECTURE.md) и [SAFETY.md](SAFETY.md).

---

## Основные возможности (6 вкладок кокпита)

1. **Пульт**: 240° приборный циферблат, профили **M1–M6** + пользовательский CRUD/клонирование/JSON-экспорт, предпросмотр diff, журнал переключений с автооткатом при ошибке HAL, **Док-режим**, слайдеры дисплея (`2000–4500K`, Extra Dim, ЧБ, 240/280 DPI).
2. **Питание**: Power-Path Hold (~`0 мА` при `70–90%` через токовую балансировку `upm6910`/`upm6915`, см. честное описание в [HARDWARE.md](HARDWARE.md)), переключатель на жёсткую паузу `0 1`, счётчик микрообрывов USB-C и журнал событий питания.
3. **Нагрузка**: 8-ядерная матрица `Cortex-A55/A75`, спарклайны CPU/`Mali-G52`, термодатчики, `zRAM LZ4`, активный адаптер `EDGE HAL`, `Ping` с защитой от флагов и топ процессов.
4. **Авто и DSP**: 10-полосный системный `DynamicsProcessing` + 3-полосный компрессор/лимитер и визуальный конструктор правил автоматизации (`POWER`, `APP_LAUNCH`, `WIFI_SSID`, `TEMP`, `BATTERY_PCT`, `TIME_OF_DAY`, `BLUETOOTH`, `EXTERNAL_DISPLAY`).
5. **Самописец**: интерактивные SVG-графики `15м..7д` (zoom `1×/2×/4×`, панорамирование, crosshair-инспектор), **Battery Lab**, сравнение сессий, журнал аномалий и экспорт CSV/JSON.
6. **Стрим**: **Stream Lab** (диагностика Wi-Fi канала/RSSI/ping/jitter/loss, прозрачный скоринг `0–100`, Stock vs Low-Latency, реальная статистика `MediaCodec` и `gfxinfo`), нативный **Performance Overlay** поверх игр, **Benchmark Lab (A/B)** без фиктивной очистки ОЗУ и **EDGE LINK (ПК)**.

---

## Как работает Power-Path Hold

```mermaid
flowchart LR
  USB["USB-C (PD / 5V)"] -->|"upm6915 выкл (500 мА лимит)"| CHIP["upm6910 (current_cmd = 0 0)"]
  CHIP -->|"Ток 120..1980 мА шаг 60 мА"| VSYS["Шина системы VSYS (экран + SoC)"]
  CHIP -.->|"Автоподстройка раз в 10 с: Ibat ≈ 0 мА"| BAT["Батарея (80% · ~4.08 В)"]
```

- Заводская аппаратная термозащита всегда имеет высший приоритет (`38.0–45.0 °C` максимум); при сбоях телеметрии система уходит в `SAFE_FALLBACK` (`current_cmd = 0 0`).
- Подробные пути `sysfs`/`proc` и оговорки зафиксированы в [HARDWARE.md](HARDWARE.md).

---

## Сборка, автотесты и установка

> Эталонное проверенное устройство: **Digma Pro Edge (`TA2D1M01`)**, Android 14 (`SDK 34`), прошивка `DIGMA_PRO_Edge_TA2D1M01_10.07.2026`, **Magisk**. Неизвестные устройства автоматически переводятся в `GenericAndroidReadOnlyAdapter`.

1. **Запуск всех автотестов (Windows, JDK 17):**
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File .\run-tests.ps1
   ```
   Выполняет 6 наборов JVM unit-тестов (`SafetyManagerTest`, `FlightRecorderTest`, `SmartCockpitTest`, `StreamBenchmarkTest`, `ModularCoreHalTest`, `EdgeLinkProtocolTest`), проверку LF-окончаний shell-скриптов и AST-проверку PowerShell-клиента.

2. **Сборка APK и Magisk-модуля:**
   ```powershell
   powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
   powershell -NoProfile -ExecutionPolicy Bypass -File .\build-module.ps1
   adb install -r .\EdgeDeck-v5.3.0.apk
   ```
   Magisk-модуль `build\EdgeDeck-Magisk-v5.3.0.zip` устанавливает скрипты в `/data/adb/digma-tools/`, автозапуск в `service.d`, а при удалении через `uninstall.sh` откатывает параметры по `stock_baseline.conf`.

3. **Windows Companion (`EDGE LINK`):**
   - Включите **Стрим → EDGE LINK (ПК)** на планшете.
   - Запустите [Start_Edge_Link_Companion.bat](windows-companion/Start_Edge_Link_Companion.bat) или CLI:
     ```powershell
     powershell -NoProfile -ExecutionPolicy Bypass -File .\windows-companion\edge-link.ps1 -Action discover
     ```

4. **Полный откат в заводское состояние одной командой:**
   ```sh
   su -c '/data/adb/digma-tools/digma-ctrl rollback-all'
   ```

---

## Структура репозитория

```text
edge-deck/
├── AndroidManifest.xml
├── build.ps1 / build-module.ps1 / run-tests.ps1
├── .github/workflows/ci.yml              # Автотесты sh -n + JVM + сборка APK & Magisk zip
├── assets/index.html                     # EDGE UI (Graphite / Aluminum, 6 вкладок)
├── src/com/digma/edgedeck/
│   ├── core/                             # EDGE CORE: EdgePlatform, EdgeEventBus
│   ├── hal/                              # EDGE HAL: HardwareAdapter, DigmaProEdge/ReadOnly/Mock
│   ├── link/                             # EDGE LINK: EdgeLinkProtocol, EdgeLinkService
│   ├── PerfOverlayService.java           # Нативный системный HUD-оверлей
│   ├── AudioDspService.java              # 10-полосный EQ + 3-полосный MBC + лимитер
│   └── ...                               # SafetyManager, FlightRecorder, Profile/Automation/Stream/Bench
├── windows-companion/                    # Windows CLI + WinForms-приложение EDGE LINK
├── magisk-module/                        # Установочный и обратимый Magisk-модуль
├── scripts/                              # digma-ctrl (HAL/CLI), демон, boot-скрипты и bat
└── tests/                                # Host JVM автотесты (113 assertions)
```
