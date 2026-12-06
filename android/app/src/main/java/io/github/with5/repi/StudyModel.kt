package io.github.with5.repi

import android.app.Application
import android.media.MediaPlayer
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.UUID

data class DictUi(val ready: Boolean = false, val count: Int = 0, val status: String = "", val error: String = "")

data class ReviewUi(
    val queue: List<String> = emptyList(),
    val total: Int = 0,
    val done: Int = 0,
    val revealed: Boolean = false,
)

/** The dictionary, the word book, listening stats and the library's pins and tags. */
class StudyModel(app: Application) : AndroidViewModel(app) {
    private val dir = File(app.filesDir, "study").also { it.mkdirs() }
    private val book = WordBook(File(dir, "words.json"))
    private val meta = LibraryMeta(File(dir, "meta.json"))
    val stats: ListenStats = ListenStats.get(app)
    private val dictFile = File(dir, "ecdict.bin")
    private var dict: Dict? = null
    private var download: Job? = null
    private var clip: MediaPlayer? = null

    private val _dictUi = MutableStateFlow(DictUi())
    val dictUi: StateFlow<DictUi> = _dictUi.asStateFlow()

    private val _words = MutableStateFlow(WordFile())
    val words: StateFlow<WordFile> = _words.asStateFlow()

    private val _review = MutableStateFlow<ReviewUi?>(null)
    val review: StateFlow<ReviewUi?> = _review.asStateFlow()

    private val _metaTick = MutableStateFlow(0)
    val metaTick: StateFlow<Int> = _metaTick.asStateFlow()

    private val _query = MutableStateFlow("")
    val query: StateFlow<String> = _query.asStateFlow()
    private val _tag = MutableStateFlow("")
    val tag: StateFlow<String> = _tag.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _syncing = MutableStateFlow(false)
    val syncing: StateFlow<Boolean> = _syncing.asStateFlow()

    init {
        openDict()
        _words.value = book.load()
    }

    private fun openDict() {
        dict = if (dictFile.exists()) runCatching { Dict.open(dictFile) }.getOrElse {
            _dictUi.value = DictUi(error = it.message ?: "词典打不开")
            null
        } else null
        if (dict != null) _dictUi.value = DictUi(ready = true, count = dict!!.len())
    }

    fun lookup(written: String): LookResult? = dict?.lookup(written)

    fun hasWord(word: String) = _words.value.words.any { wordKey(it.word) == wordKey(word) }

    fun dueCount(now: ZonedDateTime = ZonedDateTime.now()) = _words.value.words.count { isDue(it, now) }

    fun addWord(w: SavedWord) {
        _words.value = book.add(w)
    }

    fun removeWord(word: String) {
        _words.value = book.remove(word, ZonedDateTime.now())
        _review.update { it?.copy(queue = it.queue.filterNot { q -> wordKey(q) == wordKey(word) }) }
    }

    fun downloadFromComputer() {
        val settings = RemoteSettings(getApplication())
        if (settings.url.isBlank() || settings.token.isBlank()) {
            _dictUi.update { it.copy(error = "先在「连接电脑」里填上地址和令牌") }
            return
        }
        startDownload { report ->
            report("正在从电脑下载词典…")
            val tmp = File(dictFile.path + ".part")
            RemoteClient(settings.url, settings.token).downloadDict(tmp)
            finishDict(tmp)
            "词典已从电脑下载"
        }
    }

    fun downloadFromWeb() {
        startDownload { report ->
            val csv = File(dir, "ecdict.csv")
            downloadCsv(Dict.CSV_URL, csv, report)
            report("正在建立索引…")
            withContext(Dispatchers.IO) { Dict.build(csv.reader(), dictFile) }
            csv.delete()
            openDict()
            "词典已就绪，${dict?.len() ?: 0} 个词"
        }
    }

    fun cancelDownload() {
        download?.cancel()
        download = null
        _dictUi.update { it.copy(status = "") }
    }

    private fun startDownload(block: suspend (report: (String) -> Unit) -> String) {
        if (download?.isActive == true) return
        download = viewModelScope.launch {
            _dictUi.update { it.copy(status = "正在连接…", error = "") }
            try {
                val msg = block { status -> _dictUi.update { it.copy(status = status) } }
                openDict()
                _message.value = msg
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _dictUi.update { it.copy(error = e.message ?: "下载失败") }
            } finally {
                _dictUi.update { it.copy(status = "") }
                download = null
            }
        }
    }

    private fun finishDict(tmp: File) {
        if (!tmp.exists() || tmp.length() < 12) throw DictException("电脑上的词典是空的")
        val magic = tmp.inputStream().use { it.readNBytes(8).toString(Charsets.UTF_8) }
        if (magic != "RPDICT1\n") throw DictException("电脑上的词典格式不对")
        if (!tmp.renameTo(dictFile)) {
            tmp.copyTo(dictFile, overwrite = true)
            tmp.delete()
        }
    }

    fun startReview(now: ZonedDateTime = ZonedDateTime.now()) {
        val queue = _words.value.words.filter { isDue(it, now) }
            .sortedBy { parseTime(it.due)?.toInstant() ?: Instant.EPOCH }
            .map { it.word }
        if (queue.isEmpty()) return
        _review.value = ReviewUi(queue, queue.size, 0, false)
    }

    fun reveal() { _review.update { it?.copy(revealed = true) } }

    fun grade(g: Grade) {
        val rev = _review.value ?: return
        val word = rev.queue.firstOrNull() ?: return
        book.grade(word, g, ZonedDateTime.now())
        _words.value = book.load()
        val rest = rev.queue.drop(1).let { if (g == Grade.Again) it + word else it }
        _review.value = rev.copy(queue = rest, done = rev.done + if (g == Grade.Again) 0 else 1, revealed = false)
        stopClip()
    }

    fun endReview() {
        _review.value = null
        stopClip()
    }

    fun currentWord(): SavedWord? {
        val key = _review.value?.queue?.firstOrNull() ?: return null
        return _words.value.words.find { wordKey(it.word) == wordKey(key) }
    }

    /** Plays the sentence the word was met in, when that pack is on the phone. */
    fun playSentence(materials: List<Material>, sentence: String) {
        val file = sentenceAudio(materials, sentence) ?: return
        stopClip()
        clip = MediaPlayer().apply {
            setDataSource(file.absolutePath)
            setOnCompletionListener { stopClip() }
            prepare()
            start()
        }
    }

    private fun stopClip() {
        clip?.runCatching { stop(); release() }
        clip = null
    }

    fun setQuery(q: String) { _query.value = q }
    fun toggleTag(name: String) { _tag.value = if (_tag.value.equals(name, true)) "" else name }

    fun isPinned(id: String) = meta.pinned(id)
    fun tagsOf(id: String) = meta.tags(id)
    fun togglePin(id: String) {
        meta.setPinned(id, !meta.pinned(id))
        _metaTick.update { it + 1 }
    }

    fun tagCounts(materials: List<Material>): List<Pair<String, Int>> {
        val counts = linkedMapOf<String, Int>()
        for (m in materials) for (t in meta.tags(m.id)) counts[t] = (counts[t] ?: 0) + 1
        return counts.entries.sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
            .map { it.key to it.value }
    }

    fun forget(id: String) {
        meta.forget(id)
        _metaTick.update { it + 1 }
    }

    fun messageShown() { _message.value = null }

    /**
     * Pushes this phone's positions, words and listening, then keeps whatever
     * the computer merged. The material currently playing is left where it is.
     */
    fun sync(library: Library, playingId: String?) {
        if (_syncing.value) return
        val settings = RemoteSettings(getApplication())
        if (settings.url.isBlank() || settings.token.isBlank()) {
            _message.value = "先在「连接电脑」里填上地址和令牌"
            return
        }
        viewModelScope.launch {
            _syncing.value = true
            try {
                stats.flush()
                val msg = withContext(Dispatchers.IO) {
                    push(RemoteClient(settings.url, settings.token), library, playingId)
                }
                _words.value = book.load()
                _metaTick.update { it + 1 }
                _message.value = msg
            } catch (e: Exception) {
                _message.value = e.message ?: "同步失败"
            } finally {
                _syncing.value = false
            }
        }
    }

    private suspend fun push(client: RemoteClient, library: Library, playingId: String?): String {
        val snap = stats.snapshot()
        val file = book.load()
        val packs = library.materials.value
        val progress = packs.mapNotNull { m ->
            val src = m.manifest.source ?: return@mapNotNull null
            val opened = library.openedAt(m.id)
            if (opened <= 0L) return@mapNotNull null
            StudyProgressDto(
                src.id,
                library.progress(m.id).index,
                ZonedDateTime.ofInstant(Instant.ofEpochMilli(opened), ZoneId.systemDefault()).iso(),
            )
        }
        val view = client.pushStudy(StudyPushDto(
            device = deviceId(),
            progress = progress,
            words = file.words,
            removed = file.removed,
            listened = snap.days,
            perMaterial = snap.desktop,
        ))
        book.replace(view.words, view.removed)
        var moved = 0
        for (m in packs) {
            val src = m.manifest.source ?: continue
            val remote = view.materials.find { it.id == src.id } ?: continue
            meta.setTags(m.id, remote.tags)
            if (m.id == playingId) continue
            val remoteOpened = parseTime(remote.opened)?.toInstant()?.toEpochMilli() ?: 0L
            val (index, opened) = laterIndex(library.progress(m.id).index, library.openedAt(m.id), remote.index, remoteOpened)
            if (opened != library.openedAt(m.id) || index != library.progress(m.id).index) {
                library.adoptProgress(m.id, index, opened)
                moved++
            }
        }
        return "已同步 ${view.words.size} 个生词" + if (moved > 0) "，$moved 篇进度已更新" else ""
    }

    private fun deviceId(): String {
        val f = File(dir, "device")
        f.takeIf { it.exists() }?.readText()?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val id = UUID.randomUUID().toString()
        f.writeText(id)
        return id
    }

    override fun onCleared() {
        stopClip()
        stats.flush()
    }
}

@Serializable
data class StudyMaterialDto(
    val id: Int,
    val index: Int = 0,
    val opened: String = "",
    val tags: List<String> = emptyList(),
)

@Serializable
data class StudyViewDto(
    val materials: List<StudyMaterialDto> = emptyList(),
    val words: List<SavedWord> = emptyList(),
    val removed: Map<String, String> = emptyMap(),
)

@Serializable
data class StudyProgressDto(val id: Int, val index: Int, val opened: String)

@Serializable
data class StudyPushDto(
    val device: String,
    val progress: List<StudyProgressDto> = emptyList(),
    val words: List<SavedWord> = emptyList(),
    val removed: Map<String, String> = emptyMap(),
    val listened: Map<String, Long> = emptyMap(),
    val perMaterial: Map<String, Long> = emptyMap(),
)

private suspend fun downloadCsv(url: String, out: File, report: (String) -> Unit) = withContext(Dispatchers.IO) {
    val c = (URL(url).openConnection() as HttpURLConnection).apply {
        connectTimeout = 15_000
        readTimeout = 600_000
        instanceFollowRedirects = true
        setRequestProperty("User-Agent", "Mozilla/5.0 (compatible; Repi)")
    }
    try {
        if (c.responseCode !in 200..299) throw DictException("下载词典失败：HTTP ${c.responseCode}")
        val total = c.contentLengthLong
        out.outputStream().use { dst ->
            c.inputStream.use { src ->
                val buf = ByteArray(256 * 1024)
                var done = 0L
                var last = 0L
                while (true) {
                    val n = src.read(buf)
                    if (n < 0) break
                    dst.write(buf, 0, n)
                    done += n
                    val now = System.currentTimeMillis()
                    if (now - last > 200) {
                        last = now
                        val msg = if (total > 0) "正在下载词典 ${done shr 20}/${total shr 20} MB" else "正在下载词典 ${done shr 20} MB"
                        withContext(Dispatchers.Main) { report(msg) }
                    }
                }
            }
        }
    } finally {
        c.disconnect()
    }
}
