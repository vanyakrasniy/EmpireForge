package com.redmod.loader.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * Зависимости, конфликты, версия игры и порядок загрузки модов.
 *
 * В mod.json:
 *
 *   "priority": 10,                         выше — грузится позже и перекрывает
 *   "requires": ["CoreLib>=1.2", "RedUI"],  или {"CoreLib": ">=1.2", "RedUI": ""}
 *   "conflicts": ["OldHud", "Cheats<2.0"],
 *   "game": ">=1.4, <2"
 *
 * Мод в requires/conflicts ищется по id (папка), name или assemblyName без учёта регистра.
 * Условие на версию: ">=1.2", "<2", "=1.3.0", "!=1.5", "1.4" / "1.4.x" (любая 1.4.*),
 * несколько через запятую или пробел — должны выполняться все.
 */
object ModDeps {

    enum class Level { ERROR, WARN }

    data class Issue(val level: Level, val text: String)

    data class Dep(val id: String, val range: String) {
        override fun toString() = if (range.isBlank()) id else "$id $range"
    }

    /** "requires": массив строк или объект id -> условие. */
    fun readList(json: JSONObject, key: String): List<String> = when (val v = json.opt(key)) {
        is JSONArray -> (0 until v.length()).map { v.optString(it).trim() }.filter { it.isNotEmpty() }
        is JSONObject -> v.keys().asSequence().map { k -> "$k ${v.optString(k)}".trim() }.toList()
        is String -> v.split(',', ';').map { it.trim() }.filter { it.isNotEmpty() }
        else -> emptyList()
    }

    fun parseDep(raw: String): Dep {
        val s = raw.trim()
        val cut = s.indexOfFirst { it.isWhitespace() || it in "<>=!@^~" }
        if (cut < 0) return Dep(s, "")
        return Dep(s.substring(0, cut).trim(), s.substring(cut).trimStart('@').trim())
    }

    // ----- версии -----

    private fun parts(v: String): List<String> =
        v.trim().removePrefix("v").removePrefix("V").split('.', '-', '+', '_').filter { it.isNotEmpty() }

    /** Сравнение версий по частям: 1.10 > 1.9, 1.2 == 1.2.0. */
    fun compare(a: String, b: String): Int {
        val pa = parts(a)
        val pb = parts(b)
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { "0" }
            val y = pb.getOrElse(i) { "0" }
            val nx = x.toLongOrNull()
            val ny = y.toLongOrNull()
            val c = if (nx != null && ny != null) nx.compareTo(ny) else x.compareTo(y, ignoreCase = true)
            if (c != 0) return c
        }
        return 0
    }

    /** Удовлетворяет ли [version] условию [range]. Пустое условие — любая версия. */
    fun matches(version: String, range: String): Boolean {
        val clauses = range.split(',', ' ', ';').map { it.trim() }.filter { it.isNotEmpty() && it != "*" }
        // "id >= 1.2" — оператор и версия пришли раздельно
        val joined = mutableListOf<String>()
        for (c in clauses) {
            if (joined.isNotEmpty() && joined.last().all { it in "<>=!" }) joined[joined.size - 1] += c
            else joined += c
        }
        return joined.all { clause ->
            val op = clause.takeWhile { it in "<>=!" }
            val v = clause.substring(op.length)
            when (op) {
                ">=" -> compare(version, v) >= 0
                "<=" -> compare(version, v) <= 0
                ">" -> compare(version, v) > 0
                "<" -> compare(version, v) < 0
                "!=" -> compare(version, v) != 0
                "=", "==" -> compare(version, v) == 0
                "" -> prefixMatch(version, v)
                else -> false
            }
        }
    }

    /** "1.4" и "1.4.x" совпадают с 1.4, 1.4.0, 1.4.7. */
    private fun prefixMatch(version: String, pattern: String): Boolean {
        val want = parts(pattern).takeWhile { it != "x" && it != "X" && it != "*" }
        val have = parts(version)
        return want.withIndex().all { (i, p) ->
            val h = have.getOrElse(i) { "0" }
            val np = p.toLongOrNull()
            val nh = h.toLongOrNull()
            if (np != null && nh != null) np == nh else p.equals(h, ignoreCase = true)
        }
    }

    // ----- проверка -----

    fun refersTo(mod: ModInfo, id: String): Boolean =
        mod.id.equals(id, true) || mod.name.equals(id, true) || mod.assemblyName.equals(id, true)

    /**
     * Проблемы каждого включённого мода: id -> список.
     * [gameVersion] — версия установленной игры (null — неизвестна, не проверяем).
     */
    fun check(mods: List<ModInfo>, gameVersion: String?): Map<String, List<Issue>> {
        val out = linkedMapOf<String, MutableList<Issue>>()
        fun add(mod: ModInfo, level: Level, text: String) {
            out.getOrPut(mod.id) { mutableListOf() } += Issue(level, text)
        }
        val enabled = mods.filter { it.enabled }

        for (mod in enabled) {
            for (dep in mod.requires.map(::parseDep)) {
                val found = mods.filter { it.id != mod.id && refersTo(it, dep.id) }
                val on = found.filter { it.enabled }
                when {
                    found.isEmpty() -> add(mod, Level.ERROR, "нужен мод $dep — не установлен")
                    on.isEmpty() -> add(mod, Level.ERROR, "нужен мод ${found[0].name} — выключен")
                    on.none { matches(it.version, dep.range) } ->
                        add(mod, Level.ERROR, "нужен ${on[0].name} ${dep.range}, стоит ${on[0].version}")
                }
            }
            for (c in mod.conflicts.map(::parseDep)) {
                for (other in enabled) {
                    if (other.id == mod.id || !refersTo(other, c.id) || !matches(other.version, c.range)) continue
                    add(mod, Level.ERROR, "конфликтует с «${other.name}»")
                    add(other, Level.ERROR, "конфликтует с «${mod.name}» (указано в ${mod.name})")
                }
            }
            if (gameVersion != null && mod.game.isNotBlank() && !matches(gameVersion, mod.game)) {
                add(mod, Level.WARN, "сделан для игры ${mod.game}, установлена $gameVersion")
            } else if (gameVersion != null && mod.game.isBlank() && mod.builtFor.isNotBlank() && mod.builtFor != gameVersion) {
                add(
                    mod, Level.WARN,
                    if (mod.isTexturePack) "замены выбраны в игре ${mod.builtFor}, установлена $gameVersion — проверьте их в игре"
                    else "собран под игру ${mod.builtFor}, установлена $gameVersion — пересоберите"
                )
            }
        }

        for (cycle in cycles(enabled)) {
            val names = cycle.joinToString(" → ") { it.name }
            cycle.forEach { add(it, Level.ERROR, "циклическая зависимость: $names") }
        }

        // Текстур паки с общими заменами: побеждает тот, что грузится позже.
        val packs = loadOrder(enabled).filter { it.isTexturePack }
        val ids = packs.associateWith { TexturePack(it).replacedIds() }
        for ((i, low) in packs.withIndex()) {
            for (high in packs.drop(i + 1)) {
                val n = ids.getValue(low).count { it in ids.getValue(high) }
                if (n > 0) add(low, Level.WARN, "$n замен перекрывает «${high.name}» (у него приоритет выше)")
            }
        }

        // Дубли конфликтов (A и B указали друг друга) не нужны.
        return out.mapValues { (_, v) -> v.distinct() }
    }

    /** Ошибки, из-за которых мод нельзя ставить в игру. */
    fun blocking(mod: ModInfo, mods: List<ModInfo>, gameVersion: String?): List<String> {
        val on = mod.copy(enabled = true)
        val all = mods.map { if (it.id == mod.id) on else it }.let { if (it.any { m -> m.id == mod.id }) it else it + on }
        return check(all, gameVersion)[mod.id].orEmpty().filter { it.level == Level.ERROR }.map { it.text }
    }

    /** Включённые моды, которые требуют [mod] (их сломает его выключение). */
    fun dependents(mod: ModInfo, mods: List<ModInfo>): List<ModInfo> =
        mods.filter { m -> m.enabled && m.id != mod.id && m.requires.any { refersTo(mod, parseDep(it).id) } }

    private fun depsOf(mod: ModInfo, pool: List<ModInfo>): List<ModInfo> =
        mod.requires.mapNotNull { r -> val d = parseDep(r); pool.firstOrNull { it.id != mod.id && refersTo(it, d.id) } }

    private fun cycles(pool: List<ModInfo>): List<List<ModInfo>> {
        val result = mutableListOf<List<ModInfo>>()
        val done = mutableSetOf<String>()
        val stack = mutableListOf<ModInfo>()
        fun visit(m: ModInfo) {
            val at = stack.indexOfFirst { it.id == m.id }
            if (at >= 0) { result += stack.subList(at, stack.size).toList(); return }
            if (m.id in done) return
            stack += m
            depsOf(m, pool).forEach(::visit)
            stack.removeAt(stack.size - 1)
            done += m.id
        }
        pool.forEach(::visit)
        return result.distinctBy { c -> c.map { it.id }.sorted() }
    }

    /**
     * Порядок загрузки: зависимости раньше зависящих, дальше по приоритету
     * (меньше — раньше, значит больший приоритет перекрывает), затем по имени.
     * Моды из циклов идут в конце в том же порядке.
     */
    fun loadOrder(mods: List<ModInfo>): List<ModInfo> {
        val key = compareBy<ModInfo>({ it.priority }, { it.name.lowercase() }, { it.id })
        val left = mods.sortedWith(key).toMutableList()
        val order = mutableListOf<ModInfo>()
        while (left.isNotEmpty()) {
            val next = left.firstOrNull { m -> depsOf(m, left).isEmpty() } ?: left.first()
            order += next
            left.remove(next)
        }
        return order
    }
}
