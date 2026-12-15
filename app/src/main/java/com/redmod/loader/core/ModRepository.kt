package com.redmod.loader.core

import org.json.JSONObject
import java.io.File

/**
 * Хранилище модов на диске. Работает с обычной папкой (java.io.File),
 * поэтому подходит и для app-specific storage, и для папки, выбранной вручную.
 */
class ModRepository(val root: File) {

    init {
        root.mkdirs()
    }

    fun listMods(): List<ModInfo> {
        root.mkdirs()
        adoptLooseFiles()
        return (root.listFiles { f -> f.isDirectory && !f.name.startsWith(".") } ?: emptyArray())
            .mapNotNull { load(it) }
            .sortedBy { it.name.lowercase() }
    }

    private fun load(dir: File): ModInfo? = try {
        val meta = File(dir, "mod.json")
        val json = if (meta.exists()) JSONObject(meta.readText()) else JSONObject()
        val name = json.optString("name", dir.name)
        // Папка, добавленная вручную: mod.json может не быть, а DLL может
        // называться не так, как папка, — тогда берём первый найденный .dll.
        val asm = json.optString("assemblyName", "").ifEmpty {
            dir.listFiles { f -> f.isFile && f.name.endsWith(".dll", true) }
                ?.firstOrNull()?.name?.substringBeforeLast('.')
                ?: sanitize(name)
        }
        ModInfo(
            id = dir.name,
            name = name,
            version = json.optString("version", "1.0.0"),
            author = json.optString("author", ""),
            assemblyName = asm,
            entryType = json.optString("entryType", ""),
            enabled = json.optBoolean("enabled", true),
            dir = dir,
            type = json.optString("type", ModInfo.TYPE_CODE),
            pluginFolder = json.optString("pluginFolder", ""),
            priority = json.optInt("priority", 0),
            requires = ModDeps.readList(json, "requires"),
            conflicts = ModDeps.readList(json, "conflicts"),
            game = json.optString("game", ""),
            builtFor = json.optString("builtFor", "")
        )
    } catch (e: Exception) {
        null
    }

    private fun newDir(name: String): File {
        val safe = sanitize(name)
        var id = safe
        var i = 1
        while (File(root, id).exists()) {
            id = "${safe}_$i"
            i++
        }
        return File(root, id).also { it.mkdirs() }
    }

    /**
     * Файлы, положенные прямо в папку модов (а не в подпапку мода):
     * .dll / .cs / .zip превращаются в обычные моды, чтобы их было видно в списке.
     */
    private fun adoptLooseFiles() {
        val loose = root.listFiles { f ->
            f.isFile && (f.name.endsWith(".dll", true) || f.name.endsWith(".cs", true) ||
                f.name.endsWith(".zip", true))
        } ?: return
        val transfer = ModTransfer(this)
        for (f in loose) {
            runCatching {
                f.inputStream().use { transfer.import(f.name, it) }
                f.delete()
            }
        }
    }

    /** Готовый плагин без исходника. */
    fun importDll(fileBaseName: String, bytes: ByteArray, enabled: Boolean = true): ModInfo {
        val asm = fileBaseName.trim().ifEmpty { "Mod" }
        val dir = newDir(asm)
        val mod = ModInfo(dir.name, asm, "1.0.0", "", asm, "", enabled, dir)
        mod.dllFile.writeBytes(bytes)
        saveMeta(mod)
        return mod
    }

    /**
     * Мод из вложенной папки plugins/<folder>/. [fill] записывает файлы папки
     * в переданный каталог; главным DLL считается <folder>.dll, иначе первый найденный.
     */
    fun importFolderPlugin(folder: String, enabled: Boolean = true, fill: (File) -> Unit): ModInfo {
        val dir = newDir(folder)
        val files = File(dir, ModInfo.PLUGIN_FILES).also { it.mkdirs() }
        fill(files)
        val dlls = files.walkTopDown().filter { it.isFile && it.name.endsWith(".dll", true) }
            .sortedBy { it.relativeTo(files).path.count { c -> c == File.separatorChar } }
            .toList()
        val main = dlls.firstOrNull { it.nameWithoutExtension.equals(folder, true) } ?: dlls.firstOrNull()
        val asm = main?.relativeTo(files)?.invariantSeparatorsPath?.removeSuffix(".dll")?.removeSuffix(".DLL")
            ?: folder
        val mod = ModInfo(dir.name, folder, "1.0.0", "", asm, "", enabled, dir, pluginFolder = folder)
        saveMeta(mod)
        return mod
    }

    /** Исходник .cs: мод, который можно открыть в редакторе и собрать. */
    fun importSource(fileBaseName: String, source: String): ModInfo {
        val name = fileBaseName.trim().ifEmpty { "Mod" }
        val dir = newDir(name)
        val mod = ModInfo(dir.name, name, "1.0.0", "", sanitize(name), "", true, dir)
        mod.sourceFile.writeText(source)
        saveMeta(mod)
        return mod
    }

    /**
     * Папка мода (из экспортированного архива) копируется целиком под свободным id.
     * [replace] — обновление: мод с тем же id заменяется, включённость и приоритет сохраняются.
     */
    fun importFolder(src: File, replace: Boolean = false): ModInfo {
        val old = if (replace) File(root, sanitize(src.name)).takeIf { it.isDirectory }?.let { load(it) } else null
        old?.dir?.deleteRecursively()
        val dir = newDir(src.name)
        src.copyRecursively(dir, overwrite = true)
        val mod = load(dir) ?: throw IllegalStateException("не удалось прочитать mod.json в ${src.name}")
        if (old == null) return mod
        return mod.copy(enabled = old.enabled, priority = old.priority).also { saveMeta(it) }
    }

    /** Текстур пак: mod.json + replacements/<id>.png, без исходника и DLL. */
    fun createTexturePack(name: String, author: String = ""): ModInfo {
        val dir = newDir(name)
        val mod = ModInfo(
            id = dir.name,
            name = name.trim().ifEmpty { "TexturePack" },
            version = "1.0.0",
            author = author,
            assemblyName = sanitize(name),
            entryType = "",
            enabled = true,
            dir = dir,
            type = ModInfo.TYPE_TEXTURES
        )
        File(dir, TexturePack.REPLACEMENTS).mkdirs()
        saveMeta(mod)
        return mod
    }

    /**
     * @param sourceFor исходник по имени сборки; если задан, заменяет встроенный шаблон
     * (так приложение подставляет шаблон с RedUI из assets).
     */
    fun create(
        name: String,
        author: String = "",
        template: String = TEMPLATE_PLUGIN,
        sourceFor: ((String) -> String)? = null
    ): ModInfo {
        if (template == TEMPLATE_TEXTURES) return createTexturePack(name, author)
        val dir = newDir(name)
        val id = dir.name

        val mod = ModInfo(
            id = id,
            name = name.trim().ifEmpty { "NewMod" },
            version = "1.0.0",
            author = author,
            assemblyName = sanitize(name),
            entryType = "",
            enabled = true,
            dir = dir
        )
        if (!mod.sourceFile.exists()) {
            val custom = sourceFor?.let { runCatching { it(mod.assemblyName) }.getOrNull() }
            mod.sourceFile.writeText(
                custom ?: when (template) {
                    TEMPLATE_UI -> uiTemplateSource(mod.assemblyName)
                    else -> defaultSource(mod.assemblyName)
                }
            )
        }
        saveMeta(mod)
        return mod
    }

    /**
     * Кладёт готовый мод (исходник + при желании DLL) в папку модов.
     * Если Source.cs уже есть, он не перезаписывается — правки пользователя
     * не теряются; DLL обновляется всегда.
     */
    fun install(
        id: String,
        name: String,
        version: String,
        author: String,
        assemblyName: String,
        source: String,
        dll: ByteArray? = null
    ): ModInfo {
        val dir = File(root, id)
        dir.mkdirs()
        val mod = ModInfo(id, name, version, author, assemblyName, "", true, dir)
        if (!mod.sourceFile.exists()) mod.sourceFile.writeText(source)
        if (dll != null && dll.isNotEmpty()) mod.dllFile.writeBytes(dll)
        saveMeta(mod)
        return mod
    }

    /** Включает/выключает мод в списке приложения (не влияет на игру). */
    fun setEnabled(id: String, enabled: Boolean) {
        val dir = File(root, id)
        if (!dir.exists()) return
        val meta = File(dir, "mod.json")
        val json = if (meta.exists()) JSONObject(meta.readText()) else JSONObject()
        json.put("enabled", enabled)
        meta.writeText(json.toString(2))
    }

    fun saveMeta(mod: ModInfo) {
        // Поля, которых приложение не знает, сохраняются как есть.
        val meta = File(mod.dir, "mod.json")
        val json = runCatching { JSONObject(meta.readText()) }.getOrElse { JSONObject() }
        json.put("name", mod.name)
        json.put("version", mod.version)
        json.put("author", mod.author)
        json.put("assemblyName", mod.assemblyName)
        json.put("entryType", mod.entryType)
        json.put("enabled", mod.enabled)
        json.put("type", mod.type)
        if (mod.isFolderPlugin) json.put("pluginFolder", mod.pluginFolder)
        if (mod.priority != 0) json.put("priority", mod.priority) else json.remove("priority")
        // requires/conflicts в виде объекта {"id": ">=1.0"} не переписываем в массив
        if (json.opt("requires") !is JSONObject) putList(json, "requires", mod.requires)
        if (json.opt("conflicts") !is JSONObject) putList(json, "conflicts", mod.conflicts)
        if (mod.game.isNotBlank()) json.put("game", mod.game) else json.remove("game")
        meta.writeText(json.toString(2))
    }

    private fun putList(json: JSONObject, key: String, list: List<String>) {
        if (list.isEmpty()) json.remove(key) else json.put(key, org.json.JSONArray(list))
    }

    /** Меняет приоритет мода (порядок загрузки). */
    fun setPriority(mod: ModInfo, priority: Int) = saveMeta(mod.copy(priority = priority))

    fun readSource(mod: ModInfo): String =
        if (mod.sourceFile.exists()) mod.sourceFile.readText() else defaultSource(mod.assemblyName)

    fun writeSource(mod: ModInfo, text: String) {
        mod.dir.mkdirs()
        mod.sourceFile.writeText(text)
    }

    fun saveDll(mod: ModInfo, bytes: ByteArray) {
        mod.dir.mkdirs()
        mod.dllFile.writeBytes(bytes)
    }

    fun delete(mod: ModInfo) {
        mod.dir.deleteRecursively()
    }

    companion object {
        /** Запоминает в mod.json версию игры, под которую мод только что собран. */
        fun stampGame(dir: File, version: String?) {
            if (version.isNullOrBlank()) return
            val meta = File(dir, "mod.json")
            val json = runCatching { JSONObject(meta.readText()) }.getOrElse { JSONObject() }
            if (json.optString("builtFor") == version) return
            json.put("builtFor", version)
            meta.writeText(json.toString(2))
        }

        const val TEMPLATE_PLUGIN = "plugin"
        const val TEMPLATE_UI = "ui"
        const val TEMPLATE_TEXTURES = "textures"

        fun sanitize(raw: String): String {
            val base = raw.trim().replace(Regex("[^A-Za-z0-9_]"), "_").trim('_')
            val b = base.ifEmpty { "Mod" }
            return if (b.first().isDigit()) "Mod_$b" else b
        }

        /**
         * Шаблон мода с панелью: скейлинг под экран, кнопки через Event,
         * кнопка открытия/закрытия. Основа для своих UI-модов.
         */
        fun uiTemplateSource(asm: String): String = """
            // $asm — мод с панелью UI (EmpireForge)
            // GUI.Button в этой сборке Unity вырезан, поэтому кнопки —
            // это GUI.Box + обработка Event.current (MouseUp).
            using System;
            using BepInEx;
            using BepInEx.Logging;
            using BepInEx.Unity.IL2CPP;
            using UnityEngine;

            namespace $asm
            {
                [BepInPlugin("com.redmod.$asm", "$asm", "1.0.0")]
                public class ModEntry : BasePlugin
                {
                    public override void Load()
                    {
                        Log.LogInfo("[$asm] loaded");

                        try
                        {
                            Il2CppInterop.Runtime.Injection.ClassInjector
                                .RegisterTypeInIl2Cpp<ModPanel>();
                            AddComponent<ModPanel>();
                        }
                        catch (Exception e) { Log.LogError("[$asm] inject: " + e); }
                    }
                }

                public class ModPanel : MonoBehaviour
                {
                    private static readonly ManualLogSource Log =
                        BepInEx.Logging.Logger.CreateLogSource("$asm");

                    private const float BaseW = 1280f;
                    private const float BaseH = 620f;

                    private float _scale = 1f, _offX, _offY;
                    private bool _open = true;
                    private int _value;

                    // Обязателен для инжектированных типов.
                    public ModPanel(IntPtr ptr) : base(ptr) { }

                    private void OnGUI()
                    {
                        _scale = Mathf.Min(Screen.width / BaseW, Screen.height / BaseH);
                        if (_scale <= 0.01f) _scale = 1f;
                        _offX = (Screen.width - BaseW * _scale) * 0.5f;
                        _offY = (Screen.height - BaseH * _scale) * 0.5f;

                        if (Button(R(20f, BaseH - 76f, 160f, 48f), _open ? "Закрыть" : "Открыть"))
                            _open = !_open;
                        if (!_open) return;

                        var panel = R(340f, 90f, 600f, 360f);
                        GUI.Box(panel, "$asm");

                        float x = panel.x + S(20f);
                        float y = panel.y + S(40f);

                        GUI.Label(new Rect(x, y, panel.width - S(40f), S(26f)),
                            "Значение: " + _value);
                        y += S(34f);

                        if (Button(new Rect(x, y, S(170f), S(40f)), "-100")) _value -= 100;
                        if (Button(new Rect(x + S(180f), y, S(170f), S(40f)), "+100")) _value += 100;
                    }

                    private float S(float v) { return v * _scale; }

                    private Rect R(float x, float y, float w, float h)
                    {
                        return new Rect(_offX + x * _scale, _offY + y * _scale,
                            w * _scale, h * _scale);
                    }

                    private bool Button(Rect r, string text)
                    {
                        GUI.Box(r, text);
                        var e = Event.current;
                        if (e == null || e.type != EventType.MouseUp) return false;
                        if (!r.Contains(e.mousePosition)) return false;
                        e.Use();
                        return true;
                    }
                }
            }
        """.trimIndent() + "\n"

        fun defaultSource(asm: String): String = """
            // $asm — исходник C#-мода (EmpireForge)
            // Игра: Our Empire Remake, Unity 6000.3.23f1, IL2CPP.
            // Загрузчик: BepInEx 6 (IL2CPP). Плагин кладётся в BepInEx/plugins.
            using BepInEx;
            using BepInEx.Unity.IL2CPP;
            using UnityEngine;

            namespace $asm
            {
                [BepInPlugin("com.redmod.$asm", "$asm", "1.0.0")]
                public class ModEntry : BasePlugin
                {
                    // Вызывается загрузчиком при старте игры.
                    public override void Load()
                    {
                        Log.LogInfo("[$asm] loaded");
                        Debug.Log("[$asm] loaded");
                    }
                }
            }
        """.trimIndent() + "\n"
    }
}
