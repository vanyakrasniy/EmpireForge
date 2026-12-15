# EconomyEditor — редактор экономики для Our Empire Remake

Мод-плагин BepInEx 6 (IL2CPP) с плавающей кнопкой **MOD** и панелью,
где золото / провизия / рекруты меняются кнопками (без клавиатуры).

## Что делает

1. При старте игры добавляет в сцену свой `MonoBehaviour` с `OnGUI`.
2. Слева сверху появляется кнопка **MOD** — тап открывает/закрывает панель.
3. **Scan** находит:
   - `GamePlayScr` и его `Data_Game`;
   - игрока по массиву `Ctrs_isPlayer`;
   - индексы в `Ctrs_Int_Variables` / `Ctrs_Float_Variables`, где лежат
     золото, провизия и рекруты — сравнивая значения с текстом верхней
     панели игры (`MUI_P_Bar_Gold_Txt` и т.д.).
4. Кнопки `-10000 / -1000 / -100 / +100 / +1000 / +10000` меняют значение
   прямо в массиве игры.
5. `Idx-10 / Idx-1 / Idx+1 / Idx+10` — ручная правка индекса, если
   автоопределение ошиблось.
6. `Log all` пишет первые 300 значений массивов игрока в лог BepInEx —
   по нему можно точно найти нужный индекс.
7. `Flag probe` — диагностика флагов: пишет в лог ID флага страны,
   `sprite.rect`, размер/формат/`isReadable` текстуры; если текстура отдельная
   и читаемая — красит её в маджентовый (перезапуск игры восстанавливает).

## Установка

1. Скомпилировать `EconomyEditor.cs` в приложении (или на ПК) → получится
   `EconomyEditor.dll`.
2. Положить DLL в папку плагинов загрузчика:
   `BepInEx/plugins/EconomyEditor.dll` (в FusionCore / BepInEx Android Launcher).
3. В `BepInEx.cfg` обязательно:
   ```ini
   [Logging]
   UnityLogListening = false
   ```
   (иначе Unity 6000.3 падает на `Application::SetLogCallbackDefined`).
4. Запустить игру, загрузить сохранение, нажать **MOD**.

## Что смотреть в логе

```
[EconomyEditor] plugin loaded
[EconomyEditor] ClassInjector OK          <- инъекция типа работает
[EconomyEditor] overlay added: True
[EconomyEditor] Awake called (component alive)
[EconomyEditor] first OnGUI, screen 2712x1220
[EconomyEditor] player 0 | G 1234/57 | P ... | R ...
```

Если после `plugin loaded` нет `ClassInjector OK` — в логе будет
`ClassInjector FAILED: ...`, значит на этой сборке Unity 6.3 инъекция
управляемых типов не работает, и нужен запасной вариант UI на uGUI/Harmony.

Если есть `Awake called`, но нет `first OnGUI` — `OnGUI` не вызывается,
нужен другой способ рисования.

## Ограничения этой сборки Unity

В игре вырезаны `GUI.Button`, `GUILayout.*` (остались только `GUI.Box`,
`GUI.Label`, `GUILayout.Width/Height`), поэтому кнопки нарисованы как
`GUI.Box` + обработка `Event.current` (тап по прямоугольнику).

## Автор

EmpireForge
