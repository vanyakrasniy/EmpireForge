package com.redmod.loader.core

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile

/**
 * Папка BepInEx игры в FusionCore (или сразу BepInEx/plugins), выбранная
 * через системный диалог (SAF). На Android 11+ без SAF писать в чужую папку
 * нельзя, а с ним доступ к выбранному дереву сохраняется между запусками.
 *
 * Включённый и собранный мод копируется туда как <Asm>.dll, выключенный — удаляется.
 */
class PluginsFolder(private val context: Context, private val settings: Settings) {

    private val treeUri: Uri?
        get() = settings.pluginsTreeUri?.let(Uri::parse)

    private fun root(): DocumentFile? =
        treeUri?.let { DocumentFile.fromTreeUri(context, it) }?.takeIf { it.canWrite() }

    /**
     * Папка BepInEx, если выбрана она (а не сама plugins). Из неё берутся
     * сборки игры для компиляции: interop/ и core/ создаёт FusionCore.
     */
    private fun bepInEx(): DocumentFile? = root()?.takeIf { it.name.equals("BepInEx", ignoreCase = true) }

    /** Папка plugins: выбранная напрямую или BepInEx/plugins. */
    private fun dir(): DocumentFile? {
        val r = root() ?: return null
        if (!r.name.equals("BepInEx", ignoreCase = true)) return r
        return r.findFile("plugins")?.takeIf { it.isDirectory } ?: r.createDirectory("plugins")
    }

    val hasBepInEx: Boolean get() = bepInEx() != null

    /** Когда BepInEx последний раз пересобрал interop (0 — неизвестно). */
    fun interopModified(): Long =
        runCatching { bepInEx()?.findFile("interop")?.findFile("Assembly-CSharp.dll")?.lastModified() }
            .getOrNull() ?: 0L

    /**
     * Копирует сборки игры (Assembly-CSharp, Il2Cpp*, UnityEngine*, BepInEx, Harmony)
     * из BepInEx/interop и BepInEx/core в [refsDir]. Возвращает текст для лога.
     */
    fun importRefs(refsDir: java.io.File): String {
        val b = bepInEx() ?: return "Выберите в настройках папку BepInEx игры (FusionCore), а не plugins"
        val interop = b.findFile("interop")
        if (interop == null || interop.listFiles().none { it.name?.endsWith(".dll", true) == true }) {
            return "В BepInEx/interop пусто: запустите игру через FusionCore и дождитесь главного меню"
        }
        refsDir.mkdirs()
        var copied = 0
        val missing = mutableListOf<String>()
        val sources = listOfNotNull(interop, b.findFile("core"))
        for (name in REF_NAMES) {
            val f = sources.firstNotNullOfOrNull { it.findFile("$name.dll") }
            if (f == null) { missing += name; continue }
            runCatching {
                context.contentResolver.openInputStream(f.uri)!!.use { input ->
                    java.io.File(refsDir, "$name.dll").outputStream().use { input.copyTo(it) }
                }
                copied++
            }.onFailure { missing += name }
        }
        return if (missing.isEmpty()) "Сборки игры взяты из FusionCore: $copied DLL"
        else "Сборки игры: $copied DLL, не найдено ${missing.size}: ${missing.take(5).joinToString()}"
    }

    val isSet: Boolean get() = treeUri != null

    /**
     * Человекочитаемый путь, например primary:FusionCore/.../BepInEx. Сохранённый URI
     * может указывать на папку внутри выданного дерева — тогда берём её id.
     */
    val label: String?
        get() = treeUri?.let { u ->
            runCatching {
                if (DocumentsContract.isDocumentUri(context, u)) DocumentsContract.getDocumentId(u)
                else DocumentsContract.getTreeDocumentId(u)
            }.getOrNull()
        }

    /** Выбрана plugins (или другая папка внутри BepInEx), а не сама BepInEx. */
    val isInsideBepInEx: Boolean
        get() = label?.let { id -> bepInExIndex(id).let { it >= 0 && it < segments(id).lastIndex } } == true

    /** Итог выбора папки. */
    sealed interface SelectResult {
        /** Сохранено. [note] — что исправлено автоматически. */
        data class Ok(val note: String?) : SelectResult
        /**
         * Выбрана папка внутри BepInEx (обычно plugins): к родителю доступа нет,
         * нужно выбрать ещё раз — диалог открыть на [initial].
         */
        data class NeedBepInEx(val initial: Uri, val message: String) : SelectResult
    }

    private val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    /**
     * Запоминает папку из OpenDocumentTree и берёт постоянное разрешение.
     * Исправляет частую ошибку выбора:
     *  - выбрана папка выше BepInEx (FusionCore, папка игры, вся память) —
     *    сразу переходим вниз на BepInEx, доступ к ней уже есть;
     *  - выбрана папка внутри BepInEx (plugins, config…) — если доступ к BepInEx
     *    выдан раньше, берём его, иначе просим выбрать ещё раз, открыв диалог на BepInEx.
     */
    fun select(uri: Uri): SelectResult {
        context.contentResolver.takePersistableUriPermission(uri, flags)
        val treeId = DocumentsContract.getTreeDocumentId(uri)
        val authority = uri.authority ?: "com.android.externalstorage.documents"
        val idx = bepInExIndex(treeId)
        val segs = segments(treeId)

        // уже BepInEx
        if (idx >= 0 && idx == segs.lastIndex) return store(uri, null)

        // внутри BepInEx: поднимаемся, если есть доступ к ней или выше
        if (idx >= 0) {
            val target = volume(treeId) + ":" + segs.take(idx + 1).joinToString("/")
            val granted = context.contentResolver.persistedUriPermissions
                .filter { it.isWritePermission }
                .map { it.uri }
                .firstOrNull { p ->
                    val pid = runCatching { DocumentsContract.getTreeDocumentId(p) }.getOrNull() ?: return@firstOrNull false
                    target == pid || target.startsWith(if (pid.endsWith(":")) pid else "$pid/")
                }
            if (granted != null) {
                val doc = DocumentsContract.buildDocumentUriUsingTree(granted, target)
                if (DocumentFile.fromTreeUri(context, doc)?.isDirectory == true) {
                    runCatching { context.contentResolver.releasePersistableUriPermission(uri, flags) }
                    return store(doc, "Выбрана ${segs.last()} — переключено на BepInEx")
                }
            }
            // пока сохраняем выбранную: моды в plugins ставить можно
            store(uri, null)
            return SelectResult.NeedBepInEx(
                DocumentsContract.buildDocumentUri(authority, target),
                "Вы выбрали папку ${segs.last()}, а нужна BepInEx (на уровень выше). " +
                    "Сейчас откроется выбор сразу на ней — нажмите «Использовать эту папку»"
            )
        }

        // выше BepInEx: ищем FusionCore/.../BepInEx внутри выбранного
        val wanted = volume(treeId) + ":" + FUSION_BEPINEX
        val prefix = if (treeId.endsWith(":")) treeId else "$treeId/"
        if (wanted.startsWith(prefix)) {
            val doc = DocumentsContract.buildDocumentUriUsingTree(uri, wanted)
            if (runCatching { DocumentFile.fromTreeUri(context, doc)?.isDirectory }.getOrNull() == true) {
                return store(doc, "Найдена папка BepInEx внутри выбранной — используется она")
            }
        }
        // другая раскладка (свой лаунчер, сразу plugins где-то ещё) — как выбрал пользователь
        return store(uri, null)
    }

    /** Сохраняет выбор и отпускает разрешения на старые папки, которые больше не нужны. */
    private fun store(uri: Uri, note: String?): SelectResult {
        val keep = DocumentsContract.buildTreeDocumentUri(uri.authority, DocumentsContract.getTreeDocumentId(uri))
        context.contentResolver.persistedUriPermissions
            .map { it.uri }
            .filter { it != keep }
            .forEach { runCatching { context.contentResolver.releasePersistableUriPermission(it, flags) } }
        settings.pluginsTreeUri = uri.toString()
        return SelectResult.Ok(note)
    }

    private fun volume(docId: String) = docId.substringBefore(':')
    private fun segments(docId: String) = docId.substringAfter(':').split('/').filter { it.isNotEmpty() }
    private fun bepInExIndex(docId: String) = segments(docId).indexOfLast { it.equals("BepInEx", ignoreCase = true) }

    /** Все моды из папки модов — для проверки зависимостей и порядка паков. */
    private fun allMods(): List<ModInfo> = runCatching { ModRepository(settings.modsDir).listMods() }.getOrElse { emptyList() }

    val gameVersion: String? get() = GameTextures.installedGameVersion(context)

    /** Копирует DLL мода в plugins. Возвращает текст для лога. */
    fun install(mod: ModInfo): String {
        if (mod.isTexturePack) return installPack(mod)
        val d = dir() ?: return "Папка плагинов не выбрана или недоступна (Настройки)"
        val errors = ModDeps.blocking(mod, allMods(), gameVersion)
        if (errors.isNotEmpty()) {
            remove(mod)
            return "${mod.name}: не поставлен в игру — ${errors.joinToString("; ")}"
        }
        if (mod.isFolderPlugin) return installFolder(d, mod)
        if (!mod.dllFile.exists()) return "${mod.name}: DLL ещё не собран"
        val name = mod.dllFile.name
        return try {
            val target = d.findFile(name)
                ?: d.createFile("application/octet-stream", name)
                ?: return "Не удалось создать $name в папке плагинов"
            context.contentResolver.openOutputStream(target.uri, "wt")!!.use { out ->
                mod.dllFile.inputStream().use { it.copyTo(out) }
            }
            "Скопировано в plugins: $name"
        } catch (e: Exception) {
            "Ошибка копирования $name в plugins: ${e.message}"
        }
    }

    /**
     * DLL, положенные в plugins вручную (не из приложения), добавляются в список
     * модов как импортированные и включённые. После этого ими можно управлять:
     * выключение убирает DLL из plugins (копия остаётся в приложении), удаление — стирает.
     */
    fun adoptForeign(repo: ModRepository): List<String> {
        val d = dir() ?: return emptyList()
        val mods = repo.listMods()
        val knownDlls = mods.filterNot { it.isFolderPlugin }.map { it.dllFile.name.lowercase() }.toSet()
        val knownFolders = mods.filter { it.isFolderPlugin }.map { it.pluginFolder.lowercase() }.toSet() +
            TEXTURES_DIR.lowercase()
        val messages = mutableListOf<String>()
        for (f in d.listFiles()) {
            val name = f.name ?: continue
            if (f.isDirectory) {
                // plugins/<Мод>/... — целая папка становится одним модом.
                if (name.lowercase() in knownFolders || !containsDll(f)) continue
                runCatching {
                    repo.importFolderPlugin(name) { target -> copyTreeFrom(f, target) }
                    messages += "Найдена папка в plugins: $name/"
                }.onFailure { messages += "Не удалось прочитать папку $name: ${it.message}" }
                continue
            }
            if (!name.endsWith(".dll", true) || name.lowercase() in knownDlls) continue
            runCatching {
                val bytes = context.contentResolver.openInputStream(f.uri)!!.use { it.readBytes() }
                repo.importDll(name.substringBeforeLast('.'), bytes, enabled = true)
                messages += "Найден в plugins: $name"
            }.onFailure { messages += "Не удалось прочитать $name: ${it.message}" }
        }
        return messages
    }

    private fun containsDll(dir: DocumentFile): Boolean =
        dir.listFiles().any { f ->
            if (f.isDirectory) containsDll(f) else f.name?.endsWith(".dll", true) == true
        }

    /** plugins/<папка> (SAF) → локальная папка. */
    private fun copyTreeFrom(src: DocumentFile, target: java.io.File) {
        target.mkdirs()
        for (f in src.listFiles()) {
            val name = f.name ?: continue
            val out = java.io.File(target, name)
            if (f.isDirectory) copyTreeFrom(f, out)
            else context.contentResolver.openInputStream(f.uri)!!.use { input ->
                out.outputStream().use { input.copyTo(it) }
            }
        }
    }

    /** Локальная папка → plugins/<папка> (SAF). */
    private fun copyTreeTo(src: java.io.File, target: DocumentFile) {
        for (f in src.listFiles() ?: emptyArray()) {
            if (f.isDirectory) {
                val sub = child(target, f.name) ?: throw IllegalStateException("не удалось создать ${f.name}")
                copyTreeTo(f, sub)
            } else {
                writeFile(target, f.name) { out -> f.inputStream().use { it.copyTo(out) } }
            }
        }
    }

    /** Ставит мод-папку целиком: plugins/<pluginFolder>/... */
    private fun installFolder(d: DocumentFile, mod: ModInfo): String {
        if (!mod.pluginFilesDir.exists()) return "${mod.name}: нет файлов плагина"
        return try {
            d.findFile(mod.pluginFolder)?.delete()
            val target = d.createDirectory(mod.pluginFolder)
                ?: return "Не удалось создать папку ${mod.pluginFolder} в plugins"
            copyTreeTo(mod.pluginFilesDir, target)
            "Скопировано в plugins: ${mod.pluginFolder}/"
        } catch (e: Exception) {
            "Ошибка копирования ${mod.pluginFolder}/ в plugins: ${e.message}"
        }
    }

    /** Убирает DLL мода из plugins (мод выключен или удалён). */
    fun remove(mod: ModInfo): String {
        if (mod.isTexturePack) return removePack(mod)
        val d = dir() ?: return ""
        if (mod.isFolderPlugin) {
            val folder = d.findFile(mod.pluginFolder)?.takeIf { it.isDirectory } ?: return ""
            return if (folder.delete()) "Убрано из plugins: ${mod.pluginFolder}/"
            else "Не удалось удалить ${mod.pluginFolder}/"
        }
        val f = d.findFile(mod.dllFile.name) ?: return ""
        return if (f.delete()) "Убрано из plugins: ${f.name}" else "Не удалось удалить ${f.name}"
    }

    // ----- текстур паки -----
    //
    //   plugins/RedModTextures/RedModTextures.dll   общий загрузчик (из assets)
    //   plugins/RedModTextures/packs/<modId>/...    сборка пака (manifest.tsv + *.rgba.gz)
    //   plugins/RedModTextures/status.txt           отчёт плагина о последнем запуске

    private fun child(parent: DocumentFile, name: String): DocumentFile? =
        parent.findFile(name)?.takeIf { it.isDirectory } ?: parent.createDirectory(name)

    private fun writeFile(parent: DocumentFile, name: String, write: (java.io.OutputStream) -> Unit) {
        val f = parent.findFile(name)
            ?: parent.createFile("application/octet-stream", name)
            ?: throw IllegalStateException("не удалось создать $name")
        context.contentResolver.openOutputStream(f.uri, "wt")!!.use(write)
    }

    /** Кладёт/обновляет RedModTextures.dll. */
    private fun ensureTextureRuntime(root: DocumentFile): DocumentFile {
        val rt = child(root, TEXTURES_DIR) ?: throw IllegalStateException("не удалось создать $TEXTURES_DIR")
        val dll = context.assets.open("bundled/TexturePacks/$TEXTURES_DLL").use { it.readBytes() }
        val existing = rt.findFile(TEXTURES_DLL)
        if (existing == null || existing.length() != dll.size.toLong()) {
            writeFile(rt, TEXTURES_DLL) { it.write(dll) }
        }
        // старые копии плагина («RedModTextures - COMP.dll» и т.п.) BepInEx тоже грузит
        rt.listFiles().filter {
            val n = it.name ?: ""
            n != TEXTURES_DLL && n.startsWith("RedModTextures") && n.endsWith(".dll", ignoreCase = true)
        }.forEach { it.delete() }
        return rt
    }

    /** После обновления APK кладёт свежий RedModTextures.dll, если паки уже стоят. */
    fun updateTextureRuntime() {
        val d = dir() ?: return
        if (d.findFile(TEXTURES_DIR)?.isDirectory != true) return
        runCatching { ensureTextureRuntime(d) }
    }

    /**
     * Ставит пак [mod]. Порядок паков влияет на всех, поэтому переставляются
     * все включённые паки: см. [syncPacks].
     */
    fun installPack(mod: ModInfo): String {
        val mods = allMods().map { if (it.id == mod.id) mod else it }
        return syncPacks(mods).firstOrNull { it.contains("«${mod.name}»") }
            ?: "${mod.name}: текстур пак не поставлен"
    }

    fun removePack(mod: ModInfo): String {
        if (dir() == null) return ""
        syncPacks(allMods().filter { it.id != mod.id })
        return "Убрано из plugins: текстур пак ${mod.name}"
    }

    /**
     * Приводит plugins/RedModTextures/packs к включённым пакам.
     *
     * Плагин читает паки по алфавиту, и поздний перекрывает ранний, поэтому
     * папки называются <номер>_<id> в порядке [ModDeps.loadOrder] (приоритет,
     * зависимости). Атласы каждого пака собираются поверх паков ниже — замены
     * разных спрайтов одного атласа не теряются.
     */
    fun syncPacks(mods: List<ModInfo>): List<String> {
        val d = dir() ?: return listOf("Папка плагинов не выбрана или недоступна (Настройки)")
        val messages = mutableListOf<String>()
        val game = gameVersion
        val issues = ModDeps.check(mods, game)
        val wanted = ModDeps.loadOrder(mods.filter { it.enabled && it.isTexturePack }).filter { m ->
            val errors = issues[m.id].orEmpty().filter { it.level == ModDeps.Level.ERROR }
            if (errors.isNotEmpty()) messages += "Текстур пак «${m.name}» не поставлен: ${errors.joinToString("; ") { it.text }}"
            errors.isEmpty() && m.isCompiled
        }
        val existing = d.findFile(TEXTURES_DIR)?.findFile("packs")
        if (wanted.isEmpty()) {
            existing?.listFiles()?.forEach { it.delete() }
            return messages
        }
        return try {
            val rt = ensureTextureRuntime(d)
            val packs = child(rt, "packs") ?: return messages + "Не удалось создать папку packs"
            val names = wanted.withIndex().associate { (i, m) -> m.id to "%03d_%s".format(i + 1, m.id) }
            // старые папки (в т.ч. без номера от прежних версий) убираем
            packs.listFiles().filter { it.name !in names.values }.forEach { it.delete() }
            val built = mutableListOf<TexturePack>()
            for (m in wanted) {
                val pack = TexturePack(m)
                val result = pack.build(context, below = built.toList())
                built += pack
                val name = names.getValue(m.id)
                packs.findFile(name)?.delete()
                if (result.textures == 0) {
                    messages += "«${m.name}»: замен нет — в игру нечего ставить"
                    continue
                }
                val target = packs.createDirectory(name) ?: throw IllegalStateException("не удалось создать $name")
                pack.buildDir.listFiles()?.forEach { f ->
                    writeFile(target, f.name) { out -> f.inputStream().use { it.copyTo(out) } }
                }
                messages += "Текстур пак «${m.name}»: ${result.replacements} замен → ${result.textures} текстур " +
                    "в plugins/$TEXTURES_DIR (порядок ${names.getValue(m.id).substringBefore('_')})"
            }
            messages
        } catch (e: Exception) {
            messages + "Ошибка установки текстур паков: ${e.message}"
        }
    }

    /** Отчёт плагина: какие текстуры применились в игре и как. null — игра ещё не запускалась. */
    fun readTextureStatus(): Pair<String, Map<String, String>>? {
        val d = dir() ?: return null
        val f = d.findFile(TEXTURES_DIR)?.findFile("status.txt") ?: return null
        return runCatching {
            val text = context.contentResolver.openInputStream(f.uri)!!.use { it.bufferedReader().readText() }
            val header = text.lineSequence().firstOrNull { it.startsWith("#") }?.removePrefix("#")?.trim() ?: ""
            header to TexturePack.parseStatus(text)
        }.getOrNull()
    }

    /** Лог последнего запуска игры. */
    sealed interface LogResult {
        data class Ok(val text: String, val modified: Long, val truncated: Boolean) : LogResult
        data class Missing(val reason: String) : LogResult
    }

    /** Читает BepInEx/LogOutput.log (последние [maxBytes], если файл огромный). */
    fun readGameLog(maxBytes: Int = 4 shl 20): LogResult {
        if (root() == null) return LogResult.Missing("Папка BepInEx не выбрана или недоступна (Настройки)")
        val b = bepInEx() ?: return LogResult.Missing(
            "Выбрана папка plugins, а лог лежит уровнем выше. Выберите в настройках саму папку BepInEx"
        )
        val f = b.findFile("LogOutput.log") ?: return LogResult.Missing(
            "LogOutput.log ещё нет: запустите игру через FusionCore"
        )
        return runCatching {
            val bytes = context.contentResolver.openInputStream(f.uri)!!.use { input ->
                val len = f.length()
                var skip = len - maxBytes
                while (skip > 0) { val s = input.skip(skip); if (s <= 0) break; skip -= s }
                input.readBytes()
            }
            val truncated = f.length() > maxBytes
            var text = String(bytes, Charsets.UTF_8)
            if (truncated) text = text.substringAfter('\n')   // обрезанная первая строка
            LogResult.Ok(text, f.lastModified(), truncated)
        }.getOrElse { LogResult.Missing("Не удалось прочитать LogOutput.log: ${it.message}") }
    }

    /**
     * Проверка и починка BepInEx. Частая поломка — испорченные сгенерированные
     * сборки (interop, dummy, unity-libs, cache): в логе «Sequence contains more
     * than one element» от Il2CppInterop и «Unable to execute IL2CPP chainloader».
     * Их удаляем — BepInEx создаст заново при следующем запуске (нужен интернет).
     * Ядро (core) приложение восстановить не может: только сообщает, чего нет.
     * Моды в plugins и настройки не трогаются.
     */
    fun repairBepInEx(): List<String> {
        val r = root() ?: return listOf("Папка BepInEx не выбрана или недоступна (Настройки)")
        val b = bepInEx() ?: return listOf(
            "Выбрана папка ${r.name}, а нужна сама папка BepInEx ($FUSION_BEPINEX). Выберите её в настройках"
        )
        val out = mutableListOf<String>()

        // 1. Ядро
        val core = b.findFile("core")?.takeIf { it.isDirectory }
        if (core == null) {
            out += "✗ Нет папки core — BepInEx не установлен. Переустановите игру в FusionCore"
        } else {
            val files = core.listFiles()
            val names = files.mapNotNull { it.name?.lowercase() }.toSet()
            val missing = CORE_FILES.filter { "${it.lowercase()}.dll" !in names }
            // Копии вроде «0Harmony (1).dll» или «X - Copy.dll» грузятся вместе с оригиналом.
            val copies = files.filter { f -> f.name?.let { COPY_NAME.matches(it) } == true }
            copies.forEach { f -> if (f.delete()) out += "Удалена копия в core: ${f.name}" }
            val empty = files.filter { it.isFile && it.name?.endsWith(".dll", true) == true && it.length() == 0L }
            if (missing.isEmpty() && empty.isEmpty()) out += "✓ Ядро BepInEx на месте (${files.count { it.name?.endsWith(".dll", true) == true }} DLL)"
            else out += "✗ Ядро BepInEx повреждено" +
                (if (missing.isNotEmpty()) ", нет: ${missing.joinToString()}" else "") +
                (if (empty.isNotEmpty()) ", пустые: ${empty.joinToString { it.name ?: "" }}" else "") +
                ". Переустановите игру в FusionCore — приложение само это не починит"
        }

        // 2. Сгенерированные сборки — удаляем, BepInEx соберёт заново
        for (name in GENERATED_DIRS) {
            val d = b.findFile(name) ?: continue
            out += if (d.delete()) "Очищено $name/ — BepInEx создаст заново" else "Не удалось удалить $name/"
        }

        // 3. Недостающие папки
        for (name in REQUIRED_DIRS) {
            val d = b.findFile(name)
            if (d != null && !d.isDirectory) d.delete()
            if (d == null || !d.isDirectory) {
                out += if (b.createDirectory(name) != null) "Создана папка $name/" else "Не удалось создать $name/"
            }
        }

        // 4. Конфиг: без UnityLogListening = false загрузчик в этой игре падает
        out += fixConfig(b) ?: "✓ config/BepInEx.cfg в порядке"

        out += "Готово. Закройте игру полностью и запустите через FusionCore с интернетом: " +
            "первый запуск займёт несколько минут, пока BepInEx пересобирает сборки"
        return out
    }

    /**
     * В этой игре (Unity 6000.3, IL2CPP) движок не регистрирует icall
     * Application::SetLogCallbackDefined. BepInExFusion при [Logging] UnityLogListening = true
     * (значение по умолчанию) вызывает его до загрузки плагинов, и весь chainloader
     * падает с «Unable to execute IL2CPP chainloader». Выключаем эту настройку.
     * Если конфига ещё нет — создаём с одной этой строкой, остальное BepInEx допишет сам.
     * Возвращает текст для лога или null, если менять было нечего.
     */
    fun fixConfig(): String? = bepInEx()?.let { runCatching { fixConfig(it) }.getOrElse { e -> "Не удалось поправить BepInEx.cfg: ${e.message}" } }

    private fun fixConfig(b: DocumentFile): String? {
        val dir = child(b, "config") ?: return "Не удалось создать папку config"
        val f = dir.findFile("BepInEx.cfg")
        val text = f?.let { context.contentResolver.openInputStream(it.uri)!!.use { s -> s.bufferedReader().readText() } } ?: ""
        val fixed = fixBepInExConfig(text)
        if (fixed == text) return null
        writeFile(dir, "BepInEx.cfg") { it.write(fixed.toByteArray()) }
        return "config/BepInEx.cfg исправлен (путь к global-metadata и UnityLogListening) — без этого BepInEx не запускал моды"
    }

    /**
     * C#-моды: включённые и без ошибок зависимостей — в plugins, остальные — оттуда.
     * Вызывается после любого переключения: включение зависимости разблокирует
     * зависящие моды, а включение конфликтующего — убирает их обоих.
     */
    fun syncCode(mods: List<ModInfo>): List<String> {
        if (dir() == null) return emptyList()
        return mods.filterNot { it.isTexturePack }.mapNotNull { mod ->
            when {
                mod.enabled && mod.isCompiled -> install(mod)
                !mod.enabled -> remove(mod).ifEmpty { null }
                else -> null
            }
        }
    }

    /** Приводит plugins в соответствие со списком модов. */
    fun syncAll(mods: List<ModInfo>): String {
        if (dir() == null) return "Папка плагинов не выбрана или недоступна"
        var copied = 0
        var removed = 0
        val errors = mutableListOf<String>()
        fixConfig()?.let { errors += it }
        val code = syncCode(mods)
        copied += code.count { it.startsWith("Скопировано") }
        removed += code.count { it.startsWith("Убрано") }
        errors += code.filterNot { it.startsWith("Скопировано") || it.startsWith("Убрано") || it.isEmpty() }
        // паки — одним проходом, в порядке загрузки
        for (r in syncPacks(mods)) if (r.startsWith("Текстур пак «") && "не поставлен" !in r) copied++ else errors += r
        return buildString {
            append("Синхронизация: скопировано $copied, убрано $removed")
            errors.forEach { append("\n").append(it) }
        }
    }

    companion object {
        const val TEXTURES_DIR = "RedModTextures"
        const val TEXTURES_DLL = "RedModTextures.dll"

        const val FUSION_BEPINEX = "FusionCore/com.SKGames.OurEmpireRemake/BepInEx"

        /**
         * Метаданные IL2CPP в Android-сборке Unity лежат в Data/Managed/Metadata, а FusionCore
         * по умолчанию ищет Data/il2cpp/Metadata — Cpp2IL падает, interop не собирается,
         * и процесс умирает на «Could not load UnityEngine.CoreModule».
         */
        const val METADATA_PATH = "{GameDataPath}/Managed/Metadata/global-metadata.dat"

        /** Все правки конфига FusionCore, без которых моды в этой игре не грузятся. */
        fun fixBepInExConfig(cfg: String): String {
            var out = setCfgValue(cfg, "IL2CPP", "GlobalMetadataPath", METADATA_PATH) { cur ->
                // свой путь игрока не трогаем, меняем только стандартные неверные
                cur.isEmpty() || cur.contains("/il2cpp/Metadata/") || cur.contains("/il2cpp_data/Metadata/")
            }
            out = disableUnityLogListening(out)
            return out
        }

        /** Ставит `UnityLogListening = false` в секции [Logging], добавляя её при необходимости. */
        fun disableUnityLogListening(cfg: String): String =
            setCfgValue(cfg, "Logging", "UnityLogListening", "false") { !it.equals("false", true) }

        /**
         * Записывает `key = value` в секцию [section]. Существующее значение меняется,
         * только если [replace] вернул true. Нет ключа — добавляется, нет секции — тоже.
         */
        fun setCfgValue(cfg: String, section: String, key: String, value: String, replace: (String) -> Boolean): String {
            val nl = if ("\r\n" in cfg) "\r\n" else "\n"
            val lines = cfg.split(Regex("\r?\n")).toMutableList()
            var current = ""
            var sectionAt = -1
            for (i in lines.indices) {
                val t = lines[i].trim()
                if (t.startsWith("[") && t.endsWith("]")) {
                    current = t.substring(1, t.length - 1).trim()
                    if (current.equals(section, true)) sectionAt = i
                    continue
                }
                if (current.equals(section, true) && '=' in t && !t.startsWith("#") &&
                    t.substringBefore('=').trim().equals(key, true)
                ) {
                    if (!replace(t.substringAfter('=').trim())) return cfg
                    lines[i] = "$key = $value"
                    return lines.joinToString(nl)
                }
            }
            if (sectionAt >= 0) {
                lines.add(sectionAt + 1, "$key = $value")
                return lines.joinToString(nl)
            }
            val head = cfg.trimEnd()
            return (if (head.isEmpty()) "" else head + nl + nl) + "[$section]" + nl + nl + "$key = $value" + nl
        }

        /** Что BepInEx генерирует сам при запуске. */
        private val GENERATED_DIRS = listOf("interop", "dummy", "unity-libs", "cache")
        private val REQUIRED_DIRS = listOf("config", "plugins", "patchers")
        private val COPY_NAME = Regex("""(?i).+?(\s*\(\d+\)|\s*-\s*(Copy|Копия)(\s*\(\d+\))?)\.dll""")

        /** Без этих DLL в core BepInEx IL2CPP не стартует. */
        private val CORE_FILES = listOf(
            "0Harmony", "BepInEx.Core", "BepInEx.Preloader.Core", "BepInEx.Unity.Common",
            "BepInEx.Unity.IL2CPP", "Il2CppInterop.Common", "Il2CppInterop.Generator",
            "Il2CppInterop.HarmonySupport", "Il2CppInterop.Runtime", "Cpp2IL.Core", "LibCpp2IL",
            "AsmResolver", "AsmResolver.DotNet", "AsmResolver.PE", "AsmResolver.PE.File",
            "Mono.Cecil", "MonoMod.Core", "MonoMod.RuntimeDetour", "MonoMod.Utils",
            "SemanticVersioning"
        )

        /** Сборки, против которых компилируются моды (как раньше были в assets/refs). */
        val REF_NAMES = listOf(
            "0Harmony",
            "Assembly-CSharp",
            "BepInEx.Core",
            "BepInEx.Unity.Common",
            "BepInEx.Unity.IL2CPP",
            "Il2CppInterop.Runtime",
            "Il2CppMono.Security",
            "Il2CppSystem.Configuration",
            "Il2CppSystem.Core",
            "Il2CppSystem.Xml",
            "Il2CppSystem",
            "Il2Cppmscorlib",
            "NativeFilePicker.Runtime",
            "NativeShare.Runtime",
            "Unity.2D.Animation.Runtime",
            "Unity.2D.Common.Runtime",
            "Unity.Burst.Unsafe",
            "Unity.Burst",
            "Unity.Collections.LowLevel.ILSupport",
            "Unity.Collections",
            "Unity.InternalAPIEngineBridge.001",
            "Unity.Mathematics",
            "UnityEngine.AIModule",
            "UnityEngine.AdaptivePerformanceModule",
            "UnityEngine.AndroidJNIModule",
            "UnityEngine.AnimationModule",
            "UnityEngine.AudioModule",
            "UnityEngine.CoreModule",
            "UnityEngine.GridModule",
            "UnityEngine.HierarchyCoreModule",
            "UnityEngine.IMGUIModule",
            "UnityEngine.ImageConversionModule",
            "UnityEngine.InputForUIModule",
            "UnityEngine.InputLegacyModule",
            "UnityEngine.JSONSerializeModule",
            "UnityEngine.MultiplayerModule",
            "UnityEngine.Physics2DModule",
            "UnityEngine.PhysicsModule",
            "UnityEngine.PropertiesModule",
            "UnityEngine.SharedInternalsModule",
            "UnityEngine.SpriteShapeModule",
            "UnityEngine.SubsystemsModule",
            "UnityEngine.TextCoreFontEngineModule",
            "UnityEngine.TextCoreTextEngineModule",
            "UnityEngine.TextRenderingModule",
            "UnityEngine.TilemapModule",
            "UnityEngine.UI",
            "UnityEngine.UIElementsModule",
            "UnityEngine.UIModule",
            "UnityEngine.UnityWebRequestModule",
            "UnityEngine",
            "__Generated"
        )

        /** Стартовая папка для диалога выбора: BepInEx в FusionCore (Android 8+). */
        fun initialUri(): Uri? =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                DocumentsContract.buildDocumentUri(
                    "com.android.externalstorage.documents",
                    "primary:$FUSION_BEPINEX"
                )
            } else null
    }
}
