package com.redmod.loader.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.core.content.FileProvider
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder

/**
 * Каталог готовых модов и обновления самого EmpireForge.
 *
 * Каталог — JSON по ссылке (по умолчанию catalog.json в репозитории):
 *
 *   { "mods": [ { "id": "MyPack", "name": "Мой пак", "version": "1.2.0",
 *                 "author": "...", "description": "...", "type": "texturepack",
 *                 "game": ">=1.4", "url": "https://.../MyPack-1.2.0.zip" } ] }
 *
 * id должен совпадать с папкой мода внутри ZIP (так делает «Экспорт»):
 * по нему приложение понимает, что мод уже стоит и есть ли обновление.
 *
 * Новая версия приложения берётся из последнего релиза на GitHub:
 * тег vX.Y и APK в его файлах.
 */
object Catalog {

    const val REPO = "vanyakrasniy/EmpireForge"
    const val DEFAULT_URL = "https://raw.githubusercontent.com/$REPO/main/catalog.json"
    private const val RELEASES_API = "https://api.github.com/repos/$REPO/releases/latest"

    data class Entry(
        val id: String,
        val name: String,
        val version: String,
        val author: String,
        val description: String,
        val type: String,
        val game: String,
        val url: String
    )

    data class AppRelease(val version: String, val apkUrl: String, val notes: String, val pageUrl: String)

    fun fetch(url: String): List<Entry> {
        val json = JSONObject(String(get(url), Charsets.UTF_8))
        val arr = json.optJSONArray("mods") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val link = o.optString("url")
            if (link.isBlank()) return@mapNotNull null
            Entry(
                id = ModRepository.sanitize(o.optString("id").ifBlank { o.optString("name") }),
                name = o.optString("name").ifBlank { o.optString("id") },
                version = o.optString("version", "1.0.0"),
                author = o.optString("author"),
                description = o.optString("description"),
                type = o.optString("type", ModInfo.TYPE_CODE),
                game = o.optString("game"),
                url = link
            )
        }
    }

    /** Последний релиз EmpireForge, если он новее [current]; иначе null. */
    fun newerRelease(current: String): AppRelease? {
        val json = JSONObject(String(get(RELEASES_API), Charsets.UTF_8))
        val tag = json.optString("tag_name").trimStart('v', 'V')
        if (tag.isBlank() || ModDeps.compare(tag, current) <= 0) return null
        val assets = json.optJSONArray("assets")
        val apk = assets?.let { a ->
            (0 until a.length()).map { a.getJSONObject(it) }
                .firstOrNull { it.optString("name").endsWith(".apk", true) }
                ?.optString("browser_download_url")
        } ?: return null
        return AppRelease(tag, apk, json.optString("body"), json.optString("html_url"))
    }

    /** Скачивает файл в [dir]. Имя — из ссылки (у GitHub оно в конце пути). */
    fun download(url: String, dir: File, onProgress: (Long, Long) -> Unit = { _, _ -> }): File {
        dir.mkdirs()
        val conn = open(url)
        try {
            val total = conn.contentLengthLong
            val name = fileNameOf(conn, url)
            val out = File(dir, name)
            conn.inputStream.use { input ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        o.write(buf, 0, n)
                        done += n
                        onProgress(done, total)
                    }
                }
            }
            return out
        } finally {
            conn.disconnect()
        }
    }

    /** Открывает системный установщик для скачанного APK. */
    fun installApk(context: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            // Сначала пользователь разрешает установку из EmpireForge, потом жмёт «Обновить» ещё раз.
            context.startActivity(
                Intent(AndroidSettings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${context.packageName}"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", apk)
        context.startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, "application/vnd.android.package-archive")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    private fun get(url: String): ByteArray {
        val conn = open(url)
        try {
            return conn.inputStream.use { it.readBytes() }
        } finally {
            conn.disconnect()
        }
    }

    /** GET с переходом по редиректам (HttpURLConnection не идёт по http↔https сам). */
    private fun open(url: String): HttpURLConnection {
        var current = url.trim()
        repeat(6) {
            val conn = URL(current).openConnection() as HttpURLConnection
            conn.connectTimeout = 15_000
            conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "EmpireForge")
            conn.setRequestProperty("Accept", "application/json, application/octet-stream, */*")
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("редирект без адреса")
                current = URL(URL(current), loc).toString()
                conn.disconnect()
                return@repeat
            }
            if (code !in 200..299) {
                conn.disconnect()
                throw IllegalStateException("HTTP $code: $current")
            }
            return conn
        }
        throw IllegalStateException("слишком много редиректов: $url")
    }

    private fun fileNameOf(conn: HttpURLConnection, url: String): String {
        val fromHeader = conn.getHeaderField("Content-Disposition")
            ?.let { Regex("filename\\*?=(?:UTF-8'')?\"?([^\";]+)").find(it)?.groupValues?.get(1) }
        val fromUrl = conn.url.path.substringAfterLast('/').ifBlank { URL(url).path.substringAfterLast('/') }
        val raw = runCatching { URLDecoder.decode(fromHeader ?: fromUrl, "UTF-8") }.getOrDefault(fromUrl)
        val safe = raw.replace(Regex("[\\\\/:*?\"<>|]"), "_").ifBlank { "mod" }
        val known = listOf(".zip", ".dll", ".cs", ".apk")
        return if (known.any { safe.endsWith(it, true) }) safe else "$safe.zip"
    }
}
