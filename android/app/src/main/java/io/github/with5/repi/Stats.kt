package io.github.with5.repi

import android.content.Context
import kotlinx.serialization.Serializable
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/**
 * How much of a sentence was actually heard between two samples. A seek, a
 * pause, or a jump to another sentence adds nothing: only a short forward
 * move inside the same sentence counts, which is what the desktop counts.
 */
fun heardDelta(prevIndex: Int, prevPos: Long, index: Int, pos: Long): Long {
    if (prevIndex < 0 || index != prevIndex) return 0
    val d = pos - prevPos
    if (d <= 0 || d > 2_000) return 0
    return d
}

@Serializable
data class StatsFile(
    val days: Map<String, Long> = emptyMap(),
    val materials: Map<String, Long> = emptyMap(),
    /** Absolute ms per desktop material id, which is what a sync reports. */
    val desktop: Map<String, Long> = emptyMap(),
    val goal: Int = 0,
)

data class DayStat(val day: LocalDate, val listenedMs: Long)

data class MaterialStat(val id: String, val title: String, val listenedMs: Long)

/** Listening time, in a JSON file. Writes are batched by the caller. */
class ListenStats(private val file: File) {
    companion object {
        @Volatile private var instance: ListenStats? = null

        /** The one counter the player service and the screens share. */
        fun get(context: Context): ListenStats {
            val app = context.applicationContext
            return instance ?: synchronized(this) {
                instance ?: ListenStats(File(app.filesDir, "study/stats.json")).also { instance = it }
            }
        }
    }
    private val lock = Any()
    private var mem = read()
    private var dirty = false

    private fun read(): StatsFile =
        if (!file.exists()) StatsFile()
        else runCatching { studyJson.decodeFromString(StatsFile.serializer(), file.readText()) }.getOrDefault(StatsFile())

    fun snapshot(): StatsFile = synchronized(lock) { mem }

    fun add(day: LocalDate, packId: String, desktopId: Int, ms: Long) {
        if (ms <= 0) return
        synchronized(lock) {
            val key = day.format(DateTimeFormatter.ISO_LOCAL_DATE)
            val days = mem.days.toMutableMap()
            days[key] = (days[key] ?: 0) + ms
            val mats = mem.materials.toMutableMap()
            if (packId.isNotEmpty()) mats[packId] = (mats[packId] ?: 0) + ms
            val desk = mem.desktop.toMutableMap()
            if (desktopId != 0) desk[desktopId.toString()] = (desk[desktopId.toString()] ?: 0) + ms
            mem = mem.copy(days = days, materials = mats, desktop = desk)
            dirty = true
        }
    }

    fun setGoal(minutes: Int) {
        synchronized(lock) {
            mem = mem.copy(goal = minutes.coerceIn(0, 240))
            dirty = true
            flush()
        }
    }

    fun flush() {
        synchronized(lock) {
            if (!dirty) return
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(studyJson.encodeToString(StatsFile.serializer(), mem))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
            dirty = false
        }
    }

    fun daily(today: LocalDate, n: Int): List<DayStat> {
        val snap = snapshot()
        return (0 until n).map { i ->
            val day = today.minusDays((n - 1 - i).toLong())
            DayStat(day, snap.days[day.format(DateTimeFormatter.ISO_LOCAL_DATE)] ?: 0)
        }
    }

    fun byMaterial(title: (String) -> String): List<MaterialStat> {
        val snap = snapshot()
        return snap.materials.filter { it.value > 0 }
            .map { MaterialStat(it.key, title(it.key), it.value) }
            .sortedByDescending { it.listenedMs }
    }
}

/** Library search, pin and tag, independent of Android preferences. */
@Serializable
data class MetaFile(
    val pinned: List<String> = emptyList(),
    val tags: Map<String, List<String>> = emptyMap(),
)

class LibraryMeta(private val file: File) {
    private val lock = Any()
    private var mem = load()

    private fun load(): MetaFile =
        if (!file.exists()) MetaFile()
        else runCatching { studyJson.decodeFromString(MetaFile.serializer(), file.readText()) }.getOrDefault(MetaFile())

    private fun save() {
        file.parentFile?.mkdirs()
        val tmp = File(file.path + ".tmp")
        tmp.writeText(studyJson.encodeToString(MetaFile.serializer(), mem))
        if (!tmp.renameTo(file)) {
            tmp.copyTo(file, overwrite = true)
            tmp.delete()
        }
    }

    fun pinned(id: String) = synchronized(lock) { id in mem.pinned }
    fun tags(id: String) = synchronized(lock) { mem.tags[id].orEmpty() }

    fun setPinned(id: String, on: Boolean) = synchronized(lock) {
        mem = mem.copy(pinned = if (on) (mem.pinned + id).distinct() else mem.pinned - id)
        save()
    }

    fun setTags(id: String, tags: List<String>) = synchronized(lock) {
        mem = mem.copy(tags = if (tags.isEmpty()) mem.tags - id else mem.tags + (id to tags))
        save()
    }

    fun forget(id: String) = synchronized(lock) {
        mem = mem.copy(pinned = mem.pinned - id, tags = mem.tags - id)
        save()
    }
}

/**
 * Title search, then the selected tag. Pinned materials stay in front and
 * the rest keep their order.
 */
fun filterMaterials(
    items: List<Material>,
    query: String,
    tag: String,
    pinned: (String) -> Boolean,
    tags: (String) -> List<String>,
): List<Material> {
    val words = query.trim().lowercase().split(Regex("\\s+")).filter { it.isNotEmpty() }
    return items.filter { m ->
        (tag.isEmpty() || tags(m.id).any { it.equals(tag, ignoreCase = true) }) &&
            words.all { m.manifest.title.lowercase().contains(it) }
    }.sortedWith(compareByDescending { pinned(it.id) })
}

/** The index to keep: whichever side opened the material later. */
fun laterIndex(localIndex: Int, localOpened: Long, remoteIndex: Int, remoteOpened: Long): Pair<Int, Long> =
    if (remoteOpened > localOpened) remoteIndex to remoteOpened else localIndex to localOpened
