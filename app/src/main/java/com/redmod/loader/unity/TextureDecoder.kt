package com.redmod.loader.unity

/**
 * Распаковка нулевого мип-уровня текстуры в ARGB (Android Color int).
 * Результат — строки сверху вниз (Unity хранит снизу вверх, здесь уже перевёрнуто).
 * Поддержаны форматы, что есть в Our Empire Remake: RGB24, RGBA32, RGBA4444,
 * ETC2_RGB, ETC2_RGBA8. Остальные (ASTC) — null.
 */
object TextureDecoder {

    const val RGB24 = 3
    const val RGBA32 = 4
    const val RGBA4444 = 13
    const val ETC_RGB4 = 34
    const val ETC2_RGB = 45
    const val ETC2_RGBA8 = 47

    fun decode(format: Int, w: Int, h: Int, data: ByteArray): IntArray? {
        val px = when (format) {
            RGB24 -> raw(w, h) { i -> argb(data[i * 3], data[i * 3 + 1], data[i * 3 + 2], 255) }
            RGBA32 -> raw(w, h) { i -> argb(data[i * 4], data[i * 4 + 1], data[i * 4 + 2], data[i * 4 + 3].toInt() and 0xFF) }
            RGBA4444 -> raw(w, h) { i ->
                val v = (data[i * 2].toInt() and 0xFF) or ((data[i * 2 + 1].toInt() and 0xFF) shl 8)
                (((v and 15) * 17) shl 24) or ((((v shr 12) and 15) * 17) shl 16) or
                    ((((v shr 8) and 15) * 17) shl 8) or (((v shr 4) and 15) * 17)
            }
            ETC_RGB4, ETC2_RGB -> etc(w, h, data, alpha = false)
            ETC2_RGBA8 -> etc(w, h, data, alpha = true)
            else -> null
        } ?: return null
        flipRows(px, w, h)
        return px
    }

    private inline fun raw(w: Int, h: Int, f: (Int) -> Int): IntArray = IntArray(w * h) { f(it) }

    private fun argb(r: Byte, g: Byte, b: Byte, a: Int): Int =
        (a shl 24) or ((r.toInt() and 0xFF) shl 16) or ((g.toInt() and 0xFF) shl 8) or (b.toInt() and 0xFF)

    private fun flipRows(px: IntArray, w: Int, h: Int) {
        val tmp = IntArray(w)
        for (y in 0 until h / 2) {
            val a = y * w
            val b = (h - 1 - y) * w
            System.arraycopy(px, a, tmp, 0, w)
            System.arraycopy(px, b, px, a, w)
            System.arraycopy(tmp, 0, px, b, w)
        }
    }

    // ---------- ETC1 / ETC2 / EAC ----------

    private val MOD = arrayOf(
        intArrayOf(2, 8, -2, -8), intArrayOf(5, 17, -5, -17), intArrayOf(9, 29, -9, -29),
        intArrayOf(13, 42, -13, -42), intArrayOf(18, 60, -18, -60), intArrayOf(24, 80, -24, -80),
        intArrayOf(33, 106, -33, -106), intArrayOf(47, 183, -47, -183)
    )
    private val DIST = intArrayOf(3, 6, 11, 16, 23, 32, 41, 64)
    private val EAC = arrayOf(
        intArrayOf(-3, -6, -9, -15, 2, 5, 8, 14), intArrayOf(-3, -7, -10, -13, 2, 6, 9, 12),
        intArrayOf(-2, -5, -8, -13, 1, 4, 7, 12), intArrayOf(-2, -4, -6, -13, 1, 3, 5, 12),
        intArrayOf(-3, -6, -8, -12, 2, 5, 7, 11), intArrayOf(-3, -7, -9, -11, 2, 6, 8, 10),
        intArrayOf(-4, -7, -8, -11, 3, 6, 7, 10), intArrayOf(-3, -5, -8, -11, 2, 4, 7, 10),
        intArrayOf(-2, -6, -8, -10, 1, 5, 7, 9), intArrayOf(-2, -5, -8, -10, 1, 4, 7, 9),
        intArrayOf(-2, -4, -8, -10, 1, 3, 7, 9), intArrayOf(-2, -5, -7, -10, 1, 4, 6, 9),
        intArrayOf(-3, -4, -7, -10, 2, 3, 6, 9), intArrayOf(-1, -2, -3, -10, 0, 1, 2, 9),
        intArrayOf(-4, -6, -8, -9, 3, 5, 7, 8), intArrayOf(-3, -5, -7, -9, 2, 4, 6, 8)
    )

    private fun etc(w: Int, h: Int, d: ByteArray, alpha: Boolean): IntArray? {
        val bw = (w + 3) / 4
        val bh = (h + 3) / 4
        val blockSize = if (alpha) 16 else 8
        if (d.size < bw * bh * blockSize) return null
        val out = IntArray(w * h)
        val block = IntArray(16)
        val a = IntArray(16)
        var p = 0
        for (by in 0 until bh) for (bx in 0 until bw) {
            if (alpha) {
                eacAlpha(d, p, a)
                p += 8
            }
            etc2Color(d, p, block)
            p += 8
            for (y in 0 until 4) {
                val yy = by * 4 + y
                if (yy >= h) break
                for (x in 0 until 4) {
                    val xx = bx * 4 + x
                    if (xx >= w) break
                    val c = block[y * 4 + x]
                    out[yy * w + xx] = if (alpha) (c and 0xFFFFFF) or (a[y * 4 + x] shl 24) else c
                }
            }
        }
        return out
    }

    private fun be32(d: ByteArray, p: Int): Int =
        ((d[p].toInt() and 0xFF) shl 24) or ((d[p + 1].toInt() and 0xFF) shl 16) or
            ((d[p + 2].toInt() and 0xFF) shl 8) or (d[p + 3].toInt() and 0xFF)

    private fun clamp(v: Int) = if (v < 0) 0 else if (v > 255) 255 else v
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
    private fun ext4(v: Int) = v * 17
    private fun ext5(v: Int) = (v shl 3) or (v shr 2)
    private fun ext6(v: Int) = (v shl 2) or (v shr 4)
    private fun ext7(v: Int) = (v shl 1) or (v shr 6)
    private fun sign3(v: Int) = if (v >= 4) v - 8 else v

    /** Индекс пикселя (x, y) в блоке: 0..3, по столбцам. */
    private fun index(lo: Int, x: Int, y: Int): Int {
        val i = x * 4 + y
        return (((lo ushr (i + 16)) and 1) shl 1) or ((lo ushr i) and 1)
    }

    /** Блок цвета ETC1/ETC2 (RGB): 16 цветов, порядок y*4+x. */
    private fun etc2Color(d: ByteArray, p: Int, out: IntArray) {
        val hi = be32(d, p)
        val lo = be32(d, p + 4)
        val diff = (hi ushr 1) and 1
        val flip = hi and 1

        val r1: Int; val g1: Int; val b1: Int
        val r2: Int; val g2: Int; val b2: Int
        if (diff == 0) {
            r1 = ext4((hi ushr 28) and 15); r2 = ext4((hi ushr 24) and 15)
            g1 = ext4((hi ushr 20) and 15); g2 = ext4((hi ushr 16) and 15)
            b1 = ext4((hi ushr 12) and 15); b2 = ext4((hi ushr 8) and 15)
        } else {
            val r = (hi ushr 27) and 31
            val g = (hi ushr 19) and 31
            val b = (hi ushr 11) and 31
            val rr = r + sign3((hi ushr 24) and 7)
            val gg = g + sign3((hi ushr 16) and 7)
            val bb = b + sign3((hi ushr 8) and 7)
            when {
                rr < 0 || rr > 31 -> { tMode(hi, lo, out); return }
                gg < 0 || gg > 31 -> { hMode(hi, lo, out); return }
                bb < 0 || bb > 31 -> { planar(hi, lo, out); return }
            }
            r1 = ext5(r); g1 = ext5(g); b1 = ext5(b)
            r2 = ext5(rr); g2 = ext5(gg); b2 = ext5(bb)
        }
        val t1 = MOD[(hi ushr 5) and 7]
        val t2 = MOD[(hi ushr 2) and 7]
        for (y in 0 until 4) for (x in 0 until 4) {
            val second = if (flip == 0) x >= 2 else y >= 2
            val m = (if (second) t2 else t1)[index(lo, x, y)]
            out[y * 4 + x] = if (second) rgb(r2 + m, g2 + m, b2 + m) else rgb(r1 + m, g1 + m, b1 + m)
        }
    }

    private fun tMode(hi: Int, lo: Int, out: IntArray) {
        val r1 = ext4((((hi ushr 27) and 3) shl 2) or ((hi ushr 24) and 3))
        val g1 = ext4((hi ushr 20) and 15)
        val b1 = ext4((hi ushr 16) and 15)
        val r2 = ext4((hi ushr 12) and 15)
        val g2 = ext4((hi ushr 8) and 15)
        val b2 = ext4((hi ushr 4) and 15)
        val dist = DIST[(((hi ushr 2) and 3) shl 1) or (hi and 1)]
        val paint = intArrayOf(
            rgb(r1, g1, b1), rgb(r2 + dist, g2 + dist, b2 + dist), rgb(r2, g2, b2), rgb(r2 - dist, g2 - dist, b2 - dist)
        )
        for (y in 0 until 4) for (x in 0 until 4) out[y * 4 + x] = paint[index(lo, x, y)]
    }

    private fun hMode(hi: Int, lo: Int, out: IntArray) {
        val r1 = (hi ushr 27) and 15
        val g1 = (((hi ushr 24) and 7) shl 1) or ((hi ushr 20) and 1)
        val b1 = (((hi ushr 19) and 1) shl 3) or ((hi ushr 15) and 7)
        val r2 = (hi ushr 11) and 15
        val g2 = (hi ushr 7) and 15
        val b2 = (hi ushr 3) and 15
        val c1 = (r1 shl 8) or (g1 shl 4) or b1
        val c2 = (r2 shl 8) or (g2 shl 4) or b2
        val di = (((hi ushr 2) and 1) shl 2) or ((hi and 1) shl 1) or (if (c1 >= c2) 1 else 0)
        val dist = DIST[di]
        val R1 = ext4(r1); val G1 = ext4(g1); val B1 = ext4(b1)
        val R2 = ext4(r2); val G2 = ext4(g2); val B2 = ext4(b2)
        val paint = intArrayOf(
            rgb(R1 + dist, G1 + dist, B1 + dist), rgb(R1 - dist, G1 - dist, B1 - dist),
            rgb(R2 + dist, G2 + dist, B2 + dist), rgb(R2 - dist, G2 - dist, B2 - dist)
        )
        for (y in 0 until 4) for (x in 0 until 4) out[y * 4 + x] = paint[index(lo, x, y)]
    }

    private fun planar(hi: Int, lo: Int, out: IntArray) {
        val ro = ext6((hi ushr 25) and 63)
        val go = ext7((((hi ushr 24) and 1) shl 6) or ((hi ushr 17) and 63))
        val bo = ext6((((hi ushr 16) and 1) shl 5) or (((hi ushr 11) and 3) shl 3) or ((hi ushr 7) and 7))
        val rh = ext6((((hi ushr 2) and 31) shl 1) or (hi and 1))
        val gh = ext7((lo ushr 25) and 127)
        val bh = ext6((lo ushr 19) and 63)
        val rv = ext6((lo ushr 13) and 63)
        val gv = ext7((lo ushr 6) and 127)
        val bv = ext6(lo and 63)
        for (y in 0 until 4) for (x in 0 until 4) {
            out[y * 4 + x] = rgb(
                (x * (rh - ro) + y * (rv - ro) + 4 * ro + 2) shr 2,
                (x * (gh - go) + y * (gv - go) + 4 * go + 2) shr 2,
                (x * (bh - bo) + y * (bv - bo) + 4 * bo + 2) shr 2
            )
        }
    }

    /** Блок альфы EAC (ETC2_RGBA8): 16 значений, порядок y*4+x. */
    private fun eacAlpha(d: ByteArray, p: Int, out: IntArray) {
        val base = d[p].toInt() and 0xFF
        val mul = (d[p + 1].toInt() and 0xFF) ushr 4
        val table = EAC[d[p + 1].toInt() and 15]
        var bits = 0L
        for (i in 2 until 8) bits = (bits shl 8) or (d[p + i].toLong() and 0xFF)
        for (i in 0 until 16) {
            val idx = ((bits ushr (45 - 3 * i)) and 7).toInt()
            val x = i / 4
            val y = i % 4
            out[y * 4 + x] = clamp(base + table[idx] * mul)
        }
    }
}
