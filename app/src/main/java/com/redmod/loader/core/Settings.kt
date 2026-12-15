package com.redmod.loader.core

import android.content.Context
import java.io.File

/**
 * Настройки приложения. Хранятся в SharedPreferences.
 *
 * modsDir  — куда складывать моды (по умолчанию app-specific external files).
 * refsDir  — сюда пользователь кладёт DLL-зависимости (UnityEngine.dll,
 *            Assembly-CSharp.dll и т.п.), извлечённые из APK игры.
 * pcUrl    — адрес ПК-компилятора (например http://192.168.1.10:5005).
 */
class Settings(context: Context) {

    private val app: Context = context.applicationContext
    private val prefs = app.getSharedPreferences("redmod", Context.MODE_PRIVATE)

    val defaultModsDir: File =
        File(app.getExternalFilesDir(null) ?: app.filesDir, "mods")

    /** Папка с reference-сборками, которые подключаются при компиляции. */
    val refsDir: File = File(app.filesDir, "refs")

    var modsDir: File
        get() = File(prefs.getString("modsDir", defaultModsDir.absolutePath)!!)
        set(value) {
            prefs.edit().putString("modsDir", value.absolutePath).apply()
            value.mkdirs()
        }

    var pcUrl: String
        get() = prefs.getString("pcUrl", "http://192.168.1.100:5005")!!
        set(value) = prefs.edit().putString("pcUrl", value).apply()

    /** Ссылка на каталог модов (JSON, см. [Catalog]). */
    var catalogUrl: String
        get() = prefs.getString("catalogUrl", Catalog.DEFAULT_URL)!!.ifBlank { Catalog.DEFAULT_URL }
        set(value) = prefs.edit().putString("catalogUrl", value.trim()).apply()

    /** SAF tree URI папки BepInEx/plugins загрузчика (null — не выбрана). */
    var pluginsTreeUri: String?
        get() = prefs.getString("pluginsTreeUri", null)
        set(value) = prefs.edit().putString("pluginsTreeUri", value).apply()

    var engine: CompileEngine
        get() = runCatching {
            CompileEngine.valueOf(prefs.getString("engine", CompileEngine.AUTO.name)!!)
        }.getOrDefault(CompileEngine.AUTO)
        set(value) = prefs.edit().putString("engine", value.name).apply()

    /**
     * Режим отладки: в список модов добавляется готовый UiInspector.
     * В самой игре инспектор включается кнопкой «UI» (и конфигом
     * BepInEx/config/com.redmod.uiinspector.cfg).
     */
    var debugInspector: Boolean
        get() = prefs.getBoolean("debugInspector", false)
        set(value) = prefs.edit().putBoolean("debugInspector", value).apply()

    fun ensureDirs() {
        modsDir.mkdirs()
        refsDir.mkdirs()
    }

    /**
     * Reference-сборки для этого билда игры (Unity 6000.3.23f1, IL2CPP, metadata v39)
     * лежат в assets/refs. Это результат Cpp2IL + Il2CppInterop, поэтому имена
     * Il2Cppmscorlib/UnityEngine.* совпадают с тем, что ожидает BepInEx 6 IL2CPP.
     *
     * Копируем при первом запуске и после обновления приложения (REF_SEED_VERSION).
     * Пользовательские DLL, добавленные вручную, не трогаем.
     */
    fun seedDefaultRefs(force: Boolean = false): Int {
        refsDir.mkdirs()
        val version = prefs.getInt("refsSeedVersion", -1)
        val needSeed = force || version < REF_SEED_VERSION
        if (!needSeed) return 0

        var copied = 0
        try {
            val names = app.assets.list("refs") ?: emptyArray()
            for (name in names) {
                if (!name.endsWith(".dll", ignoreCase = true)) continue
                val target = File(refsDir, name)
                if (!force && target.exists() && version == REF_SEED_VERSION) continue
                try {
                    app.assets.open("refs/$name").use { input ->
                        target.outputStream().use { output -> input.copyTo(output) }
                    }
                    copied++
                } catch (_: Exception) {
                }
            }
            prefs.edit().putInt("refsSeedVersion", REF_SEED_VERSION).apply()
        } catch (_: Exception) {
        }
        return copied
    }

    fun referenceFiles(): List<File> =
        refsDir.listFiles { f -> f.isFile && f.name.endsWith(".dll", ignoreCase = true) }
            ?.sortedBy { it.name.lowercase() }
            ?: emptyList()

    companion object {
        const val REF_SEED_VERSION = 1
    }
}
