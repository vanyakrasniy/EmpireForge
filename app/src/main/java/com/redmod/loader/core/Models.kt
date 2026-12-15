package com.redmod.loader.core

import java.io.File

/**
 * Описание одного мода. Один мод = одна папка в каталоге mods:
 *
 *   mods/<id>/mod.json      — метаданные
 *   mods/<id>/Source.cs     — исходник на C#
 *   mods/<id>/<asm>.dll     — результат компиляции
 */
data class ModInfo(
    val id: String,
    val name: String,
    val version: String,
    val author: String,
    val assemblyName: String,
    val entryType: String,
    val enabled: Boolean,
    val dir: File,
    /** [TYPE_CODE] — C#-плагин, [TYPE_TEXTURES] — текстур пак. */
    val type: String = TYPE_CODE,
    /**
     * Мод, найденный во вложенной папке plugins (plugins/<pluginFolder>/...).
     * Все его файлы хранятся в <dir>/plugin/ и ставятся в игру той же папкой.
     * Пусто — обычный мод: один <Asm>.dll прямо в plugins.
     */
    val pluginFolder: String = "",
    /**
     * Порядок загрузки: из двух модов с одинаковыми заменами побеждает
     * тот, у кого приоритет выше. Зависимости грузятся раньше в любом случае.
     */
    val priority: Int = 0,
    /** Нужные моды: "id", "id>=1.2", "id 1.x" (см. [ModDeps]). */
    val requires: List<String> = emptyList(),
    /** Моды, с которыми этот не работает: "id" или "id<2.0". */
    val conflicts: List<String> = emptyList(),
    /** Версии игры, под которые сделан мод: ">=1.4, <2", "1.4.x". Пусто — любые. */
    val game: String = "",
    /**
     * Версия игры, под которую мод собран (DLL скомпилирован против её сборок,
     * замены пака выбраны по её каталогу). Пишет само приложение ([ModRepository.stampGame]).
     */
    val builtFor: String = ""
) {
    val isFolderPlugin: Boolean get() = pluginFolder.isNotEmpty()
    val pluginFilesDir: File get() = File(dir, PLUGIN_FILES)
    val sourceFile: File get() = File(dir, "Source.cs")
    val dllFile: File
        get() = if (isFolderPlugin) File(pluginFilesDir, "$assemblyName.dll") else File(dir, "$assemblyName.dll")
    val metaFile: File get() = File(dir, "mod.json")
    val isTexturePack: Boolean get() = type == TYPE_TEXTURES

    /** Импортированный готовый DLL без исходника: редактор для него не открываем. */
    val isBinaryOnly: Boolean
        get() = !isTexturePack && !sourceFile.exists() && dllFile.exists()

    /** Для текстур пака — есть ли хоть одна замена. */
    val isCompiled: Boolean
        get() = if (isTexturePack) TexturePack(this).count() > 0 else dllFile.exists()

    companion object {
        const val TYPE_CODE = "code"
        const val TYPE_TEXTURES = "texturepack"
        const val PLUGIN_FILES = "plugin"
    }
}

data class CompileOutcome(
    val ok: Boolean,
    val dllBytes: ByteArray?,
    val messages: List<String>,
    val engine: String
)

enum class CompileEngine { DEVICE, PC, AUTO }

data class ReferenceDll(
    val name: String,
    val file: File
)
