package com.redmod.loader

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.redmod.loader.core.Catalog
import com.redmod.loader.core.GameTextures
import com.redmod.loader.core.ModDeps
import com.redmod.loader.core.ModInfo
import com.redmod.loader.core.ModRepository
import com.redmod.loader.core.ModTransfer
import com.redmod.loader.core.PluginsFolder
import com.redmod.loader.core.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Каталог: готовые моды по ссылке на JSON, установка мода по прямой ссылке
 * и обновление самого EmpireForge из релизов GitHub.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CatalogScreen(
    mods: List<ModInfo>,
    repo: ModRepository,
    settings: Settings,
    plugins: PluginsFolder,
    onChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val gameVersion = remember { GameTextures.installedGameVersion(context) }

    var catalogUrl by remember { mutableStateOf(settings.catalogUrl) }
    var entries by remember { mutableStateOf<List<Catalog.Entry>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var catalogError by remember { mutableStateOf<String?>(null) }

    var release by remember { mutableStateOf<Catalog.AppRelease?>(null) }
    var appStatus by remember { mutableStateOf("Проверка обновлений…") }
    var appProgress by remember { mutableStateOf<Float?>(null) }

    var directUrl by remember { mutableStateOf("") }
    var busyId by remember { mutableStateOf<String?>(null) }
    var log by remember { mutableStateOf<List<String>>(emptyList()) }

    fun reload() {
        settings.catalogUrl = catalogUrl
        scope.launch {
            loading = true
            catalogError = null
            withContext(Dispatchers.IO) { runCatching { Catalog.fetch(settings.catalogUrl) } }
                .onSuccess { entries = it }
                .onFailure { catalogError = "Каталог не загрузился: ${it.message}" }
            loading = false
        }
    }

    fun checkApp() {
        scope.launch {
            appStatus = "Проверка обновлений…"
            withContext(Dispatchers.IO) { runCatching { Catalog.newerRelease(BuildConfig.VERSION_NAME) } }
                .onSuccess {
                    release = it
                    appStatus = if (it == null) "У вас последняя версия" else "Доступна версия ${it.version}"
                }
                .onFailure { appStatus = "Не удалось проверить: ${it.message}" }
        }
    }

    fun install(key: String, url: String, replaceId: String?) {
        if (busyId != null) return
        busyId = key
        scope.launch {
            log = withContext(Dispatchers.IO) {
                runCatching { installFromUrl(context, repo, plugins, url, replaceId) }
                    .getOrElse { listOf("Ошибка: ${it.message}") }
            }
            busyId = null
            onChanged()
        }
    }

    LaunchedEffect(Unit) {
        reload()
        checkApp()
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Каталог и обновления") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
                },
                actions = {
                    IconButton(onClick = { reload(); checkApp() }) {
                        Icon(Icons.Default.Refresh, contentDescription = "Обновить")
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            // --- обновление приложения ---
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("EmpireForge ${BuildConfig.VERSION_NAME}", style = MaterialTheme.typography.titleMedium)
                        Text(appStatus, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        release?.let { r ->
                            if (r.notes.isNotBlank()) Text(r.notes.take(600), style = MaterialTheme.typography.bodySmall)
                            appProgress?.let { LinearProgressIndicator(progress = { it }, modifier = Modifier.fillMaxWidth()) }
                            Button(
                                enabled = appProgress == null,
                                onClick = {
                                    scope.launch {
                                        appProgress = 0f
                                        val apk = withContext(Dispatchers.IO) {
                                            runCatching {
                                                val dir = File(context.cacheDir, "updates")
                                                dir.deleteRecursively()
                                                Catalog.download(r.apkUrl, dir) { done, total ->
                                                    if (total > 0) appProgress = done.toFloat() / total
                                                }
                                            }
                                        }
                                        appProgress = null
                                        apk.onSuccess { runCatching { Catalog.installApk(context, it) }
                                            .onFailure { e -> appStatus = "Не удалось открыть установщик: ${e.message}" } }
                                            .onFailure { appStatus = "Ошибка загрузки: ${it.message}" }
                                    }
                                }
                            ) { Text("Скачать и установить ${r.version}") }
                            Text(
                                "Если Android спросит разрешение на установку из EmpireForge — разрешите и нажмите кнопку ещё раз. Моды и настройки сохранятся.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }

            // --- установка по ссылке ---
            item {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Установить по ссылке", style = MaterialTheme.typography.titleMedium)
                        OutlinedTextField(
                            value = directUrl,
                            onValueChange = { directUrl = it },
                            label = { Text("https://… .zip / .dll / .cs") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            enabled = directUrl.startsWith("http") && busyId == null,
                            onClick = { install("url", directUrl.trim(), null) }
                        ) { Text(if (busyId == "url") "Загрузка…" else "Скачать и установить") }
                    }
                }
            }

            if (log.isNotEmpty()) {
                item {
                    Card(Modifier.fillMaxWidth()) {
                        Text(log.joinToString("\n"), Modifier.padding(16.dp), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }

            // --- каталог ---
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Каталог модов", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = catalogUrl,
                            onValueChange = { catalogUrl = it },
                            label = { Text("Ссылка на каталог (JSON)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(Modifier.width(8.dp))
                        OutlinedButton(onClick = { reload() }) { Text("Загрузить") }
                    }
                    if (catalogUrl != Catalog.DEFAULT_URL) {
                        Text(
                            "Вернуть стандартный каталог",
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.padding(4.dp).clickable { catalogUrl = Catalog.DEFAULT_URL; reload() }
                        )
                    }
                    if (loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                    catalogError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    if (!loading && catalogError == null && entries.isEmpty()) {
                        Text("В каталоге пока нет модов.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }

            items(entries, key = { it.id + it.url }) { e ->
                val installed = mods.firstOrNull { it.id == e.id }
                val newer = installed != null && ModDeps.compare(e.version, installed.version) > 0
                val gameOk = e.game.isBlank() || gameVersion == null || ModDeps.matches(gameVersion, e.game)
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("${e.name}  ${e.version}", style = MaterialTheme.typography.titleSmall)
                        Text(
                            listOfNotNull(
                                if (e.type == ModInfo.TYPE_TEXTURES) "текстур пак" else "C#-мод",
                                e.author.ifBlank { null }?.let { "автор: $it" },
                                e.game.ifBlank { null }?.let { "игра $it" }
                            ).joinToString(" · "),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        if (e.description.isNotBlank()) Text(e.description, style = MaterialTheme.typography.bodyMedium)
                        if (!gameOk) Text(
                            "Сделан для игры ${e.game}, у вас $gameVersion",
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall
                        )
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            when {
                                installed == null -> Button(
                                    enabled = busyId == null,
                                    onClick = { install(e.id, e.url, null) }
                                ) { Text(if (busyId == e.id) "Загрузка…" else "Установить") }
                                newer -> Button(
                                    enabled = busyId == null,
                                    onClick = { install(e.id, e.url, e.id) }
                                ) { Text(if (busyId == e.id) "Загрузка…" else "Обновить с ${installed.version}") }
                                else -> {
                                    Text("Установлен ${installed.version}", color = MaterialTheme.colorScheme.primary)
                                    Spacer(Modifier.width(12.dp))
                                    OutlinedButton(
                                        enabled = busyId == null,
                                        onClick = { install(e.id, e.url, e.id) }
                                    ) { Text("Переустановить") }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

/**
 * Скачивает мод и ставит его как обычный импорт. [replaceId] — id установленного мода,
 * который обновляется: его файлы в plugins убираются, папка заменяется новой.
 */
internal fun installFromUrl(
    context: Context,
    repo: ModRepository,
    plugins: PluginsFolder,
    url: String,
    replaceId: String?
): List<String> {
    val dir = File(context.cacheDir, "downloads_${System.nanoTime()}")
    try {
        val file = Catalog.download(url, dir)
        val out = mutableListOf("Скачано: ${file.name} (${file.length() / 1024} КБ)")
        val old = replaceId?.let { id -> repo.listMods().firstOrNull { it.id == id } }
        if (old != null) {
            if (plugins.isSet) plugins.remove(old)
            // .dll/.cs не несут mod.json: старую папку убираем, чтобы id остался прежним
            if (!file.name.endsWith(".zip", true)) repo.delete(old)
        }
        val r = file.inputStream().use { ModTransfer(repo).import(file.name, it, replace = old != null) }
        out += r.messages
        if (plugins.isSet) {
            r.mods.filter { it.enabled && it.isCompiled }.forEach { out += plugins.install(it) }
        } else if (r.mods.isNotEmpty()) {
            out += "Папка BepInEx не выбрана (Настройки): мод сохранён в приложении, в игру не поставлен"
        }
        return out
    } finally {
        dir.deleteRecursively()
    }
}
