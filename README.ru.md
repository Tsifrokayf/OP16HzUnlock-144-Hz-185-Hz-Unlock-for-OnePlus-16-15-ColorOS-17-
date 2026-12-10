# OP15/16 Hz Unlock (`OP16HzUnlock`) — универсальный анлок 144 / 165 / 185 / 195 / 200 Гц для OnePlus 15 и 16 (ColorOS 16 / 17)

[English](README.md) | **Русский**

Лёгкий open-source LSPosed / Vector-модуль (~48 КБ, полностью systemless), который глобально разблокирует повышенные частоты обновления экрана на **OnePlus 15** и **OnePlus 16** (ColorOS 16 / 17), интегрирует все реальные режимы в штатное меню Настроек, устраняет скачки яркости OLED при свайпах и поиске, поднимает порог термального троттлинга, добавляет **системлесс-разгон DDIC до 200 Гц (199.7 Гц)** на OnePlus 16 (`AA688`) без разблокировки загрузчика и прошивки `dtbo`, а также включает **встроенное автообновление через GitHub и экран диагностики панели** прямо из LSPosed / Vector Manager.

---

## Возможности

- **Автообновление через GitHub и экран настроек/диагностики (v2.1)** — открывается по кнопке настроек прямо напротив модуля в **LSPosed / Vector Manager** (не захламляет рабочий стол, **0 сетевого кода в `system_server`**):
  - Автоматическая проверка обновлений раз в сутки и после перезагрузки прямо из этого репозитория ([`updates.json`](updates.json) + GitHub Releases API) с Android-уведомлениями и списком изменений.
  - Скачивание и установка свежего APK в 1 клик через `su` либо через штатный системный установщик Android `PackageInstaller` (вообще без выдачи Root модулю) + кнопка безопасного **`ksud soft-reboot`**.
  - Живая диагностика дисплея и кнопка **«Скопировать дамп панели (для OP15/OP16)»** для быстрой отправки `panel_id`, `adfr_config`, `min_fps` и DT-таймингов.
- **Универсальная поддержка OnePlus 15 и OnePlus 16 (v2.0–v2.12)** — все частоты считываются динамически из `Display.getSupportedModes()`, а `rateId ↔ Гц` определяется через `OplusRefreshRateUtils` (никаких жёстко зашитых индексов и лишних пунктов):
  - **Сток OnePlus 15 (`CPH2747` / `PLK110`, панель `AA601`, `panel_id = 98 04 01`):** открывает **120 / 144 / 165 Гц**, системлесс **LTPO 165 → 1 Гц** (ADFR XML) + **системлесс DDIC-разгон 185 Гц** (`P22 0xD9 = 00 e1 11 10 30 18 18` → **185.5 Гц / 5.39 мс**, `ERR=0`, плавный 2-шаговый переход `0xEE → 0xE1`, автовосстановление после сна/AOD + RAM-фикс `VSyncPredictor` для идеальных `±0.00 мс`) без прошивки `dtbo`!
  - **OnePlus 15 с разогнанным DTBO (`185 Гц`, `195 Гц` и любые кастомные частоты >165 Гц):** автоматически детектит кастомные частоты из `Display.getSupportedModes()`, регистрирует их в `OplusRefreshRateUtils` (`185 → id 8`, кастомные вроде `195 Гц → id 9+`, безопасный `getSettingModeIndex → 4`), выводит прямо в меню Настроек и включает глобально (при нативном DRM ≥185 Гц системлесс DDIC OC автоматически отключается).
  - **OnePlus 16 (`PYB110`, панель `AA688`, `panel_id = 5c 04 00`):** открывает **120 / 144 / 165 / 185 Гц** + **системлесс DDIC-разгон 200 Гц** (`P22 0xD8 = 00 dd 00 10 24 1a 15` → **199.7 Гц / 5.008 мс**, **0 пропусков кадров** в нативном UFO-тесте, автовосстановление после сна/AOD, пауза `TouchIdle` и RAM-фикс `VSyncPredictor`). На неизвестных панелях `write_panel_reg` никогда не затрагивается.
- **Без скачков яркости и сбросов на свайпах (v1.3–v1.5)** — перехватывает `OplusRefreshRatePolicyImpl.getLauncherRateId(int)` и `OplusRefreshRateCore.updateVoteLocked` для `PRIORITY_START_ANIMATION_BOOST (90)`, `PRIORITY_LAUNCHER_REQUEST (85)` и `PRIORITY_ANIMATION_BOOST (40)`: убирает провалы `185/200 → 165 → 185/200 Гц` (и `165 → 120 → 165 Гц`) при свайпе вверх, выходе в лаунчер и открытии Google Поиска.
- **Поднятый термальный порог и минимум 120 Гц (v1.7)** — вместо раннего стокового сброса ColorOS (`39–43 °C → 120 / 90 Гц`):
  - **`< 45.0 °C`** *(возврат ниже `43.5 °C`, гистерезис `1.5 °C`)*: держит полную выбранную частоту (`144 / 165 / 185 / 195 / 199.7 Гц`);
  - **`45.0 – 49.9 °C`**: разрешает термальный сброс, но держит **жёсткий минимум `120 Гц`** (больше не падает в `90 / 60 Гц`, а бусты `40/85/90` тоже выравниваются на `120 Гц` без скачков яркости);
  - **`≥ 50.0 °C`**: аварийный защитный клапан — штатная защита ColorOS проходит без изменений.
- **Исправление сброса на 60 Гц (v1.1)** — перехватывает `SettingsObserver.updatePeakRefreshRate()` и `resetMinRefreshRate()`, удерживая `min_refresh_rate` и `peak_refresh_rate` в синхроне.
- **Глобальная работа без списка приложений** — не нужно вручную включать галочки в «Поддерживаемых приложениях»: высокая частота работает везде, при этом камера, AOD 30 Гц, стандартные 60 Гц и адаптивное LTPO в режиме «Автовыбор» сохраняются штатно.

> **Системлесс DDIC-разгон для OnePlus 15 без прошивки DTBO:**
> Если понадобится сделать для OnePlus 15 ещё и системлесс DDIC-разгон без прошивки DTBO (как на OnePlus 16) — скиньте в Issues с OP15 вывод `cat /sys/kernel/oplus_display/panel_id` и дамп `/proc/device-tree/soc/qcom,mdss_mdp@0/*panel*` (или `dtbo.img`), тогда аккуратно добавим и его по `panel_id`.

---

## Скриншоты

| 200 Гц в Настройках (OnePlus 16) | Выпадающий список частот | Нативный UFO Hz Test (199.8 Гц, 0 пропусков) |
| :---: | :---: | :---: |
| ![Настройки 200 Гц](screenshots/03_settings_200hz.png) | ![Список частот](screenshots/02_dropdown_120_144_165_185.png) | ![UFO Hz Test 199.8 Гц](screenshots/04_ufo_test_1997hz.png) |

---

## Требования

- **Устройства:**
  - **OnePlus 16 (`PYB110`)** — ColorOS 17 / Android 17 (проверено вживую: `120 / 144 / 165 / 185 / 200 Гц`).
  - **OnePlus 15 (`PLK110` / `CPH2747` / `CPH2745`)** — ColorOS 16 / 17 (сток `120 / 144 / 165 Гц` + DTBO-разгон `185 / 195+ Гц`).
- **Фреймворк:** LSPosed / Vector / JingMatrix LSPosed (Zygisk; подходит и для временного LKM-рута на заблокированном загрузчике).

---

## Установка

1. Скачайте и установите **`OP16HzUnlock-2.12.apk`** из раздела [Releases](../../releases).
2. Откройте **LSPosed / Vector Manager → Модули → OP15/16 Hz Unlock** и включите модуль.
3. Отметьте в области действия (Scope) рекомендуемые пункты:
   - **System Framework** (`system_server` — в Vector v2.2+ и LSPosed v2.2.2+ это отдельный пункт от «Система Android»!) и/или **Система Android** (`system`)
   - **Настройки** (`com.android.settings`)
4. Перезагрузите устройство (при временном LKM-руте — **Soft Reboot**: `su -c "/data/adb/ksud soft-reboot"`).
5. Перейдите в **Настройки → Экран и яркость → Частота обновления экрана → Высокая → Частота обновления** и выберите нужную частоту.

---

## Проверка реальной частоты (UFO Hz Test и ADB)

Штатный счётчик разработчика рисует номинальный DRM-режим (`185`), а мобильные браузеры режут веб-версию TestUFO, поэтому в [Releases](../../releases) добавлено нативное приложение **`UfoHzTest-1.2.apk`** (работает **без рута**):
- Измеряет реальную частоту VSYNC/TE (`199.7 Гц`, `5.01 мс`), показывает бейджи `OC` / `ТРОТТ °C`, джиттер, пропуски, температуру батареи и живой график последних 180 кадров.
- 3 режима: **UFO Тест** (1 / 3 / 4 дорожки + pursuit-трек), **Пропуск кадров** (сетка 40 клеток для фото на 1/10–1/15 с) и **Чёткость**.

Проверка через ADB:

```bash
adb shell "su -c 'dumpsys SurfaceFlinger | grep -E \"activeMode=|renderRate=|period =\" | head -n 6'"
```

---

## Как это работает под капотом

Все хуки в одном открытом файле: [`src/com/op16/hzunlock/RefreshRateUnlockHook.java`](src/com/op16/hzunlock/RefreshRateUnlockHook.java).

- **`system` (`oplus-services.jar`)**:
  - `OplusRefreshRateUtils` (`getRefreshRateById`, `getRefreshRateIdByRate`, `getDefaultRefreshRateId`, `getSettingModeIndex`) и `OplusRefreshRatePolicyImpl.isExtremeSettingMode` — динамически регистрируют `185 Гц` (`id=8`) и любые кастомные DTBO-частоты (`195+ Гц` → `id=9+`).
  - `OplusRefreshRateConfigs.getDefaultRateId`, `PickRefreshRateData.getPickPreferredId`, `getWindowPreferredModeId`, `forceMaxRefreshRateSettings`, `adjustRefreshForDefaultMax`, `getMaxRateIdInLimit144` — глобально применяют выбранную частоту во всех приложениях (кроме AOD 30 Гц и камеры).
  - `SettingsObserver.updatePeakRefreshRate` и `resetMinRefreshRate` — удерживают `peak_refresh_rate` / `min_refresh_rate` в синхроне с выбранным режимом.
  - `OplusRefreshRatePolicyImpl.getLauncherRateId`, `setHighTemperatureStatus` и `OplusRefreshRateCore.updateVoteLocked` — убирают сбросы на свайпах/в поиске (`40/85/90`), поднимают термальный порог до `45.0 °C` с минимумом `120 Гц` (аварийный сток `≥ 50.0 °C`) и устраняют скачки яркости.
  - `DdicOverclockController` и `OPlusExternalRefreshRateManager` (строго только на OnePlus 16 `panel_id == 5c 04 00`) — применяют `P22 0xD8 = 00 dd 00 10 24 1a 15` (`199.7 Гц / 5.008 мс`), восстанавливают после пробуждения (`350 / 750 / 1400 мс`) и ставят `TouchIdle` на паузу на время активного 200 Гц.
- **`com.android.settings` (`Settings.apk`)**:
  - Динамически наполняет выпадающий список из `Display.getSupportedModes()` (+ `200 Гц` на OP16 `AA688`), возвращает реальный `maxDrmHz` в `getExtremeRefreshLevelRate()` и поддерживает ColorOS 16 без подменю.

---

## Сборка из исходников

Требуются **JDK 11+** и **Android SDK** (`aapt2`, `d8`, `zipalign`, `apksigner`, `android.jar`). Укажите свои пути в `build.sh` и выполните:

```bash
./build.sh
```

---

## История изменений

- **v2.0** — Универсальная поддержка **OnePlus 15 и OnePlus 16**: динамический автодетект аппаратных и DTBO-частот (`120/144/165` на сток OP15, `185/195+ Гц` на OC DTBO OP15 через `OplusRefreshRateUtils`, `120/144/165/185/200 Гц` на OP16 `AA688`), поддержка ColorOS 16 без подменю, локализация `Гц`/`Hz`.
- **v1.7** — Поднят порог термального сброса частоты до `45.0 °C` (откат `< 43.5 °C`), жёсткий минимум `120 Гц`, аварийный стоковый клапан при `≥ 50.0 °C`.
- **v1.6** — Точная настройка DDIC OC OP16 с `0xDC` (`4.986 мс`) на `0xDD` (`5.008 мс` / `199.7 Гц`, выше DT-лимита `transfer-time-us=5000 мкс`) → **0 пропусков кадров** за 4500+ кадров подряд в `UFO Hz Test`.
- **v1.5** — Учёт живого `PRIORITY_HIGH_TEMPERATURE` в `updateVoteLocked` (убраны скачки `120 ↔ 200 Гц` при нагреве).
- **v1.4** — Хуки `getLauncherRateId` и `OplusRefreshRateCore.updateVoteLocked` (`40/85/90`): убраны скачки яркости `185 → 165 → 185 Гц` на свайпе вверх и в Google Поиске.
- **v1.3** — Пауза `TouchIdle` (`OPlusExternalRefreshRateManager`) на 200 Гц + возврат стоковых байт эмиссии `b5/b6 = 1a 15` (убраны скачки яркости `60 ↔ 200 Гц`).
- **v1.2** — Системлесс-разгон DDIC до `200 Гц` (`DdicOverclockController`, автовосстановление `350/750/1400 мс`), строго ограниченный панелью OP16 `AA688` (`panel_id = 5c 04 00`).
- **v1.1** — Исправлен откат 120 / 144 / 165 Гц на 60 Гц через хуки `SettingsObserver`.
- **v1.0** — Первый релиз.

---

## Лицензия

MIT
