package com.redmod.loader.core

import android.content.Context

/**
 * RedUI — UI-фреймворк для модов (assets/snippets/RedUI.cs).
 *
 * Библиотека — отдельный `namespace RedModUI { ... }`, который дописывается
 * в КОНЕЦ файла мода, а в начало добавляется `using RedModUI;`.
 * C#-исходники лежат в assets, а не в Kotlin-строках: в них много `$` и `{}`.
 */
object UiKit {
    private const val LIB_ASSET = "snippets/RedUI.cs"
    private const val TEMPLATE_ASSET = "snippets/UiTemplate.cs"
    const val NAMESPACE_MARK = "namespace RedModUI"
    const val USING_LINE = "using RedModUI;"

    @Volatile private var lib: String? = null
    @Volatile private var template: String? = null

    private fun read(context: Context, path: String): String =
        context.assets.open(path).bufferedReader(Charsets.UTF_8).use { it.readText() }
            .removePrefix("﻿")
            .replace("\r\n", "\n")

    fun library(context: Context): String =
        lib ?: read(context, LIB_ASSET).also { lib = it }

    /** Полный исходник нового мода с панелью: демо + библиотека. */
    fun templateSource(context: Context, asm: String): String {
        val t = template ?: read(context, TEMPLATE_ASSET).also { template = it }
        return t.replace("__ASM__", asm).trimEnd() + "\n\n" + library(context).trimEnd() + "\n"
    }

    fun hasLibrary(source: String): Boolean = source.contains(NAMESPACE_MARK)

    /**
     * Добавляет библиотеку в конец файла и `using RedModUI;` к остальным using.
     * Если библиотека уже есть — заменяет её на версию из приложения (обновление).
     */
    fun addLibrary(context: Context, source: String): String {
        var text = source
        val libText = library(context).trimEnd()

        val existing = findLibraryStart(text)
        text = if (existing >= 0) {
            text.substring(0, existing).trimEnd() + "\n\n" + libText + "\n"
        } else {
            text.trimEnd() + "\n\n" + libText + "\n"
        }

        if (!Regex("""(?m)^\s*using\s+RedModUI\s*;""").containsMatchIn(text)) {
            val usings = Regex("""(?m)^using\s+[^;=]+;[ \t]*$""").findAll(text)
                .filter { it.range.first < (findLibraryStart(text).takeIf { s -> s >= 0 } ?: text.length) }
                .toList()
            text = if (usings.isNotEmpty()) {
                val last = usings.last()
                text.substring(0, last.range.last + 1) + "\n" + USING_LINE + text.substring(last.range.last + 1)
            } else {
                USING_LINE + "\n" + text
            }
        }
        return text
    }

    /** Начало блока библиотеки (с её шапкой-комментарием), или -1. */
    private fun findLibraryStart(text: String): Int {
        val ns = text.indexOf(NAMESPACE_MARK)
        if (ns < 0) return -1
        val header = text.lastIndexOf("// RedUI ", ns)
        if (header < 0) return ns
        val lineStart = text.lastIndexOf("// ====", header).takeIf { it >= 0 } ?: header
        return lineStart
    }
}
