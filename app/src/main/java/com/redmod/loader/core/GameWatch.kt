package com.redmod.loader.core

import android.content.Context
import android.os.Build
import java.io.File

/**
 * Замечает обновление игры. Вызывается при каждом запуске приложения.
 *
 * - запоминает версию игры и сообщает, если она сменилась;
 * - сбрасывает каталог текстур, если data.unity3d игры уже не тот, из которого он собран;
 * - после обновления берёт новые сборки из BepInEx/interop, как только BepInEx их пересоберёт
 *   (это случается при первом запуске новой версии игры через FusionCore).
 *
 * Моды, собранные под прежнюю версию, помечает [ModDeps.check] по полю builtFor.
 */
object GameWatch {

    private const val KEY_VERSION = "gameVersion"
    private const val KEY_CODE = "gameVersionCode"
    private const val KEY_REFS_STALE = "refsStale"

    /** Возвращает сообщения для пользователя (пусто — ничего не изменилось). */
    fun check(context: Context, plugins: PluginsFolder, refsDir: File, mods: List<ModInfo>): List<String> {
        val info = runCatching { context.packageManager.getPackageInfo(GameTextures.GAME_PACKAGE, 0) }.getOrNull()
            ?: return emptyList()
        val version = info.versionName ?: "?"
        @Suppress("DEPRECATION")
        val code = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()

        val prefs = context.getSharedPreferences("redmod", Context.MODE_PRIVATE)
        val out = mutableListOf<String>()

        val prevVersion = prefs.getString(KEY_VERSION, null)
        val prevCode = prefs.getLong(KEY_CODE, -1L)
        val changed = prevVersion != null && (prevVersion != version || prevCode != code)
        if (prevVersion == null || changed) {
            prefs.edit().putString(KEY_VERSION, version).putLong(KEY_CODE, code).apply()
        }
        if (changed) {
            out += "Игра обновилась: $prevVersion → $version. Моды под старую версию могут не работать."
            prefs.edit().putBoolean(KEY_REFS_STALE, true).apply()
            val old = mods.filter { it.enabled && it.builtFor.isNotBlank() && it.builtFor != version }
            if (old.isNotEmpty()) out += "Собраны под прежнюю версию: ${old.joinToString { it.name }}"
            val unknown = mods.filter { it.enabled && !it.isTexturePack && it.builtFor.isBlank() && it.game.isBlank() }
            if (unknown.isNotEmpty()) out += "Неизвестно, под какую версию сделаны (проверьте в игре): ${unknown.joinToString { it.name }}"
        }

        if (GameTextures.isStale(context)) {
            GameTextures.clear(context)
            out += "Каталог текстур был собран из другой версии игры — сброшен, соберётся заново при открытии текстур пака."
        }

        if (prefs.getBoolean(KEY_REFS_STALE, false)) {
            when {
                !plugins.hasBepInEx ->
                    if (changed) out += "Сборки для компиляции остались от прежней версии игры. " +
                        "Выберите в настройках папку BepInEx — приложение обновит их само."
                plugins.interopModified() > info.lastUpdateTime -> {
                    out += plugins.importRefs(refsDir)
                    prefs.edit().putBoolean(KEY_REFS_STALE, false).apply()
                }
                changed -> out += "Запустите игру через FusionCore до главного меню: BepInEx пересоберёт interop, " +
                    "и при следующем открытии приложение обновит сборки для компиляции."
            }
        }
        return out
    }
}
