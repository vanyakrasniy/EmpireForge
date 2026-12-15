# UI Inspector — «что патчить?»

Отладочный мод: тапаешь по любому элементу интерфейса игры и видишь его
свойства, компоненты и **поле в коде игры, которое на него ссылается**.

Собран под Our Empire Remake (Unity 6000.3.23f1, IL2CPP, BepInEx 6).

## Установка

1. Приложение EmpireForge → **Настройки → Отладка → UI Inspector (debug)**.
   Мод `UiInspector` появится в списке модов вместе с готовым DLL.
2. Открыть мод → **Экспорт DLL** (⤓) → сохранить `UiInspector.dll`.
3. Положить в `BepInEx/plugins` загрузчика.
4. В `BepInEx.cfg`:

```ini
[Logging]
UnityLogListening = false
```

## Использование

* В игре слева снизу кнопка **UI** — включает режим инспектора.
* Тап по элементу → панель с данными:

```
NAME: MUI_P_Bar_Gold_Txt
path: Canvas_UI/TopBar/Gold/Text
active: True   layer: 5
rect: 120 x 34   pos: -60, 0
anchors: min 0,0  max 1,1  pivot 0.5,0.5
components: RectTransform  Text  CanvasRenderer
TEXT: "41500"
fontSize: 26   align: MiddleCenter   raycast: False
color: RGBA(255,230,140,255)
----------------------------------------
REF: GamePlayScr.MUI_P_Bar_Gold_Txt  (Text)
CODE? GamePlayScr.MUI_P_Bar_Gold_Txt  (Text)  score=100
```

* **REF** — поле игрового класса, ссылающееся на объект. Это точный ответ.
* **CODE?** — похожие имена полей/свойств (для объектов, созданных кодом).
* **Parent** — вверх по иерархии.
* **Log again** — повторить вывод в `BepInEx/LogOutput.log`.
* **Exit** — выход из режима (управление возвращается игре).

Во время инспекции `EventSystem` игры отключён, поэтому тапы не нажимают
кнопки игры.

## Конфиг

`BepInEx/config/com.redmod.uiinspector.cfg`

```ini
[General]

## Показывать кнопку UI и режим инспектора
# Setting type: Boolean
# Default value: true
Enabled = true
```

## Ограничения

* Находит только прямые ссылки в полях игровых MonoBehaviour. Объекты,
  созданные кодом «на лету», покажут `REF: прямых ссылок ... нет`.
* Ищутся только `Text`, `Image`, `RawImage` (у них есть прямоугольник
  на экране). Кнопка `Button` находится через родителя/соседей.
* Мод ничего не меняет в игре — только читает и пишет лог.
