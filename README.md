# Edge Deck

Системный пульт управления планшетом **Digma Pro Edge (`TA2D1M01`, Helio G85 / MT6768, 6/128 ГБ, Android 14, Magisk)** — автономное Android-приложение (`com.digma.edgedeck`, **v2.1.0**) + набор системных скриптов (`digma-ctrl`, демон `Power-Path Hold`, оптимизатор загрузки и ПК-утилиты).

## Основные возможности

### 1. Вкладка «Пульт» — быстрое управление сценариями
- **Главный тумблер `Пульт ВКЛ / ВЫКЛ`:** переключение между последним активным рабочим профилем и обычным режимом без лимита (`В дорогу`), с запоминанием сценария.
- **5 сценариев, привязанных к профилям питания:**
  - **Второй монитор ПК (`monitor`):** экран 30 мин, яркость 65%, `stream_floor_on`, `Wi-Fi Low-Latency`, лимит 80% (старт 70%), заряд 1.5 А, удержание от кабеля (`Power-Path`).
  - **Игры от розетки (`gaming`):** удержание от 25% (`bypass_force=1`), заряд 1.5 А, `Power-Path`, буст CPU/GPU (`ged`), DND и очистка кэша ОЗУ.
  - **В дорогу (`travel`):** лимит снят (100%), быстрая зарядка `PD 20 Вт`, автояркость, таймаут 1 мин, `280 dpi`.
  - **YouTube и чтение (`media`):** тёплый свет, 5 мин экран, системный DSP-профиль речи, лимит 80% от кабеля.
  - **Ночь у розетки (`night`):** мин. яркость, тёплый фильтр, заряд 1.5 А до 80% и жёсткая пауза `0 1` на ночь.
- **4 тумблера `ВКЛ / ВЫКЛ`:** *Тёплый экран*, *Автояркость*, *Отладка по Wi-Fi (:5555)* и *Приоритет Wi-Fi* (`cmd wifi force-low-latency-mode` + `/proc/net/wlan/autoPerfCfg` + `/proc/net/wlan/setCAM`).
- Быстрый запуск **Artemis** и **YouTube**, переключение масштаба (`280` / `240 dpi`) и защищённый сброс в сток.

![Вкладка Пульт](docs/screenshots/tab1_deck.png)

### 2. Вкладка «Питание» и аппаратный `Power-Path Hold`
- Наглядная SVG-схема потока энергии, ток и мощность батареи, напряжение ячейки, нагрев батареи и платы, различение входа (`USB 5V` / `PD 5V` / `PD 9V`) и текущего лимита шины (`mtk-master-charger`).
- **Лимит заряда `70%–100%`** и два выезжающих списка:
  - **Тонкие настройки заряда и удержания:** переключение скорости (*Быстрая PD 20 Вт* / *Бережная 1.5 А*) и способа остановки (*Питание от кабеля ~0 мА* / *Полная пауза `0 1`*).
  - **Диагностика кабеля и термозащиты:** счётчик микрообрывов USB-C с отметкой времени, сброс счётчика и контроль порога MediaTek `abcct` (`600 мА` вместо стокового сброса в `0 мА` при включённом экране).
- **Принцип `Power-Path Hold`:** по достижении порога демон [charge-limit-loop.sh](scripts/charge-limit-loop.sh) отключает второй чарджер `upm6915` и каждые 10 с подбирает ток `upm6910` (`120–1980 мА` шагом `60 мА`) под текущее потребление экрана и системы, удерживая ток батареи около `0 мА`.

![Вкладка Питание](docs/screenshots/tab2_power.png)

### 3. Вкладка «Нагрузка» — живой монитор ядра
- Опрашивает систему через `digma-ctrl json-load` каждые `2.5 с` **только пока открыта эта вкладка** (есть переключатель `Автообновление ВКЛ / ВЫКЛ`).
- Реальная загрузка CPU по дельте `/proc/stat` отдельно для `6× Cortex-A55` и `2× Cortex-A75` с частотами, загрузка и частота GPU `Mali-G52 MC2`, доступная ОЗУ и сжатие `zRAM` (`LZ4`).
- Выезжающие списки температур (`CPU`, `PMIC`, `Wi-Fi`), параметров 5 ГГц Wi-Fi и **топ-5 активных процессов** с кнопкой очистки кэша ОЗУ.

![Вкладка Нагрузка](docs/screenshots/tab3_load.png)

### 4. Вкладка «Звук и справка» + шторка Android
- Встроенный foreground-сервис [AudioDspService.java](src/com/digma/edgedeck/AudioDspService.java) (`DynamicsProcessing` поверх глобальной аудиосессии `0`): 3-полосный компрессор, 10-полосный эквалайзер (`31 Гц – 16 кГц`) и мягкий brickwall-лимитер (профили *Сток*, *YouTube и речь*, *Игры*, *Фильмы+*).
- Выезжающий словарь с объяснением всех модулей простым языком.
- **3 плитки быстрых настроек в шторке (`Quick Settings`):** *Второй экран*, *Игры + Bypass* и *Лимит 80%*.

![Вкладка Звук и справка](docs/screenshots/tab4_sound.png)

---

## Структура репозитория

```text
edge-deck/
├── AndroidManifest.xml
├── build.ps1                         # Сборка и подпись APK через Android SDK 34
├── assets/
│   └── index.html                    # Веб-интерфейс Edge Deck v2.1.0 (Алюминий / Графит)
├── res/                              # Иконки, ресурсы и Edge-to-Edge тема
├── src/com/digma/edgedeck/
│   ├── MainActivity.java             # WebView + JS-мост EdgeBridge + edge-to-edge
│   ├── RootShell.java                # Постоянная root-сессия su с fallback
│   ├── AudioDspService.java          # Системный 10-полосный эквалайзер и лимитер
│   ├── MonitorTileService.java       # Плитка шторки «Второй экран»
│   ├── GamingTileService.java        # Плитка шторки «Игры + Bypass»
│   └── ChargeLimitTileService.java   # Плитка шторки «Лимит 80%»
├── scripts/
│   ├── digma-ctrl                    # CLI-утилита на планшете (/data/adb/digma-tools/)
│   ├── charge-limit-loop.sh          # Демон лимита заряда и Power-Path Hold
│   ├── 98-digma-charge-limit.sh      # Автозапуск демона зарядки (/data/adb/service.d/)
│   ├── 99-digma-optimize.sh          # 2.5 ГБ zRAM, лог-фильтры, ged_smart_boost
│   ├── restore-system-apps.sh        # Откат отключённых системных заглушек
│   ├── digma.ps1                     # Управление с ПК + USB-туннель Apollo/Artemis
│   └── *.bat                         # Быстрые ярлыки для Windows
└── docs/screenshots/                 # Скриншоты всех 4 вкладок
```

---

## Сборка из исходников (Windows)

Требуется JDK 17 и Android SDK Build-Tools 34 (путь настраивается в [build.ps1](build.ps1)):

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
adb install -r .\EdgeDeck-v2.1.0.apk
```

При первой сборке `build.ps1` автоматически сгенерирует локальный `edge-deck.keystore` (игнорируется в `.gitignore`).

## Установка системных скриптов на планшет (Magisk root)

```sh
cp scripts/digma-ctrl /data/adb/digma-tools/digma-ctrl
cp scripts/charge-limit-loop.sh /data/adb/digma-tools/charge-limit-loop.sh
cp scripts/98-digma-charge-limit.sh /data/adb/service.d/98-digma-charge-limit.sh
cp scripts/99-digma-optimize.sh /data/adb/service.d/99-digma-optimize.sh
chmod 755 /data/adb/digma-tools/digma-ctrl /data/adb/digma-tools/charge-limit-loop.sh /data/adb/service.d/98-digma-charge-limit.sh /data/adb/service.d/99-digma-optimize.sh
```

Для полного возврата к стоковым параметрам питания и экрана:
```sh
su -c '/data/adb/digma-tools/digma-ctrl rollback-all'
```
