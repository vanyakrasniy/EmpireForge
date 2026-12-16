package com.redmod.loader.core

/**
 * Разбор BepInEx/LogOutput.log. BepInEx перезаписывает его при каждом запуске
 * игры, так что это всегда отчёт о последнем запуске.
 *
 * Строка лога: `[Info   :RedMod Texture Packs] текст`. Строки без такого
 * заголовка (стектрейсы) — продолжение предыдущей записи.
 */
object GameLog {

    enum class Level { FATAL, ERROR, WARNING, MESSAGE, INFO, DEBUG }

    data class Entry(val level: Level, val source: String, val text: String) {
        val isProblem: Boolean get() = level <= Level.WARNING
    }

    /** LOADED — без ошибок, ERRORS — загружен, но сам писал ошибки, FAILED — BepInEx его не загрузил. */
    enum class PluginState { LOADED, ERRORS, FAILED }

    data class Plugin(val name: String, val version: String, val state: PluginState, val reason: String?)

    data class Textures(
        val packs: Int,             // паков подхватил RedModTextures
        val swapped: Int,           // текстур подменено (swap/inplace)
        val failed: List<String>,   // имя: причина
        val sprites: Int            // спрайтов перенаправлено на замену
    )

    data class Report(
        val entries: List<Entry>,
        val chainloaderStarted: Boolean,
        val chainloaderDone: Boolean,
        val plugins: List<Plugin>,
        val textures: Textures?,
        val errors: Int,
        val warnings: Int,
        /** «Unable to execute IL2CPP chainloader» и т.п.: сломан сам BepInEx, а не мод. */
        val brokenLoader: Boolean = false
    )

    private val HEADER = Regex("""^\[(Fatal|Error|Warning|Message|Info|Debug)\s*:\s*(.*?)]\s?(.*)$""")
    private val LOADING = Regex("""^Loading \[(.+) ([^ \]]+)]$""")
    private val TEX_RESULT = Regex("""^\[Textures] (.+) \(([^()]+)\): (inplace|swap|fail)\s*(.*)$""")
    private val TEX_PACK = Regex("""^\[Textures] пак .+: \d+$""")
    private val TEX_SPRITES = Regex("""^\[Textures] спрайтов перенаправлено на замену: (\d+)$""")

    const val TEXTURES_SOURCE = "RedMod Texture Packs"

    fun parseEntries(text: String): List<Entry> {
        val out = mutableListOf<Entry>()
        var level = Level.INFO
        var source = ""
        val body = StringBuilder()
        var open = false
        fun flush() {
            if (open) out += Entry(level, source, body.toString().trimEnd())
            body.clear()
            open = false
        }
        for (raw in text.lineSequence()) {
            val line = raw.trimEnd('\r')
            val m = HEADER.matchEntire(line)
            if (m != null) {
                flush()
                level = Level.valueOf(m.groupValues[1].uppercase())
                source = m.groupValues[2].trim()
                body.append(m.groupValues[3])
                open = true
            } else if (open) {
                body.append('\n').append(line)
            } else if (line.isNotBlank()) {
                level = Level.INFO; source = ""; body.append(line); open = true
            }
        }
        flush()
        return out
    }

    fun parse(text: String): Report {
        val entries = parseEntries(text)

        // Ошибки BepInEx о конкретном плагине: «Error loading [Name ...]», «Could not load [Name ...]».
        val loaderErrors = entries.filter { it.source == "BepInEx" && it.level <= Level.ERROR }
        val plugins = entries
            .filter { it.source == "BepInEx" }
            .mapNotNull { LOADING.matchEntire(it.text.lineSequence().first()) }
            .map { m ->
                val name = m.groupValues[1]
                val fail = loaderErrors.firstOrNull { it.text.contains("[$name") }
                val own = entries.filter { it.source == name && it.level <= Level.ERROR }
                when {
                    fail != null -> Plugin(name, m.groupValues[2], PluginState.FAILED, fail.text.lineSequence().first())
                    own.isNotEmpty() -> Plugin(name, m.groupValues[2], PluginState.ERRORS,
                        "ошибок: ${own.size} — " + own.first().text.lineSequence().first())
                    else -> Plugin(name, m.groupValues[2], PluginState.LOADED, null)
                }
            }
            .distinctBy { it.name }
            .toMutableList()
        // Пропущенные из-за зависимостей тоже ничего не делают в игре.
        loaderErrors.filter { it.text.startsWith("Could not load [") }.forEach { e ->
            val name = e.text.substringAfter('[').substringBefore(']').substringBeforeLast(' ')
            if (plugins.none { it.name == name }) plugins += Plugin(name, "", PluginState.FAILED, e.text.lineSequence().first())
        }

        val tex = entries.filter { it.source == TEXTURES_SOURCE }
        val textures = if (tex.isEmpty()) null else {
            val results = tex.mapNotNull { TEX_RESULT.matchEntire(it.text.lineSequence().first()) }
                .associate { it.groupValues[1] to (it.groupValues[3] to it.groupValues[4].trim()) }
            Textures(
                packs = tex.count { TEX_PACK.matches(it.text) },
                swapped = results.count { it.value.first != "fail" },
                failed = results.filter { it.value.first == "fail" }.map { "${it.key}: ${it.value.second}" } +
                    tex.filter { it.level <= Level.ERROR }.map { it.text.lineSequence().first() },
                sprites = tex.sumOf { TEX_SPRITES.matchEntire(it.text)?.groupValues?.get(1)?.toInt() ?: 0 }
            )
        }

        return Report(
            entries = entries,
            chainloaderStarted = entries.any { it.source == "BepInEx" && it.text.startsWith("Chainloader initialized") },
            chainloaderDone = entries.any { it.source == "BepInEx" && it.text.startsWith("Chainloader startup complete") },
            plugins = plugins,
            textures = textures,
            errors = entries.count { it.level <= Level.ERROR },
            warnings = entries.count { it.level == Level.WARNING },
            brokenLoader = entries.any {
                (it.level == Level.FATAL && it.source == "BepInEx") ||
                    (it.level <= Level.ERROR && it.source == "Il2CppInterop")
            }
        )
    }
}
