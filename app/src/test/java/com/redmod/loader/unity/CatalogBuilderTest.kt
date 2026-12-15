package com.redmod.loader.unity

import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.DataOutputStream
import java.io.File

/**
 * Прогон на настоящем data.unity3d (файл игры в репозиторий не входит):
 *   gradlew testDebugUnitTest -PunityData=<data.unity3d> -PunityOut=<папка>
 * Пишет catalog.json и картинки как сырые ARGB (<id>.argb: w, h, пиксели) —
 * их сверяет с UnityPy tools/check_catalog.py.
 */
class CatalogBuilderTest {
    @Test
    fun buildCatalog() {
        val data = System.getProperty("unityData")
        val out = System.getProperty("unityOut")
        assumeTrue(data != null && out != null)
        val dir = File(out!!).apply { mkdirs() }
        val tt = TypeTrees(File("src/main/assets/unity/typetrees.tsv").readText())
        fun dump(id: String, w: Int, h: Int, px: IntArray?) {
            if (px == null) return
            DataOutputStream(File(dir, "$id.argb").outputStream().buffered()).use { s ->
                s.writeInt(w); s.writeInt(h); px.forEach { s.writeInt(it) }
            }
        }
        val t0 = System.currentTimeMillis()
        val json = CatalogBuilder(tt).build(File(data!!), object : CatalogBuilder.ImageSink {
            override fun preview(id: String, w: Int, h: Int, argb: IntArray?) = dump(id, w, h, argb)
            override fun atlas(id: String, w: Int, h: Int, argb: IntArray?) {}
        })
        File(dir, "catalog.json").writeText(json)
        println("catalog: ${json.length} chars, ${System.currentTimeMillis() - t0} ms")
    }
}
