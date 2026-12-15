# Гайд по написанию модов для Our Empire Remake

Полное руководство: как устроен мод, какой синтаксис C# поддерживается, как
работать с IL2CPP-типами игры, что можно и что нельзя в этой сборке Unity,
как отлаживать и устанавливать.

Версия игры: **Our Empire Remake** (`com.SKGames.OurEmpireRemake`)
Unity **6000.3.23f1**, **IL2CPP**, `arm64-v8a`, metadata v39.
Загрузчик: **BepInEx 6 (IL2CPP)** через FusionCore / BepInEx Android Launcher.

---

## Содержание

1. [Что такое мод здесь](#1-что-такое-мод-здесь)
2. [Быстрый старт](#2-быстрый-старт)
3. [Как компилировать](#3-как-компилировать)
4. [Структура мода и mod.json](#4-структура-мода-и-modjson)
5. [Синтаксис C#: что поддерживается](#5-синтаксис-c-что-поддерживается)
6. [Правила IL2CPP-мода](#6-правила-il2cpp-мода)
7. [BepInEx API](#7-bepinex-api)
8. [Unity API: что доступно](#8-unity-api-что-доступно)
9. [API игры (Assembly-CSharp)](#9-api-игры-assembly-csharp)
10. [Экономика: проверенные индексы](#10-экономика-проверенные-индексы)
11. [Свой UI: IMGUI и его ограничения](#11-свой-ui-imgui-и-его-ограничения)
12. [Harmony: патчи методов](#12-harmony-патчи-методов)
13. [Флаги: что реально можно](#13-флаги-что-реально-можно)
14. [Ограничения этой сборки Unity](#14-ограничения-этой-сборки-unity)
15. [Отладка и логи](#15-отладка-и-логи)
16. [Установка в игру](#16-установка-в-игру)
17. [Типичные ошибки](#17-типичные-ошибки)
18. [Чек-лист перед публикацией](#18-чек-лист-перед-публикацией)

---

## 1. Что такое мод здесь

Мод — это **одна DLL** (`.dll`), скомпилированная как библиотека C# и
загружаемая BepInEx 6 внутрь процесса игры.

```
Source.cs  ──(Roslyn)──►  MyMod.dll  ──►  BepInEx/plugins/MyMod.dll
```

Главное отличие от обычных Unity-модов: игра собрана на **IL2CPP**. В ней нет
Mono-сборок, поэтому:

* компилировать надо против **interop-сборок** (`Assembly-CSharp.dll`,
  `Il2Cppmscorlib.dll`, `UnityEngine*.dll`), сгенерированных Cpp2IL +
  Il2CppInterop из `libil2cpp.so` именно этого билда;
* в коде используются типы `Il2Cpp...` (см. [раздел 6](#6-правила-il2cpp-мода));
* мод обязан быть плагином BepInEx (`[BepInPlugin] : BasePlugin`).

В APK приложения уже встроены 52 нужные сборки (`assets/refs`), поэтому
ничего вручную искать не нужно.

---

## 2. Быстрый старт

Минимальный рабочий мод:

```csharp
using BepInEx;
using BepInEx.Unity.IL2CPP;
using UnityEngine;

namespace MyMod
{
    [BepInPlugin("com.example.mymod", "My Mod", "1.0.0")]
    public class ModEntry : BasePlugin
    {
        public override void Load()
        {
            Log.LogInfo("[MyMod] загружен");

            // Свой MonoBehaviour с OnGUI/Update:
            AddComponent<MyOverlay>();
        }
    }

    public class MyOverlay : MonoBehaviour
    {
        // ВАЖНО: конструктор с IntPtr обязателен для инжектированных типов.
        public MyOverlay(System.IntPtr ptr) : base(ptr) { }

        private void Awake()
        {
            // Не использует Unity Debug.Log — его не видно при UnityLogListening=false.
            BepInEx.Logging.Logger.CreateLogSource("MyMod")
                .LogInfo("[MyMod] Awake");
        }

        private void Update()
        {
            // вызывается каждый кадр
        }

        private void OnGUI()
        {
            GUI.Box(new Rect(20, 20, 200, 40), "Привет из мода");
        }
    }
}
```

Что здесь важно:

* `[BepInPlugin(guid, name, version)]` — обязателен, `guid` уникален.
* `BasePlugin.Load()` вызывается **до** загрузки игровой сцены.
* `AddComponent<T>()` сам регистрирует тип в IL2CPP. Конструктор
  `(IntPtr) : base(ptr)` — обязателен.
* `Log` — это `ManualLogSource` плагина; пишет в лог BepInEx.

---

## 3. Как компилировать

### В приложении (телефон)

1. «+» → создать мод → откроется `Source.cs`.
2. Написать код.
3. Нажать ▶ (Скомпилировать).
4. Нажать ⤓ (Экспорт DLL) → сохранить `MyMod.dll`.

Режимы компиляции (Настройки):

| Режим | Где | Когда использовать |
|---|---|---|
| `DEVICE` | Roslyn WASM в WebView, офлайн | нет ПК под рукой |
| `PC` | HTTP к `pc-backend` на ПК | быстро и стабильно |
| `AUTO` | сначала DEVICE, потом PC | по умолчанию |

### На ПК (CLI)

```powershell
cd <папка проекта>

# ссылки на все interop-сборки
$refs = Get-ChildItem "app\src\main\assets\refs" -Filter *.dll |
        ForEach-Object { "--ref"; $_.FullName }

$a = @("pc-backend\bin\Release\net8.0\RedModCompiler.dll",
       "compile",
       "--in", "examples\MyMod\MyMod.cs",
       "--out", "examples\MyMod\MyMod.dll",
       "--name", "MyMod") + $refs

& dotnet @a
# OK -> examples\MyMod\MyMod.dll (12345 bytes)
```

### HTTP-сервер (для режима PC)

```powershell
cd pc-backend
dotnet run -- serve --port 5005
```

В настройках приложения: `http://<IP-ПК>:5005`.

### Что делает компилятор

* Roslyn **4.9.2** → язык **C# 12**;
* `OutputKind = DynamicallyLinkedLibrary`, `OptimizationLevel = Release`;
* `allowUnsafe = true`;
* если среди ссылок есть `Il2Cppmscorlib.dll` — ядром берётся
  **.NET 6 reference set**, поэтому DLL ссылается на `System.Runtime 6.0`
  и грузится в BepInEx (а не требует .NET 8);
* предупреждение `CS1701` намеренно скрыто (безобидное несовпадение 6.0/8.0).

---

## 4. Структура мода и mod.json

Один мод = одна папка:

```
mods/MyMod/
├─ mod.json        метаданные
├─ Source.cs       исходник (ровно один файл)
└─ MyMod.dll       результат компиляции
```

`mod.json`:

```json
{
  "name": "My Mod",
  "version": "1.0.0",
  "author": "you",
  "assemblyName": "MyMod",
  "entryType": "",
  "enabled": true
}
```

* `assemblyName` — имя DLL и имя сборки; должно совпадать с `--name`.
* `enabled` — флаг в списке модов (влияет только на UI приложения, не на игру).

### Зависимости, конфликты, версия игры, приоритет

Необязательные поля:

```json
{
  "requires": ["CoreLib>=1.2", "RedUI"],
  "conflicts": ["OldHud", "Cheats<2.0"],
  "game": ">=1.4, <2",
  "priority": 10
}
```

* `requires` — моды, без которых этот не работает. `conflicts` — моды, с которыми
  он несовместим. Можно писать и объектом: `{"CoreLib": ">=1.2"}`. Мод ищется
  по имени папки, `name` или `assemblyName`, без учёта регистра. Лучше указывать
  `assemblyName`, потому что в нём нет пробелов.
* Условие на версию: `>=1.2`, `<2`, `=1.3.0`, `!=1.5`, `1.4` или `1.4.x` (любая 1.4.*).
  Условия через запятую должны выполняться все. Пустое условие подходит к любой версии.
* `game` — версии игры (versionName установленного APK). Если версия не подходит,
  приложение предупреждает, но мод всё равно ставит.
* `priority` — порядок загрузки, по умолчанию 0. Мод с большим приоритетом грузится
  позже и перекрывает остальные. Зависимости грузятся раньше зависящих модов при
  любом приоритете. У текстур паков приоритет меняется в списке модов: нажмите на
  «приоритет N».

Если не хватает зависимости, она не той версии, есть включённый конфликтующий мод
или зависимости образуют цикл, мод не копируется в игру, а в списке под ним видна
причина. При конфликте не ставятся оба мода.

Текстур паки ставятся в `RedModTextures/packs/<номер>_<id>` в порядке загрузки.
Если два пака меняют спрайты одного атласа, атлас верхнего пака собирается поверх
нижнего, и замены обоих сохраняются. Если они меняют один и тот же спрайт,
побеждает пак с большим приоритетом, а у нижнего в списке появится пометка.

Порядок загрузки C#-плагинов определяет сам BepInEx по атрибуту `[BepInDependency]`
в коде. `requires` его не меняет и только не даёт поставить мод без зависимости.

**Один мод — один `.cs` файл.** Разбивать на несколько файлов нельзя; если
хочется структуры — используйте несколько классов/`partial`-классов в одном
файле или вложенные типы.

---

## 5. Синтаксис C#: что поддерживается

Компилятор — Roslyn 4.9.2, поэтому доступен **C# 12**.

### Поддерживается

```csharp
// file-scoped namespace
namespace MyMod;

// using, в т.ч. alias
using System;
using System.Collections.Generic;
using UnityEngine;
using UI = UnityEngine.UI;

// классы, интерфейсы, структуры, enum
public class A { }
public interface IB { }
public struct S { public int X; }
public enum E { One, Two }

// дженерики
public class Box<T> { public T Value; }

// records
public record Point(int X, int Y);

// primary constructors (C# 12)
public class Service(string name) { public string Name => name; }

// collection expressions (C# 12)
int[] arr = [1, 2, 3];
List<int> list = [4, 5];

// паттерн-матчинг, switch-выражения
string Kind(int n) => n switch
{
    0 => "zero",
    > 0 => "plus",
    _ => "minus"
};

// raw string literals, интерполяция
string name = "Ivan";
string json = $$"""{"name":"{{name}}"}""";

// локальные функции, лямбды, замыкания
int Twice(int x) { int F() => x * 2; return F(); }

// nullable-аннотации (по желанию)
#nullable enable
string? maybe = null;

// unsafe разрешён (но для интеропа не нужен)
unsafe { int* p = null; }

// async/await синтаксически доступен
```

### Не поддерживается / запрещено

| Что | Почему |
|---|---|
| `dynamic` | на IL2CPP не работает |
| `#if UNITY_ANDROID`, `#if UNITY_IL2CPP`, `#if DEBUG` | **символы препроцессора не заданы**; все такие ветки будут выключены |
| несколько `.cs` файлов | мод компилируется из одного `Source.cs` |
| top-level statements | технически соберётся, но точка входа не нужна; используйте `BasePlugin` |
| сторонние NuGet-пакеты | их нет в наборе ссылок |
| `System.Text.Json`, `System.Net.Http`, `System.Xml.Linq` и т.п. | могут скомпилироваться (net6 refs), но **в IL2CPP-рантайме игры их нет** → падение при вызове |
| рефлексия по произвольным типам | ограничена IL2CPP-стриппингом |
| `Task.Run` с обращением к Unity API | Unity API только в главном потоке |

### Пространства имён, которые реально есть

```csharp
using System;                       // базовые типы (включая Math)
using System.Collections.Generic;   // List<T>, Dictionary<K,V>
using System.Text;                  // StringBuilder
using System.Linq;                  // есть в Il2CppSystem.Core, но лучше циклы
using BepInEx;
using BepInEx.Logging;
using BepInEx.Unity.IL2CPP;
using HarmonyLib;
using Il2CppInterop.Runtime;
using Il2CppInterop.Runtime.Injection;
using Il2CppInterop.Runtime.InteropTypes.Arrays;
using Il2CppSystem.Collections.Generic; // для полей игры (List<T>)
using UnityEngine;
using UnityEngine.UI;
```

Правило: **если тип не встречается в `Assembly-CSharp.dll` или в списке
`assets/refs` — его, скорее всего, нет в рантайме.**

---

## 6. Правила IL2CPP-мода

### 6.1. Типы игры — это `Il2Cpp...`

Поля и методы игры возвращают не обычные .NET-типы, а обёртки Il2CppInterop:

| В игре | В моде |
|---|---|
| `int[]`, `float[]`, `bool[]` | `Il2CppStructArray<int>` и т.д. |
| `string[]` | `Il2CppStringArray` |
| `T[]` (ссылочные) | `Il2CppReferenceArray<T>` |
| `List<T>` | `Il2CppSystem.Collections.Generic.List<T>` |
| `object` | `Il2CppSystem.Object` |
| `Sprite`, `Text`, `Image` | те же имена, но из interop-сборки |

Индексация и присваивание работают как обычно:

```csharp
Il2CppStructArray<int> ids = game.Ctrs_ID_Of_Flag;
int flag = ids[player];
ids[player] = 123;               // запись меняет данные игры

Il2CppStringArray names = data.Ctrs_String_Variables[player];
string s = names[0];

Il2CppReferenceArray<Il2CppStructArray<int>> perCountry =
    data.Ctrs_Int_Variables;
var arr = perCountry[player];    // int[] игрока
arr[0] = 999999;                 // изменение применяется сразу
```

Создание массивов:

```csharp
var a = new Il2CppStructArray<int>(10);
var sa = new Il2CppStringArray(10);
```

### 6.2. Строки

`string` маршалится автоматически:

```csharp
string t = textComponent.text;   // обычная C#-строка
textComponent.text = "готово";
```

`Il2CppStringArray[i]` тоже возвращает обычный `string`.

### 6.3. `null` и сравнения

Обёртки переопределяют `==`, поэтому проверки привычные:

```csharp
if (game == null) return;
if (game._Data == null) return;
```

### 6.4. Инжектированный `MonoBehaviour`

```csharp
public class MyOverlay : MonoBehaviour
{
    public MyOverlay(IntPtr ptr) : base(ptr) { }   // обязательно
}
```

Регистрация — через `AddComponent<T>()` (BepInEx сам вызовет
`ClassInjector.RegisterTypeInIl2Cpp`). Можно и вручную:

```csharp
Il2CppInterop.Runtime.Injection.ClassInjector
    .RegisterTypeInIl2Cpp<MyOverlay>();
```

На этом билде (проверено в игре):

```
[Info:Il2CppInterop] Registered mono type MyMod.MyOverlay in il2cpp domain
[Info:MyMod] Awake called
[Info:MyMod] overlay added: True
[Info:MyMod] first OnGUI, screen 2712x1220
```

То есть инъекция типов работает, несмотря на ошибку загрузчика
`GenericMethod::GetMethod not found` (она безвредна).

### 6.5. Поиск объектов сцены

```csharp
var game = UnityEngine.Object.FindFirstObjectByType<GamePlayScr>();
```

Работает, проверено. Если объекта нет (сцена ещё не загружена) — вернёт `null`,
поэтому ищите не в `Load()`, а по кнопке/в `Update()`.

Где API принимает `System.Type`, на самом деле нужен `Il2CppSystem.Type`:

```csharp
UnityEngine.Object.FindObjectsOfType(
    Il2CppInterop.Runtime.Il2CppType.Of<GamePlayScr>());
```

`FindFirstObjectByType<T>()` удобнее — тип указывается дженериком.

### 6.6. Делегаты и события uGUI

Il2CppInterop умеет маршалить делегаты:

```csharp
btn.onClick.AddListener(new Action(() => { /* ... */ }));
```

Синтаксис компилируется; на этом билде в рантайме не проверялся — тестируйте.

---

## 7. BepInEx API

```csharp
[BepInPlugin("com.example.mymod", "My Mod", "1.0.0")]
public class ModEntry : BasePlugin
{
    public override void Load()
    {
        Log.LogInfo("...");          // лог плагина
        Log.LogWarning("...");
        Log.LogError("...");

        AddComponent<MyOverlay>();   // компонент на глобальном GameObject

        // Конфиг (BepInEx/config/com.example.mymod.cfg)
        var cfg = Config.Bind("General", "Enabled", true, "Описание");
        bool enabled = cfg.Value;
    }
}
```

* `Paths.PluginPath` — папка плагинов.
* `Paths.ConfigPath`, `Paths.BepInExRootPath` — остальные пути.
* Логгер для компонента:
  `BepInEx.Logging.Logger.CreateLogSource("MyMod")`.

Жизненный цикл:

```
BepInEx стартует
  └─ ModEntry.Load()          ← игра ещё не загружена
      └─ AddComponent()
          └─ Awake()
              └─ Update() / OnGUI() каждый кадр (уже в игре)
```

---

## 8. Unity API: что доступно

В `assets/refs` лежат модули Unity. Реально используемые:

| Модуль | Что даёт |
|---|---|
| `UnityEngine.CoreModule` | `Object`, `GameObject`, `Transform`, `MonoBehaviour`, `Texture2D`, `Sprite` (только геттеры), `Rect`, `Color`, `Mathf`, `Screen`, `Time`, `Resources` |
| `UnityEngine.UI` | `Image`, `Text`, `Button`, `Canvas`, `RectTransform` |
| `UnityEngine.IMGUIModule` | `GUI`, `GUILayout`, `Event`, `GUIStyle` |
| `UnityEngine.UIModule` | `Canvas`, `CanvasGroup` |
| `UnityEngine.IMGUIModule` | IMGUI (сильно урезан, см. ниже) |
| `UnityEngine.InputLegacyModule` | `Input` (тапы мыши) |
| `UnityEngine.AndroidJNIModule` | JNI-мост |
| `UnityEngine.TextRenderingModule` | `Font` |
| `UnityEngine.ImageConversionModule` | только `EncodeToPNG/JPG` |
| `UnityEngine.AudioModule` | `AudioSource` и т.п. |

Удобные методы, которые точно есть:

```csharp
Vector3 v = transform.position;
float t = Time.deltaTime;
int w = Screen.width, h = Screen.height;
var go = new GameObject("MyMod");
UnityEngine.Object.DontDestroyOnLoad(go);

// ВНИМАНИЕ: параметр Type здесь — Il2CppSystem.Type, а не System.Type.
var arr = UnityEngine.Object.FindObjectsOfType(
    Il2CppInterop.Runtime.Il2CppType.Of<GamePlayScr>());
```

---

## 9. API игры (Assembly-CSharp)

В игре всего **69 типов**. Главные:

### `GamePlayScr` — «бог-класс» (MonoBehaviour)

```csharp
GamePlayScr game;

game._Data                     // Data_Game
game.Ctrs_isPlayer             // Il2CppStructArray<bool>  (кто игрок)
game.Ctrs_ID_Of_Flag           // Il2CppStructArray<int>   (флаг страны)
game.MUI_P_Bar_Gold_Txt        // UnityEngine.UI.Text
game.MUI_P_Bar_Provision_Txt   // UnityEngine.UI.Text
game.MUI_P_Bar_Recruits_Txt    // UnityEngine.UI.Text
game.Flag_Do_Return(int id)    // Sprite по ID флага
game.Country_do_change_flag(int countryId, int flagId)  // сменить флаг
game.News_Do_Return_Flag_Of_CountryOrOrganizzation(int, string) // Sprite
```

### `Data_Game` — все переменные мира

```csharp
Data_Game d;

d.Ctrs_Int_Variables      // Il2CppReferenceArray<Il2CppStructArray<int>>   по странам
d.Ctrs_Float_Variables    // Il2CppReferenceArray<Il2CppStructArray<float>> по странам
d.Ctrs_String_Variables   // Il2CppReferenceArray<Il2CppStringArray>        по странам
d.Ctrs_Diplomacy_Int_Variables
d.Ctrs_Events_Int_Variables
d.LandReg_Int_Variables   // по регионам
d.SeaReg_Int_Variables
d.Game_Int_Variables      // глобальные
```

### `Country`, `Region`, `Organization`

```csharp
Country c;
c.Ctr_IDOf_Country
c.Ctr_TiredOf_taxes
c.Ctr_Path_Regions_NumOf_Has
c.Octrs_Relations          // отношения с другими странами
c.Octrs_Has_War

Region r;
r.Divisions_Types
r.Buildings_Types

Organization o;
o.Org_ID_Of_Flag
```

**Важно:** у `Country` нет поля «золото». Деньги/провизия/рекруты лежат в
`Ctrs_Int_Variables[страна]`.

### Прочие классы

`MainMenuScr`, `MapInGameScr`, `MapInMenuScr`, `UIGameplayScr`,
`UIStorage_CRN_Scr`, `UIStorage_MUI_scr`, `UIStorage_UUI_Scr`,
`Storage_Colors_Scr`, `LanguageScr`, `TutorialScr`, `CountryIdentity`,
`CountryFormable`, `CountryRebellion`, `Data_Countries`, `Data_Scenario`,
`Data_System_Region`, `cPath`, `LastActionsBetween`, `NET_GameVersions`.

> Методы в interop-сборке — это заглушки с вызовом `il2cpp_runtime_invoke`,
> тел методов там нет. Поэтому «что делает метод» узнаётся только запуском.

---

## 10. Экономика: проверенные индексы

На реальном устройстве (два разных сохранения, игроки 11 и 4) подтверждено:

```
Ctrs_Int_Variables[player][0] = золото
Ctrs_Int_Variables[player][1] = провизия
Ctrs_Int_Variables[player][2] = рекруты
```

Игрок определяется так:

```csharp
var flags = game.Ctrs_isPlayer;
int player = -1;
for (int i = 0; i < flags.Length; i++)
    if (flags[i]) { player = i; break; }
```

Чтение/запись:

```csharp
var arr = game._Data.Ctrs_Int_Variables[player];

long gold = arr[0];
arr[0] = (int)(gold + 10000);
```

Мод `examples/EconomyEditor` делает это через UI и умеет:
* `Scan` — найти игрока и индексы, сверив с текстом верхней панели;
* кнопки `±100 / ±1000 / ±10000`;
* `Idx±1 / Idx±10` — ручной подбор индекса;
* `Log all` — выгрузить 300 значений в лог.

---

## 11. Свой UI: IMGUI и его ограничения

> **Коротко:** берите **RedUI** ([11.0](#110-redui--ui-фреймворк-для-модов)) —
> готовый фреймворк с окнами, вкладками, слайдерами, полем ввода, прокруткой,
> диалогами и графиками. Разделы 11.1–11.5 объясняют, на чём он построен.

### 11.0. RedUI — UI-фреймворк для модов

RedUI — одна библиотека на C# (`app/src/main/assets/snippets/RedUI.cs`),
которая дописывается **в конец** файла мода. Собрана только из того, что
осталось в IMGUI этой сборки, и проверена компиляцией против interop-сборок
игры. Рабочий пример: [examples/UiShowcase](../examples/UiShowcase/README.md).

**Как подключить**

* новый мод: «+» → шаблон **«Панель UI»** — сразу окно на RedUI;
* в существующий мод: «Вставить код» → **«RedUI: добавить / обновить
  библиотеку»**. Библиотека встанет в конец файла, в начало — `using RedModUI;`.
  Повторный выбор обновляет библиотеку до версии из приложения;
* любой сниппет «RedUI: …» сам добавит библиотеку, если её нет.

Ограничение: файл мода не должен использовать file-scoped namespace
(`namespace X;`), потому что RedUI — отдельный блок `namespace RedModUI { }`.

**Каркас**

```csharp
using RedModUI;

public class ModPanel : MonoBehaviour
{
    public ModPanel(IntPtr ptr) : base(ptr) { }

    private Vector2 _fab = new Vector2(60f, 600f);
    private readonly WindowState _win = new WindowState("Мой мод", 300f, 80f, 560f, 460f);
    private bool _on;
    private float _power = 1f;

    private void OnGUI()
    {
        RedUI.Begin();                                   // всегда первым

        if (RedUI.FloatingButton(ref _fab, "MOD"))       // перетаскиваемая кнопка
            _win.Open = !_win.Open;

        if (RedUI.Window(_win))                          // окно: тащить, свернуть, закрыть
        {
            var L = new UILayout(_win.Content, 10f);     // вертикальная раскладка
            _on = RedUI.Switch(L.Next(40f), "Включено", _on);
            _power = RedUI.Slider(L.Next(52f), _power, 0f, 10f, "Сила", "0.0");
            if (RedUI.Button(L.Next(48f), "Применить", ButtonKind.Primary))
                RedUI.Toast("Готово!");
        }

        RedUI.End();                                     // всегда последним
    }
}
```

В `Load()` плагина желательно включить блокировку ввода игры:

```csharp
RedUI.InstallInputBlock("com.example.mymod.input");
```

**Координаты.** `Begin()` вписывает экран 1280×720 по меньшей стороне: высота
экрана `RedUI.H` ≈ 720 единиц, ширина `RedUI.W` зависит от пропорций
(на 2712×1220 ≈ 1600). Всё — включая текст — масштабируется через
`GUI.matrix`, поэтому размеры пишутся один раз и одинаковы на любом телефоне.
`RedUI.Anchor(1f, 0f, 200f, 60f, -20f, 20f)` — прямоугольник у правого верхнего
края. `RedUI.UserScale` — общий множитель размера (настройка «размер UI»).

**Виджеты** (все возвращают новое значение или `true` по тапу):

| Вызов | Что это |
|---|---|
| `Button(r, text, kind, enabled)` | кнопка; `ButtonKind.Primary/Secondary/Danger/Success/Ghost`, анимация нажатия |
| `IconButton(r, texture, text)` | кнопка с картинкой |
| `FloatingButton(ref pos, text, size)` | круглая кнопка-лаунчер, перетаскивается пальцем |
| `Switch(r, label, value)` | переключатель с анимацией |
| `Checkbox(r, label, value)` | чекбокс с галочкой |
| `Segmented(r, index, options)` | сегменты (радио-группа в строку) |
| `Tabs(r, index, tabs)` | вкладки с подчёркиванием |
| `Slider(r, v, min, max, label, format)` / `SliderInt` | слайдер **с перетаскиванием** |
| `Stepper(r, v, step, min, max)` | `[−] 1000 [+]`, удержание — автоповтор |
| `Dropdown(r, index, options)` | выпадающий список (поверх всего) |
| `TextField(r, text, placeholder, numeric)` / `IntField` | поле ввода: **системная клавиатура Android**, на ПК — клавиатура |
| `Progress(r, t, text, color)` | полоса прогресса, плавная |
| `Window(state)` | окно; `state.Content` — область содержимого |
| `Panel(r, title)` | простая панель, возвращает область содержимого |
| `BeginScroll(state, view, contentH)` … `EndScroll(state)` | прокрутка пальцем с инерцией |
| `LineChart(r, values)` / `BarChart(r, values, labels)` | графики |

**Текст и графика**

| Вызов | Что это |
|---|---|
| `Text(r, s, size, color, align, middle, wrap)` | текст любого размера и цвета; `Align.Left/Center/Right` |
| `Title`, `Hint`, `KeyValue(r, "Золото", "41.5K")`, `Badge(pos, "NEW", color)` | готовые стили |
| `Measure(s, size)` | ширина текста |
| `Fill`, `RoundRect`, `Card`, `Shadow`, `Outline`, `Gradient` | прямоугольники, скругления, тени, градиенты |
| `Circle`, `Ring`, `Line(a, b, width, color)`, `Separator` | круги и линии под любым углом |
| `Image(r, texture)` / `Image(r, sprite)` | картинки; спрайт — только не из атласа |
| `MakeTex(w, h, (x, y) => alpha)` / `MakeTex(w, h, Color32[])` | своя текстура (иконки) |
| `UseGameFont()` | взять шрифт игры из любого `UI.Text` сцены |

**Диалоги и уведомления**

```csharp
RedUI.Toast("Сохранено");                              // всплывает сверху
RedUI.Toast("Ошибка", RedUI.T.Danger, 4f);
RedUI.Confirm("Удалить?", "Это нельзя отменить.", () => { /* да */ });
RedUI.ShowDialog("Выбор", "Что сделать?", new[] { "Отмена", "Мир", "Война" },
    i => { /* i — индекс кнопки, -1 — тап мимо */ });
```

Пока открыт диалог или выпадающий список, остальные элементы не реагируют.

**Темы.** `RedUI.T = Theme.Dark()` / `Theme.Empire()` (красно-золотая) /
`Theme.Light()`. Любой цвет и размер можно поменять: `RedUI.T.Accent =
RedUI.Hex("#4FC3F7"); RedUI.T.Radius = 4f;`. Помощники: `Hex`, `Alpha`,
`Shade(c, ±k)`, `Num(12345) → "12.3K"`.

**Свой виджет**

```csharp
private bool InfoCard(Rect r, string title)
{
    int id = RedUI.NextId();                 // ID — всегда, даже если не рисуем
    var hit = RedUI.Interact(id, r);         // Inside / Held / Pressed / Clicked / Active
    if (RedUI.IsRepaint)                     // рисуем только в Repaint
    {
        float p = RedUI.Anim(id, hit.Held ? 1f : 0f, 25f);   // плавная анимация
        RedUI.Card(r, RedUI.Shade(RedUI.T.PanelAlt, 0.1f * p), RedUI.T.Border);
        RedUI.Text(RedUI.Inset(r, 12f), title);
    }
    return hit.Clicked;
}
```

**Блокировка ввода игры.** Без неё палец, нажатый на окне мода, нажимает и
то, что под ним. RedUI делает это двумя способами:

* всегда: пока нажатие началось на элементе RedUI, выключает `EventSystem`
  игры (кнопки игры не срабатывают);
* `InstallInputBlock(id)` — точнее: Harmony-префиксы на `EventSystem.Update`,
  `CameraScr.Update` (камера/карта не двигается) и `ClickOnScr.Update`
  (тап по провинции). Под FusionCore RedUI сам направляет HOME в приватную
  папку игры (как `RedModTextures`). Свой патч может спросить
  `RedUI.GameInputBlocked()` или `RedUI.IsPointerOverUI()`.

**Чего RedUI не умеет (ограничения сборки)**

* **обрезки (клиппинга)** — `GUI.BeginGroup`/`BeginClip` вырезаны. Внутри
  прокрутки элементы, не влезающие целиком, просто не рисуются; `Fill`
  обрезается точно;
* **спрайтов из атласа** — нет `DrawTextureWithTexCoords`, рисуется только
  целая текстура; `Image(r, sprite)` вернёт `false` для атласного спрайта;
* **чёткость крупного текста** зависит от скина: если у `GUI.skin.label`
  включён `richText`, текст рисуется в пикселях через `<size=N>` (чётко),
  иначе — масштабом матрицы (может быть слегка размыт);
* **z-порядка окон** — окна рисуются в порядке вызова.

> Статус: RedUI проверен **компиляцией** против interop-сборок этого билда
> (все вызовы существуют). В игре на телефоне ещё не прогонялся — при
> проблемах смотрите строки `[RedUI]` в `LogOutput.log`.

### 11.1. Что вырезано

В этой сборке Unity из IMGUI осталось только:

```
GUI.Box(Rect, string), GUI.Box(Rect, GUIContent, GUIStyle)
GUI.Label(Rect, string), GUI.Label(Rect, GUIContent, GUIStyle)
GUI.matrix, GUI.skin (+ skin.font), GUI.color, GUI.contentColor, GUI.backgroundColor, GUI.enabled
GUIContent(text, image, tooltip), GUIContent.image
new GUIStyle(), style.normal.textColor, style.GetPreferredSize(text, rect)
Texture2D(w, h, format, mip), SetPixel, Apply, Texture2D.whiteTexture
TouchScreenKeyboard.Open / .text / .status
GUILayout.Width(), GUILayout.Height()
```

Картинку можно нарисовать так: `GUIContent` с `image` + пустой `GUIStyle`,
растянутый через `GUI.matrix` (именно так работает `RedUI.Tex`).

**Нет** `GUI.Button`, `GUI.TextField`, `GUI.BeginScrollView`, нет
`GUILayout.Label/Button/BeginArea/BeginHorizontal/...`, `GUIStyle.fontSize`
только для чтения. Поэтому классические примеры IMGUI не соберутся:

```
error CS0117: 'GUILayout' does not contain a definition for 'Button'
```

### 11.2. Кнопки через `GUI.Box` + `Event`

```csharp
private bool Button(Rect r, string text)
{
    GUI.Box(r, text);
    var e = Event.current;
    if (e != null && e.type == EventType.MouseUp && r.Contains(e.mousePosition))
    {
        e.Use();
        return true;
    }
    return false;
}
```

Тапы на Android приходят как `MouseUp` (legacy input), проверено в игре.

### 11.3. Масштабирование под экран

Рисуйте в «виртуальной сетке» и пересчитывайте в пиксели:

```csharp
const float BaseW = 1280f, BaseH = 620f;
float scale = Mathf.Min(Screen.width / BaseW, Screen.height / BaseH);
float offX = (Screen.width  - BaseW * scale) * 0.5f;
float offY = (Screen.height - BaseH * scale) * 0.5f;

float S(float v) => v * scale;
Rect R(float x, float y, float w, float h) =>
    new Rect(offX + x * scale, offY + y * scale, w * scale, h * scale);
```

На экране 2712×1220 это даёт читаемые кнопки и панель по центру.

### 11.4. `OnGUI` вызывается многократно

За кадр `OnGUI` вызывается несколько раз (Layout, Repaint, Event). Поэтому:

* не делайте в `OnGUI` тяжёлых вычислений;
* состояние меняйте только по нажатию (`MouseUp`), а не в Layout;
* инициализацию делайте в `Awake`/`Start`.

### 11.5. Альтернатива: uGUI

Можно строить интерфейс из `Canvas` + `Image` + `Text` + `Button`
(`UnityEngine.UI`). Плюс — красиво и с шрифтами; минус — нужен `Font`
(`Resources.GetBuiltinResource<Font>(...)`) и больше кода. На этом билде
не проверялось. Для простых панелей IMGUI + `Event` достаточно.

### 11.6. Готовые сниппеты в приложении

В редакторе мода есть кнопка **«Вставить код»** (иконка гаечного ключа).
Код вставляется в позицию курсора, поэтому ставить его нужно **внутрь класса**:

| Сниппет | Что даёт |
|---|---|
| RedUI: добавить / обновить библиотеку | весь RedUI в конец файла + `using RedModUI;` |
| RedUI: окно с вкладками + кнопка-лаунчер | готовый `OnGUI` с окном, вкладками, свитчем, слайдером |
| RedUI: список с прокруткой | `DrawList(area)` с `BeginScroll/EndScroll` |
| RedUI: окно экономики | золото/провизия/рекруты игрока с кнопками ± |
| RedUI: диалог, подтверждение, уведомление | `Toast`, `Confirm`, `ShowDialog` |
| RedUI: свой виджет | шаблон элемента на `NextId/Interact/Anim` |
| RedUI: блокировка ввода игры | `InstallInputBlock` для `Load()` |
| Простой UI-кит (без RedUI) | `UIBegin()`, `S()`, `R()`, `Button()`, `Toggle()`, `Stepper()`, `Slider()`, `Bar()`, `Panel()` |
| Найти сцену и игрока | `FindGame()`, `FindPlayer()` |
| Экономика | `IDX_GOLD/PROVISION/RECRUITS`, чтение и запись |
| Логгер | `ManualLogSource` вместо `Debug.Log` |
| Harmony | заготовка `[HarmonyPatch]` |
| Overlay | класс `MonoBehaviour` с `OnGUI` и конструктором `IntPtr` |

Пример использования UI-кита:

```csharp
private bool _flag;
private int _value;
private float _power;

private void OnGUI()
{
    UIBegin();

    var panel = R(340f, 90f, 600f, 260f);
    Panel(panel, "Мой мод");

    float x = panel.x + S(20f);
    float y = panel.y + S(40f);

    GUI.Label(new Rect(x, y, S(560f), S(24f)), "Флаг: " + _flag);
    y += S(30f);

    _flag = Toggle(new Rect(x, y, S(280f), S(40f)), "Включено", _flag);
    y += S(46f);

    _value = Stepper(new Rect(x, y, S(360f), S(40f)), "Сила", _value, 10, 0, 1000);
    y += S(46f);

    _power = Slider(new Rect(x, y, S(360f), S(28f)), _power, 0f, 1f);
}
```

> `Slider` возвращает новое значение: тап по полосе сразу выставляет
> пропорцию. На телефоне это удобнее перетаскивания.

### 11.7. UI Inspector — «что патчить?»

В настройках приложения есть переключатель **«UI Inspector (debug)»**.
Он кладёт в папку модов готовый мод `UiInspector` (исходник + собранный DLL).
Экспортируйте DLL в `BepInEx/plugins` и запустите игру.

В игре:

1. слева снизу появляется кнопка **UI** — нажмите её;
2. тапните по любому элементу интерфейса;
3. откроется панель:

```
NAME: MUI_P_Bar_Gold_Txt
path: Canvas_UI/TopBar/Gold/Text
active: True   layer: 5
rect: 120 x 34   pos: -60, 0
components: RectTransform  Text  CanvasRenderer
TEXT: "41500"
fontSize: 26   align: MiddleCenter   raycast: False
color: RGBA(255,230,140,255)
----------------------------------------
REF: GamePlayScr.MUI_P_Bar_Gold_Txt  (Text)
CODE? GamePlayScr.MUI_P_Bar_Gold_Txt  (Text)  score=100
```

* `REF:` — **точный ответ**: поле игрового класса, которое ссылается на этот
  объект. Именно его и надо читать/менять или патчить.
* `CODE?` — похожие по имени поля, если прямых ссылок нет.
* `Parent` — подняться по иерархии, `Log again` — повторить запись в лог,
  `Exit` — выйти.

На время инспекции `EventSystem` игры отключается, поэтому тап не нажимает
кнопки игры. При выходе управление возвращается.

Важно: `REF` находит только прямые ссылки (поле `Text`, `Image`,
`GameObject`, `Transform`). Если объект создан кодом и нигде не сохранён,
инспектор покажет `REF: прямых ссылок в полях игровых классов нет` — тогда
ищите по имени (`CODE?`) или патчите метод, который его создаёт.

---

## 12. Harmony: патчи методов

`0Harmony.dll` входит в ссылки. Патчить можно любые методы из
`Assembly-CSharp` (и Unity), включая приватные.

### Пример: перехват флага

```csharp
using HarmonyLib;

[HarmonyPatch(typeof(GamePlayScr), "Flag_Do_Return")]
public static class FlagPatch
{
    // Postfix получает результат метода через __result
    static void Postfix(int __0, ref Sprite __result)
    {
        if (__0 == 101)
            __result = MyFlags.SpriteFor(101);   // подменить спрайт
    }
}
```

В `Load()`:

```csharp
var harmony = new Harmony("com.example.mymod");
harmony.PatchAll();                         // все [HarmonyPatch] в сборке
// или вручную:
harmony.Patch(
    AccessTools.Method(typeof(GamePlayScr), "Flag_Do_Return"),
    postfix: new HarmonyMethod(typeof(FlagPatch), nameof(FlagPatch.Postfix)));
```

Правила:

* имя метода — строкой (приватные нельзя взять через `nameof`);
* сигнатура патча должна совпадать (`__instance`, `__0`, `__result`, `ref`);
* метод вызывается часто → постфикс должен быть дешёвым (словарь
  `Dictionary<int, Sprite>` вместо тяжёлой логики);
* Harmony на IL2CPP требует, чтобы метод реально существовал в бинарнике;
  если его вырезали — патч упадёт при старте (см. `AccessTools.Method` → null).

> Синтаксис патчей выше — стандартный HarmonyX. На этом билде игры он
> **ещё не проверялся в рантайме**; перед публикацией прогоните мод с
> `harmony.PatchAll()` в `try/catch` и смотрите лог.

### Что удобно патчить

| Метод | Зачем |
|---|---|
| `CameraScr.Update` | гарантированно вызывается каждый кадр в игре |
| `ClickOnScr.Update` | то же, доступ к `ClickOnScr` |
| `GamePlayScr.Start` | момент старта геймплея |
| `GamePlayScr.Flag_Do_Return` | подмена флагов |
| `GamePlayScr.Country_do_change_flag` | реакция на смену флага |

---

## 13. Флаги: что реально можно

### 13.1. Точка входа

Все флаги в UI рисуются через:

```csharp
Sprite GamePlayScr.Flag_Do_Return(int flagId)
```

и в главном меню:

```csharp
Sprite MainMenuScr.Flag_Do_Return(int flagId)
```

То есть **одна функция** превращает ID флага в спрайт. Патч постфиксом —
самый чистый способ подменить флаг везде (топ-бар, панель страны, карта, список).

Текущий флаг страны:

```csharp
int id = game.Ctrs_ID_Of_Flag[player];
```

Смена флага страны:

```csharp
game.Country_do_change_flag(player, newFlagId);
```

### 13.2. Главная проблема

В этой сборке Unity **вырезаны**:

* `Sprite.Create(Texture2D, Rect, Vector2)` — нельзя создать спрайт из текстуры;
* `ImageConversion.LoadImage(Texture2D, byte[])` — нельзя декодировать PNG в рантайме.

Поэтому «взять PNG и сделать новый спрайт» напрямую нельзя.

### 13.3. Рабочие варианты

**A. Перезаписать пиксели существующей текстуры флага.**

```csharp
var sp  = game.Flag_Do_Return(flagId);
var tex = sp.texture;                 // Texture2D
if (tex != null && tex.isReadable)
{
    var px = new Color32[tex.width * tex.height];
    // ... заполнить своими пикселями ...
    tex.SetPixels32(px);              // есть только полный массив
    tex.Apply();
}
```

Доступно только `SetPixels32(Color32[])` целиком (без прямоугольника),
и только если `tex.isReadable == true`. Если флаг лежит в атласе
(`sprite.rect` меньше `tex.width×tex.height`) — затирать целиком нельзя.

Проверить на своём билде можно кнопкой `Flag probe` в `EconomyEditor`:
она логирует `sprite.rect`, размер/формат/`isReadable` текстуры и, если
текстура отдельная и читаемая, красит её в маджентовый (перезапуск игры
восстанавливает).

**B. Пиксели подготовить в приложении.**

Так как PNG в рантайме не декодируется, изображение можно декодировать
в Kotlin (`BitmapFactory`) и вшить в мод как массив `int[]`/`Color32[]`,
сгенерировав C#-код. Дальше — вариант A.

**C. Процедурные флаги.**

Рисовать флаг кодом (полосы, прямоугольники, круг) прямо в `Color32[]` —
без картинок и без декодера. Годится для простых флагов.

### 13.4. Добавить новый флаг в список выбора (M4)

В `GamePlayScr` есть поля экрана выбора флага:

```
ACT_P_M4_Flag_ID                    // выбранный ID
ACT_P_M4_Flags_IDs_Of_Order         // int[] — порядок ID в списке
ACT_P_M4_Flags_IDs_Of_Categories    // string[] — категории
ACT_P_M4_Flags_Flags                // Image[] — ячейки списка
```

Теоретически можно дописать ID в `ACT_P_M4_Flags_IDs_Of_Order` и отдавать
для него свой спрайт через патч `Flag_Do_Return`. Но как именно игра строит
список — без тел методов неизвестно; сначала нужно проверить в рантайме
длину/содержимое этих массивов. Это следующий шаг исследования, а не
готовое решение.

---

## 14. Ограничения этой сборки Unity

| Ограничение | Следствие |
|---|---|
| `GUI.Button` вырезан | кнопки только через `Event` |
| `GUILayout.*` почти весь вырезан | вёрстка вручную через `Rect` |
| `GUIStyle.fontSize` только чтение | размер текста задаётся масштабом |
| `Sprite.Create` вырезан | нельзя создавать спрайты из текстур |
| `ImageConversion.LoadImage` вырезан | нельзя декодировать PNG/JPEG в игре |
| `Texture2D.SetPixels32` только полный массив | атласы трогать нельзя |
| `GenericMethod::GetMethod` хук не ставится | безвредно; `ClassInjector` работает |
| `UnityLogListening` ломает Unity 6.3 | в `BepInEx.cfg` ставить `false` |
| `Debug.Log` не виден при `UnityLogListening=false` | использовать `Log.LogInfo` |
| В `Assembly-CSharp` нет `OnGUI` | единственный `OnGUI` — ваш инжект |
| `Update` есть только у `CameraScr`, `ClickOnScr`, `ScrollViewZoomScr` | патчите их, если нужен кадр |

---

## 15. Отладка и логи

### Конфиг загрузчика

`BepInEx.cfg`:

```ini
[Logging]
UnityLogListening = false
```

Без этого Unity 6000.3 падает на
`UnityEngine.Application::SetLogCallbackDefined`.

### Куда писать

```csharp
private static readonly ManualLogSource Logger =
    BepInEx.Logging.Logger.CreateLogSource("MyMod");

Logger.LogInfo("[MyMod] scan: player=" + player);
```

### Как выглядит успешный старт

```
[Info   :   BepInEx] 2 plugins to load
[Info   :   BepInEx] Loading [Economy Editor 1.0.0]
[Info   :Economy Editor] [EconomyEditor] plugin loaded
[Info   :Il2CppInterop] Registered mono type EconomyEditor.EconomyOverlay in il2cpp domain
[Info   :EconomyEditor] [EconomyEditor] ClassInjector OK
[Info   :EconomyEditor] [EconomyEditor] Awake called (component alive)
[Info   :EconomyEditor] [EconomyEditor] overlay added: True
[Info   :EconomyEditor] [EconomyEditor] first OnGUI, screen 2712x1220
[Info   :EconomyEditor] [EconomyEditor] player 11 | G 41500/0 | P 4450/1 | R 5000/2
```

### Ранняя диагностика (шаблон)

```csharp
public override void Load()
{
    Log.LogInfo("[MyMod] loaded");
    try
    {
        Il2CppInterop.Runtime.Injection.ClassInjector
            .RegisterTypeInIl2Cpp<MyOverlay>();
        Log.LogInfo("[MyMod] ClassInjector OK");
    }
    catch (Exception e) { Log.LogError("[MyMod] ClassInjector FAILED: " + e); }

    try { Log.LogInfo("[MyMod] added: " + (AddComponent<MyOverlay>() != null)); }
    catch (Exception e) { Log.LogError("[MyMod] add failed: " + e); }
}
```

---

## 16. Установка в игру

1. Скомпилировать `MyMod.dll`.
2. Положить в папку плагинов загрузчика:

```
/storage/emulated/0/BepInEx_Launcher/com.SKGames.OurEmpireRemake/BepInEx/plugins/
```

или соответствующую папку FusionCore.
3. `BepInEx.cfg`: `[Logging] UnityLogListening = false`.
4. Запустить игру через загрузчик.

Android 11+ не даёт писать в `Android/data` другого приложения — папка
плагинов должна быть в общем хранилище (см. README).

---

## 17. Типичные ошибки

| Ошибка | Причина | Решение |
|---|---|---|
| `CS0117: 'GUILayout' does not contain a definition for 'Button'` | метод вырезан из билда | рисуйте через `GUI.Box` + `Event` |
| `CS0117: 'GUI' does not contain a definition for 'Button'` | то же | то же |
| `CS0246: type not found` | нет `using` или типа нет в refs | проверьте список `assets/refs` |
| `CS0012: type is defined in an assembly that is not referenced` | нужен ещё один модуль Unity | добавьте `using`/ссылку |
| `CS1701` | 6.0 vs 8.0 | безобидно, скрыто компилятором |
| `CS0619: obsolete` | устаревший API Unity | используйте новый (`FindFirstObjectByType`) |
| DLL не грузится, в логе `NotSupportedException` | собрано под .NET 8 | проверьте, что в refs есть `Il2Cppmscorlib.dll` |
| Мод загрузился, но ничего не делает | ошибка в `Load` проглочена | добавьте `try/catch` с логом |
| `null` вместо объекта игры | `Load()` до загрузки сцены | ищите объект позже (кнопка/`Update`) |
| Кнопка видна, но не нажимается | IMGUI без legacy input | проверьте `InputLegacyModule`; используйте `Event` |
| Игра падает на старте | `UnityLogListening=true` | поставить `false` |
| Текст на панели не изменился | игра перезаписала текст | меняйте данные, а не `Text` |

---

## 18. Чек-лист перед публикацией

- [ ] `[BepInPlugin]` с уникальным `guid`.
- [ ] Ровно один `.cs`, компилируется **и** на DEVICE, **и** на PC.
- [ ] `AddComponent`/`ClassInjector` в `try/catch` с логом.
- [ ] Никаких `#if UNITY_*` (символы не заданы).
- [ ] Нет `System.Text.Json`, `HttpClient`, `Task.Run` вокруг Unity API.
- [ ] Массивы игры читаются/пишутся через `Il2Cpp...Array`.
- [ ] Проверки `null` у `GamePlayScr`, `_Data`, `Text`.
- [ ] Проверено на реальном устройстве (лог `ClassInjector OK`, `Awake`, `OnGUI`).
- [ ] Не трогаются атласы текстур.
- [ ] Логи осмысленные и не спамят каждый кадр.

---

## Приложение: примеры в репозитории

| Файл | Что показывает |
|---|---|
| `examples/HelloOurEmpire/HelloOurEmpire.cs` | минимальный плагин, доступ к `Country` |
| `examples/EconomyEditor/EconomyEditor.cs` | инжект `MonoBehaviour`, IMGUI-панель, кнопки через `Event`, экономика, диагностика флагов |
| `examples/EconomyEditor/README.md` | пошаговая установка и расшифровка лога |
| `examples/UiInspector/UiInspector.cs` | отладочный инспектор UI: свойства элемента + поле в коде игры, которое на него ссылается |
