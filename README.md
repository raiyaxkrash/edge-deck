<div align="center">

<img src="docs/banner.png" alt="Edge Deck — системный пульт управления для Digma Pro Edge" width="100%" />

<br />

[![Release](https://img.shields.io/github/v/release/raiyaxkrash/edge-deck?style=flat-square&logo=github&label=Релиз&color=38BDF8)](https://github.com/raiyaxkrash/edge-deck/releases/latest)
![Platform](https://img.shields.io/badge/Android-14%20(SDK%2034)-181C23?style=flat-square&logo=android&logoColor=34D399)
![SoC](https://img.shields.io/badge/SoC-Helio%20G85%20%7C%20Mali--G52-181C23?style=flat-square)
![Root](https://img.shields.io/badge/Root-Magisk-181C23?style=flat-square)
![Size](https://img.shields.io/badge/APK-93%20%D0%9A%D0%91-0E7C5B?style=flat-square)

[Скачать APK (v4.0.0)](https://github.com/raiyaxkrash/edge-deck/releases/tag/v4.0.0) · [Интерфейс](#интерфейс) · [Сток vs Edge Deck](#сток-vs-edge-deck) · [Power-Path](#как-работает-power-path-hold) · [Сценарии](#сценарии-и-плитки-шторки) · [Установка](#установка-и-сборка)

</div>

<br />

<table>
  <tr>
    <td width="25%" valign="top">
      <b>⚡ Power-Path Hold</b><br />
      <sub>На пороге <code>70–90%</code> планшет питается напрямую от кабеля с током ячейки <code>~0 мА</code> — без циклов перезаряда.</sub>
    </td>
    <td width="25%" valign="top">
      <b>🌡 Умный abcct 600 мА</b><br />
      <sub>Не даёт стоку сбрасывать ток в <code>0 мА</code> при включённом экране, но мгновенно ставит паузу при <code>45 °C</code>.</sub>
    </td>
    <td width="25%" valign="top">
      <b>📡 Wi-Fi Low-Latency</b><br />
      <sub>Переводит радиомодуль 5 ГГц в режим <code>CAM</code> и отключает микросны для плавного стриминга в <b>Artemis</b>.</sub>
    </td>
    <td width="25%" valign="top">
      <b>🎛 10-пол. DSP + 0% GPU</b><br />
      <sub>Системный <code>DynamicsProcessing</code> эквалайзер с лимитером и ноль фоновой анимации интерфейса в простое.</sub>
    </td>
  </tr>
</table>

---

## Интерфейс

<p align="center">
  <img src="docs/screenshots/tab1_deck.png" alt="Edge Deck v4.0 — приборный пульт (тема Graphite)" width="100%" />
</p>
<p align="center"><sub><b>Пульт (Graphite)</b> — калиброванный 240° приборный циферблат, плавающая нижняя капсула навигации, режимы <b>M1–M6</b> (<code>2 + 4</code>), ползунки яркости/температуры 2000–4500K и запуск <b>Artemis / YouTube</b></sub></p>

<table>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/screenshots/tab1_aluminum.png" alt="Пульт в светлой теме Aluminum" />
      <p align="center"><sub><b>Тема Aluminum</b> — светлая отделка с живым переключением без системных полос</sub></p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/screenshots/tab2_power.png" alt="Питание и Power-Path" />
      <p align="center"><sub><b>Питание</b> — реактор <code>USB-C → MTK IC → IPS/Li-Po</code>, лимит 70–100%, полярность тока и журнал USB-C</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%" valign="top">
      <img src="docs/screenshots/tab3_load.png" alt="Нагрузка ядра" />
      <p align="center"><sub><b>Нагрузка</b> — матрица 8 ядер <code>A55/A75</code>, спарклайны CPU/<code>Mali-G52</code>, профили SoC, <code>zRAM</code>, <b>Ping</b> и топ процессов</sub></p>
    </td>
    <td width="50%" valign="top">
      <img src="docs/screenshots/tab4_sound.png" alt="Звук DSP и умная автоматика" />
      <p align="center"><sub><b>Звук и авто</b> — плавная кривая АЧХ с живым 10-полосным EQ, <code>MBC + лимитер</code> и умная автоматика планшета</sub></p>
    </td>
  </tr>
</table>

> Две аппаратные темы оформления (**Graphite** / **Aluminum**), честный `edge-to-edge` вывод без системных полос и **0% нагрузки на GPU в простое** (никаких фоновых анимаций, а вкладка «Нагрузка» опрашивает ядро только пока открыта).

---

## Сток vs Edge Deck

| Параметр | Заводская прошивка | Edge Deck + скрипты |
| :--- | :--- | :--- |
| **Работа у розетки** | Постоянный дозаряд до `100%` (`4.35 В`) и нагрев | **Power-Path Hold** на `80%`: питание идёт от кабеля, ток батареи `~0 мА` |
| **Зарядка при включённом экране** | MediaTek `abcct` при `50 °C` плавно сбрасывает ток в `0 мА` | Безопасный термопорог `600 мА`, жёсткая пауза только при `45 °C` батареи |
| **Стриминг в Apollo / Artemis** | Микросны Wi-Fi вызывают рывки картинки и задержку | **Wi-Fi Low-Latency** (`CAM=1` + `ForceEnable:1`) и ровный порог CPU |
| **Многозадачность (6 ГБ ОЗУ)** | `DuraSpeed` агрессивно выгружает приложения в фоне | `DuraSpeed` выключен, **`2.5 ГБ LZ4 zRAM`**, подавлен спам `logd` |
| **Звук встроенных динамиков** | Плоское звучание, возможный перегруз на пиках | Глобальный `DynamicsProcessing`: 3-пол. компрессор, 10-пол. EQ и лимитер |

---

## Как работает Power-Path Hold

Обычные ограничители заряда просто отрубают контроллер (`0 1`), заставляя батарею постоянно гонять цикл `80% → 70% → 80%`. **Edge Deck** использует особенности контроллеров `upm6910` + `upm6915`:

```mermaid
flowchart LR
  USB["USB-C (PD / 5V)"] -->|"upm6915 выкл (500 мА лимит)"| CHIP["upm6910 (current_cmd = 0 0)"]
  CHIP -->|"Ток 120..1980 мА шаг 60 мА"| VSYS["Шина системы VSYS (экран + SoC)"]
  CHIP -.->|"Автоподстройка раз в 10 с: Ibat ≈ 0 мА"| BAT["Батарея (80% · ~4.08 В)"]
```

- Пока нагрузка меняется (яркость, Wi-Fi, декодирование), [charge-limit-loop.sh](scripts/charge-limit-loop.sh) удерживает ток батареи внутри мёртвой зоны `[-40 .. +60 мА]`.
- В глубоком сне предусмотрена страховка `STOP_PCT + 2%` (`0 1`), чтобы минимальный шаг `120 мА` не перезаряжал ячейку.
- Во вкладке **«Питание»** доступен переключатель на классическую **Полную паузу (`0 1`)** и учёт микрообрывов кабеля USB-C.

---

## Сценарии и плитки шторки

Каждый сценарий автоматически настраивает не только экран и сеть, но и **весь профиль питания** (лимит, мощность до порога и режим удержания):

| Сценарий | Экран | Сеть и ядро | Лимит и питание | Аудио DSP |
| :--- | :--- | :--- | :--- | :--- |
| **Второй монитор** (`monitor`) | 30 мин, 65% | Wi-Fi CAM + порог CPU + `ged_smart_boost` | `80% / 70%` · `1.5 А` · От кабеля | Сток |
| **Игры от розетки** (`gaming`) | 30 мин, 76%, DND | Wi-Fi CAM + буст CPU/GPU + очистка ОЗУ | От `25%` · `1.5 А` · От кабеля | Игры |
| **В дорогу** (`travel`) | 1 мин, автояркость | Обычный режим, `280 dpi` | `100%` · Быстрая `PD 20 Вт` | Сток |
| **YouTube и чтение** (`media`) | 5 мин, тёплый свет | Обычный Wi-Fi | `80% / 70%` · `1.5 А` · От кабеля | YouTube (речь) |
| **Ночь у розетки** (`night`) | 1 мин, мин. яркость | Ночной фильтр | `80% / 70%` · `1.5 А` · Пауза `0 1` | Сток |
| **Читалка** (`reader`) | 5 мин, ЧБ + `2600K` | `Эко` SoC, эконом. Wi-Fi | `80% / 70%` · `1.5 А` · От кабеля | Сток |

В шторку Android встраиваются **4 плитки быстрых настроек**: *«Второй экран»*, *«Игры + Bypass»*, *«Лимит 80%»* и *«Звук DSP»*.

---

## Установка и сборка

> Требуется разблокированный загрузчик и **Magisk** (проверено на стоке `DIGMA_PRO_Edge_TA2D1M01_10.07.2026`, Android 14).

<details>
<summary><b>1. Развёртывание системных скриптов на планшет</b></summary>

```sh
su -c '
mkdir -p /data/adb/digma-tools
cp scripts/digma-ctrl /data/adb/digma-tools/digma-ctrl
cp scripts/charge-limit-loop.sh /data/adb/digma-tools/charge-limit-loop.sh
cp scripts/98-digma-charge-limit.sh /data/adb/service.d/98-digma-charge-limit.sh
cp scripts/99-digma-optimize.sh /data/adb/service.d/99-digma-optimize.sh
chmod 755 /data/adb/digma-tools/digma-ctrl /data/adb/digma-tools/charge-limit-loop.sh /data/adb/service.d/98-digma-charge-limit.sh /data/adb/service.d/99-digma-optimize.sh
sh /data/adb/service.d/98-digma-charge-limit.sh
sh /data/adb/service.d/99-digma-optimize.sh
'
```

</details>

<details>
<summary><b>2. Сборка APK из исходников (Windows, JDK 17 + Android SDK 34)</b></summary>

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
adb install -r .\EdgeDeck-v4.0.0.apk
```

Скрипт [build.ps1](build.ps1) компилирует ресурсы через `aapt2`, собирает Java 11 → DEX (`d8`), выравнивает `zipalign` и подписывает APK схемами v2/v3 (при отсутствии локального ключа автоматически создаёт `edge-deck.keystore`, исключённый из Git).

</details>

<details>
<summary><b>3. CLI-команды, ПК-утилита и полный откат</b></summary>

- **Телеметрия и пресеты с планшета:**
  ```sh
  /data/adb/digma-tools/digma-ctrl status
  /data/adb/digma-tools/digma-ctrl preset monitor|gaming|travel|media|night
  /data/adb/digma-tools/digma-ctrl charge on 80 70
  /data/adb/digma-tools/digma-ctrl hold-mode power_path|hard_pause
  /data/adb/digma-tools/digma-ctrl charge-speed gentle|fast
  ```
- **Управление с ПК (включая USB-туннель `47984/47989/48010` для Apollo/Artemis):** [scripts/digma.ps1](scripts/digma.ps1)
- **Полный возврат к заводским настройкам (одной командой):**
  ```sh
  su -c '/data/adb/digma-tools/digma-ctrl rollback-all'
  ```

</details>

<details>
<summary><b>4. Структура проекта</b></summary>

```text
edge-deck/
├── AndroidManifest.xml
├── build.ps1                         # Сборка и подпись APK
├── assets/index.html                 # WebView-интерфейс Edge Deck v4.0.0 (Flagship Cockpit)
├── res/                              # Иконки, ресурсы и Edge-to-Edge тема
├── src/com/digma/edgedeck/
│   ├── MainActivity.java             # WebView, EdgeBridge и Edge-to-Edge
│   ├── RootShell.java                # Постоянная su-сессия с fallback
│   ├── AudioDspService.java          # Системный эквалайзер и лимитер (DynamicsProcessing)
│   ├── MonitorTileService.java       # Плитка шторки «Второй экран»
│   ├── GamingTileService.java        # Плитка шторки «Игры + Bypass»
│   ├── ChargeLimitTileService.java   # Плитка шторки «Лимит 80%»
│   └── AudioDspTileService.java      # Плитка шторки «Звук DSP»
├── scripts/                          # Демоны, CLI-контроллер, оптимизатор и ПК-скрипты
└── docs/
    ├── banner.png                    # Верхняя плашка README
    └── screenshots/                  # Скриншоты всех 4 вкладок
```

</details>
