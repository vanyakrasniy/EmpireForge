package com.redmod.loader.core

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Общий интерфейс компилятора C# -> DLL.
 */
interface Compiler {
    val name: String
    suspend fun compile(assemblyName: String, source: String, refs: List<File>): CompileOutcome
}

/**
 * Компилятор на ПК: отправляет исходник на HTTP-сервис (pc-backend),
 * получает обратно готовый DLL в base64.
 *
 * Формат запроса:
 *   POST /compile
 *   { "assemblyName": "...", "source": "...", "refs": [ { "name": "...", "base64": "..." } ] }
 * Формат ответа:
 *   { "ok": true, "dllBase64": "...", "messages": ["..."] }
 */
class PcCompiler(private val baseUrl: String) : Compiler {

    override val name: String = "PC"

    override suspend fun compile(
        assemblyName: String,
        source: String,
        refs: List<File>
    ): CompileOutcome = withContext(Dispatchers.IO) {
        try {
            val refsArr = JSONArray()
            for (file in refs) {
                val obj = JSONObject()
                obj.put("name", file.name)
                obj.put("base64", Base64.encodeToString(file.readBytes(), Base64.NO_WRAP))
                refsArr.put(obj)
            }

            val payload = JSONObject().apply {
                put("assemblyName", assemblyName)
                put("source", source)
                put("refs", refsArr)
            }.toString()

            val url = URL(baseUrl.trimEnd('/') + "/compile")
            val conn = url.openConnection() as HttpURLConnection
            conn.requestMethod = "POST"
            conn.connectTimeout = 15_000
            conn.readTimeout = 180_000
            conn.doOutput = true
            conn.setRequestProperty("Content-Type", "application/json; charset=utf-8")
            conn.outputStream.use { it.write(payload.toByteArray(Charsets.UTF_8)) }

            val code = conn.responseCode
            val stream = if (code in 200..299) conn.inputStream else conn.errorStream
            val text = stream?.bufferedReader()?.use { it.readText() } ?: ""
            conn.disconnect()

            if (code !in 200..299) {
                return@withContext CompileOutcome(
                    ok = false,
                    dllBytes = null,
                    messages = listOf("HTTP $code от ПК-компилятора: $text"),
                    engine = name
                )
            }

            val json = JSONObject(text)
            val ok = json.optBoolean("ok", false)
            val messages = json.optJSONArray("messages")?.let { arr ->
                (0 until arr.length()).map { arr.optString(it) }
            } ?: emptyList()
            val dll = if (ok) {
                json.optString("dllBase64").takeIf { it.isNotEmpty() }
                    ?.let { Base64.decode(it, Base64.DEFAULT) }
            } else null

            CompileOutcome(ok, dll, messages, name)
        } catch (e: Exception) {
            CompileOutcome(
                ok = false,
                dllBytes = null,
                messages = listOf("ПК-компилятор недоступен (${baseUrl}): ${e.message}"),
                engine = name
            )
        }
    }
}

/**
 * Компилятор с автоматическим выбором: сначала встроенный (WASM),
 * при неудаче — ПК. Так реализован режим "AUTO".
 */
class AutoCompiler(
    private val device: Compiler,
    private val pc: Compiler
) : Compiler {

    override val name: String = "AUTO"

    override suspend fun compile(
        assemblyName: String,
        source: String,
        refs: List<File>
    ): CompileOutcome {
        val deviceResult = device.compile(assemblyName, source, refs)
        if (deviceResult.ok) return deviceResult

        val pcResult = pc.compile(assemblyName, source, refs)
        if (pcResult.ok) return pcResult

        val combined = deviceResult.messages.map { "[device] $it" } +
                pcResult.messages.map { "[PC] $it" }
        return CompileOutcome(false, null, combined, name)
    }
}
