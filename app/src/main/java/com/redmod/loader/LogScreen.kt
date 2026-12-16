package com.redmod.loader

import android.text.format.DateUtils
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.redmod.loader.core.GameLog
import com.redmod.loader.core.PluginsFolder
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val OK = Color(0xFF66BB6A)
private val WARN = Color(0xFFFFB74D)
private val BAD = Color(0xFFFF6B6B)

private enum class LogFilter(val label: String) { PROBLEMS("Ошибки"), MODS("Моды"), ALL("Весь лог") }

private class LoadedLog(val report: GameLog.Report, val raw: String, val modified: Long, val truncated: Boolean)

/**
 * Лог последнего запуска игры (BepInEx/LogOutput.log): загрузился ли BepInEx
 * и каждый плагин, сколько текстур подменено, какие были ошибки.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LogScreen(plugins: PluginsFolder, onBack: () -> Unit) {
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    var log by remember { mutableStateOf<LoadedLog?>(null) }
    var missing by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var filter by remember { mutableStateOf(LogFilter.PROBLEMS) }
    var copied by remember { mutableStateOf(false) }
    var repairResult by remember { mutableStateOf<String?>(null) }

    fun load() {
        scope.launch {
            loading = true
            copied = false
            when (val r = withContext(Dispatchers.IO) { plugins.readGameLog() }) {
                is PluginsFolder.LogResult.Ok -> {
                    val report = withContext(Dispatchers.Default) { GameLog.parse(r.text) }
                    log = LoadedLog(report, r.text, r.modified, r.truncated)
                    missing = null
                }
                is PluginsFolder.LogResult.Missing -> { log = null; missing = r.reason }
            }
            loading = false
        }
    }

    LaunchedEffect(Unit) { load() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("Лог игры")
                        log?.let {
                            Text(
                                "Запуск " + DateUtils.getRelativeTimeSpanString(it.modified) +
                                    if (it.truncated) " · показан конец файла" else "",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
                },
                actions = {
                    IconButton(onClick = { log?.let { clipboard.setText(AnnotatedString(it.raw)); copied = true } }, enabled = log != null) {
                        Icon(Icons.Default.ContentCopy, contentDescription = "Скопировать лог")
                    }
                    IconButton(onClick = { load() }) {
                        if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Refresh, contentDescription = "Обновить")
                    }
                }
            )
        }
    ) { padding ->
        val current = log
        if (current == null) {
            Box(Modifier.fillMaxSize().padding(padding).padding(24.dp), contentAlignment = Alignment.Center) {
                if (loading) CircularProgressIndicator()
                else Text(missing ?: "", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }
        val report = current.report
        val pluginNames = remember(report) { report.plugins.map { it.name }.toSet() }
        val shown = remember(report, filter) {
            report.entries.filter {
                when (filter) {
                    LogFilter.PROBLEMS -> it.isProblem
                    LogFilter.MODS -> it.source in pluginNames
                    LogFilter.ALL -> true
                }
            }
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { SummaryCard(report) }
            if (!report.chainloaderDone) item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        if (report.brokenLoader) "BepInEx сломан: не смог запустить загрузчик плагинов. " +
                            "Обычно помогает восстановление — оно пересоберёт файлы BepInEx."
                        else "Если игра так и не загрузилась, попробуйте восстановить BepInEx.",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (report.brokenLoader) BAD else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    RepairBepInExButton(plugins) { repairResult = it }
                    repairResult?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            }
            if (copied) item {
                Text("Лог скопирован", style = MaterialTheme.typography.bodySmall, color = OK)
            }
            item {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LogFilter.entries.forEach { f ->
                        val count = when (f) {
                            LogFilter.PROBLEMS -> report.errors + report.warnings
                            LogFilter.MODS -> report.entries.count { it.source in pluginNames }
                            LogFilter.ALL -> report.entries.size
                        }
                        FilterChip(selected = filter == f, onClick = { filter = f }, label = { Text("${f.label} $count") })
                    }
                }
            }
            if (shown.isEmpty()) item {
                Text(
                    if (filter == LogFilter.PROBLEMS) "Ошибок и предупреждений нет" else "Пусто",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(8.dp)
                )
            }
            itemsIndexed(shown, key = { i, _ -> i }) { _, e -> EntryRow(e) }
        }
    }
}

@Composable
private fun SummaryCard(r: GameLog.Report) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(Modifier.fillMaxWidth().padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            when {
                r.chainloaderDone -> Status(Icons.Default.CheckCircle, OK, "BepInEx запустился, плагины загружены")
                r.chainloaderStarted -> Status(Icons.Default.Warning, WARN,
                    "BepInEx начал загрузку плагинов, но не закончил (игра ещё грузится или упала)")
                else -> Status(Icons.Default.Error, BAD, "BepInEx не дошёл до загрузки плагинов")
            }

            if (r.plugins.isEmpty() && r.chainloaderStarted) {
                Status(Icons.Default.Warning, WARN, "Ни одного плагина не загружено — в plugins пусто?")
            }
            r.plugins.forEach { p ->
                val (icon, color) = when (p.state) {
                    GameLog.PluginState.LOADED -> Icons.Default.CheckCircle to OK
                    GameLog.PluginState.ERRORS -> Icons.Default.Warning to WARN
                    GameLog.PluginState.FAILED -> Icons.Default.Error to BAD
                }
                Status(icon, color, "${p.name} ${p.version}".trim(), p.reason)
            }

            r.textures?.let { t ->
                val color = when {
                    t.failed.isNotEmpty() -> WARN
                    t.swapped > 0 -> OK
                    else -> WARN
                }
                val text = if (t.swapped == 0 && t.failed.isEmpty()) "Текстуры: ни одна не подменена"
                else "Текстуры: подменено ${t.swapped}" +
                    (if (t.sprites > 0) ", спрайтов перенаправлено ${t.sprites}" else "") +
                    (if (t.failed.isNotEmpty()) ", не удалось ${t.failed.size}" else "")
                Status(if (color == OK) Icons.Default.CheckCircle else Icons.Default.Warning, color, text,
                    t.failed.take(5).joinToString("\n").ifEmpty { null })
            }

            Text(
                "Ошибок ${r.errors} · предупреждений ${r.warnings}",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * Кнопка «Восстановить BepInEx» с подтверждением. [onResult] получает отчёт
 * (строки через перевод строки).
 */
@Composable
fun RepairBepInExButton(plugins: PluginsFolder, onResult: (String) -> Unit) {
    val scope = rememberCoroutineScope()
    var ask by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    OutlinedButton(enabled = !busy, onClick = { ask = true }) {
        if (busy) CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
        else Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Text("Восстановить BepInEx")
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text("Восстановить BepInEx?") },
        text = {
            Text(
                "Приложение проверит ядро BepInEx, создаст недостающие папки и удалит " +
                    "сгенерированные сборки (interop, dummy, unity-libs, cache) — BepInEx " +
                    "соберёт их заново.\n\nМоды и настройки не трогаются. Закройте игру перед этим. " +
                    "Следующий запуск займёт несколько минут и нужен интернет."
            )
        },
        confirmButton = {
            TextButton(onClick = {
                ask = false
                busy = true
                scope.launch {
                    val lines = withContext(Dispatchers.IO) {
                        runCatching { plugins.repairBepInEx() }.getOrElse { listOf("Ошибка: ${it.message}") }
                    }
                    busy = false
                    onResult(lines.joinToString("\n"))
                }
            }) { Text("Восстановить") }
        },
        dismissButton = { TextButton(onClick = { ask = false }) { Text("Отмена") } }
    )
}

@Composable
private fun Status(icon: ImageVector, color: Color, title: String, detail: String? = null) {
    Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp).padding(top = 1.dp))
        Column {
            Text(title, style = MaterialTheme.typography.bodyMedium)
            detail?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 6, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun EntryRow(e: GameLog.Entry) {
    var expanded by remember { mutableStateOf(false) }
    val color = when (e.level) {
        GameLog.Level.FATAL, GameLog.Level.ERROR -> BAD
        GameLog.Level.WARNING -> WARN
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    Column(Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 2.dp)) {
        Text(
            "${e.level.name.lowercase()} · ${e.source}",
            style = MaterialTheme.typography.labelSmall,
            color = color,
            fontWeight = FontWeight.SemiBold
        )
        Text(
            e.text,
            fontFamily = FontFamily.Monospace,
            fontSize = 11.sp,
            lineHeight = 14.sp,
            maxLines = if (expanded) Int.MAX_VALUE else 4,
            overflow = TextOverflow.Ellipsis
        )
    }
}
