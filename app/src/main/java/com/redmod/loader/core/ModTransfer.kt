package com.redmod.loader.core

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Импорт и экспорт модов.
 *
 * Экспорт — ZIP с папкой мода:  <id>/mod.json, <id>/Source.cs, <id>/<Asm>.dll, <id>/replacements/...
 * («Экспорт всех» кладёт в один архив несколько таких папок.)
 *
 * Импорт понимает:
 *   * .dll — готовый плагин (мод без исходника);
 *   * .cs  — исходник, из него создаётся мод, который можно собрать;
 *   * .zip — архив, сделанный экспортом, или любой архив с .dll / .cs внутри.
 */
class ModTransfer(private val repo: ModRepository) {

    data class Result(val mods: List<ModInfo>, val messages: List<String>)

    /**
     * Импортирует один файл. [fileName] нужен, чтобы понять тип и имя мода.
     * [replace] — обновление из каталога: папка мода с тем же id заменяется, а не копируется рядом.
     */
    fun import(fileName: String, input: InputStream, replace: Boolean = false): Result {
        val lower = fileName.lowercase()
        return when {
            lower.endsWith(".zip") -> importZip(input, fileName, replace)
            lower.endsWith(".dll") -> {
                val mod = repo.importDll(fileName.substringBeforeLast('.'), input.readBytes())
                Result(listOf(mod), listOf("Импортирован DLL: ${mod.name}"))
            }
            lower.endsWith(".cs") -> {
                val mod = repo.importSource(fileName.substringBeforeLast('.'), input.bufferedReader().readText())
                Result(listOf(mod), listOf("Импортирован исходник: ${mod.name} (откройте и соберите)"))
            }
            else -> Result(emptyList(), listOf("$fileName: неизвестный тип (нужен .zip, .dll или .cs)"))
        }
    }

    private fun importZip(input: InputStream, fileName: String, replace: Boolean): Result {
        // Распаковываем во временную папку: так проще разобрать структуру архива.
        val tmp = File(repo.root.parentFile ?: repo.root, ".import_${System.nanoTime()}")
        try {
            tmp.mkdirs()
            ZipInputStream(input).use { zip ->
                var e: ZipEntry? = zip.nextEntry
                while (e != null) {
                    val out = File(tmp, e.name)
                    // защита от ../ в именах
                    if (!out.canonicalPath.startsWith(tmp.canonicalPath + File.separator)) {
                        e = zip.nextEntry; continue
                    }
                    if (e.isDirectory) out.mkdirs() else {
                        out.parentFile?.mkdirs()
                        out.outputStream().use { zip.copyTo(it) }
                    }
                    e = zip.nextEntry
                }
            }

            val imported = mutableListOf<ModInfo>()
            val messages = mutableListOf<String>()

            // 1) Папки мода с mod.json (экспорт EmpireForge).
            val modDirs = tmp.walkTopDown().filter { it.isDirectory && File(it, "mod.json").exists() }.toList()
            for (dir in modDirs) {
                val mod = repo.importFolder(dir, replace)
                imported += mod
                messages += "Импортирован мод: ${mod.name} ${mod.version}"
            }

            // 2) Остальные .dll / .cs вне папок мода — каждый как отдельный мод.
            val loose = tmp.walkTopDown().filter { f ->
                f.isFile && modDirs.none { f.startsWith(it) } &&
                    (f.name.endsWith(".dll", true) || f.name.endsWith(".cs", true))
            }.toList()
            for (f in loose) {
                val r = f.inputStream().use { import(f.name, it) }
                imported += r.mods
                messages += r.messages
            }

            if (imported.isEmpty()) messages += "$fileName: в архиве нет модов (.dll, .cs или mod.json)"
            return Result(imported, messages)
        } finally {
            tmp.deleteRecursively()
        }
    }

    /** Пишет ZIP с указанными модами. */
    fun export(mods: List<ModInfo>, output: OutputStream) {
        ZipOutputStream(output).use { zip ->
            for (mod in mods) {
                mod.dir.walkTopDown()
                    .filter { it.isFile }
                    // build/ у текстур пака пересобирается при установке
                    .filterNot { it.startsWith(File(mod.dir, "build")) }
                    .forEach { f ->
                        val rel = f.relativeTo(mod.dir).invariantSeparatorsPath
                        zip.putNextEntry(ZipEntry("${mod.id}/$rel"))
                        f.inputStream().use { it.copyTo(zip) }
                        zip.closeEntry()
                    }
            }
        }
    }

    companion object {
        fun exportFileName(mods: List<ModInfo>): String =
            if (mods.size == 1) "${mods[0].id}-${mods[0].version}.zip" else "EmpireForge-mods.zip"
    }
}
