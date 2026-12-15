# UiShowcase — витрина RedUI

Мод показывает все возможности UI-фреймворка **RedUI** (см.
[docs/MODDING.md, раздел 11.0](../../docs/MODDING.md#110-redui--ui-фреймворк-для-модов)).
Это тот же код, что создаёт шаблон **«Панель UI»** в приложении.

* `UiShowcase.cs` — исходник: сам мод сверху, библиотека RedUI в конце файла.
* `UiShowcase.dll` — собранный плагин BepInEx (компиляция против interop-сборок игры).

## Что внутри

Плавающая кнопка **MOD** (её можно перетащить) открывает окно. Окно
перетаскивается за заголовок, сворачивается и закрывается.

| Вкладка | Виджеты |
|---|---|
| Основное | `Switch`, `Checkbox`, `Slider`, `Stepper` (с автоповтором), `Dropdown`, `TextField` (клавиатура Android), кнопки → `Toast`, `Confirm`, `ShowDialog`, `Progress` |
| Список | `BeginScroll/EndScroll`: 60 строк, листание пальцем с инерцией |
| График | `KeyValue`, `LineChart` (обновляется раз в секунду), `BarChart` |
| Вид | `Segmented` для темы (Тёмная / Империя / Светлая), размер UI (`UserScale`), шрифт игры (`UseGameFont`), `Badge` |

В `Load()` вызывается `RedUI.InstallInputBlock(...)`: пока палец на окне
мода, игра не получает нажатия (кнопки, карта, камера).

## Установка

Скопировать `UiShowcase.dll` в `BepInEx/plugins` (FusionCore:
`/storage/emulated/0/FusionCore/com.SKGames.OurEmpireRemake/BepInEx/plugins/`)
и запустить игру. В `LogOutput.log` должны появиться строки:

```
[Info   :UiShowcase] [UiShowcase] loaded
[Info   :    RedUI] [RedUI] блокировка ввода: патчей 3/3
[Info   :Il2CppInterop] Registered mono type UiShowcase.ModPanel in il2cpp domain
```

## Пересборка

```powershell
$refs = Get-ChildItem "app\src\main\assets\refs" -Filter *.dll | ForEach-Object { "--ref"; $_.FullName }
$a = @("pc-backend\bin\Release\net8.0\RedModCompiler.dll", "compile",
       "--in", "examples\UiShowcase\UiShowcase.cs",
       "--out", "examples\UiShowcase\UiShowcase.dll", "--name", "UiShowcase") + $refs
& dotnet @a
```

Статус: собирается без ошибок; на устройстве ещё не проверялся.
