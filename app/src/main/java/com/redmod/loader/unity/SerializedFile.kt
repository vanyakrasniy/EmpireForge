package com.redmod.loader.unity

/**
 * Сериализованный файл Unity (формат 22+, Unity 2022+) внутри UnityFS.
 * Читается только таблица объектов и внешних ссылок: деревья типов в сборке
 * игры вырезаны, поэтому разметка классов берётся из [TypeTrees].
 */
class SerializedFile(private val bundle: UnityBundle, val node: UnityBundle.Node) {

    class Obj(val pathId: Long, val start: Long, val size: Int, val classId: Int)

    val name: String get() = node.path
    val bigEndian: Boolean
    val objects: List<Obj>
    /** Имена внешних файлов (только имя, без archive:/CAB-...). Индекс = m_FileID - 1. */
    val externals: List<String>

    init {
        val head = BinReader(bundle.read(node, 0, 48), bigEndian = true)
        head.u32()                 // metadata size (старое поле)
        head.u32()                 // file size (старое поле)
        val version = head.u32().toInt()
        head.u32()                 // data offset (старое поле)
        require(version >= 22) { "$name: формат $version не поддерживается" }
        bigEndian = head.bool()
        head.skip(3)
        val metaSize = head.u32().toInt()
        head.i64()                 // file size
        val dataOffset = head.i64()
        head.i64()

        val r = BinReader(bundle.read(node, 48, metaSize), bigEndian, base = 48)
        r.cstr()                   // версия Unity
        r.i32()                    // платформа
        val typeTree = r.bool()
        require(!typeTree) { "$name: файл с деревьями типов, формат не поддерживается" }
        val classIds = IntArray(r.i32())
        for (i in classIds.indices) {
            val classId = r.i32()
            r.bool()               // isStrippedType
            r.i16()                // scriptTypeIndex
            if (classId == 114) r.skip(16)
            r.skip(16)             // oldTypeHash
            classIds[i] = classId
        }

        val objs = ArrayList<Obj>()
        repeat(r.i32()) {
            r.align()
            val pathId = r.i64()
            val start = r.i64() + dataOffset
            val size = r.u32().toInt()
            val typeId = r.i32()
            objs += Obj(pathId, start, size, classIds[typeId])
        }
        objects = objs

        repeat(r.i32()) {          // script types
            r.i32()
            r.align()
            r.i64()
        }

        val ext = ArrayList<String>()
        repeat(r.i32()) {
            r.cstr()
            r.skip(16)
            r.i32()
            ext += r.cstr().substringAfterLast('/')
        }
        externals = ext
    }

    fun data(obj: Obj): BinReader = BinReader(bundle.read(node, obj.start, obj.size), bigEndian, base = obj.start)

    /** Имя файла, на который указывает PPtr (null — неизвестный файл). */
    fun fileOf(fileId: Int): String? = if (fileId == 0) name else externals.getOrNull(fileId - 1)

    companion object {
        const val TEXTURE2D = 28
        const val SPRITE = 213
        const val SPRITE_RENDERER = 212
    }
}

/** Узел дерева типов (разметки класса Unity). */
class TTNode(val type: String, val name: String, val meta: Int) {
    val children = ArrayList<TTNode>()
    val aligned: Boolean get() = meta and 0x4000 != 0
}

/**
 * Разметка нужных классов для Unity 6000.3. Хранится в assets/unity/typetrees.tsv:
 * строка «класс<TAB>уровень<TAB>тип<TAB>имя<TAB>метафлаг».
 */
class TypeTrees(text: String) {
    private val roots = HashMap<String, TTNode>()

    init {
        val stacks = HashMap<String, ArrayList<TTNode>>()
        for (line in text.lineSequence()) {
            if (line.isBlank() || line.startsWith("#")) continue
            val p = line.split('\t')
            val cls = p[0]
            val level = p[1].toInt()
            val n = TTNode(p[2], p[3], p[4].toInt())
            val stack = stacks.getOrPut(cls) { ArrayList() }
            while (stack.size > level) stack.removeAt(stack.size - 1)
            if (level == 0) roots[cls] = n else stack.last().children += n
            stack += n
        }
    }

    operator fun get(cls: String): TTNode = roots[cls] ?: error("нет разметки $cls")
}

/** Чтение объекта по дереву типов — так же, как UnityPy (TypeTreeHelper.read_value). */
object TypeTreeReader {

    fun read(node: TTNode, r: BinReader): Any? {
        var align = node.aligned
        val v: Any? = when (node.type) {
            "SInt8" -> r.u8().toByte().toInt()
            "UInt8", "char" -> r.u8()
            "short", "SInt16" -> r.i16()
            "unsigned short", "UInt16" -> r.u16()
            "int", "SInt32" -> r.i32()
            "unsigned int", "UInt32", "Type*" -> r.u32()
            "long long", "SInt64", "unsigned long long", "UInt64", "FileSize" -> r.i64()
            "float" -> r.f32()
            "double" -> r.f64()
            "bool" -> r.bool()
            "string" -> r.alignedString()
            "TypelessData" -> r.bytes(r.i32())
            "pair" -> Pair(read(node.children[0], r), read(node.children[1], r))
            else -> {
                val first = node.children.firstOrNull()
                if (first != null && first.type == "Array") {
                    if (first.aligned) align = true
                    val size = r.i32()
                    require(size >= 0) { "отрицательная длина массива" }
                    val sub = first.children[1]
                    if (sub.aligned) readArray(sub, r, size) else List(size) { read(sub, r) }
                } else {
                    val m = LinkedHashMap<String, Any?>()
                    for (c in node.children) m[c.name] = read(c, r)
                    m
                }
            }
        }
        if (align) r.align()
        return v
    }

    private fun readArray(node: TTNode, r: BinReader, size: Int): Any? {
        var align = node.aligned
        val v: Any? = when (node.type) {
            "SInt8", "UInt8", "char" -> r.bytes(size)
            "string" -> List(size) { r.alignedString() }
            "TypelessData" -> List(size) { r.bytes(r.i32()) }
            "pair" -> List(size) { Pair(read(node.children[0], r), read(node.children[1], r)) }
            "short", "SInt16", "unsigned short", "UInt16", "int", "SInt32", "unsigned int", "UInt32", "Type*",
            "long long", "SInt64", "unsigned long long", "UInt64", "FileSize", "float", "double", "bool" -> {
                val plain = TTNode(node.type, node.name, 0)
                List(size) { read(plain, r) }
            }
            else -> {
                val first = node.children.firstOrNull()
                if (first != null && first.type == "Array") {
                    if (first.aligned) align = true
                    val sub = first.children[1]
                    List(size) {
                        val n = r.i32()
                        if (sub.aligned) readArray(sub, r, n) else List(n) { read(sub, r) }
                    }
                } else {
                    List(size) {
                        val m = LinkedHashMap<String, Any?>()
                        for (c in node.children) m[c.name] = read(c, r)
                        m
                    }
                }
            }
        }
        if (align) r.align()
        return v
    }
}

@Suppress("UNCHECKED_CAST")
internal fun Any?.map(key: String): Map<String, Any?> = (this as Map<String, Any?>)[key] as Map<String, Any?>

@Suppress("UNCHECKED_CAST")
internal fun Any?.field(key: String): Any? = (this as Map<String, Any?>)[key]
