# Android touch controls in 1.7

Open the small sliders button in the upper-left corner of the game. The game
pauses while the touch settings or layout editor are open. Closing them restores
the previous pause state, including when opened from the pause menu.

New installations use the fixed gamepad. It keeps ABXY, the D-pad or stick,
shoulders and SKIP available during gameplay and menus. SKIP uses the active
intro command when present. Hold A in chat to type, then release and press it
again to send. A normal A press outside typing no longer emits a typing key.
The right stick moves the virtual cursor independently of touches on buttons.
The cursor resets when leaving a scene.

Select **Adaptive** to follow the current game state. Both existing adaptive
and fixed profiles survive updates. The ticket machine and active minigames
use full controls. Hidden and fully transparent panels do not select a mode.
In adaptive mode the following layouts apply.

- Exploration: horizontal movement and one contextual interaction action.
  Scenes with vertical player movement keep four directions.
- Dialogue: movement and controller buttons disappear; use the game's original
  clickable speech bubbles and choices. An optional Next button is available.
  Background speech does not disable walking.
- Phone: tap the original chat interface directly. Hold its text field or the
  contextual Type button to compose a message. Sending requires a separate tap.
- Rhythm: four wide pads generate the configured keyboard events, supporting
  both rhythm implementations. Other minigames and binoculars retain the full
  controller layout for compatibility.
- Menus: keep direct touch and a compact Back action.
- Opening cutscenes: a dedicated Skip intro button sends the original skip
  command from the first available frame, including on a first Android launch.
  The bedroom's embedded main menu is detected separately from walking.

Language selection uses its complete popup list. In the main menu Android
applies the selected language without restarting and clears localized story
caches before the next play session.

The settings offer opacity (15–90%), size (75–140%), left-handed mirroring,
automatic/stick/four-direction/horizontal movement, optional dialogue Next,
manual full-controller or rhythm modes, and a visibility switch. The sliders
button stays reachable when touch controls are manually hidden.

**D-pad spacing** changes the distance between arrow centers in steps of 5%
from 100% to 200%. The setting applies to the cross and the horizontal pair.
Both appear in the live preview. It leaves button size and analog sticks
unchanged. Newly created and older profiles start at 150% unless a saved
spacing exists. Select 100% to restore the previous distance. The layout
keeps the movement group within the safe area, limiting spacing if necessary.

**Move controls** opens a paused preview. Drag movement, action, auxiliary,
scroll-stick or rhythm groups. Done saves; Cancel restores previous positions;
Reset positions resets only the previewed mode. Losing focus or resizing ends the current drag. Pending settings writes exclude unconfirmed preview positions. Choose Full controller or Rhythm
before opening the editor to configure those layouts. Positions are normalized
to the safe viewport, mirrored for left-handed mode and bounded after resizing.

A connected Bluetooth/USB gamepad hides the entire touch overlay, including its
toolbar. Disconnecting restores the selected layout and preferences. Touch events
do not register a connected gamepad. Hotplug, scene changes and focus loss release
all owned buttons, axes and held typing input; previously owned touch releases
remain consumed across layout changes.

Preferences are saved atomically to `user://touch_controls.cfg`. Old opacity and
stick preferences migrate. The ZIP backup/import and developer backup helper now
include this file, in addition to game input bindings in `input.res`. No root is
required by the APK.

## Настройка крестовины в 1.7

В меню с ползунками под **Размером кнопок** находится **Расстояние между
стрелками**. На предпросмотре видны крестовина и пара «влево / вправо».
По умолчанию стрелки раздвинуты до 150%. Прежнее расстояние соответствует
100%, максимум равен 200%, шаг равен 5%. Значение сохраняется отдельно для
всех режимов сразу. Размер кнопок и работа аналогового стика не меняются.
У края экрана группа сдвигается внутрь, чтобы все стрелки оставались доступны.

## Проверка версии 1.6

На Godot 4.1.4 и 4.8 прошли по 420 проверок с параметром `--patched-pck`.
Для проверки без ресурсов игры опустите этот параметр. Подробности и границы
проверки приведены в [отчёте](TEST_RESULTS.ru.md).

## История проверки версии 1.4

Production overlay прошёл 353 проверки в изолированном проекте нативного Android
Godot 4.8 (`--headless`) и в движке Godot 4.1.4 из установленного тестового APK,
без оригинальных игровых ресурсов. Проверки охватывают
выбор режима, фактическое состояние переписки и реплик, события клавиш ритма,
мультитач, уход/возврат пальца, отпускание на смене режима, симуляцию подключения
геймпада, размеры экрана/кнопок, зеркальную раскладку, сохранение/миграцию настроек,
редактор и восстановление паузы. Команда:

```sh
python tools/check_touch.py --godot /path/to/godot
```

Для Android-native executable добавьте `--android-libs /path/to/native/libraries`.
Для проверки именно движка из APK можно создать синтетический PCK:

```sh
python tools/check_touch.py --probe-pack build/touch-runtime-probe.pck
```

Он предназначен только для отдельного QA-пакета с изолированными данными.
Инструмент сам ничего не устанавливает и не заменяет. При проверке на телефоне
исходный PCK отдельной тестовой игры был временно сохранён и затем восстановлен.
Результат Android runtime: `TOUCH TESTS PASSED: 353 assertions; runtime
4.1.4-stable (official)`.
Тестовые сохранения изолированы от игры. Проверка не требует root или управления
телефоном. Набор ресурсов игры и Android engine в APK остаются прежними (Godot
4.1.4); headless-проверка на 4.8 не заменяет проверку установленной игры на 4.1.4.
В ходе проверки на 4.1.4 обнаружены и заменены недоступные в нём методы
`Vector2.min/max`, из-за которых в 1.2/1.3 не загружался весь InputLoader.
Добавлены проверки границ расположения и меню, встроенного в игровую сцену.

На реальном экране подтверждены загрузка нового overlay и работа кнопки пропуска
вступления, выбор языка без перезапуска, регулировка непрозрачности и
перетаскивание кнопок с отменой изменения. Физическое Bluetooth/USB-подключение контроллера и прохождение каждой
мини-игры пока не подтверждены. Полная раскладка остаётся доступной в настройках.
В GitHub новый релиз автоматически не опубликован.
