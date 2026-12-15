# RedModTextures — загрузчик текстур-паков

Встроен в приложение (`assets/bundled/TexturePacks`), руками ставить не нужно:
при установке пака приложение само кладёт в папку плагинов

```
BepInEx/plugins/RedModTextures/RedModTextures.dll
BepInEx/plugins/RedModTextures/packs/<пак>/manifest.tsv   имя<TAB>ширина<TAB>высота<TAB>файл
BepInEx/plugins/RedModTextures/packs/<пак>/<id>.rgba.gz   gzip(RGBA32), строки снизу вверх
```

PNG в игре не декодируется (`ImageConversion.LoadImage` и `Sprite.Create`
вырезаны), поэтому картинки декодирует и подгоняет под размер приложение.

Как плагин меняет текстуру:

1. **На месте** — `Reinitialize(RGBA32)` + запись пикселей + `ApplyImpl`,
   затем проверка чтением с GPU. Работает везде, включая карту (`SpriteRenderer`).
2. **Подмена ссылки**, если п.1 не прошёл: `Image.mainTexture` (Harmony),
   `RawImage.texture`, `Material._MainTex`; для `SpriteRenderer` — в нативном объекте `Sprite`
   ID текстуры (PPtr) меняется на ID замены (`Sprite.Create` и `SetPropertyBlock`
   в сборке игры вырезаны). UV спрайтов не меняются: замена атласа должна
   повторять раскладку оригинала.

Итог пишется в `RedModTextures/status.txt` (`inplace` / `swap` / `fail`),
приложение показывает его точкой на превью: зелёная / жёлтая / красная.

Пересборка DLL:

```powershell
cd pc-backend
dotnet run -c Release -- compile --in ..\examples\TexturePacks\RedModTextures.cs `
  --out ..\examples\TexturePacks\RedModTextures.dll --name RedModTextures `
  (Get-ChildItem ..\app\src\main\assets\refs\*.dll | % { "--ref"; $_.FullName })
```

и скопировать `.dll` + `.cs` в `app/src/main/assets/bundled/TexturePacks/`.
