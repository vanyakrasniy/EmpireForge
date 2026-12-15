<h2 align="center">
  <a href="https://github.com/vanyakrasniy/EmpireForge/releases/latest">⬇️ Скачать EmpireForge-1.1.1.apk</a>
</h2>
<p align="center">Открой ссылку с телефона → <b>Assets</b> → <code>EmpireForge-1.1.1.apk</code> → установи. Дальше по <a href="#-гайд-для-телефона">гайду для телефона</a>.</p>

```
                       .   *   .
                    _/\_/\_/\_/\_
                    \___________/
 ▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄▄
 ███████╗ ███╗   ███╗ ██████╗  ██╗ ██████╗  ███████╗
 ██╔════╝ ████╗ ████║ ██╔══██╗ ██║ ██╔══██╗ ██╔════╝
 █████╗   ██╔████╔██║ ██████╔╝ ██║ ██████╔╝ █████╗  
 ██╔══╝   ██║╚██╔╝██║ ██╔═══╝  ██║ ██╔══██╗ ██╔══╝  
 ███████╗ ██║ ╚═╝ ██║ ██║      ██║ ██║  ██║ ███████╗
 ╚══════╝ ╚═╝     ╚═╝ ╚═╝      ╚═╝ ╚═╝  ╚═╝ ╚══════╝

      ███████╗  ██████╗  ██████╗   ██████╗  ███████╗
      ██╔════╝ ██╔═══██╗ ██╔══██╗ ██╔════╝  ██╔════╝
      █████╗   ██║   ██║ ██████╔╝ ██║  ███╗ █████╗  
      ██╔══╝   ██║   ██║ ██╔══██╗ ██║   ██║ ██╔══╝  
      ██║      ╚██████╔╝ ██║  ██║ ╚██████╔╝ ███████╗
      ╚═╝       ╚═════╝  ╚═╝  ╚═╝  ╚═════╝  ╚══════╝
 ▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀▀
       -=[ кузница модов для  OUR EMPIRE REMAKE ]=-
```

<h1 align="center">EmpireForge</h1>
<p align="center">Мод лоадер и редактор C#-модов для <b>Our Empire Remake</b> прямо на телефоне</p>

## 📱 Гайд для телефона

Что понадобится: Android-телефон (64-бит, лучше от 4 ГБ RAM), установленная
**Our Empire Remake** и файл **`EmpireForge-1.1.1.apk`** ([скачать](https://github.com/vanyakrasniy/EmpireForge/releases/latest)).
ПК не нужен.

### Шаг 1. Установи FusionCore

Игру саму по себе моды не видят: нужен загрузчик, который запускает её вместе с
BepInEx. EmpireForge работает с **FusionCore**, APK игры при этом не меняется.

1. Скачай APK FusionCore со страницы релизов
   [All-Of-Us-Mods/FusionCore](https://github.com/All-Of-Us-Mods/FusionCore/releases/latest) и установи
   (разреши установку из неизвестных источников).
2. Открой FusionCore и добавь в него **Our Empire Remake**.

### Шаг 2. Первый запуск игры через FusionCore

1. Запусти игру **из FusionCore** (не с обычной иконки!).
2. Первый запуск долгий, несколько минут: BepInEx готовит файлы игры. Дождись
   главного меню.
3. После этого появится папка
   `/storage/emulated/0/FusionCore/com.SKGames.OurEmpireRemake/BepInEx/`
   (в ней `interop/`, `core/` и `plugins/`).

### Шаг 3. Установи EmpireForge

1. Скачай `EmpireForge-1.1.1.apk` по ссылке выше и установи
   (разреши установку из неизвестных источников).
2. Открой **EmpireForge** → **Настройки** → «Папка игры (FusionCore)» →
   **Выбрать папку** → `FusionCore/com.SKGames.OurEmpireRemake/BepInEx`
   → «Использовать эту папку».
3. Готово: EmpireForge сам возьмёт оттуда сборки игры для компиляции модов и
   будет класть включённые моды в `BepInEx/plugins`.

### Шаг 4. Первый текстур пак

1. На главном экране нажми **«+»** → **«Текстур пак»** и дай ему имя.
2. При первом открытии нажми **«Собрать из игры»**: EmpireForge один раз
   соберёт каталог картинок из установленной игры (около минуты).
   Если игра не находится, нажми «Выбрать APK игры» и укажи её APK.
3. Выбери картинку (флаг, иконку, войска…) и замени своей.
4. Включи пак переключателем в списке: он скопируется в `BepInEx/plugins`.
5. Полностью закрой игру и снова запусти её **через FusionCore**. Готово!

> Обновил игру? Настройки → «Каталог текстур игры» → **Сбросить каталог**:
> при следующем открытии пака он соберётся заново.

Моды на C# (пункт «Мод») пока в разработке.

### Если не работает

* Мода нет в игре: проверь, что игра запущена через FusionCore и мод включён.
* Смотри лог: `FusionCore/com.SKGames.OurEmpireRemake/BepInEx/LogOutput.log`,
  там видно, загрузился ли плагин и какая ошибка.
* Каталог не собирается: обнови игру до последней версии или выбери её APK вручную.

Как писать моды: **[docs/MODDING.md](docs/MODDING.md)**, готовые примеры в [examples/](examples).

---

## 🛒 Каталог модов и обновления

Значок магазина вверху списка модов открывает **Каталог**:

- **Обновление EmpireForge.** Приложение сверяет свою версию с последним релизом на GitHub и
  может скачать и установить новый APK. Моды и настройки сохраняются. При первом обновлении
  Android попросит разрешить установку из EmpireForge.
- **Готовые моды.** Список берётся из [`catalog.json`](catalog.json), ссылку можно сменить на свою.
  У установленных модов с более новой версией в каталоге появляется кнопка «Обновить».
- **Установка по ссылке.** Прямая ссылка на `.zip` / `.dll` / `.cs`.

При запуске приложение само сообщает о новой версии EmpireForge и об обновлениях установленных модов.

Чтобы добавить мод в каталог, сделай «Экспорт» мода, выложи ZIP (например, в релиз на GitHub)
и допиши запись в `catalog.json`:

```json
{ "id": "MyPack", "name": "Мой пак", "version": "1.2.0", "author": "я",
  "description": "Новые флаги", "type": "texturepack", "game": ">=1.4",
  "url": "https://github.com/.../MyPack-1.2.0.zip" }
```

`id` — имя папки мода внутри ZIP. По нему приложение узнаёт, что мод уже стоит.

## 💻 Сборка APK на ПК

> Это нужно только тем, кто хочет менять сам EmpireForge. Игрокам достаточно
> [готового APK](https://github.com/vanyakrasniy/EmpireForge/releases/latest).

### 1. Скачать

```powershell
git clone https://github.com/vanyakrasniy/EmpireForge.git
```

Или зелёная кнопка **Code → Download ZIP** вверху страницы.

### 2. Собрать

Нужны JDK 17 и Android SDK (подробнее в разделе [«Сборка»](#сборка)).

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

Готовый файл: `app\build\outputs\apk\debug\EmpireForge-1.1.1.apk`. Дальше по
[гайду для телефона](#-гайд-для-телефона).

---

## О проекте

Kotlin-приложение (Android) — редактор и менеджер C#-модов для игры **Our Empire Remake**
(`com.SKGames.OurEmpireRemake`).

> **Файлы игры не входят ни в репозиторий, ни в APK** — они принадлежат разработчику
> игры. Сборки для компиляции (Assembly-CSharp, Il2Cpp*, UnityEngine*) приложение
> берёт на телефоне из `BepInEx/interop` FusionCore, а каталог текстур собирает
> из `data.unity3d` установленной игры (`app/.../unity/`, проверка —
> `tools/check_catalog.py`). Для своей сборки с локальными `assets/refs` и
> `assets/textures`: `gradlew assembleDebug -PwithGameFiles`.

Приложение позволяет:

* создавать/редактировать C#-исходники модов прямо на телефоне;
* компилировать их в `.dll`;
* складывать результат в папку модов;
* компилировать **против реальных типов игры**: interop-сборки
  `Assembly-CSharp.dll`, `Il2Cppmscorlib.dll`, `UnityEngine*.dll`, `BepInEx 6`
  берутся из `BepInEx/interop` и `core`, которые FusionCore создаёт на телефоне;
* собирать текстур паки: каталог картинок строится на телефоне из файлов игры.

## Документация

* **[docs/MODDING.md](docs/MODDING.md)** — полный гайд по написанию модов:
  синтаксис C#, правила IL2CPP, BepInEx/Unity/Harmony API, API игры,
  ограничения этой сборки Unity, отладка и установка.
* **[examples/EconomyEditor](examples/EconomyEditor/README.md)** — рабочий мод
  с панелью экономики.
* **[examples/TexturePacks](examples/TexturePacks/README.md)** — текстур паки:
  «Новый мод» → «Текстур пак» открывает все 333 текстуры и 1696 спрайтов
  атласов игры (превью, поиск, фильтры) и позволяет заменить любую своей
  картинкой. В игре их подменяет встроенный плагин `RedModTextures`.
* **[examples/UiShowcase](examples/UiShowcase/README.md)** — витрина **RedUI**,
  UI-фреймворка для модов: окна, вкладки, слайдеры, поле ввода, прокрутка,
  диалоги, графики, темы. Шаблон «Панель UI» создаёт такой же мод.
* **[examples/UiInspector](examples/UiInspector/README.md)** — отладочный
  инспектор UI: тап по элементу показывает его свойства и поле в коде игры.
  Включается в приложении: Настройки → Отладка → UI Inspector.

---

## Архитектура

```
┌──────────────────────────── Android ────────────────────────────┐
│  Kotlin + Jetpack Compose                                       │
│   ├─ список модов / редактор C# / настройки                     │
│   ├─ ModRepository ......... папка mods/                        │
│   ├─ PcCompiler ............ HTTP → ПК-компилятор               │
│   └─ RoslynDeviceCompiler .. WebView + .NET WASM (Roslyn)       │
└─────────────────────────────────────────────────────────────────┘
            │                                  ▲
            │ HTTP /compile                    │ assets/compiler/*
            ▼                                  │
┌───────────────────────┐          ┌──────────────────────────────┐
│ pc-backend (.NET 8)   │          │ compiler-wasm (Blazor WASM)  │
│ Roslyn: C# → DLL      │          │ Roslyn: C# → DLL в телефоне  │
└───────────────────────┘          └──────────────────────────────┘
```

### Движок игры (проверено по APK)

| Параметр | Значение |
|---|---|
| Unity | `6000.3.23f1` |
| Скриптинг | **IL2CPP** (`lib/arm64-v8a/libil2cpp.so`, 45,6 МБ) |
| Metadata | v39 (`global-metadata.dat`, 5,8 МБ) |
| Сборок / типов / методов | 47 / 5797 / 50 736 |
| Архитектура | только `arm64-v8a` |

Это значит, что Unity-Mono DLL из `assets/bin/Data/Managed` в этой игре **нет**,
и обычная C#-сборка без interop-прослойки игре не подойдёт. Поэтому в `assets/refs`
лежат interop-сборки, сгенерированные `Cpp2IL` + `Il2CppInterop` из этого же
`libil2cpp.so`; мод компилируется как плагин **BepInEx 6 (IL2CPP)**.

Два независимых движка компиляции:

| Режим    | Где работает       | Плюсы                          | Минусы                          |
|----------|--------------------|--------------------------------|---------------------------------|
| `DEVICE` | на телефоне (WASM) | офлайн, без ПК                 | тяжёлый APK, медленный старт    |
| `PC`     | на компьютере      | быстрый, надёжный              | нужен ПК в той же сети          |
| `AUTO`   | DEVICE → PC        | сначала телефон, потом ПК      | —                               |

Проверено на этой машине:

* ПК-компилятор: `dotnet build` без ошибок, `POST /compile` вернул валидный DLL.
* WASM-компилятор: страница `compiler-wasm` в браузере скомпилировала C# → DLL
  (`ok:true`, валидный PE-заголовок). Для WASM пришлось выставить
  `concurrentBuild: false` — иначе Roslyn падает на `Parallel.For`
  («Cannot wait on monitors on this runtime»).
* APK: собирается, WASM-ассеты (`_framework`, 42 МБ) упакованы внутрь;
  файлов игры в нём нет.
* Каталог текстур, собранный кодом приложения из `data.unity3d`, совпал с UnityPy:
  1908 записей, 1907 картинок попиксельно (ETC2, RGBA4444, RGB24, RGBA32); одна
  ASTC-текстура без превью.
* Компиляция против реальных типов игры: `Cpp2IL` разобрал metadata v39,
  `Il2CppInterop` сгенерировал 47 interop-сборок; Roslyn на ПК собрал плагин
  `[BepInPlugin] : BasePlugin`, который обращается к `Country.Ctr_IDOf_Country`,
  — `OK`, валидный DLL.

---

## Установка на телефон

1. Взять `app\build\outputs\apk\debug\EmpireForge-1.1.1.apk`.
2. Перекинуть на телефон (USB, облако, `adb install -r EmpireForge-1.1.1.apk`).
3. Разрешить установку из неизвестных источников и установить.
4. Открыть **EmpireForge** → «+» → создать мод → написать C# → «Скомпилировать».

Первый запуск DEVICE-компиляции занимает заметно дольше обычного: WebView
поднимает .NET WASM и подгружает Roslyn (десятки секунд). Дальше компиляция
идёт быстрее. Нужен 64-битный WebView и желательно ≥4 ГБ RAM.

Если DEVICE не нужен — в настройках выберите `PC` и укажите
`http://<IP-компьютера>:5005`. ПК-сервер слушает `0.0.0.0`, но Windows Firewall
может спросить разрешение на входящие подключения.

---

## Важное ограничение (прочитать)

Приложение **создаёт корректный DLL и кладёт его в папку модов**, но **само по себе
не может заставить игру его загрузить**: Android изолирует процессы приложений.
Для IL2CPP-игры одного DLL недостаточно — нужен загрузчик, который поднимет
BepInEx внутри процесса игры и подаст ему interop-сборки.

Рабочие варианты для этой игры (Unity 6000.3, IL2CPP, arm64):

1. **BepInEx Android Launcher** (`NextBep/BepInEx.Android.Launcher`) — запускает
   установленную игру в своём контейнере через Pine/`libnextbep.so`, APK игры
   не патчится. Плагины лежат в
   `/storage/emulated/0/BepInEx_Launcher/com.SKGames.OurEmpireRemake/BepInEx/plugins/`.
2. **FusionCore** (`All-Of-Us-Mods/FusionCore`) — аналогичный контейнер
   (BepInEx Fusion, .NET 10), тоже без правки APK.
3. Пересобрать APK игры с загрузчиком (doorstop/`libmain.so`-патч) — сложнее и
   требует поддержки со стороны загрузчика.

Загрузчик должен поддерживать Unity 6000.3 / metadata v39. Если при запуске
BepInEx падает на генерации interop — нужен более новый Cpp2IL/Il2CppInterop,
как в этом проекте (Cpp2IL 2022.1.0-pre.21 + Il2CppInterop 1.5.3/ci.1188).

Дополнительно: Android 11+ не даёт одному приложению писать в `Android/data`
другого приложения. Поэтому папка плагинов загрузчика — общая
`/storage/emulated/0/...`, и её лучше выбирать через системный диалог (SAF),
либо нужен root / MANAGE_EXTERNAL_STORAGE.

---

## Сборка

Локальный тулчейн лежит в `C:\Users\ivand\android-tools`:

* JDK 17 — `jdk17`
* Android SDK (cmdline-tools) — `sdk`
* Gradle 8.7 — `gradle-8.7`

### Приложение

```powershell
.\build.ps1            # WASM + APK, app/build/outputs/apk/debug/EmpireForge-1.1.1.apk
.\build.ps1 -SkipWasm  # только APK (быстро, если assets/compiler уже собран)
```

Если PowerShell блокирует скрипты (`running scripts is disabled`):

```powershell
powershell -ExecutionPolicy Bypass -File .\build.ps1
```

или вручную:

```powershell
$env:JAVA_HOME = "C:\Users\ivand\android-tools\jdk17"
$env:ANDROID_HOME = "C:\Users\ivand\android-tools\sdk"
C:\Users\ivand\android-tools\gradle-8.7\bin\gradle.bat assembleDebug
```

`gradlew.bat` в проекте есть, но первый запуск скачает дистрибутив Gradle
(~134 МБ), поэтому `build.ps1` сначала использует локальный Gradle 8.7.

### ПК-компилятор (опционально)

```powershell
cd pc-backend
dotnet run -- serve --port 5005
```

В настройках приложения укажите `http://<IP-ПК>:5005`.

CLI-режим:

```powershell
dotnet run -- compile --in Mod.cs --out Mod.dll --name Mod --ref UnityEngine.dll
```

### WASM-компилятор (для DEVICE-режима)

```powershell
.\build-wasm.ps1
```

Скрипт публикует `compiler-wasm` и копирует файлы в `app/src/main/assets/compiler/`.
После этого пересоберите APK.

### Обновление каталога текстур (`assets/textures`)

Нужно после обновления игры. Берётся `assets/bin/Data/data.unity3d` из APK игры:

```powershell
python -m venv venv; venv\Scripts\pip install UnityPy Pillow
venv\Scripts\python tools\extract_textures.py <путь>\data.unity3d app\src\main\assets\textures
```

### Обновление interop-сборок игры (`assets/refs`)

Нужно, если вышла новая версия игры или поменялся Unity. Из распакованного APK:

```powershell
# 1. Восстановить managed-заглушки (Cpp2IL, поддерживает metadata v39)
Cpp2IL.exe --game-path=<распакованный APK> `
  --force-binary-path=<...>\lib\arm64-v8a\libil2cpp.so `
  --force-metadata-path=<...>\assets\bin\Data\Managed\Metadata\global-metadata.dat `
  --force-unity-version=6000.3.23f1 `
  --output-as dummydll --output-to=cpp2il_out

# 2. Сгенерировать interop-сборки
dotnet Il2CppInterop.CLI.dll generate --input cpp2il_out --output interop --no-parallel

# 3. Скопировать interop/*.dll + BepInEx.Core.dll, BepInEx.Unity.IL2CPP.dll,
#    BepInEx.Unity.Common.dll, 0Harmony.dll, Il2CppInterop.Runtime.dll
#    в app/src/main/assets/refs/
```

Приложение при первом запуске (и после смены `REF_SEED_VERSION` в `Settings.kt`)
копирует эти DLL в `files/refs`; кнопка «Восстановить refs игры» делает это вручную.

---

## Структура проекта

```
EmpireForge/
├─ app/                      Android-приложение (Kotlin + Compose)
│  └─ src/main/
│     ├─ java/com/redmod/loader/
│     │  ├─ App.kt           экраны: моды, редактор, настройки
│     │  ├─ MainActivity.kt
│     │  └─ core/            модели, репозиторий, компиляторы
│     ├─ assets/compiler/    WASM-компилятор (index.html + _framework)
│     └─ assets/refs/        interop-сборки игры + BepInEx (Cpp2IL/Il2CppInterop)
├─ docs/MODDING.md           полный гайд по написанию модов
├─ examples/                 готовые моды (HelloOurEmpire, EconomyEditor)
├─ pc-backend/               .NET 8 Roslyn-компилятор (HTTP + CLI)
├─ compiler-wasm/            Blazor WASM-компилятор (Roslyn в браузере)
├─ build.ps1
└─ build-wasm.ps1
```
