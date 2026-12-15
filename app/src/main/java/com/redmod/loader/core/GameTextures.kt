package com.redmod.loader.core

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Build
import com.redmod.loader.unity.CatalogBuilder
import com.redmod.loader.unity.TypeTrees
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.ZipInputStream

/**
 * Каталог текстур игры для экрана «Текстур пак».
 *
 * Файлы игры в APK EmpireForge не входят: каталог собирается на телефоне из
 * data.unity3d установленной Our Empire Remake (или из выбранного APK игры)
 * и лежит в files/textures — так же, как раньше лежал в assets/textures.
 * Если сборка приложения всё же содержит assets/textures (локальная сборка
 * разработчика), используется он, пока каталог не собран.
 */
object GameTextures {

    const val GAME_PACKAGE = "com.SKGames.OurEmpireRemake"
    private const val DATA_ENTRY = "assets/bin/Data/data.unity3d"
    private const val STAMP = "data.txt"

    private fun dir(context: Context) = File(context.filesDir, "textures")

    fun isReady(context: Context): Boolean =
        File(dir(context), "catalog.json").exists() || hasBundled(context)

    private fun hasBundled(context: Context): Boolean =
        runCatching { context.assets.open("textures/catalog.json").close(); true }.getOrDefault(false)

    fun clear(context: Context) {
        dir(context).deleteRecursively()
        TextureCatalog.reset()
    }

    /** Версия игры, из которой собран каталог (null — встроенный или не собран). */
    fun builtFrom(context: Context): String? =
        File(dir(context), "source.txt").takeIf { it.exists() }?.readText()?.trim()

    /** Открывает файл каталога по пути вида textures/prev/<id>.webp. */
    fun open(context: Context, path: String): InputStream {
        val f = File(context.filesDir, path)
        return if (f.exists()) f.inputStream() else context.assets.open(path)
    }

    /** Версия установленной игры или null, если она не установлена. */
    fun installedGameVersion(context: Context): String? = runCatching {
        context.packageManager.getPackageInfo(GAME_PACKAGE, 0).versionName ?: "?"
    }.getOrNull()

    /** Отпечаток data.unity3d: CRC32 и размер, как в zip-записи APK. */
    private fun stampOf(data: File): String {
        val crc = java.util.zip.CRC32()
        data.inputStream().use { s ->
            val buf = ByteArray(1 shl 16)
            while (true) { val n = s.read(buf); if (n < 0) break; crc.update(buf, 0, n) }
        }
        return "%08x:%d".format(crc.value, data.length())
    }

    /** Отпечаток data.unity3d установленной игры (из каталога zip, без распаковки). */
    private fun installedStamp(context: Context): String? {
        val info = runCatching { context.packageManager.getApplicationInfo(GAME_PACKAGE, 0) }.getOrNull() ?: return null
        val apks = listOfNotNull(info.sourceDir) + (info.splitSourceDirs?.toList() ?: emptyList())
        for (p in apks) {
            val e = runCatching { java.util.zip.ZipFile(p).use { it.getEntry(DATA_ENTRY) } }.getOrNull() ?: continue
            return "%08x:%d".format(e.crc, e.size)
        }
        return null
    }

    /**
     * Каталог собран из другой версии игры, чем установлена сейчас.
     * Каталоги без отпечатка (старые) сравниваются по версии из source.txt.
     */
    fun isStale(context: Context): Boolean {
        if (!File(dir(context), "catalog.json").exists()) return false
        val built = File(dir(context), STAMP).takeIf { it.exists() }?.readText()?.trim()
        if (built != null) {
            val now = installedStamp(context) ?: return false
            return now != built
        }
        val from = builtFrom(context) ?: return false
        val version = installedGameVersion(context) ?: return false
        return from.startsWith("игра ") && from != "игра $version"
    }

    /**
     * Собирает каталог. [apk] — выбранный APK/XAPK игры; null — взять из установленной игры.
     * Возвращает текст для пользователя.
     */
    fun build(context: Context, apk: Uri?, progress: (String, Float) -> Unit): String {
        val cache = File(context.cacheDir, "unity").apply { deleteRecursively(); mkdirs() }
        val data = File(cache, "data.unity3d")
        try {
            progress("Ищу файлы игры…", 0f)
            val source: String
            if (apk != null) {
                val found = context.contentResolver.openInputStream(apk)?.use { extract(it, data) } ?: false
                if (!found) return "В выбранном файле нет $DATA_ENTRY. Нужен APK (или XAPK) Our Empire Remake."
                source = "выбранный APK"
            } else {
                val info = runCatching { context.packageManager.getApplicationInfo(GAME_PACKAGE, 0) }.getOrNull()
                    ?: return "Our Empire Remake не установлена. Установите игру или выберите её APK."
                val apks = listOfNotNull(info.sourceDir) + (info.splitSourceDirs?.toList() ?: emptyList())
                val found = apks.any { p -> runCatching { File(p).inputStream().use { extract(it, data) } }.getOrDefault(false) }
                if (!found) return "В установленной игре не найден data.unity3d. Выберите APK игры вручную."
                source = "игра ${installedGameVersion(context)}"
            }

            val tmp = File(cache, "textures").apply { mkdirs() }
            File(tmp, "prev").mkdirs()
            File(tmp, "atlas").mkdirs()
            val typeTrees = TypeTrees(context.assets.open("unity/typetrees.tsv").bufferedReader().use { it.readText() })
            val json = CatalogBuilder(typeTrees).build(data, BitmapSink(tmp)) { text, f -> progress(text, f) }
            File(tmp, "catalog.json").writeText(json)
            File(tmp, "source.txt").writeText(source)
            File(tmp, STAMP).writeText(stampOf(data))

            val target = dir(context)
            target.deleteRecursively()
            if (!tmp.renameTo(target)) {
                tmp.copyRecursively(target, overwrite = true)
            }
            TextureCatalog.reset()
            return "Каталог текстур собран ($source)"
        } catch (e: Throwable) {
            return "Не удалось собрать каталог: ${e.message ?: e.javaClass.simpleName}"
        } finally {
            cache.deleteRecursively()
        }
    }

    /** Ищет data.unity3d в zip-потоке (APK, а в XAPK — во вложенных APK). */
    private fun extract(input: InputStream, out: File): Boolean {
        val zip = ZipInputStream(input.buffered())
        while (true) {
            val e = zip.nextEntry ?: return false
            when {
                e.name == DATA_ENTRY -> {
                    FileOutputStream(out).use { zip.copyTo(it) }
                    return true
                }
                e.name.endsWith(".apk", ignoreCase = true) -> if (extract(NonClosing(zip), out)) return true
            }
        }
    }

    private class NonClosing(private val s: InputStream) : InputStream() {
        override fun read() = s.read()
        override fun read(b: ByteArray, off: Int, len: Int) = s.read(b, off, len)
        override fun close() {}
    }

    /** Пишет превью (webp, ≤ 512 px) и атласы (png) как tools/extract_textures.py. */
    private class BitmapSink(private val root: File) : CatalogBuilder.ImageSink {

        override fun preview(id: String, w: Int, h: Int, argb: IntArray?) {
            if (argb == null || w <= 0 || h <= 0) return
            var bmp = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
            val lossless = maxOf(w, h) <= MAX
            if (!lossless) {
                val k = MAX.toFloat() / maxOf(w, h)
                val scaled = Bitmap.createScaledBitmap(bmp, maxOf(1, Math.round(w * k)), maxOf(1, Math.round(h * k)), true)
                bmp.recycle()
                bmp = scaled
            }
            FileOutputStream(File(root, "prev/$id.webp")).use { out ->
                @Suppress("DEPRECATION")
                val format = when {
                    Build.VERSION.SDK_INT >= 30 && lossless -> Bitmap.CompressFormat.WEBP_LOSSLESS
                    Build.VERSION.SDK_INT >= 30 -> Bitmap.CompressFormat.WEBP_LOSSY
                    else -> Bitmap.CompressFormat.WEBP
                }
                bmp.compress(format, if (lossless) 100 else 90, out)
            }
            bmp.recycle()
        }

        override fun atlas(id: String, w: Int, h: Int, argb: IntArray?) {
            if (argb == null) return
            val bmp = Bitmap.createBitmap(argb, w, h, Bitmap.Config.ARGB_8888)
            FileOutputStream(File(root, "atlas/$id.png")).use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
            bmp.recycle()
        }

        companion object {
            const val MAX = 512
        }
    }
}
