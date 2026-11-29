<div align="center">

# Edge Deck

**Аппаратный пульт управления для Digma Pro Edge (`TA2D1M01`)**  
Питание от кабеля без износа батареи · Живой монитор ядра · Системный 10-полосный DSP

[Скачать APK (v2.1.0)](https://github.com/raiyaxkrash/edge-deck/releases/tag/v2.1.0) · [Интерфейс](#интерфейс) · [Сценарии](#сценарии) · [Установка](#установка)

</div>

---

## Интерфейс

<table>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/tab1_deck.png" alt="Пульт" />
      <p align="center"><sub><b>Пульт</b> — главный тумблер ВКЛ/ВЫКЛ, сценарии и быстрые переключатели</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/tab2_power.png" alt="Питание" />
      <p align="center"><sub><b>Питание</b> — поток энергии, шина USB-C / PD и лимиты заряда</sub></p>
    </td>
  </tr>
  <tr>
    <td width="50%">
      <img src="docs/screenshots/tab3_load.png" alt="Нагрузка" />
      <p align="center"><sub><b>Нагрузка</b> — кластеры A55/A75, Mali-G52, zRAM, Wi-Fi 5 ГГц и процессы</sub></p>
    </td>
    <td width="50%">
      <img src="docs/screenshots/tab4_sound.png" alt="Звук и справка" />
      <p align="center"><sub><b>Звук и справка</b> — системный 10-полосный эквалайзер и документация</sub></p>
    </td>
  </tr>
</table>

---

## Ключевые подсистемы

- **Power-Path Hold (`~0 мА` на батарее)**  
  При достижении порога (например, `80%`) демон `charge-limit-loop.sh` не гоняет аккумулятор циклами разряда, а отключает вспомогательный чарджер `upm6915` и каждые `10 с` подбирает ток `upm6910` (`120–1980 мА`) точно под потребление экрана и системы. Дополнительно удерживается нижний предел термоконтроля MediaTek (`600 мА` вместо стокового сброса в `0 мА`) и ведётся учёт обрывов USB-C.

- **Монитор нагрузки без расхода в фоне**  
  Вкладка «Нагрузка» считывает реальную дельту `/proc/stat` для `6× Cortex-A55` и `2× Cortex-A75`, загрузку/частоту `Mali-G52 MC2`, степень сжатия `zRAM (LZ4)` и температуры узлов только пока открыта пользователем.

- **Системный звук и шторка Android**  
  [AudioDspService](src/com/digma/edgedeck/AudioDspService.java) применяет 3-полосный компрессор, 10-полосный Post-EQ и защитный лимитер ко всему системному аудиопотоку, а 3 плитки `Quick Settings` дают мгновенный доступ из шторки.

---

## Сценарии

| Сценарий | Экран | Сеть и CPU/GPU | Заряд и удержание |
| :--- | :--- | :--- | :--- |
| **Второй монитор** (`monitor`) | 30 мин, 65% | Wi-Fi CAM + базовый порог CPU | `80% / 70%` · `1.5 А` · От кабеля |
| **Игры от розетки** (`gaming`) | 30 мин, 76%, DND | Wi-Fi CAM + буст CPU/GPU | От `25%` · `1.5 А` · От кабеля |
| **В дорогу** (`travel`) | 1 мин, автояркость | Штатный режим | `100%` · Быстрая `PD 20 Вт` |
| **YouTube и чтение** (`media`) | 5 мин, тёплый свет | Звук *Речь DSP* | `80% / 70%` · `1.5 А` · От кабеля |
| **Ночь у розетки** (`night`) | 1 мин, мин. яркость | Ночной фильтр | `80% / 70%` · `1.5 А` · Пауза `0 1` |

---

## Установка

> Требуется разблокированный загрузчик и **Magisk** (проверено на `TA2D1M01` / Android 14).

<details>
<summary><b>Развёртывание на планшете, сборка из исходников и откат</b></summary>

### 1. Скрипты на планшет (`su`)

```sh
mkdir -p /data/adb/digma-tools
cp scripts/digma-ctrl /data/adb/digma-tools/digma-ctrl
cp scripts/charge-limit-loop.sh /data/adb/digma-tools/charge-limit-loop.sh
cp scripts/98-digma-charge-limit.sh /data/adb/service.d/98-digma-charge-limit.sh
cp scripts/99-digma-optimize.sh /data/adb/service.d/99-digma-optimize.sh
chmod 755 /data/adb/digma-tools/digma-ctrl /data/adb/digma-tools/charge-limit-loop.sh /data/adb/service.d/98-digma-charge-limit.sh /data/adb/service.d/99-digma-optimize.sh
```

### 2. Сборка APK (Windows, JDK 17 + Android SDK 34)

```powershell
powershell -NoProfile -ExecutionPolicy Bypass -File .\build.ps1
adb install -r .\EdgeDeck-v2.1.0.apk
```

### 3. Полный возврат к стоку

```sh
su -c '/data/adb/digma-tools/digma-ctrl rollback-all'
```

</details>
