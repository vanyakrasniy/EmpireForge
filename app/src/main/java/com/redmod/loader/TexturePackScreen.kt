package com.redmod.loader

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Rect
import android.net.Uri
import android.util.LruCache
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Collections
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.redmod.loader.core.FitMode
import com.redmod.loader.core.GameTextures
import com.redmod.loader.core.ModInfo
import com.redmod.loader.core.PluginsFolder
import com.redmod.loader.core.TexEntry
import com.redmod.loader.core.TextureCatalog
import com.redmod.loader.core.TexturePack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class KindFilter(val label: String) { ALL("Все"), TEXTURES("Текстуры"), SPRITES("Спрайты атласов") }
private enum class SortMode(val label: String) { NAME("По имени"), SIZE("По размеру"), MAP("Карта сначала") }

/**
 * Окно текстур пака: все текстуры игры с превью, поиск, фильтры
 * и замена любой из них своей картинкой.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TexturePackScreen(
    mod: ModInfo,
    plugins: PluginsFolder,
    onBack: () -> Unit,
    onChanged: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = remember(mod.id) { TexturePack(mod) }

    var catalog by remember { mutableStateOf<List<TexEntry>?>(null) }
    var replaced by remember(mod.id) { mutableStateOf(pack.replacedIds()) }
    var version by remember { mutableStateOf(0) }          // сбрасывает кэш превью замен
    var gameStatus by remember { mutableStateOf<Pair<String, Map<String, String>>?>(null) }

    var query by remember { mutableStateOf("") }
    var category by remember { mutableStateOf<String?>(null) }
    var kind by remember { mutableStateOf(KindFilter.ALL) }
    var onlyReplaced by remember { mutableStateOf(false) }
    var sort by remember { mutableStateOf(SortMode.NAME) }

    var selected by remember { mutableStateOf<TexEntry?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }

    // каталог текстур собирается на телефоне из файлов игры (в APK их нет)
    var needBuild by remember { mutableStateOf(false) }
    var buildText by remember { mutableStateOf<String?>(null) }
    var buildProgress by remember { mutableStateOf(-1f) }

    suspend fun loadCatalog() {
        if (!withContext(Dispatchers.IO) { GameTextures.isReady(context) }) {
            needBuild = true
            return
        }
        catalog = withContext(Dispatchers.IO) { runCatching { TextureCatalog.load(context) }.getOrNull() }
        needBuild = catalog == null
    }

    fun buildCatalog(apk: android.net.Uri?) {
        scope.launch {
            buildProgress = 0f
            val result = withContext(Dispatchers.IO) {
                GameTextures.build(context, apk) { text, f ->
                    buildText = text
                    buildProgress = f
                }
            }
            buildProgress = -1f
            buildText = result
            loadCatalog()
        }
    }

    val pickGameApk = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) buildCatalog(uri)
    }

    LaunchedEffect(Unit) {
        loadCatalog()
        gameStatus = withContext(Dispatchers.IO) { plugins.readTextureStatus() }
    }

    fun reloadReplaced() {
        replaced = pack.replacedIds()
        version++
        onChanged()
    }

    val bulkImport = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenMultipleDocuments()
    ) { uris ->
        val all = catalog ?: return@rememberLauncherForActivityResult
        if (uris.isEmpty()) return@rememberLauncherForActivityResult
        scope.launch {
            busy = true
            message = withContext(Dispatchers.IO) { importByNames(context, pack, all, uris) }
            reloadReplaced()
            busy = false
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text(mod.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            "Текстур пак · заменено ${replaced.size}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.Default.ArrowBack, contentDescription = "Назад") }
                },
                actions = {
                    IconButton(onClick = { bulkImport.launch(arrayOf("image/*")) }, enabled = !busy) {
                        Icon(Icons.Default.Collections, contentDescription = "Импорт картинок по именам")
                    }
                    IconButton(
                        enabled = !busy,
                        onClick = {
                            scope.launch {
                                busy = true
                                message = withContext(Dispatchers.IO) { installPack(context, plugins, pack, mod) }
                                gameStatus = withContext(Dispatchers.IO) { plugins.readTextureStatus() }
                                busy = false
                            }
                        }
                    ) {
                        if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                        else Icon(Icons.Default.Upload, contentDescription = "Установить в игру")
                    }
                }
            )
        }
    ) { padding ->
        val all = catalog
        if (all == null) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                if (needBuild) {
                    BuildCatalogCard(
                        text = buildText,
                        progress = buildProgress,
                        gameVersion = remember { GameTextures.installedGameVersion(context) },
                        onBuild = { buildCatalog(null) },
                        onPickApk = {
                            pickGameApk.launch(arrayOf("application/vnd.android.package-archive", "application/zip", "application/octet-stream", "*/*"))
                        }
                    )
                } else {
                    CircularProgressIndicator()
                }
            }
            return@Scaffold
        }

        val q = query.trim().lowercase()
        val filtered = remember(all, q, category, kind, onlyReplaced, sort, replaced) {
            all.asSequence()
                .filter { category == null || it.category == category }
                .filter {
                    when (kind) {
                        KindFilter.ALL -> true
                        KindFilter.TEXTURES -> !it.isSprite
                        KindFilter.SPRITES -> it.isSprite
                    }
                }
                .filter { !onlyReplaced || it.id in replaced }
                .filter { q.isEmpty() || it.searchKey.contains(q) }
                .let { s ->
                    when (sort) {
                        SortMode.NAME -> s.sortedBy { it.name.lowercase() }
                        SortMode.SIZE -> s.sortedByDescending { it.w * it.h }
                        SortMode.MAP -> s.sortedByDescending { it.mapUse }
                    }
                }
                .toList()
        }
        val counts = remember(all) { all.groupingBy { it.category }.eachCount() }

        Column(Modifier.fillMaxSize().padding(padding)) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                singleLine = true,
                placeholder = { Text("Поиск по имени: flag, UI_Icon, tank…") },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null) },
                trailingIcon = {
                    if (query.isNotEmpty()) IconButton(onClick = { query = "" }) {
                        Icon(Icons.Default.Clear, contentDescription = "Очистить")
                    }
                }
            )

            ChipRow {
                FilterChip(
                    selected = category == null,
                    onClick = { category = null },
                    label = { Text("Все ${all.size}") }
                )
                TextureCatalog.CATEGORIES.forEach { (key, label) ->
                    val n = counts[key] ?: 0
                    if (n > 0) FilterChip(
                        selected = category == key,
                        onClick = { category = if (category == key) null else key },
                        label = { Text("$label $n") }
                    )
                }
            }
            ChipRow {
                KindFilter.values().forEach { k ->
                    FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(k.label) })
                }
                FilterChip(
                    selected = onlyReplaced,
                    onClick = { onlyReplaced = !onlyReplaced },
                    label = { Text("Заменённые ${replaced.size}") }
                )
                SortMode.values().forEach { s ->
                    FilterChip(selected = sort == s, onClick = { sort = s }, label = { Text(s.label) })
                }
            }

            message?.let {
                Text(
                    it,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.fillMaxWidth().clickable { message = null }.padding(horizontal = 12.dp, vertical = 4.dp)
                )
            }

            gameStatus?.let { SpriteCheckBanner(TexturePack.parseHeader(it.first)) }

            Text(
                "Найдено: ${filtered.size}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 12.dp)
            )

            LazyVerticalGrid(
                columns = GridCells.Adaptive(104.dp),
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(8.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                items(filtered, key = { it.id }) { e ->
                    TextureCell(
                        entry = e,
                        replacement = if (e.id in replaced) pack.replacementFile(e.id) else null,
                        version = version,
                        status = statusFor(e, gameStatus?.second),
                        onClick = { selected = e }
                    )
                }
            }
        }
    }

    selected?.let { e ->
        TextureDetailDialog(
            entry = e,
            pack = pack,
            isReplaced = e.id in replaced,
            version = version,
            status = statusFor(e, gameStatus?.second),
            hasGameStatus = gameStatus != null,
            mapBroken = gameStatus?.let { spriteCheckFailed(it.first) } == true,
            onChanged = { reloadReplaced() },
            onDismiss = { selected = null }
        )
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) { content() }
}

@Composable
private fun TextureCell(
    entry: TexEntry,
    replacement: File?,
    version: Int,
    status: String?,
    onClick: () -> Unit
) {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        border = if (replacement != null) androidx.compose.foundation.BorderStroke(2.dp, MaterialTheme.colorScheme.primary) else null
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f).checkerboard()) {
            val key = replacement?.let { "r:${it.path}:$version:192" } ?: "a:${entry.previewAsset}:192"
            TexImage(
                key = key,
                pixelated = maxOf(entry.w, entry.h) <= 64,
                modifier = Modifier.fillMaxSize().padding(6.dp)
            ) {
                if (replacement != null) decodeFile(replacement, 192) else decodeAsset(context, entry.previewAsset, 192)
            }
            if (status != null) {
                Box(
                    Modifier.align(Alignment.TopEnd).padding(4.dp).size(10.dp)
                        .clip(CircleShape).background(statusColor(status))
                )
            }
            if (replacement != null) {
                Text(
                    "заменено",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onPrimary,
                    modifier = Modifier.align(Alignment.BottomStart)
                        .background(MaterialTheme.colorScheme.primary, RoundedCornerShape(topEnd = 6.dp))
                        .padding(horizontal = 4.dp)
                )
            }
        }
        Column(Modifier.padding(horizontal = 6.dp, vertical = 4.dp)) {
            Text(
                entry.name,
                style = MaterialTheme.typography.labelSmall,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Text(
                "${entry.w}×${entry.h}" + if (entry.isSprite) " · спрайт" else if (entry.isAtlas) " · атлас" else "",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun TextureDetailDialog(
    entry: TexEntry,
    pack: TexturePack,
    isReplaced: Boolean,
    version: Int,
    status: String?,
    hasGameStatus: Boolean,
    mapBroken: Boolean,
    onChanged: () -> Unit,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var fit by remember { mutableStateOf(FitMode.STRETCH) }
    var note by remember { mutableStateOf<String?>(null) }

    val pickImage = rememberLauncherForActivityResult(ActivityResultContracts.GetContent()) { uri ->
        if (uri != null) scope.launch {
            note = withContext(Dispatchers.IO) {
                runCatching { pack.setReplacement(context, entry, uri, fit) }
                    .fold({ "Заменено, картинка подогнана под ${entry.w}×${entry.h}" }, { "Ошибка: ${it.message}" })
            }
            onChanged()
        }
    }
    val exportOriginal = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("image/png")) { uri ->
        if (uri != null) scope.launch {
            note = withContext(Dispatchers.IO) {
                runCatching {
                    val bmp = originalBitmap(context, entry) ?: error("нет данных")
                    context.contentResolver.openOutputStream(uri)!!.use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
                    "Оригинал сохранён (${bmp.width}×${bmp.height})" +
                        if (bmp.width < entry.w) " — уменьшенное превью, в APK полного нет" else ""
                }.getOrElse { "Ошибка: ${it.message}" }
            }
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(entry.name, maxLines = 2, overflow = TextOverflow.Ellipsis) },
        text = {
            Column(
                Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PreviewBox("Оригинал", Modifier.weight(1f)) {
                        TexImage(
                            key = "a:${entry.previewAsset}:512",
                            pixelated = maxOf(entry.w, entry.h) <= 128,
                            modifier = Modifier.fillMaxSize()
                        ) { decodeAsset(context, entry.previewAsset, 512) }
                    }
                    PreviewBox("Замена", Modifier.weight(1f)) {
                        if (isReplaced) {
                            val f = pack.replacementFile(entry.id)
                            TexImage(
                                key = "r:${f.path}:$version:512",
                                pixelated = maxOf(entry.w, entry.h) <= 128,
                                modifier = Modifier.fillMaxSize()
                            ) { decodeFile(f, 512) }
                        } else {
                            Text(
                                "нет",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.align(Alignment.Center)
                            )
                        }
                    }
                }

                Info("Размер", "${entry.w}×${entry.h} px")
                Info("Раздел", TextureCatalog.CATEGORIES[entry.category] ?: entry.category)
                if (entry.isSprite) Info("Атлас", "${entry.atlasName} (x ${entry.x}, y ${entry.y})")
                if (entry.isAtlas) Info("Атлас", "${entry.sprites} спрайтов внутри")
                if (entry.mapUse > 0) Info("На карте", "${entry.mapUse} объектов")
                Text(
                    gameStatusText(status, isReplaced, hasGameStatus, mapBroken),
                    style = MaterialTheme.typography.bodySmall,
                    color = status?.let { statusColor(it) } ?: MaterialTheme.colorScheme.onSurfaceVariant
                )
                if (entry.isSprite) Hint("Спрайт будет вклеен в атлас «${entry.atlasName}» при установке пака.")
                if (entry.mapUse > 0 && !entry.readable && mapBroken) Hint(
                    "На карте (${entry.mapUse} объектов) эта текстура не заменится: в этой версии игры " +
                        "не сошлась подмена спрайтов (см. сообщение над списком). Замена будет видна в интерфейсе."
                )

                Text("Как вписать картинку", style = MaterialTheme.typography.labelLarge)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    FitMode.values().forEach { m ->
                        FilterChip(selected = fit == m, onClick = { fit = m }, label = { Text(m.label) })
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(onClick = { pickImage.launch("image/*") }) {
                        Text(if (isReplaced) "Другая картинка" else "Выбрать картинку")
                    }
                    if (isReplaced) OutlinedButton(onClick = {
                        pack.clear(entry.id)
                        note = "Замена убрана"
                        onChanged()
                    }) { Text("Сбросить") }
                }
                OutlinedButton(onClick = { exportOriginal.launch("${safeFileName(entry.name)}.png") }) {
                    Text("Сохранить оригинал")
                }
                note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary) }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Готово") } }
    )
}

@Composable
private fun PreviewBox(label: String, modifier: Modifier, content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(label, style = MaterialTheme.typography.labelMedium)
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                .checkerboard()
                .padding(4.dp),
            content = content
        )
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row {
        Text("$label: ", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(value, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

// ---------- статус из игры ----------

/** Результат из status.txt плагина. Для спрайта — статус его атласа. */
private fun statusFor(e: TexEntry, status: Map<String, String>?): String? {
    if (status == null) return null
    return status[if (e.isSprite) e.atlasName else e.name]
}

private fun statusColor(s: String): Color = when {
    s.startsWith("inplace") || s.startsWith("swap+map") -> Color(0xFF4CAF50)
    s.startsWith("swap") -> Color(0xFFFFB300)
    s.startsWith("fail") -> Color(0xFFFF5252)
    else -> Color(0xFF9E9E9E)
}

private fun gameStatusText(s: String?, replaced: Boolean, hasStatus: Boolean, mapBroken: Boolean): String = when {
    s == null && replaced && hasStatus -> "В игре: не установлена — нажмите «Установить» и перезапустите игру."
    s == null && replaced -> "В игре: ещё не проверено — установите пак и запустите игру."
    s == null -> "В игре: оригинал."
    s.startsWith("inplace") -> "В игре: заменена везде ✓"
    s.startsWith("swap+map") -> "В игре: заменена везде ✓ (на карте — через спрайты)"
    s.startsWith("swap") && mapBroken ->
        "В игре: заменена только в интерфейсе. На карте — старая: подмена спрайтов не сошлась с этой версией игры."
    s.startsWith("swap") -> "В игре: заменена в интерфейсе; на карте замена пока не подтверждена." +
        (if ('\t' in s) " (" + s.substringAfter('\t') + ")" else "")
    s.startsWith("fail") -> "В игре: ошибка — " + s.substringAfter('\t', s)
    else -> "В игре: текстура ещё не загрузилась — откройте экран, где она видна."
}

private fun spriteCheckFailed(header: String): Boolean =
    TexturePack.parseHeader(header)["spriteCheck"]?.startsWith("fail") == true

/**
 * Итог проверки спрайтов при последнем запуске игры. Подмена текстур на карте
 * пишет ID текстуры прямо в память Unity и после обновления игры может
 * перестать сходиться — тогда это видно здесь, а не только по старой карте.
 */
@Composable
private fun SpriteCheckBanner(h: Map<String, String>) {
    val check = h["spriteCheck"] ?: return          // плагин старше 1.0.7
    val info = h["spriteCheckInfo"]
    val (title, body) = when {
        check.startsWith("fail") -> {
            val updated = info?.contains("игра обновилась") == true
            "Текстуры карты не заменяются в этой версии игры" to buildString {
                append(
                    if (updated) "Игра обновилась, и способ подмены спрайтов на карте больше не сходится с её версией Unity. "
                    else "Плагин не смог подменить текстуру в спрайтах Unity — раскладка памяти не совпала. "
                )
                append("Замены в интерфейсе работают, на карте останутся старые картинки. ")
                append("Нужна новая версия EmpireForge — сообщите разработчику текст ниже.")
            }
        }
        h["imagePatch"] == "no" ->
            "Патч интерфейса не встал" to "Замены, которые не записались в саму текстуру, в интерфейсе не видны. Подробности — в логе BepInEx."
        else -> return                                // ok или pending — молчим
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Column(Modifier.padding(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onErrorContainer)
            Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onErrorContainer)
            val details = listOfNotNull(
                h["time"]?.takeIf { it.isNotEmpty() }?.let { "Запуск: $it" },
                h["plugin"]?.let { "RedModTextures $it" },
                info
            )
            if (details.isNotEmpty()) Text(
                details.joinToString("\n"),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.8f),
                modifier = Modifier.padding(top = 6.dp)
            )
        }
    }
}

// ---------- действия ----------

private fun installPack(context: Context, plugins: PluginsFolder, pack: TexturePack, mod: ModInfo): String {
    if (!plugins.isSet) {
        val r = pack.build(context)
        return "Собрано: ${r.textures} текстур. Папка плагинов не выбрана (Настройки) — в игру не скопировано."
    }
    if (!mod.enabled) return "Пак выключен в списке модов — включите его, чтобы поставить в игру."
    return plugins.installPack(mod) + "\nПерезапустите игру через Launcher."
}

private fun importByNames(context: Context, pack: TexturePack, all: List<TexEntry>, uris: List<Uri>): String {
    val byName = all.groupBy { it.name.lowercase() }
    var ok = 0
    val missing = mutableListOf<String>()
    for (u in uris) {
        val file = queryDisplayName(context, u) ?: continue
        val base = file.substringBeforeLast('.').lowercase()
        val targets = byName[base]
        if (targets == null) {
            missing += file
            continue
        }
        for (t in targets) {
            if (runCatching { pack.setReplacement(context, t, u, FitMode.STRETCH) }.isSuccess) ok++
        }
    }
    return buildString {
        append("Импорт: заменено $ok")
        if (missing.isNotEmpty()) {
            append(". Не найдены по имени: ")
            append(missing.take(6).joinToString())
            if (missing.size > 6) append(" и ещё ${missing.size - 6}")
        }
    }
}

private fun queryDisplayName(context: Context, uri: Uri): String? = runCatching {
    context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
        ?.use { c -> if (c.moveToFirst()) c.getString(0) else null }
}.getOrNull()

private fun safeFileName(name: String) = name.replace(Regex("[\\\\/:*?\"<>|]"), "_")

/** Оригинал в лучшем доступном качестве: атлас — полный, спрайт — вырезка из атласа. */
private fun originalBitmap(context: Context, e: TexEntry): Bitmap? {
    if (e.isSprite) {
        val atlasPath = "textures/atlas/${e.atlasId}.png"
        val atlas = GameTextures.open(context, atlasPath).use { BitmapFactory.decodeStream(it) } ?: return null
        val top = atlas.height - e.y - e.h
        val r = Rect(e.x, top, e.x + e.w, top + e.h)
        return Bitmap.createBitmap(atlas, r.left, r.top, r.width(), r.height())
    }
    val path = e.atlasAsset ?: e.previewAsset
    return GameTextures.open(context, path).use { BitmapFactory.decodeStream(it) }
}

@Composable
private fun BuildCatalogCard(
    text: String?,
    progress: Float,
    gameVersion: String?,
    onBuild: () -> Unit,
    onPickApk: () -> Unit
) {
    val running = progress >= 0f
    Card(Modifier.padding(16.dp).fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Каталог текстур игры", style = MaterialTheme.typography.titleMedium)
            Text(
                "Картинки игры не входят в EmpireForge — приложение один раз соберёт их " +
                    "из установленной Our Empire Remake. Это займёт около минуты.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                if (gameVersion != null) "Игра установлена: версия $gameVersion" else "Игра не найдена на телефоне",
                style = MaterialTheme.typography.bodySmall,
                color = if (gameVersion != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error
            )
            if (running) {
                LinearProgressIndicator(progress = { progress }, modifier = Modifier.fillMaxWidth())
            }
            text?.let { Text(it, style = MaterialTheme.typography.bodySmall) }
            Button(onClick = onBuild, enabled = !running && gameVersion != null, modifier = Modifier.fillMaxWidth()) {
                Text("Собрать из игры")
            }
            OutlinedButton(onClick = onPickApk, enabled = !running, modifier = Modifier.fillMaxWidth()) {
                Text("Выбрать APK игры")
            }
        }
    }
}

// ---------- превью ----------

private val thumbs = object : LruCache<String, ImageBitmap>(64 * 1024 * 1024) {
    override fun sizeOf(key: String, value: ImageBitmap) = value.width * value.height * 4
}

@Composable
private fun TexImage(
    key: String,
    pixelated: Boolean,
    modifier: Modifier,
    load: () -> Bitmap?
) {
    val img by produceState(thumbs.get(key), key) {
        if (value == null) {
            value = withContext(Dispatchers.IO) {
                runCatching { load()?.asImageBitmap() }.getOrNull()?.also { thumbs.put(key, it) }
            }
        }
    }
    img?.let {
        Image(
            bitmap = it,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            filterQuality = if (pixelated) FilterQuality.None else FilterQuality.Low,
            modifier = modifier
        )
    }
}

private fun sampleFor(w: Int, h: Int, max: Int): Int {
    var s = 1
    while (maxOf(w, h) / (s * 2) >= max) s *= 2
    return s
}

private fun decodeAsset(context: Context, path: String, max: Int): Bitmap? {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    GameTextures.open(context, path).use { BitmapFactory.decodeStream(it, null, b) }
    val o = BitmapFactory.Options().apply { inSampleSize = sampleFor(b.outWidth, b.outHeight, max) }
    return GameTextures.open(context, path).use { BitmapFactory.decodeStream(it, null, o) }
}

private fun decodeFile(f: File, max: Int): Bitmap? {
    val b = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(f.absolutePath, b)
    val o = BitmapFactory.Options().apply { inSampleSize = sampleFor(b.outWidth, b.outHeight, max) }
    return BitmapFactory.decodeFile(f.absolutePath, o)
}

/** Шахматка под прозрачными пикселями. */
private fun Modifier.checkerboard(cell: Float = 24f): Modifier = drawBehind {
    val a = Color(0xFF2E2E36)
    val b = Color(0xFF3A3A44)
    drawRect(a)
    var y = 0f
    var row = 0
    while (y < size.height) {
        var x = if (row % 2 == 0) 0f else cell
        while (x < size.width) {
            drawRect(b, Offset(x, y), Size(cell, cell))
            x += cell * 2
        }
        y += cell
        row++
    }
}
