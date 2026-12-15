package com.redmod.loader.core

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.net.Uri
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.GZIPOutputStream

/** Как вписать выбранную картинку в размер оригинала. */
enum class FitMode(val label: String) {
    STRETCH("Растянуть"),
    FIT("Вписать"),
    CROP("Обрезать")
}

/**
 * Текстур пак на диске:
 *
 *   mods/<id>/mod.json                 type = texturepack
 *   mods/<id>/replacements/<texId>.png  замены, уже подогнанные под размер оригинала
 *   mods/<id>/build/                    то, что уходит в игру (manifest.tsv + *.rgba.gz)
 *
 * В игре PNG не декодировать (ImageConversion.LoadImage вырезан), поэтому
 * сборка пишет сырые пиксели RGBA32 снизу вверх — их читает плагин RedModTextures.
 */
class TexturePack(val mod: ModInfo) {

    val replacementsDir: File get() = File(mod.dir, REPLACEMENTS)
    val buildDir: File get() = File(mod.dir, "build")

    fun replacementFile(id: String) = File(replacementsDir, "$id.png")

    fun replacedIds(): Set<String> =
        replacementsDir.listFiles { f -> f.name.endsWith(".png") }
            ?.map { it.name.removeSuffix(".png") }?.toSet()
            ?: emptySet()

    fun count(): Int = replacementsDir.list { _, n -> n.endsWith(".png") }?.size ?: 0

    /** Декодирует картинку пользователя, подгоняет под размер [entry] и сохраняет. */
    fun setReplacement(context: Context, entry: TexEntry, uri: Uri, fit: FitMode) {
        val src = decodeUri(context, uri, maxOf(entry.w, entry.h) * 2)
            ?: throw IllegalArgumentException("не удалось открыть картинку")
        val out = fitInto(src, entry.w, entry.h, fit)
        replacementsDir.mkdirs()
        FileOutputStream(replacementFile(entry.id)).use { out.compress(Bitmap.CompressFormat.PNG, 100, it) }
        if (out !== src) out.recycle()
        src.recycle()
        ModRepository.stampGame(mod.dir, GameTextures.installedGameVersion(context))
    }

    fun clear(id: String) {
        replacementFile(id).delete()
    }

    /**
     * Собирает build/: по файлу на каждую текстуру игры, которую надо заменить.
     * Спрайты одного атласа вклеиваются в копию атласа (оригинал из assets
     * или замена всего атласа, если она есть).
     *
     * [below] — включённые паки, которые грузятся раньше этого (приоритет ниже).
     * Плагин берёт текстуру целиком из последнего пака, поэтому в атлас этого пака
     * сначала вклеиваются их замены, а поверх — свои. Иначе пак, сменивший один
     * спрайт атласа, стёр бы спрайты другого пака в том же атласе.
     */
    fun build(context: Context, below: List<TexturePack> = emptyList()): BuildResult {
        val catalog = TextureCatalog.byId(context)
        val ids = replacedIds()
        buildDir.deleteRecursively()
        buildDir.mkdirs()

        // текстура игры -> какие спрайты в неё вклеить
        val targets = linkedMapOf<String, MutableList<TexEntry>>()
        val skipped = mutableListOf<String>()
        for (id in ids) {
            val e = catalog[id]
            if (e == null) {
                skipped += id
                continue
            }
            if (e.isSprite) targets.getOrPut(e.atlasId!!) { mutableListOf() } += e
            else targets.getOrPut(e.id) { mutableListOf() }
        }

        val manifest = StringBuilder("# EmpireForge texture pack: ${mod.name}\n")
        var files = 0
        val layers = below.map { it to it.replacedIds() } + (this to ids)
        for (texId in targets.keys) {
            val tex = catalog[texId] ?: continue
            // последний слой, заменивший атлас целиком, — основа; ниже него всё перекрыто
            val whole = layers.indexOfLast { (_, lid) -> texId in lid }
            val base = baseBitmap(context, tex, layers.getOrNull(whole)?.first) ?: continue
            for ((pack, lid) in layers.drop(maxOf(whole, 0))) {
                val sprites = lid.mapNotNull { catalog[it] }.filter { it.isSprite && it.atlasId == texId }
                if (sprites.isNotEmpty()) pack.pasteSprites(base, tex, sprites)
            }

            val file = "$texId.rgba.gz"
            writeRgba(base, File(buildDir, file))
            base.recycle()
            manifest.append(tex.name).append('\t').append(tex.w).append('\t')
                .append(tex.h).append('\t').append(file).append('\n')
            files++
        }
        File(buildDir, "manifest.tsv").writeText(manifest.toString())
        return BuildResult(files, ids.size, skipped)
    }

    data class BuildResult(val textures: Int, val replacements: Int, val skipped: List<String>)

    /** Основа текстуры: замена целиком из пака [from] или оригинал игры. */
    private fun baseBitmap(context: Context, tex: TexEntry, from: TexturePack?): Bitmap? {
        val opts = BitmapFactory.Options().apply {
            inMutable = true
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = when {
            from != null -> BitmapFactory.decodeFile(from.replacementFile(tex.id).absolutePath, opts)
            tex.atlasAsset != null -> GameTextures.open(context, tex.atlasAsset!!).use { BitmapFactory.decodeStream(it, null, opts) }
            else -> null
        } ?: return null
        if (bmp.width == tex.w && bmp.height == tex.h) return bmp
        val scaled = fitInto(bmp, tex.w, tex.h, FitMode.STRETCH)
        bmp.recycle()
        return scaled
    }

    private fun pasteSprites(atlas: Bitmap, tex: TexEntry, sprites: List<TexEntry>) {
        val canvas = Canvas(atlas)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG).apply {
            xfermode = PorterDuffXfermode(PorterDuff.Mode.SRC)
        }
        for (s in sprites) {
            val bmp = BitmapFactory.decodeFile(replacementFile(s.id).absolutePath) ?: continue
            // в Unity y считается снизу, в Bitmap — сверху
            val top = tex.h - s.y - s.h
            canvas.drawBitmap(bmp, null, Rect(s.x, top, s.x + s.w, top + s.h), paint)
            bmp.recycle()
        }
    }

    companion object {
        const val REPLACEMENTS = "replacements"

        fun decodeUri(context: Context, uri: Uri, wanted: Int): Bitmap? {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            if (bounds.outWidth <= 0) return null
            var sample = 1
            val limit = maxOf(wanted, 256).coerceAtMost(4096)
            while (maxOf(bounds.outWidth, bounds.outHeight) / (sample * 2) >= limit) sample *= 2
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            return context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, opts) }
        }

        fun fitInto(src: Bitmap, w: Int, h: Int, fit: FitMode): Bitmap {
            if (src.width == w && src.height == h && src.config == Bitmap.Config.ARGB_8888 && src.isMutable) return src
            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(out)
            // мелкие иконки (пиксель-арт) не размываем
            val smooth = w > 64 || h > 64 || src.width > w * 2
            val paint = Paint().apply { isFilterBitmap = smooth }
            val sw = src.width.toFloat()
            val sh = src.height.toFloat()
            val dst = when (fit) {
                FitMode.STRETCH -> RectF(0f, 0f, w.toFloat(), h.toFloat())
                FitMode.FIT, FitMode.CROP -> {
                    val k = if (fit == FitMode.FIT) minOf(w / sw, h / sh) else maxOf(w / sw, h / sh)
                    val dw = sw * k
                    val dh = sh * k
                    RectF((w - dw) / 2f, (h - dh) / 2f, (w + dw) / 2f, (h + dh) / 2f)
                }
            }
            canvas.drawBitmap(src, null, dst, paint)
            return out
        }

        /** gzip(RGBA32), строки снизу вверх — формат плагина RedModTextures. */
        fun writeRgba(bmp: Bitmap, file: File) {
            val w = bmp.width
            val h = bmp.height
            val px = IntArray(w)
            val row = ByteArray(w * 4)
            FastGzip(BufferedOutputStream(FileOutputStream(file), 1 shl 16)).use { out ->
                for (y in h - 1 downTo 0) {
                    bmp.getPixels(px, 0, w, 0, y, w, 1)
                    var j = 0
                    for (c in px) {
                        row[j] = (c shr 16).toByte()
                        row[j + 1] = (c shr 8).toByte()
                        row[j + 2] = c.toByte()
                        row[j + 3] = (c ushr 24).toByte()
                        j += 4
                    }
                    out.write(row)
                }
            }
        }

        /**
         * Заголовок status.txt: "дата<TAB>ключ=значение<TAB>…" -> ключ -> значение.
         * Дата лежит под ключом "time". Ключи: imagePatch, plugin, sprites,
         * spriteCheck (ok / fail / pending), spriteCheckInfo.
         */
        fun parseHeader(header: String): Map<String, String> {
            val parts = header.split('\t')
            val out = linkedMapOf("time" to parts.first().trim())
            for (p in parts.drop(1)) {
                val i = p.indexOf('=')
                if (i > 0) out[p.substring(0, i)] = p.substring(i + 1)
            }
            return out
        }

        /** Читает status.txt плагина: имя текстуры -> результат (inplace/swap/fail...). */
        fun parseStatus(text: String): Map<String, String> =
            text.lineSequence()
                .filter { it.isNotBlank() && !it.startsWith("#") }
                .mapNotNull { line ->
                    val i = line.indexOf('\t')
                    if (i <= 0) null else line.substring(0, i) to line.substring(i + 1)
                }
                .toMap()
    }

    private class FastGzip(out: OutputStream) : GZIPOutputStream(out, 1 shl 16) {
        init {
            def.setLevel(Deflater.BEST_SPEED)
        }
    }
}
