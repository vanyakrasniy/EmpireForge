package com.redmod.loader.unity

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile

/**
 * Чтение архива UnityFS (data.unity3d) без распаковки целиком: блоки LZ4
 * распаковываются по требованию, последние держатся в небольшом кэше.
 * Распакованный data.unity3d этой игры весит сотни МБ, в память телефона он не влезет.
 */
class UnityBundle(file: File) : Closeable {

    class Node(val offset: Long, val size: Long, val path: String)

    private class Block(val uOff: Long, val cOff: Long, val uSize: Int, val cSize: Int, val flags: Int)

    private val raf = RandomAccessFile(file, "r")
    val nodes: List<Node>
    private val blocks: List<Block>

    private val cache = object : LinkedHashMap<Int, ByteArray>(64, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Int, ByteArray>?) = size > 48
    }

    init {
        val head = ByteArray(minOf(1024L, raf.length()).toInt())
        raf.seek(0)
        raf.readFully(head)
        val r = BinReader(head, bigEndian = true)
        val sig = r.cstr()
        require(sig == "UnityFS") { "не UnityFS ($sig)" }
        val version = r.u32()
        r.cstr() // 5.x.x
        r.cstr() // версия движка
        r.i64()  // размер файла
        val infoC = r.u32().toInt()
        val infoU = r.u32().toInt()
        val flags = r.u32().toInt()
        if (version >= 7) r.align(16)

        var pos = r.pos.toLong()
        val infoRaw = ByteArray(infoC)
        if (flags and 0x80 != 0) {
            raf.seek(raf.length() - infoC)
            raf.readFully(infoRaw)
        } else {
            raf.seek(pos)
            raf.readFully(infoRaw)
            pos += infoC
        }
        val info = decompress(infoRaw, infoC, infoU, flags)
        val ir = BinReader(info, bigEndian = true)
        ir.skip(16)
        val blockList = ArrayList<Block>()
        var uOff = 0L
        var cOff = 0L
        repeat(ir.i32()) {
            val u = ir.u32().toInt()
            val c = ir.u32().toInt()
            val f = ir.u16()
            blockList += Block(uOff, cOff, u, c, f)
            uOff += u
            cOff += c
        }
        val nodeList = ArrayList<Node>()
        repeat(ir.i32()) {
            val off = ir.i64()
            val size = ir.i64()
            ir.u32()
            nodeList += Node(off, size, ir.cstr())
        }
        if (flags and 0x200 != 0) pos = (pos + 15) and 15L.inv()
        val dataStart = pos
        blocks = blockList.map { Block(it.uOff, it.cOff + dataStart, it.uSize, it.cSize, it.flags) }
        nodes = nodeList
    }

    fun node(name: String): Node? = nodes.firstOrNull { it.path == name }

    /** Байты из распакованного потока: [offset, offset + len). */
    fun read(offset: Long, len: Int): ByteArray {
        val out = ByteArray(len)
        var done = 0
        var bi = findBlock(offset)
        while (done < len) {
            val b = blocks[bi]
            val data = blockData(bi)
            val inBlock = (offset + done - b.uOff).toInt()
            val n = minOf(len - done, b.uSize - inBlock)
            System.arraycopy(data, inBlock, out, done, n)
            done += n
            bi++
        }
        return out
    }

    fun read(node: Node, offset: Long, len: Int): ByteArray = read(node.offset + offset, len)

    private fun findBlock(offset: Long): Int {
        var lo = 0
        var hi = blocks.size - 1
        while (lo < hi) {
            val mid = (lo + hi + 1) ushr 1
            if (blocks[mid].uOff <= offset) lo = mid else hi = mid - 1
        }
        return lo
    }

    private fun blockData(i: Int): ByteArray {
        cache[i]?.let { return it }
        val b = blocks[i]
        val raw = ByteArray(b.cSize)
        raf.seek(b.cOff)
        raf.readFully(raw)
        val data = decompress(raw, b.cSize, b.uSize, b.flags)
        cache[i] = data
        return data
    }

    private fun decompress(src: ByteArray, cSize: Int, uSize: Int, flags: Int): ByteArray =
        when (flags and 0x3F) {
            0 -> src
            2, 3 -> ByteArray(uSize).also { Lz4.decompress(src, 0, cSize, it, uSize) }
            else -> throw UnsupportedOperationException("сжатие ${flags and 0x3F} (LZMA) не поддерживается")
        }

    override fun close() = raf.close()
}

internal object Lz4 {
    fun decompress(src: ByteArray, srcOff: Int, srcLen: Int, dst: ByteArray, dstLen: Int) {
        var s = srcOff
        val end = srcOff + srcLen
        var d = 0
        while (s < end) {
            val token = src[s++].toInt() and 0xFF
            var lit = token ushr 4
            if (lit == 15) {
                var b: Int
                do { b = src[s++].toInt() and 0xFF; lit += b } while (b == 255)
            }
            System.arraycopy(src, s, dst, d, lit)
            s += lit
            d += lit
            if (s >= end) break
            val off = (src[s].toInt() and 0xFF) or ((src[s + 1].toInt() and 0xFF) shl 8)
            s += 2
            var ml = token and 15
            if (ml == 15) {
                var b: Int
                do { b = src[s++].toInt() and 0xFF; ml += b } while (b == 255)
            }
            ml += 4
            var m = d - off
            if (off >= ml) {
                System.arraycopy(dst, m, dst, d, ml)
                d += ml
            } else {
                repeat(ml) { dst[d++] = dst[m++] }
            }
        }
        check(d == dstLen) { "LZ4: $d != $dstLen" }
    }
}

/** Читатель двоичных данных. [base] — абсолютная позиция байта 0 (для выравнивания). */
class BinReader(val buf: ByteArray, var bigEndian: Boolean = false, private val base: Long = 0) {
    var pos = 0

    fun skip(n: Int) { pos += n }
    fun align(n: Int = 4) {
        val abs = base + pos
        val rem = (abs % n).toInt()
        if (rem != 0) pos += n - rem
    }

    fun u8(): Int = buf[pos++].toInt() and 0xFF
    fun bool(): Boolean = u8() != 0

    fun u16(): Int {
        val a = u8(); val b = u8()
        return if (bigEndian) (a shl 8) or b else (b shl 8) or a
    }

    fun i16(): Int = u16().toShort().toInt()

    fun i32(): Int {
        val a = u8(); val b = u8(); val c = u8(); val d = u8()
        return if (bigEndian) (a shl 24) or (b shl 16) or (c shl 8) or d
        else (d shl 24) or (c shl 16) or (b shl 8) or a
    }

    fun u32(): Long = i32().toLong() and 0xFFFFFFFFL

    fun i64(): Long {
        val a = i32().toLong() and 0xFFFFFFFFL
        val b = i32().toLong() and 0xFFFFFFFFL
        return if (bigEndian) (a shl 32) or b else (b shl 32) or a
    }

    fun f32(): Float = java.lang.Float.intBitsToFloat(i32())
    fun f64(): Double = java.lang.Double.longBitsToDouble(i64())

    fun bytes(n: Int): ByteArray = buf.copyOfRange(pos, pos + n).also { pos += n }

    fun cstr(): String {
        val start = pos
        while (buf[pos] != 0.toByte()) pos++
        return String(buf, start, pos++ - start, Charsets.UTF_8)
    }

    /** Строка Unity: длина + байты + выравнивание до 4. */
    fun alignedString(): String {
        val n = i32()
        if (n <= 0 || n > buf.size - pos) return ""
        val s = String(buf, pos, n, Charsets.UTF_8)
        pos += n
        align()
        return s
    }
}
