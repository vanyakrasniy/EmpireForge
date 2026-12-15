package com.redmod.loader.core

import android.content.Context
import org.json.JSONObject

/**
 * Одна текстура игры или спрайт из атласа.
 * Каталог собран скриптом tools/extract_textures.py из data.unity3d игры
 * и лежит в assets/textures (catalog.json + prev/<id>.webp + atlas/<id>.png).
 */
data class TexEntry(
    val id: String,
    val isSprite: Boolean,
    val name: String,
    val w: Int,
    val h: Int,
    val category: String,
    /** Текстура читаемая (isReadable) — её точно можно перезаписать в игре. */
    val readable: Boolean,
    /** Сколько SpriteRenderer (объектов карты) ссылаются на текстуру/спрайт. */
    val mapUse: Int,
    /** Для спрайта — id и имя текстуры-атласа и положение (Unity: y снизу). */
    val atlasId: String? = null,
    val atlasName: String? = null,
    val x: Int = 0,
    val y: Int = 0,
    /** Для атласа — сколько в нём спрайтов. */
    val sprites: Int = 0
) {
    val isAtlas: Boolean get() = sprites > 0
    val previewAsset: String get() = "textures/prev/$id.webp"
    /** Полноразмерный оригинал есть только у атласов, остальное — превью ≤ 512 px. */
    val atlasAsset: String? get() = if (isAtlas) "textures/atlas/$id.png" else null
    val searchKey: String = (name + " " + (atlasName ?: "")).lowercase()
}

object TextureCatalog {

    /** Порядок и подписи фильтров по категориям. */
    val CATEGORIES = linkedMapOf(
        "icons" to "Иконки",
        "flags" to "Флаги",
        "troops" to "Войска",
        "build" to "Здания",
        "map" to "Карта",
        "buttons" to "Кнопки и фон",
        "other" to "Прочее"
    )

    @Volatile
    private var cache: List<TexEntry>? = null

    fun load(context: Context): List<TexEntry> {
        cache?.let { return it }
        val text = GameTextures.open(context, "textures/catalog.json").bufferedReader().use { it.readText() }
        val arr = JSONObject(text).getJSONArray("entries")
        val list = ArrayList<TexEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            list += TexEntry(
                id = o.getString("id"),
                isSprite = o.getString("kind") == "sprite",
                name = o.getString("name"),
                w = o.getInt("w"),
                h = o.getInt("h"),
                category = o.optString("cat", "other"),
                readable = o.optBoolean("readable", false),
                mapUse = o.optInt("mapUse", 0),
                atlasId = o.optString("atlas").ifEmpty { null },
                atlasName = o.optString("atlasName").ifEmpty { null },
                x = o.optInt("x", 0),
                y = o.optInt("y", 0),
                sprites = o.optInt("sprites", 0)
            )
        }
        cache = list
        return list
    }

    fun byId(context: Context): Map<String, TexEntry> = load(context).associateBy { it.id }

    /** Сбросить кэш после пересборки каталога. */
    fun reset() {
        cache = null
    }
}
