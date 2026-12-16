package com.redmod.loader

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Storefront
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material.icons.filled.Save
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.redmod.loader.core.AutoCompiler
import com.redmod.loader.core.Catalog
import com.redmod.loader.core.CompileEngine
import com.redmod.loader.core.Compiler
import com.redmod.loader.core.ModDeps
import com.redmod.loader.core.ModInfo
import com.redmod.loader.core.ModRepository
import com.redmod.loader.core.ModTransfer
import com.redmod.loader.core.PcCompiler
import com.redmod.loader.core.GameTextures
import com.redmod.loader.core.GameWatch
import com.redmod.loader.core.PluginsFolder
import com.redmod.loader.core.RoslynDeviceCompiler
import com.redmod.loader.core.Settings
import com.redmod.loader.core.Snippet
import com.redmod.loader.core.Snippets
import com.redmod.loader.core.UiKit
import com.redmod.loader.core.TexturePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.zip.ZipFile

private sealed interface Route {
    data object Mods : Route
    data class Editor(val modId: String) : Route
    data class TexturePack(val modId: String) : Route
    data object Settings : Route
    data object Log : Route
    data object Catalog : Route
}

@Composable
fun App() {
    val context = LocalContext.current
    val settings = remember { Settings(context).also { it.ensureDirs() } }
    val deviceCompiler = remember { RoslynDeviceCompiler(context) }
    val plugins = remember { PluginsFolder(context, settings) }
    val scope = rememberCoroutineScope()

    var repo by remember { mutableStateOf(ModRepository(settings.modsDir)) }
    var mods by remember { mutableStateOf(repo.listMods()) }
    var route by remember { mutableStateOf<Route>(Route.Mods) }

    var report by remember { mutableStateOf<List<String>>(emptyList()) }

    fun refresh() {
        mods = repo.listMods()
    }

    val gameVersion = remember { GameTextures.installedGameVersion(context) }
    val issues = remember(mods) { ModDeps.check(mods, gameVersion) }

    /** Полное обновление: подхватывает DLL, положенные в plugins вручную. */
    suspend fun rescan(): List<String> {
        val found = withContext(Dispatchers.IO) {
            if (plugins.isSet) plugins.adoptForeign(repo) else emptyList()
        }
        refresh()
        return found
    }

    // ~19 МБ interop-сборок: копируем в files/refs в фоне, чтобы не блокировать UI.
    LaunchedEffect(Unit) {
        withContext(Dispatchers.IO) {
            settings.seedDefaultRefs()
            if (settings.referenceFiles().isEmpty() && plugins.hasBepInEx) plugins.importRefs(settings.refsDir)
            if (plugins.isSet) plugins.updateTextureRuntime()
        }
        // FusionCore создаёт BepInEx.cfg с UnityLogListening = true, а с ним моды в этой игре не грузятся.
        val configFix = withContext(Dispatchers.IO) { runCatching { plugins.fixConfig() }.getOrNull() }
        val gameNews = withContext(Dispatchers.IO) {
            runCatching { GameWatch.check(context, plugins, settings.refsDir, repo.listMods()) }.getOrElse { emptyList() }
        } + listOfNotNull(configFix)
        if (gameNews.isNotEmpty()) report = gameNews
        // Тихая проверка обновлений: без сети просто ничего не пишем.
        val updates = withContext(Dispatchers.IO) {
            val out = mutableListOf<String>()
            runCatching { Catalog.newerRelease(BuildConfig.VERSION_NAME) }.getOrNull()?.let {
                out += "Доступна EmpireForge ${it.version} — откройте Каталог (значок магазина), чтобы обновиться"
            }
            runCatching { Catalog.fetch(settings.catalogUrl) }.getOrNull()?.let { entries ->
                val installed = repo.listMods()
                entries.forEach { e ->
                    val m = installed.firstOrNull { it.id == e.id } ?: return@forEach
                    if (ModDeps.compare(e.version, m.version) > 0) out += "Обновление мода «${m.name}»: ${m.version} → ${e.version} (Каталог)"
                }
            }
            out
        }
        if (updates.isNotEmpty()) report = report + updates
        if (settings.debugInspector) {
            withContext(Dispatchers.IO) { installBundledInspector(context, repo) }
        }
        rescan()
    }

    DisposableEffect(Unit) {
        onDispose { deviceCompiler.dispose() }
    }

    when (val current = route) {
        Route.Mods -> ModsScreen(
            mods = mods,
            report = report,
            onDismissReport = { report = emptyList() },
            onRescan = {
                scope.launch {
                    val found = rescan()
                    report = found.ifEmpty { listOf("Новых модов не найдено. Всего модов: ${mods.size}") }
                }
            },
            onImport = { uris ->
                scope.launch {
                    report = withContext(Dispatchers.IO) {
                        val transfer = ModTransfer(repo)
                        val out = mutableListOf<String>()
                        for (uri in uris) {
                            val name = queryName(context, uri) ?: "mod.zip"
                            val r = runCatching {
                                context.contentResolver.openInputStream(uri)!!.use { transfer.import(name, it) }
                            }.getOrElse { ModTransfer.Result(emptyList(), listOf("$name: ${it.message}")) }
                            out += r.messages
                            if (plugins.isSet) {
                                r.mods.filter { it.enabled && it.isCompiled }.forEach { out += plugins.install(it) }
                            }
                        }
                        out
                    }
                    refresh()
                }
            },
            onExport = { list, uri ->
                scope.launch {
                    val msg = withContext(Dispatchers.IO) {
                        runCatching {
                            context.contentResolver.openOutputStream(uri, "wt")!!.use {
                                ModTransfer(repo).export(list, it)
                            }
                            "Экспортировано модов: ${list.size}"
                        }.getOrElse { "Ошибка экспорта: ${it.message}" }
                    }
                    report = listOf(msg)
                }
            },
            onCreate = { name, author, template ->
                val created = repo.create(
                    name, author, template,
                    sourceFor = if (template == ModRepository.TEMPLATE_UI) {
                        { asm -> UiKit.templateSource(context, asm) }
                    } else null
                )
                refresh()
                if (created.isTexturePack) route = Route.TexturePack(created.id)
            },
            onOpen = { route = if (it.isTexturePack) Route.TexturePack(it.id) else Route.Editor(it.id) },
            issues = issues,
            onToggle = { mod, enabled ->
                val updated = mod.copy(enabled = enabled)
                repo.saveMeta(updated)
                refresh()
                val all = mods
                scope.launch {
                    val msgs = withContext(Dispatchers.IO) {
                        val out = mutableListOf<String>()
                        if (!enabled) ModDeps.dependents(updated, all).forEach {
                            out += "«${it.name}» требует «${mod.name}» — без него он не будет поставлен в игру"
                        }
                        // включение/выключение меняет судьбу зависящих и конфликтующих модов
                        if (plugins.isSet) {
                            out += if (mod.isTexturePack) plugins.syncPacks(all) else plugins.syncCode(all)
                        }
                        out.filter { "не поставлен" in it || "требует" in it || it.startsWith("Ошибка") }
                    }
                    if (msgs.isNotEmpty()) report = msgs
                }
            },
            onPriority = { mod, priority ->
                repo.setPriority(mod, priority)
                refresh()
                if (mod.enabled && mod.isTexturePack && plugins.isSet) {
                    val all = mods
                    scope.launch(Dispatchers.IO) { plugins.syncPacks(all) }
                }
            },
            onDelete = { mod ->
                scope.launch {
                    withContext(Dispatchers.IO) {
                        plugins.remove(mod)
                        repo.delete(mod)
                    }
                    refresh()
                }
            },
            onSettings = { route = Route.Settings },
            onLog = { route = Route.Log },
            onCatalog = { route = Route.Catalog }
        )

        Route.Log -> LogScreen(plugins = plugins, onBack = { route = Route.Mods })

        Route.Catalog -> CatalogScreen(
            mods = mods,
            repo = repo,
            settings = settings,
            plugins = plugins,
            onChanged = { refresh() },
            onBack = { route = Route.Mods }
        )

        is Route.Editor -> {
            val mod = mods.firstOrNull { it.id == current.modId }
            if (mod == null) {
                LaunchedEffect(Unit) { route = Route.Mods }
            } else {
                EditorScreen(
                    mod = mod,
                    repo = repo,
                    settings = settings,
                    plugins = plugins,
                    deviceCompiler = deviceCompiler,
                    onBack = {
                        route = Route.Mods
                        refresh()
                    },
                    onChanged = { refresh() }
                )
            }
        }

        is Route.TexturePack -> {
            val mod = mods.firstOrNull { it.id == current.modId }
            if (mod == null) {
                LaunchedEffect(Unit) { route = Route.Mods }
            } else {
                TexturePackScreen(
                    mod = mod,
                    plugins = plugins,
                    onBack = {
                        route = Route.Mods
                        refresh()
                    },
                    onChanged = { refresh() }
                )
            }
        }

        Route.Settings -> SettingsScreen(
            settings = settings,
            plugins = plugins,
            onModsChanged = { refresh() },
            onBack = {
                repo = ModRepository(settings.modsDir)
                route = Route.Mods
                scope.launch { rescan() }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModsScreen(
    mods: List<ModInfo>,
    report: List<String>,
    onDismissReport: () -> Unit,
    onRescan: () -> Unit,
    onImport: (List<Uri>) -> Unit,
    onExport: (List<ModInfo>, Uri) -> Unit,
    onCreate: (String, String, String) -> Unit,
    onOpen: (ModInfo) -> Unit,
    issues: Map<String, List<ModDeps.Issue>>,
    onToggle: (ModInfo, Boolean) -> Unit,
    onPriority: (ModInfo, Int) -> Unit,
    onDelete: (ModInfo) -> Unit,
    onSettings: () -> Unit,
    onLog: () -> Unit,
    onCatalog: () -> Unit
) {
    var priorityFor by remember { mutableStateOf<ModInfo?>(null) }
    var showChooser by remember { mutableStateOf(false) }
    var newKind by remember { mutableStateOf<String?>(null) }
    var pendingDelete by remember { mutableStateOf<ModInfo?>(null) }
    var pendingExport by remember { mutableStateOf<List<ModInfo>>(emptyList()) }
    var details by remember { mutableStateOf<ModInfo?>(null) }
    var menuOpen by remember { mutableStateOf(false) }

    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris -> if (uris.isNotEmpty()) onImport(uris) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null && pendingExport.isNotEmpty()) onExport(pendingExport, uri)
        pendingExport = emptyList()
    }

    fun export(list: List<ModInfo>) {
        if (list.isEmpty()) return
        pendingExport = list
        exportLauncher.launch(ModTransfer.exportFileName(list))
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("EmpireForge", maxLines = 1, overflow = TextOverflow.Ellipsis) },
                actions = {
                    // Часто нужное — иконками, остальное — в меню «⋮», чтобы заголовок не переносился.
                    IconButton(onClick = onCatalog) {
                        Icon(Icons.Default.Storefront, contentDescription = "Каталог модов и обновления")
                    }
                    IconButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) {
                        Icon(Icons.Default.Download, contentDescription = "Импорт модов")
                    }
                    IconButton(onClick = onSettings) {
                        Icon(Icons.Default.Tune, contentDescription = "Настройки")
                    }
                    Box {
                        IconButton(onClick = { menuOpen = true }) {
                            Icon(Icons.Default.MoreVert, contentDescription = "Ещё")
                        }
                        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                            DropdownMenuItem(
                                text = { Text("Обновить список") },
                                leadingIcon = { Icon(Icons.Default.Refresh, null) },
                                onClick = { menuOpen = false; onRescan() }
                            )
                            DropdownMenuItem(
                                text = { Text("Экспорт всех модов") },
                                leadingIcon = { Icon(Icons.Default.Upload, null) },
                                enabled = mods.isNotEmpty(),
                                onClick = { menuOpen = false; export(mods) }
                            )
                            DropdownMenuItem(
                                text = { Text("Лог игры") },
                                leadingIcon = { Icon(Icons.Default.Description, null) },
                                onClick = { menuOpen = false; onLog() }
                            )
                        }
                    }
                }
            )
        },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = { showChooser = true },
                icon = { Icon(Icons.Default.Add, contentDescription = null) },
                text = { Text("Новый мод") }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            item { InfoCard() }

            if (mods.isEmpty()) {
                item {
                    Text(
                        "Модов пока нет. Нажмите «Новый мод» или импортируйте .zip / .dll / .cs " +
                            "кнопкой со стрелкой вниз вверху.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            }

            items(mods, key = { it.id }) { mod ->
                ModRow(
                    mod = mod,
                    issues = issues[mod.id].orEmpty(),
                    onPriority = { priorityFor = mod },
                    onOpen = { if (mod.isBinaryOnly) details = mod else onOpen(mod) },
                    onToggle = { enabled -> onToggle(mod, enabled) },
                    onExport = { export(listOf(mod)) },
                    onDelete = { pendingDelete = mod }
                )
            }
        }
    }

    details?.let { mod ->
        AlertDialog(
            onDismissRequest = { details = null },
            title = { Text(mod.name) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Импортированный мод: готовый DLL без исходника, поэтому редактора нет.")
                    Text(
                        (if (mod.isFolderPlugin) "plugins/${mod.pluginFolder}/ · " else "") +
                            "${mod.dllFile.name} · ${mod.dllFile.length() / 1024} КБ",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Text(
                        "Переключатель в списке кладёт DLL в BepInEx/plugins или убирает оттуда.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { export(listOf(mod)); details = null }) { Text("Экспорт") }
            },
            dismissButton = { TextButton(onClick = { details = null }) { Text("Закрыть") } }
        )
    }

    if (report.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = onDismissReport,
            title = { Text("Моды") },
            text = {
                Column(Modifier.heightIn(max = 360.dp).verticalScroll(rememberScrollState())) {
                    report.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = { TextButton(onClick = onDismissReport) { Text("OK") } }
        )
    }

    if (showChooser) {
        NewKindDialog(
            onDismiss = { showChooser = false },
            onPick = { kind ->
                showChooser = false
                newKind = kind
            }
        )
    }

    newKind?.let { kind ->
        NewModDialog(
            texturePack = kind == ModRepository.TEMPLATE_TEXTURES,
            onDismiss = { newKind = null },
            onConfirm = { name, author, template ->
                onCreate(name, author, template)
                newKind = null
            }
        )
    }

    priorityFor?.let { mod ->
        var value by remember(mod.id) { mutableStateOf(mod.priority) }
        AlertDialog(
            onDismissRequest = { priorityFor = null },
            title = { Text("Приоритет: ${mod.name}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Моды с большим приоритетом грузятся позже и перекрывают замены остальных. " +
                            "Зависимости всегда грузятся раньше.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OutlinedButton(onClick = { value -= 1 }) { Text("−") }
                        Text("$value", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(horizontal = 16.dp))
                        OutlinedButton(onClick = { value += 1 }) { Text("+") }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    if (value != mod.priority) onPriority(mod, value)
                    priorityFor = null
                }) { Text("OK") }
            },
            dismissButton = { TextButton(onClick = { priorityFor = null }) { Text("Отмена") } }
        )
    }

    pendingDelete?.let { mod ->
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = { Text("Удалить мод?") },
            text = { Text("«${mod.name}» будет удалён вместе с исходником и DLL.") },
            confirmButton = {
                TextButton(onClick = {
                    onDelete(mod)
                    pendingDelete = null
                }) { Text("Удалить") }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) { Text("Отмена") }
            }
        )
    }
}

@Composable
private fun InfoCard() {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)) {
        Column(
            Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text("Игра: Our Empire Remake", style = MaterialTheme.typography.titleSmall)
            Text(
                "Пакет: com.SKGames.OurEmpireRemake",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                "Включённые моды копируются в BepInEx/plugins FusionCore " +
                    "(папку выберите в настройках). Игру запускайте через FusionCore.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ModRow(
    mod: ModInfo,
    issues: List<ModDeps.Issue>,
    onPriority: () -> Unit,
    onOpen: () -> Unit,
    onToggle: (Boolean) -> Unit,
    onExport: () -> Unit,
    onDelete: () -> Unit
) {
    Card(Modifier.fillMaxWidth().clickable { onOpen() }) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(Modifier.weight(1f)) {
                Text(mod.name, style = MaterialTheme.typography.titleMedium)
                // FlowRow: при узкой карточке (крупный шрифт) метки переносятся целиком,
                // а не по букве в невидимый столбик, раздувающий карточку.
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "v${mod.version}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    val ready = mod.isCompiled
                    Text(
                        when {
                            mod.isTexturePack && ready -> "текстур пак · замен: ${TexturePack(mod).count()}"
                            mod.isTexturePack -> "текстур пак · пусто"
                            mod.isFolderPlugin -> "папка plugins/${mod.pluginFolder}"
                            mod.isBinaryOnly -> "импортированный DLL"
                            ready -> "DLL готов"
                            else -> "не собран"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (ready) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (mod.isTexturePack || mod.priority != 0) {
                        Text(
                            "приоритет ${mod.priority}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.secondary,
                            modifier = Modifier.clickable { onPriority() }
                        )
                    }
                }
                if (mod.requires.isNotEmpty()) {
                    Text(
                        "нужны: " + mod.requires.joinToString(", "),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                for (issue in issues) {
                    Text(
                        (if (issue.level == ModDeps.Level.ERROR) "⚠ " else "• ") + issue.text,
                        style = MaterialTheme.typography.bodySmall,
                        color = if (issue.level == ModDeps.Level.ERROR) MaterialTheme.colorScheme.error
                        else MaterialTheme.colorScheme.tertiary
                    )
                }
            }
            Switch(checked = mod.enabled, onCheckedChange = onToggle)
            IconButton(onClick = onExport) {
                Icon(Icons.Default.Upload, contentDescription = "Экспорт")
            }
            IconButton(onClick = onDelete) {
                Icon(Icons.Default.Delete, contentDescription = "Удалить")
            }
        }
    }
}

/** Первый шаг «Новый мод»: что создаём — C#-мод или текстур пак. */
@Composable
private fun NewKindDialog(
    onDismiss: () -> Unit,
    onPick: (String) -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Что создать?") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                KindCard(
                    icon = Icons.Default.Code,
                    title = "Мод",
                    text = "Плагин BepInEx на C#: код, панели, патчи игры.",
                    wip = true,
                    onClick = { onPick(ModRepository.TEMPLATE_PLUGIN) }
                )
                KindCard(
                    icon = Icons.Default.Image,
                    title = "Текстур пак",
                    text = "Замена текстур, иконок и флагов игры своими картинками.",
                    onClick = { onPick(ModRepository.TEMPLATE_TEXTURES) }
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text("Отмена") } }
    )
}

@Composable
private fun KindCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    text: String,
    wip: Boolean = false,
    onClick: () -> Unit
) {
    Box(Modifier.fillMaxWidth()) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = !wip, onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant)
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(icon, contentDescription = null, tint = MaterialTheme.colorScheme.primary, modifier = Modifier.size(32.dp))
            Spacer(Modifier.width(14.dp))
            Column {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
    if (wip) {
        Box(
            Modifier.matchParentSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.6f), CardDefaults.shape),
            contentAlignment = Alignment.Center
        ) {
            Surface(
                color = MaterialTheme.colorScheme.tertiaryContainer,
                shape = MaterialTheme.shapes.small
            ) {
                Text(
                    "Work In Progress...",
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                )
            }
        }
    }
    }
}

@Composable
private fun NewModDialog(
    texturePack: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String, String, String) -> Unit
) {
    var name by remember { mutableStateOf("") }
    var author by remember { mutableStateOf("") }
    var template by remember {
        mutableStateOf(if (texturePack) ModRepository.TEMPLATE_TEXTURES else ModRepository.TEMPLATE_PLUGIN)
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (texturePack) "Новый текстур пак" else "Новый мод") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text("Название") },
                    singleLine = true
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    label = { Text("Автор (необязательно)") },
                    singleLine = true
                )
                if (texturePack) {
                    Text(
                        "Дальше откроется список всех текстур игры — выберите, какие заменить.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    return@Column
                }
                Text("Шаблон", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = template == ModRepository.TEMPLATE_PLUGIN,
                        onClick = { template = ModRepository.TEMPLATE_PLUGIN },
                        label = { Text("Пустой") }
                    )
                    FilterChip(
                        selected = template == ModRepository.TEMPLATE_UI,
                        onClick = { template = ModRepository.TEMPLATE_UI },
                        label = { Text("Панель UI") }
                    )
                }
                Text(
                    if (template == ModRepository.TEMPLATE_UI)
                        "Плагин с окном на RedUI: вкладки, свитчи, слайдеры, списки, поле ввода, диалоги, графики."
                    else
                        "Минимальный плагин BepInEx.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = {
            TextButton(
                onClick = { if (name.isNotBlank()) onConfirm(name, author, template) },
                enabled = name.isNotBlank()
            ) { Text("Создать") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EditorScreen(
    mod: ModInfo,
    repo: ModRepository,
    settings: Settings,
    plugins: PluginsFolder,
    deviceCompiler: Compiler,
    onBack: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var text by remember(mod.id) { mutableStateOf(TextFieldValue(repo.readSource(mod))) }
    var output by remember(mod.id) { mutableStateOf(listOf<String>()) }
    var compiling by remember(mod.id) { mutableStateOf(false) }
    var lastDll by remember(mod.id) { mutableStateOf<ByteArray?>(null) }
    var showSnippets by remember(mod.id) { mutableStateOf(false) }

    val exportLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/octet-stream")
    ) { uri ->
        if (uri != null) {
            val bytes = lastDll ?: mod.dllFile.takeIf { it.exists() }?.readBytes()
            if (bytes != null) {
                runCatching {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(bytes) }
                }
                output = output + "Экспортировано: $uri"
            } else {
                output = output + "Нет DLL для экспорта. Сначала скомпилируйте."
            }
        }
    }

    fun compile() {
        if (compiling) return
        compiling = true
        repo.writeSource(mod, text.text)
        output = listOf("Сохранение исходника…")

        scope.launch {
            val compiler = when (settings.engine) {
                CompileEngine.DEVICE -> deviceCompiler
                CompileEngine.PC -> PcCompiler(settings.pcUrl)
                CompileEngine.AUTO -> AutoCompiler(deviceCompiler, PcCompiler(settings.pcUrl))
            }
            output = output + "Компиляция (${compiler.name})…"

            val result = compiler.compile(mod.assemblyName, text.text, settings.referenceFiles())

            if (result.ok && result.dllBytes != null) {
                repo.saveDll(mod, result.dllBytes)
                ModRepository.stampGame(mod.dir, GameTextures.installedGameVersion(context))
                lastDll = result.dllBytes
                output = output + "OK: ${mod.dllFile.name} (${result.dllBytes.size} байт)"
                output = output + result.messages
                if (plugins.isSet && mod.enabled) {
                    output = output + withContext(Dispatchers.IO) { plugins.install(mod) }
                } else if (!plugins.isSet) {
                    output = output + "Папка плагинов не выбрана — DLL только в папке модов (Настройки)."
                }
                onChanged()
            } else {
                output = output + "Ошибка (${result.engine}):"
                output = output + result.messages
            }
            compiling = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(mod.name)
                        Text(
                            "${mod.assemblyName}.dll",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = {
                        repo.writeSource(mod, text.text)
                        onBack()
                    }) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
                },
                actions = {
                    IconButton(onClick = { showSnippets = true }) {
                        Icon(Icons.Default.Build, contentDescription = "Вставить код")
                    }

                    IconButton(onClick = {
                        repo.writeSource(mod, text.text)
                        output = output + "Сохранено"
                    }) { Icon(Icons.Default.Save, contentDescription = "Сохранить") }

                    IconButton(onClick = { exportLauncher.launch("${mod.assemblyName}.dll") }) {
                        Icon(Icons.Default.Download, contentDescription = "Экспорт DLL")
                    }

                    IconButton(onClick = { compile() }, enabled = !compiling) {
                        if (compiling) {
                            CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.PlayArrow, contentDescription = "Компилировать")
                        }
                    }
                }
            )
        }
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Surface(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                color = MaterialTheme.colorScheme.surface
            ) {
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxSize().padding(12.dp),
                    textStyle = TextStyle(
                        fontFamily = FontFamily.Monospace,
                        fontSize = 13.sp,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary)
                )
            }

            Row(
                Modifier.fillMaxWidth()
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    "Вывод",
                    style = MaterialTheme.typography.labelLarge,
                    modifier = Modifier.weight(1f)
                )
                Text(
                    settings.engine.name,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }

            Column(
                Modifier.fillMaxWidth()
                    .heightIn(min = 120.dp, max = 240.dp)
                    .background(MaterialTheme.colorScheme.background)
                    .verticalScroll(rememberScrollState())
                    .padding(12.dp)
            ) {
                if (output.isEmpty()) {
                    Text(
                        "Нажмите ▶ для компиляции.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                output.forEach { line ->
                    Text(
                        line,
                        style = TextStyle(
                            fontFamily = FontFamily.Monospace,
                            fontSize = 11.sp
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }

    if (showSnippets) {
        SnippetDialog(
            onDismiss = { showSnippets = false },
            onPick = { snippet ->
                showSnippets = false
                if (snippet.isLibrary) {
                    val had = UiKit.hasLibrary(text.text)
                    val newText = runCatching { UiKit.addLibrary(context, text.text) }.getOrElse {
                        output = output + "Не удалось прочитать RedUI: ${it.message}"
                        return@SnippetDialog
                    }
                    text = TextFieldValue(newText, text.selection)
                    output = output + (if (had) "RedUI обновлён до версии из приложения"
                    else "RedUI добавлен в конец файла (+ using RedModUI;)")
                    return@SnippetDialog
                }

                val start = text.selection.start.coerceIn(0, text.text.length)
                val end = text.selection.end.coerceIn(start, text.text.length)
                val insert = "\n" + snippet.code + "\n"
                var newText = text.text.substring(0, start) + insert + text.text.substring(end)
                var caret = start + insert.length
                output = output + "Вставлен сниппет: ${snippet.title}"

                if (snippet.needsRedUi && !UiKit.hasLibrary(newText)) {
                    runCatching { UiKit.addLibrary(context, newText) }.onSuccess { withLib ->
                        // using добавляется выше курсора — сдвигаем каретку.
                        val usingShift = withLib.indexOf(UiKit.USING_LINE).let { u ->
                            if (u in 0 until caret) UiKit.USING_LINE.length + 1 else 0
                        }
                        newText = withLib
                        caret += usingShift
                        output = output + "Добавлена библиотека RedUI (в конец файла)"
                    }.onFailure {
                        output = output + "Не удалось добавить RedUI: ${it.message}"
                    }
                }
                text = TextFieldValue(newText, TextRange(caret.coerceIn(0, newText.length)))
            }
        )
    }
}

@Composable
private fun SnippetDialog(
    onDismiss: () -> Unit,
    onPick: (Snippet) -> Unit
) {
    var selected by remember { mutableStateOf<Snippet?>(null) }
    val current = selected

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Вставить код") },
        text = {
            Column(
                Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    "Код вставляется в позицию курсора — поставьте его внутрь класса.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Snippets.ALL.forEach { snippet ->
                    val isSel = current?.title == snippet.title
                    Text(
                        snippet.title,
                        style = MaterialTheme.typography.bodyMedium,
                        color = if (isSel) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { selected = if (isSel) null else snippet }
                            .padding(vertical = 4.dp)
                    )
                    if (isSel) {
                        Text(
                            snippet.hint,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            snippet.code.take(600) + if (snippet.code.length > 600) "\n…" else "",
                            style = TextStyle(
                                fontFamily = FontFamily.Monospace,
                                fontSize = 10.sp
                            ),
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { current?.let(onPick) },
                enabled = current != null
            ) { Text("Вставить") }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Отмена") }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreen(
    settings: Settings,
    plugins: PluginsFolder,
    onModsChanged: () -> Unit,
    onBack: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var pcUrl by remember { mutableStateOf(settings.pcUrl) }
    var engine by remember { mutableStateOf(settings.engine) }
    var modsDirText by remember { mutableStateOf(settings.modsDir.absolutePath) }
    var refs by remember { mutableStateOf(settings.referenceFiles()) }
    var status by remember { mutableStateOf("") }
    var debugInspector by remember { mutableStateOf(settings.debugInspector) }
    var pluginsLabel by remember { mutableStateOf(plugins.label) }

    // Повторный выбор, если игрок выбрал plugins вместо BepInEx (лаунчер объявлен ниже).
    var reselect by remember { mutableStateOf<android.net.Uri?>(null) }

    val pickPlugins = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocumentTree()
    ) { uri ->
        if (uri != null) {
            val result = runCatching { plugins.select(uri) }
                .onFailure { status = "Не удалось получить доступ к папке: ${it.message}" }
                .getOrNull()
            pluginsLabel = plugins.label
            val note = when (result) {
                is PluginsFolder.SelectResult.Ok -> result.note
                is PluginsFolder.SelectResult.NeedBepInEx -> { reselect = result.initial; result.message }
                null -> null
            }
            scope.launch {
                status = (note?.let { "$it\n" } ?: "") + withContext(Dispatchers.IO) {
                    val refsMsg = if (plugins.hasBepInEx) plugins.importRefs(settings.refsDir) + "\n" else ""
                    refsMsg + plugins.syncAll(ModRepository(settings.modsDir).listMods())
                }
                refs = settings.referenceFiles()
            }
        }
    }

    // Открываем выбор сразу на BepInEx, чтобы игроку осталось только подтвердить.
    LaunchedEffect(reselect) {
        reselect?.let { kotlinx.coroutines.delay(400); reselect = null; pickPlugins.launch(it) }
    }

    val importApk = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                status = "Импорт сборок из APK…"
                status = withContext(Dispatchers.IO) {
                    importRefsFromApk(context, uri, settings.refsDir)
                }
                refs = settings.referenceFiles()
            }
        }
    }

    val addDlls = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        scope.launch {
            withContext(Dispatchers.IO) {
                uris.forEach { u ->
                    runCatching {
                        val name = queryName(context, u) ?: "ref_${System.currentTimeMillis()}.dll"
                        settings.refsDir.mkdirs()
                        context.contentResolver.openInputStream(u)?.use { input ->
                            File(settings.refsDir, name).outputStream().use { output ->
                                input.copyTo(output)
                            }
                        }
                    }
                }
            }
            refs = settings.referenceFiles()
            status = "Добавлено DLL: ${uris.size}"
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Настройки") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Default.ArrowBack, contentDescription = "Назад")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            Modifier.fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Движок компиляции", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CompileEngine.values().forEach { option ->
                            FilterChip(
                                selected = engine == option,
                                onClick = {
                                    engine = option
                                    settings.engine = option
                                },
                                label = { Text(option.name) }
                            )
                        }
                    }
                    Text(
                        "DEVICE — Roslyn WASM в приложении, PC — сервис на компьютере, AUTO — сначала DEVICE, затем PC.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("ПК-компилятор", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = pcUrl,
                        onValueChange = { pcUrl = it },
                        label = { Text("URL сервиса") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = {
                        settings.pcUrl = pcUrl.trim()
                        status = "URL сохранён: ${settings.pcUrl}"
                    }) { Text("Сохранить URL") }
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Папка игры (FusionCore)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        pluginsLabel ?: "Не выбрана",
                        style = MaterialTheme.typography.bodySmall,
                        color = if (pluginsLabel != null) MaterialTheme.colorScheme.primary
                        else MaterialTheme.colorScheme.error
                    )
                    if (pluginsLabel != null && plugins.isInsideBepInEx) {
                        Text(
                            "Выбрана папка внутри BepInEx — лог, сборки игры и восстановление не работают. " +
                                "Нажмите «Выбрать папку» и выберите саму BepInEx.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    Text(
                        "Выберите ${PluginsFolder.FUSION_BEPINEX} во внутренней памяти. " +
                            "Оттуда берутся сборки игры для компиляции, а включённые моды " +
                            "копируются в BepInEx/plugins (выключенные — убираются). " +
                            "Папка появляется после первого запуска игры через FusionCore.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = { pickPlugins.launch(PluginsFolder.initialUri()) }) {
                            Text("Выбрать папку")
                        }
                        OutlinedButton(
                            enabled = pluginsLabel != null,
                            onClick = {
                                scope.launch {
                                    status = withContext(Dispatchers.IO) {
                                        plugins.syncAll(ModRepository(settings.modsDir).listMods())
                                    }
                                }
                            }
                        ) { Text("Синхронизировать") }
                    }
                    if (pluginsLabel != null) {
                        RepairBepInExButton(plugins) { status = it }
                        Text(
                            "Если игра не запускается или в логе «Unable to execute IL2CPP chainloader»: " +
                                "проверяет BepInEx, создаёт недостающие папки и пересобирает его файлы. Моды не трогаются.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Папка модов", style = MaterialTheme.typography.titleSmall)
                    OutlinedTextField(
                        value = modsDirText,
                        onValueChange = { modsDirText = it },
                        label = { Text("Путь") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedButton(onClick = {
                        val dir = File(modsDirText.trim())
                        dir.mkdirs()
                        settings.modsDir = dir
                        status = "Папка модов: ${dir.absolutePath}"
                    }) { Text("Применить путь") }
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Reference DLL (для компиляции)", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Найдено: ${refs.size}. Assembly-CSharp.dll, Il2Cppmscorlib.dll, UnityEngine*.dll " +
                            "и BepInEx 6 берутся из папки игры FusionCore (BepInEx/interop и core): " +
                            "их создаёт FusionCore при первом запуске игры.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (refs.isNotEmpty()) {
                        refs.take(8).forEach { r ->
                            Text("• ${r.name}", style = MaterialTheme.typography.bodySmall)
                        }
                        if (refs.size > 8) {
                            Text("… и ещё ${refs.size - 8}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            importApk.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*"))
                        }) { Text("Импорт APK/ZIP") }

                        OutlinedButton(onClick = { addDlls.launch(arrayOf("*/*")) }) {
                            Text("Добавить DLL")
                        }
                    }
                    OutlinedButton(onClick = {
                        scope.launch {
                            status = "Копирую сборки игры из FusionCore…"
                            status = withContext(Dispatchers.IO) {
                                if (plugins.hasBepInEx) plugins.importRefs(settings.refsDir)
                                else "Восстановлено DLL: ${settings.seedDefaultRefs(force = true)}"
                            }
                            refs = settings.referenceFiles()
                        }
                    }) { Text("Взять из FusionCore") }
                    OutlinedButton(onClick = {
                        settings.refsDir.listFiles()?.forEach { it.delete() }
                        refs = settings.referenceFiles()
                        status = "Reference DLL очищены"
                    }) { Text("Очистить") }
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    var texSource by remember { mutableStateOf(GameTextures.builtFrom(context)) }
                    Text("Каталог текстур игры", style = MaterialTheme.typography.titleSmall)
                    Text(
                        texSource?.let { "Собран: $it. После обновления игры приложение сбросит его само — " +
                            "при открытии текстур пака он соберётся заново." }
                            ?: "Ещё не собран: соберётся при открытии текстур пака.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    OutlinedButton(enabled = texSource != null, onClick = {
                        GameTextures.clear(context)
                        texSource = null
                        status = "Каталог текстур сброшен"
                    }) { Text("Сбросить каталог") }
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Отладка", style = MaterialTheme.typography.titleSmall)
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            "UI Inspector (debug)",
                            modifier = Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Switch(
                            checked = debugInspector,
                            onCheckedChange = { on ->
                                debugInspector = on
                                settings.debugInspector = on
                                scope.launch {
                                    val repo = ModRepository(settings.modsDir)
                                    status = withContext(Dispatchers.IO) {
                                        val msg = if (on) installBundledInspector(context, repo)
                                        else {
                                            repo.setEnabled("UiInspector", false)
                                            "UI Inspector выключен в списке модов"
                                        }
                                        if (plugins.isSet) msg + "\n" + plugins.syncAll(repo.listMods()) else msg
                                    }
                                    onModsChanged()
                                }
                            }
                        )
                    }
                    Text(
                        "Добавляет готовый мод UiInspector в папку модов. В игре нажмите кнопку «UI», " +
                            "затем тапните по любому элементу: покажутся его свойства, компоненты " +
                            "и поле в коде игры, которое на него ссылается.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Card {
                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("Игра", style = MaterialTheme.typography.titleSmall)
                    Text("Our Empire Remake — com.SKGames.OurEmpireRemake", style = MaterialTheme.typography.bodySmall)
                    Text(
                        "Движок: Unity 6000.3.23f1, IL2CPP (arm64), metadata v39. " +
                            "Мод собирается как плагин BepInEx 6 и должен лежать в BepInEx/plugins " +
                            "загрузчика (например, BepInEx Android Launcher).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            if (status.isNotEmpty()) {
                Text(
                    status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
    }
}

/**
 * Копирует встроенный UI Inspector из assets в папку модов.
 * Source.cs не перезаписывается, если уже правился; DLL обновляется.
 */
private fun installBundledInspector(context: Context, repo: ModRepository): String {
    return try {
        val source = context.assets.open("bundled/UiInspector/Source.cs")
            .bufferedReader().use { it.readText() }
        val dll = context.assets.open("bundled/UiInspector/UiInspector.dll")
            .use { it.readBytes() }
        repo.install(
            id = "UiInspector",
            name = "UI Inspector",
            version = "1.1.0",
            author = "redMOD",
            assemblyName = "UiInspector",
            source = source,
            dll = dll
        )
        "UI Inspector установлен: ${dll.size} байт. Экспортируйте DLL в BepInEx/plugins."
    } catch (e: Exception) {
        "Ошибка установки UI Inspector: ${e.message}"
    }
}

private fun importRefsFromApk(context: Context, uri: Uri, refsDir: File): String {
    return try {
        val tmp = File(context.cacheDir, "import.apk")
        context.contentResolver.openInputStream(uri)?.use { input ->
            tmp.outputStream().use { input.copyTo(it) }
        }

        ZipFile(tmp).use { zip ->
            val entries = zip.entries()
            val managed = mutableListOf<java.util.zip.ZipEntry>()
            val anyDll = mutableListOf<java.util.zip.ZipEntry>()
            var hasIl2Cpp = false

            while (entries.hasMoreElements()) {
                val entry = entries.nextElement()
                if (entry.isDirectory) continue
                val name = entry.name
                if (name.endsWith(".dll", true)) {
                    anyDll.add(entry)
                    if (name.startsWith("assets/bin/Data/Managed/")) managed.add(entry)
                }
                if (name.endsWith("libil2cpp.so", true)) {
                    hasIl2Cpp = true
                }
            }

            // APK с Mono: берём managed-сборки игры. ZIP с DLL (например, результат
            // Cpp2IL/Il2CppInterop) импортируем как есть, без путей внутри архива.
            val toImport = if (managed.isNotEmpty()) managed else anyDll

            refsDir.mkdirs()
            var count = 0
            for (entry in toImport) {
                val fileName = entry.name.substringAfterLast('/')
                if (fileName.isBlank()) continue
                zip.getInputStream(entry).use { input ->
                    File(refsDir, fileName).outputStream().use { output -> input.copyTo(output) }
                }
                count++
            }

            tmp.delete()

            when {
                count > 0 -> "Импортировано DLL: $count"
                hasIl2Cpp -> "В APK только IL2CPP (libil2cpp.so), managed DLL нет. " +
                    "Сборки игры берутся из FusionCore — нажмите «Взять из FusionCore»."
                else -> "В архиве не найдены .dll."
            }
        }
    } catch (e: Exception) {
        "Ошибка импорта: ${e.message}"
    }
}

private fun queryName(context: Context, uri: Uri): String? {
    var name: String? = null
    runCatching {
        context.contentResolver.query(
            uri,
            arrayOf(android.provider.OpenableColumns.DISPLAY_NAME),
            null,
            null,
            null
        )?.use { cursor ->
            if (cursor.moveToFirst() && !cursor.isNull(0)) {
                name = cursor.getString(0)
            }
        }
    }
    return name
}
