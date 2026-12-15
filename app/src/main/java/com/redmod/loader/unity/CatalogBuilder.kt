package com.redmod.loader.unity

import java.io.File

/**
 * Собирает каталог текстур игры из data.unity3d — то же, что делал
 * tools/extract_textures.py, но прямо на телефоне: id, имена, категории,
 * спрайты атласов и число использований на карте совпадают со скриптом.
 *
 * Картинки отдаются в [ImageSink]: на Android их пишет Bitmap (webp/png),
 * в тестах — сравнение с UnityPy.
 */
class CatalogBuilder(private val typeTrees: TypeTrees) {

    interface ImageSink {
        /** Превью текстуры или спрайта: argb сверху вниз. */
        fun preview(id: String, w: Int, h: Int, argb: IntArray?)
        /** Полноразмерный атлас. */
        fun atlas(id: String, w: Int, h: Int, argb: IntArray?)
    }

    fun interface Progress {
        fun step(text: String, fraction: Float)
    }

    private class Tex(
        val file: String, val pathId: Long, val name: String, val w: Int, val h: Int,
        val format: Int, val readable: Boolean, val sf: SerializedFile, val obj: SerializedFile.Obj
    )

    private class Spr(val file: String, val pathId: Long, val name: String, val x: Float, val y: Float, val w: Float, val h: Float)

    /** Возвращает catalog.json. */
    fun build(data: File, sink: ImageSink, progress: Progress = Progress { _, _ -> }): String {
        UnityBundle(data).use { bundle ->
            val files = bundle.nodes.filterNot { it.path.endsWith(".resS") || it.path.endsWith(".resource") }
                .mapNotNull { n -> runCatching { SerializedFile(bundle, n) }.getOrNull() }

            val textures = LinkedHashMap<Pair<String, Long>, Tex>()
            val sprites = ArrayList<Pair<SerializedFile, SerializedFile.Obj>>()
            val srUse = HashMap<Pair<String, Long>, Int>()

            files.forEachIndexed { fi, sf ->
                progress.step("Читаю ${sf.name}", 0.4f * fi / files.size)
                for (o in sf.objects) when (o.classId) {
                    SerializedFile.TEXTURE2D -> {
                        val t = readHeader(sf, o) ?: continue
                        textures[sf.name to o.pathId] = t
                    }
                    SerializedFile.SPRITE -> sprites += sf to o
                    SerializedFile.SPRITE_RENDERER -> {
                        val sp = runCatching {
                            TypeTreeReader.read(typeTrees["SpriteRenderer"], sf.data(o)).map("m_Sprite")
                        }.getOrNull() ?: continue
                        val pid = sp["m_PathID"] as Long
                        if (pid == 0L) continue
                        val file = sf.fileOf(sp["m_FileID"] as Int) ?: continue
                        val k = file to pid
                        srUse[k] = (srUse[k] ?: 0) + 1
                    }
                }
            }

            // спрайт -> текстура
            progress.step("Спрайты", 0.45f)
            val byTex = HashMap<Pair<String, Long>, MutableList<Spr>>()
            val texMapUse = HashMap<Pair<String, Long>, Int>()
            for ((sf, o) in sprites) {
                val s = runCatching { TypeTreeReader.read(typeTrees["Sprite"], sf.data(o)) }.getOrNull() ?: continue
                val tp = s.map("m_RD").map("texture")
                val pid = tp["m_PathID"] as Long
                if (pid == 0L) continue
                val file = sf.fileOf(tp["m_FileID"] as Int) ?: continue
                val tid = file to pid
                if (tid !in textures) continue
                val r = s.map("m_RD").map("textureRect")
                byTex.getOrPut(tid) { ArrayList() } += Spr(
                    sf.name, o.pathId, s.field("m_Name") as String,
                    r["x"] as Float, r["y"] as Float, r["width"] as Float, r["height"] as Float
                )
                texMapUse[tid] = (texMapUse[tid] ?: 0) + (srUse[sf.name to o.pathId] ?: 0)
            }

            // id как в скрипте: номер файла (по алфавиту среди файлов с текстурами) + path_id
            val fileIdx = LinkedHashMap<String, Int>()
            for (name in textures.keys.map { it.first }.toSortedSet()) fileIdx.getOrPut(name) { fileIdx.size }
            fun uid(file: String, pathId: Long): String =
                "${fileIdx.getOrPut(file) { fileIdx.size }}_${java.lang.Long.toHexString(pathId)}"

            val entries = StringBuilder()
            fun add(json: String) {
                if (entries.isNotEmpty()) entries.append(',')
                entries.append(json)
            }

            val sorted = textures.entries.sortedBy { it.value.name.lowercase() }
            sorted.forEachIndexed { i, (tid, t) ->
                progress.step("Текстуры ${i + 1}/${sorted.size}", 0.5f + 0.5f * i / sorted.size)
                val img = runCatching { pixels(bundle, t) }.getOrNull()
                val sp = byTex[tid].orEmpty()
                val rects = sp.map { listOf(rnd(it.x), rnd(it.y), rnd(it.w), rnd(it.h)) }.toSet()
                val atlas = rects.size >= 2
                val eid = "t" + uid(tid.first, tid.second)
                sink.preview(eid, t.w, t.h, img)
                val e = StringBuilder("{\"id\":${q(eid)},\"kind\":\"texture\",\"name\":${q(t.name)},\"w\":${t.w},\"h\":${t.h}," +
                    "\"format\":${t.format},\"readable\":${t.readable},\"mapUse\":${texMapUse[tid] ?: 0},\"cat\":${q(category(t.name))}")
                if (atlas) {
                    e.append(",\"sprites\":${sp.size}")
                    sink.atlas(eid, t.w, t.h, img)
                }
                e.append('}')
                add(e.toString())

                if (atlas) {
                    for (s in sp.sortedBy { it.name.lowercase() }) {
                        val x = rnd(s.x); val y = rnd(s.y); val sw = rnd(s.w); val sh = rnd(s.h)
                        if (sw <= 0 || sh <= 0) continue
                        val sid = "s" + uid(s.file, s.pathId)
                        sink.preview(sid, sw, sh, img?.let { crop(it, t.w, t.h, x, t.h - y - sh, sw, sh) })
                        val cat = if (category(s.name) == "other") category(t.name) else category(s.name)
                        add("{\"id\":${q(sid)},\"kind\":\"sprite\",\"name\":${q(s.name)},\"w\":$sw,\"h\":$sh," +
                            "\"atlas\":${q(eid)},\"atlasName\":${q(t.name)},\"x\":$x,\"y\":$y," +
                            "\"readable\":${t.readable},\"mapUse\":${srUse[s.file to s.pathId] ?: 0},\"cat\":${q(cat)}}")
                    }
                }
            }
            progress.step("Готово", 1f)
            return "{\"game\":\"com.SKGames.OurEmpireRemake\",\"entries\":[$entries]}"
        }
    }

    private fun readHeader(sf: SerializedFile, o: SerializedFile.Obj): Tex? = runCatching {
        val d = TypeTreeReader.read(typeTrees["Texture2D"], sf.data(o))
        Tex(
            sf.name, o.pathId, d.field("m_Name") as String, d.field("m_Width") as Int, d.field("m_Height") as Int,
            d.field("m_TextureFormat") as Int, d.field("m_IsReadable") as Boolean, sf, o
        )
    }.getOrNull()

    private fun pixels(bundle: UnityBundle, t: Tex): IntArray? {
        val d = TypeTreeReader.read(typeTrees["Texture2D"], t.sf.data(t.obj))
        var bytes = d.field("image data") as ByteArray
        if (bytes.isEmpty()) {
            val s = d.map("m_StreamData")
            val path = (s["path"] as String).substringAfterLast('/')
            val node = bundle.node(path) ?: return null
            bytes = bundle.read(node, s["offset"] as Long, (s["size"] as Long).toInt())
        }
        return TextureDecoder.decode(t.format, t.w, t.h, bytes)
    }

    companion object {
        private val CATEGORIES = listOf(
            "flags" to Regex("flag|Atl_Flags", RegexOption.IGNORE_CASE),
            "troops" to Regex("Infantry|Cavalry|Aviation|Missile|Troop|Trebuchet|Atl_Troops|soldier|tank|artil|horse|legioner|General_|Admiral_|Camp|Rang|Hands|HeadDress", RegexOption.IGNORE_CASE),
            "build" to Regex("Building|UpgradeMini|Fortress|Bunker|Trench", RegexOption.IGNORE_CASE),
            "map" to Regex("^Map |^map|Landscape|^Colors|regions|greenland|MapElemets|Countries_Colors|TypeOfGrid"),
            "icons" to Regex("UI_Icon|Icon|ico|Ico|ButIco|ICO", RegexOption.IGNORE_CASE),
            "buttons" to Regex("Button|Panel|Grad|Background|Circle|bg |Light|Decor|1px|UISprite|Cube|Wheel|Locked", RegexOption.IGNORE_CASE),
        )

        fun category(name: String): String = CATEGORIES.firstOrNull { it.second.containsMatchIn(name) }?.first ?: "other"

        /** round() из Python: половины к чётному. */
        private fun rnd(v: Float): Int = Math.rint(v.toDouble()).toInt()

        fun crop(src: IntArray, w: Int, h: Int, x: Int, y: Int, cw: Int, ch: Int): IntArray {
            val out = IntArray(cw * ch)
            for (yy in 0 until ch) for (xx in 0 until cw) {
                val sx = x + xx
                val sy = y + yy
                out[yy * cw + xx] = if (sx in 0 until w && sy in 0 until h) src[sy * w + sx] else 0
            }
            return out
        }

        private fun q(s: String): String {
            val b = StringBuilder("\"")
            for (c in s) when {
                c == '"' -> b.append("\\\"")
                c == '\\' -> b.append("\\\\")
                c < ' ' -> b.append(String.format("\\u%04x", c.code))
                else -> b.append(c)
            }
            return b.append('"').toString()
        }
    }
}
