package com.redmod.loader.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

/**
 * Папка BepInEx игры в FusionCore (или сразу BepInEx/plugins), выбранная
 * через системный диалог (SAF). На Android 11+ без SAF писать в чужую папку
 * нельзя, а с ним доступ к выбранному дереву сохраняется между запусками.
 *
 * Включённый и собранный мод копируется туда как <Asm>.dll, выключенный — удаляется.
 */
class PluginsFolder(private val context: Context, private val settings: Settings) {

    private val treeUri: Uri?
        get() = settings.pluginsTreeUri?.let(Uri::parse)

    private fun root(): DocumentFile? =
        treeUri?.let { DocumentFile.fromTreeUri(context, it) }?.takeIf { it.canWrite() }

    /**
     * Папка BepInEx, если выбрана она (а не сама plugins). Из неё берутся
     * сборки игры для компиляции: interop/ и core/ создаёт FusionCore.
     */
    private fun bepInEx(): DocumentFile? = root()?.takeIf { it.name.equals("BepInEx", ignoreCase = true) }

    /** Папка plugins: выбранная напрямую или BepInEx/plugins. */
    private fun dir(): DocumentFile? {
        val r = root() ?: return null
        if (!r.name.equals("BepInEx", ignoreCase = true)) return r
        return r.findFile("plugins")?.takeIf { it.isDirectory } ?: r.createDirectory("plugins")
    }

    val hasBepInEx: Boolean get() = bepInEx() != null

    /**
     * Копирует сборки игры (Assembly-CSharp, Il2Cpp*, UnityEngine*, BepInEx, Harmony)
     * из BepInEx/interop и BepInEx/core в [refsDir]. Возвращает текст для лога.
     */
    fun importRefs(refsDir: java.io.File): String {
        val b = bepInEx() ?: return "Выберите в настройках папку BepInEx игры (FusionCore), а не plugins"
        val interop = b.findFile("interop")
        if (interop == null || interop.listFiles().none { it.name?.endsWith(".dll", true) == true }) {
            return "В BepInEx/interop пусто: запустите игру через FusionCore и дождитесь главного меню"
        }
        refsDir.mkdirs()
        var copied = 0
        val missing = mutableListOf<String>()
        val sources = listOfNotNull(interop, b.findFile("core"))
        for (name in REF_NAMES) {
            val f = sources.firstNotNullOfOrNull { it.findFile("$name.dll") }
            if (f == null) { missing += name; continue }
            runCatching {
                context.contentResolver.openInputStream(f.uri)!!.use { input ->
                    java.io.File(refsDir, "$name.dll").outputStream().use { input.copyTo(it) }
                }
                copied++
            }.onFailure { missing += name }
        }
        return if (missing.isEmpty()) "Сборки игры взяты из FusionCore: $copied DLL"
        else "Сборки игры: $copied DLL, не найдено ${missing.size}: ${missing.take(5).joinToString()}"
    }

    val isSet: Boolean get() = treeUri != null

    /** Человекочитаемый путь, например primary:BepInEx_Launcher/.../plugins. */
    val label: String?
        get() = treeUri?.let { runCatching { DocumentsContract.getTreeDocumentId(it) }.getOrNull() }

    /** Запоминает папку из OpenDocumentTree и берёт постоянное разрешение. */
    fun select(uri: Uri) {
        val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        treeUri?.takeIf { it != uri }?.let { old ->
            runCatching { context.contentResolver.releasePersistableUriPermission(old, flags) }
        }
        context.contentResolver.takePersistableUriPermission(uri, flags)
        settings.pluginsTreeUri = uri.toString()
    }

    /** Копирует DLL мода в plugins. Возвращает текст для лога. */
    fun install(mod: ModInfo): String {
        if (mod.isTexturePack) return installPack(mod)
        val d = dir() ?: return "Папка плагинов не выбрана или недоступна (Настройки)"
        if (mod.isFolderPlugin) return installFolder(d, mod)
        if (!mod.dllFile.exists()) return "${mod.name}: DLL ещё не собран"
        val name = mod.dllFile.name
        return try {
            val target = d.findFile(name)
                ?: d.createFile("application/octet-stream", name)
                ?: return "Не удалось создать $name в папке плагинов"
            context.contentResolver.openOutputStream(target.uri, "wt")!!.use { out ->
                mod.dllFile.inputStream().use { it.copyTo(out) }
            }
            "Скопировано в plugins: $name"
        } catch (e: Exception) {
            "Ошибка копирования $name в plugins: ${e.message}"
        }
    }

    /**
     * DLL, положенные в plugins вручную (не из приложения), добавляются в список
     * модов как импортированные и включённые. После этого ими можно управлять:
     * выключение убирает DLL из plugins (копия остаётся в приложении), удаление — стирает.
     */
    fun adoptForeign(repo: ModRepository): List<String> {
        val d = dir() ?: return emptyList()
        val mods = repo.listMods()
        val knownDlls = mods.filterNot { it.isFolderPlugin }.map { it.dllFile.name.lowercase() }.toSet()
        val knownFolders = mods.filter { it.isFolderPlugin }.map { it.pluginFolder.lowercase() }.toSet() +
            TEXTURES_DIR.lowercase()
        val messages = mutableListOf<String>()
        for (f in d.listFiles()) {
            val name = f.name ?: continue
            if (f.isDirectory) {
                // plugins/<Мод>/... — целая папка становится одним модом.
                if (name.lowercase() in knownFolders || !containsDll(f)) continue
                runCatching {
                    repo.importFolderPlugin(name) { target -> copyTreeFrom(f, target) }
                    messages += "Найдена папка в plugins: $name/"
                }.onFailure { messages += "Не удалось прочитать папку $name: ${it.message}" }
                continue
            }
            if (!name.endsWith(".dll", true) || name.lowercase() in knownDlls) continue
            runCatching {
                val bytes = context.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() }
                repo.importDll(name.substringBeforeLast('.'), bytes, enabled = true)
                messages += "Найден в plugins: $name"
            }.onFailure { messages += "Не удалось прочитать $name: ${it.message}" }
        }
        return messages
    }

    private fun containsDll(dir: DocumentFile): Boolean =
        dir.listFiles().any { f ->
            if (f.isDirectory) containsDll(f) else f.name?.endsWith(".dll", true) == true
        }

    /** plugins/<папка> (SAF) → локальная папка. */
    private fun copyTreeFrom(src: DocumentFile, target: java.io.File) {
        target.mkdirs()
        for (f in src.listFiles()) {
            val name = f.name ?: continue
            val out = java.io.File(target, name)
            if (f.isDirectory) copyTreeFrom(f, out)
            else context.contentResolver.openInputStream(f.uri)!!.use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
    }

    /** Локальная папка → plugins/<папка> (SAF). */
    private fun copyTreeTo(src: java.io.File, target: DocumentFile) {
        for (f in src.listFiles() ?: emptyArray()) {
            if (f.isDirectory) {
                val sub = child(target, f.name) ?: throw IllegalStateException("не удалось создать ${f.name}")
                copyTreeTo(f, sub)
            } else {
                writeFile(target, f.name) { out -> f.inputStream().use { it.copyTo(out) } }
            }
        }
    }

    /** Ставит мод-папку целиком: plugins/<pluginFolder>/... */
    private fun installFolder(d: DocumentFile, mod: ModInfo): String {
        if (!mod.pluginFilesDir.exists()) return "${mod.name}: нет файлов плагина"
        return try {
            d.findFile(mod.pluginFolder)?.delete()
            val target = d.createDirectory(mod.pluginFolder)
                ?: return "Не удалось создать папку ${mod.pluginFolder} в plugins"
            copyTreeTo(mod.pluginFilesDir, target)
            "Скопировано в plugins: ${mod.pluginFolder}/"
        } catch (e: Exception) {
            "Ошибка копирования ${mod.pluginFolder}/ в plugins: ${e.message}"
        }
    }

    /** Убирает DLL мода из plugins (мод выключен или удалён). */
    fun remove(mod: ModInfo): String {
        if (mod.isTexturePack) return removePack(mod)
        val d = dir() ?: return ""
        if (mod.isFolderPlugin) {
            val folder = d.findFile(mod.pluginFolder)?.takeIf { it.isDirectory } ?: return ""
            return if (folder.delete()) "Убрано из plugins: ${mod.pluginFolder}/"
            else "Не удалось удалить ${mod.pluginFolder}/"
        }
        val f = d.findFile(mod.dllFile.name) ?: return ""
        return if (f.delete()) "Убрано из plugins: ${f.name}" else "Не удалось удалить ${f.name}"
    }

    // ----- текстур паки -----
    //
    //   plugins/RedModTextures/RedModTextures.dll   общий загрузчик (из assets)
    //   plugins/RedModTextures/packs/<modId>/...    сборка пака (manifest.tsv + *.rgba.gz)
    //   plugins/RedModTextures/status.txt           отчёт плагина о последнем запуске

    private fun child(parent: DocumentFile, name: String): DocumentFile? =
        parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name)

    private fun writeFile(parent: DocumentFile, name: String, write: (java.io.OutputStream) -> Unit) {
        val f = parent.findFile(name)
            ?: parent.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("не удалось создать $name")
        context.contentResolver.openOutputStream(f.uri, "wt")!!.use(write)
    }

    /** Кладёт/обновляет RedModTextures.dll. */
    private fun ensureTextureRuntime(root: DocumentFile): DocumentFile {
        val rt = child(root, TEXTURES_DIR) ?: throw IllegalStateException("не удалось создать $TEXTURES_DIR")
        val dll = context.assets.open("bundled/TexturePacks/$TEXTURES_DLL").use { it.readBytes() }
        val existing = rt.findFile(TEXTURES_DLL)
        if (existing == null || existing.length() != dll.size.toLong()) {
            writeFile(rt, TEXTURES_DLL) { it.write(dll) }
        }
        // старые копии плагина («RedModTextures - COMP.dll» и т.п.) BepInEx тоже грузит
        rt.listFiles().filter {
            val n = it.name ?: ""
            n != TEXTURES_DLL && n.startsWith("RedModTextures") && n.endsWith(".dll", ignoreCase = true)
        }.forEach { it.delete() }
        return rt
    }

    /** После обновления APK кладёт свежий RedModTextures.dll, если паки уже стоят. */
    fun updateTextureRuntime() {
        val d = dir() ?: return
        if (d.findFile(TEXTURES_DIR)?.isDirectory != true) return
        runCatching { ensureTextureRuntime(d) }
    }

    /** Собирает пак и копирует его в plugins/RedModTextures/packs/<id>. */
    fun installPack(mod: ModInfo): String {
        val d = dir() ?: return "Папка плагинов не выбрана или недоступна (Настройки)"
        return try {
            val pack = TexturePack(mod)
            val result = pack.build(context)
            val rt = ensureTextureRuntime(d)
            val packs = child(rt, "packs") ?: return "Не удалось создать папку packs"
            packs.findFile(mod.id)?.delete()
            if (result.textures == 0) return "${mod.name}: замен нет — в игру нечего ставить"
            val target = packs.createDirectory(mod.id) ?: return "Не удалось создать папку пака"
            pack.buildDir.listFiles()?.forEach { f ->
                writeFile(target, f.name) { out -> f.inputStream().use { it.copyTo(out) } }
            }
            "Текстур пак «${mod.name}»: ${result.replacements} замен → ${result.textures} текстур в plugins/$TEXTURES_DIR"
        } catch (e: Exception) {
            "Ошибка установки текстур пака ${mod.name}: ${e.message}"
        }
    }

    fun removePack(mod: ModInfo): String {
        val d = dir() ?: return ""
        val f = d.findFile(TEXTURES_DIR)?.findFile("packs")?.findFile(mod.id) ?: return ""
        return if (f.delete()) "Убрано из plugins: текстур пак ${mod.name}" else "Не удалось удалить текстур пак ${mod.name}"
    }

    /** Отчёт плагина: какие текстуры применились в игре и как. null — игра ещё не запускалась. */
    fun readTextureStatus(): Pair<String, Map<String, String>>? {
        val d = dir() ?: return null
        val f = d.findFile(TEXTURES_DIR)?.findFile("status.txt") ?: return null
        return runCatching {
            val text = context.contentResolver.openInputStream(f.uri)!!.use { it.bufferedReader().readText() }
            val header = text.lineSequence().firstOrNull { it.startsWith("#") }?.removePrefix("#")?.trim() ?: ""
            header to TexturePack.parseStatus(text)
        }.getOrNull()
    }

    /** Приводит plugins в соответствие со списком модов. */
    fun syncAll(mods: List<ModInfo>): String {
        if (dir() == null) return "Папка плагинов не выбрана или недоступна"
        var copied = 0
        var removed = 0
        val errors = mutableListOf<String>()
        for (mod in mods) {
            if (mod.enabled && mod.isCompiled) {
                val r = install(mod)
                if (r.startsWith("Скопировано") || r.startsWith("Текстур пак")) copied++ else errors += r
            } else if (!mod.enabled) {
                if (remove(mod).startsWith("Убрано")) removed++
            }
        }
        return buildString {
            append("Синхронизация: скопировано $copied, убрано $removed")
            errors.forEach { append("\n").append(it) }
        }
    }

    companion object {
        const val TEXTURES_DIR = "RedModTextures"
        const val TEXTURES_DLL = "RedModTextures.dll"

        const val FUSION_BEPINEX = "FusionCore/com.SKGames.OurEmpireRemake/BepInEx"

        /** Сборки, против которых компилируются моды (как раньше были в assets/refs). */
        val REF_NAMES = listOf(
            "0Harmony",
            "Assembly-CSharp",
            "BepInEx.Core",
            "BepInEx.Unity.Common",
            "BepInEx.Unity.IL2CPP",
            "Il2CppInterop.Runtime",
            "Il2CppMono.Security",
            "Il2CppSystem.Configuration",
            "Il2CppSystem.Core",
            "Il2CppSystem.Xml",
            "Il2CppSystem",
            "Il2Cppmscorlib",
            "NativeFilePicker.Runtime",
            "NativeShare.Runtime",
            "Unity.2D.Animation.Runtime",
            "Unity.2D.Common.Runtime",
            "Unity.Burst.Unsafe",
            "Unity.Burst",
            "Unity.Collections.LowLevel.ILSupport",
            "Unity.Collections",
            "Unity.InternalAPIEngineBridge.001",
            "Unity.Mathematics",
            "UnityEngine.AIModule",
            "UnityEngine.AdaptivePerformanceModule",
            "UnityEngine.AndroidJNIModule",
            "UnityEngine.AnimationModule",
            "UnityEngine.AudioModule",
            "UnityEngine.CoreModule",
            "UnityEngine.GridModule",
            "UnityEngine.HierarchyCoreModule",
            "UnityEngine.IMGUIModule",
            "UnityEngine.ImageConversionModule",
            "UnityEngine.InputForUIModule",
            "UnityEngine.InputLegacyModule",
            "UnityEngine.JSONSerializeModule",
            "UnityEngine.MultiplayerModule",
            "UnityEngine.Physics2DModule",
            "UnityEngine.PhysicsModule",
            "UnityEngine.PropertiesModule",
            "UnityEngine.SharedInternalsModule",
            "UnityEngine.SpriteShapeModule",
            "UnityEngine.SubsystemsModule",
            "UnityEngine.TextCoreFontEngineModule",
            "UnityEngine.TextCoreTextEngineModule",
            "UnityEngine.TextRenderingModule",
            "UnityEngine.TilemapModule",
            "UnityEngine.UI",
            "UnityEngine.UIElementsModule",
            "UnityEngine.UIModule",
            "UnityEngine.UnityWebRequestModule",
            "UnityEngine",
            "__Generated"
        )

        /** Стартовая папка для диалога выбора: BepInEx в FusionCore (Android 8+). */
        fun initialUri(): Uri? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:$FUSION_BEPINEX"
                )
            } else null
    }
}
