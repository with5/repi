package io.github.with5.repi

import kotlinx.serialization.Serializable
import java.io.File
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** How well a word was remembered. The ordinals match the desktop's store.Grade. */
enum class Grade { Again, Hard, Good, Easy }

/**
 * A saved word, in the same shape the desktop stores, so a sync can merge
 * the two lists by headword.
 */
@Serializable
data class SavedWord(
    val word: String,
    val form: String = "",
    val phonetic: String = "",
    val meanings: List<String> = emptyList(),
    val sentence: String = "",
    val material: Int = 0,
    val added: String = "",
    val due: String = "",
    val interval: Int = 0,
    val ease: Double = 0.0,
    val reps: Int = 0,
    val lapses: Int = 0,
    val reviewed: String = "",
)

@Serializable
data class WordFile(
    val words: List<SavedWord> = emptyList(),
    val removed: Map<String, String> = emptyMap(),
)

private const val START_EASE = 2.5

fun wordKey(w: String) = w.trim().lowercase()

fun ZonedDateTime.iso(): String = DateTimeFormatter.ISO_OFFSET_DATE_TIME.format(this)

fun parseTime(s: String): ZonedDateTime? {
    if (s.isBlank()) return null
    return runCatching { OffsetDateTime.parse(s).atZoneSameInstant(ZoneId.systemDefault()) }.getOrNull()
        ?: runCatching { ZonedDateTime.parse(s) }.getOrNull()
}

/**
 * SM-2 with four grades, counted in whole days, matching the desktop: a word
 * is due at the start of its day, so a morning review is not put off by hours.
 */
fun SavedWord.next(grade: Grade, now: ZonedDateTime): SavedWord {
    val ease0 = if (ease == 0.0) START_EASE else ease
    if (grade == Grade.Again) {
        return copy(
            lapses = lapses + 1, reps = 0, interval = 0,
            ease = maxOf(1.3, ease0 - 0.2),
            due = now.iso(), reviewed = now.iso(),
        )
    }
    val days = when {
        reps == 0 -> mapOf(Grade.Hard to 1.0, Grade.Good to 1.0, Grade.Easy to 4.0).getValue(grade)
        reps == 1 && grade != Grade.Hard -> mapOf(Grade.Good to 3.0, Grade.Easy to 6.0).getValue(grade)
        else -> {
            val f = mapOf(Grade.Hard to 1.2, Grade.Good to ease0, Grade.Easy to ease0 * 1.3).getValue(grade)
            maxOf(interval * f, (interval + 1).toDouble())
        }
    }
    val intervalDays = (days + 0.5).toInt()
    val due = now.toLocalDate().plusDays(intervalDays.toLong()).atStartOfDay(now.zone)
    return copy(
        ease = maxOf(1.3, ease0 + mapOf(Grade.Hard to -0.15, Grade.Good to 0.0, Grade.Easy to 0.15).getValue(grade)),
        reps = reps + 1,
        interval = intervalDays,
        due = due.iso(),
        reviewed = now.iso(),
    )
}

/** What the grade buttons say the word would wait. */
fun intervalLabel(w: SavedWord, grade: Grade, now: ZonedDateTime): String {
    val n = w.next(grade, now).interval
    return when {
        n == 0 -> "再看一次"
        n < 30 -> "$n 天"
        n < 365 -> "${(n + 15) / 30} 个月"
        else -> "%.1f 年".format(n / 365.0)
    }
}

fun dueLabel(w: SavedWord, now: ZonedDateTime): String {
    val due = parseTime(w.due) ?: return "待复习"
    if (!due.isAfter(now)) return "待复习"
    val days = ChronoUnit.DAYS.between(now.toLocalDate(), due.toLocalDate()).toInt()
    return when (days) {
        0, 1 -> "明天复习"
        2 -> "后天复习"
        else -> "${due.monthValue}月${due.dayOfMonth}日复习"
    }
}

fun isDue(w: SavedWord, now: ZonedDateTime): Boolean {
    val due = parseTime(w.due) ?: return true
    return !due.isAfter(now)
}

/** The headword to save: the base form when an inflection was tapped. */
fun LookResult.toSaved(sentence: String, material: Int, now: ZonedDateTime): SavedWord {
    val head = lemma ?: entry
    val clicked = written.trim { ch -> !ch.isLetterOrDigit() && ch != '\'' && ch != '’' }
    val form = if (!clicked.equals(head.word, ignoreCase = true)) clicked else ""
    return SavedWord(
        word = head.word,
        form = form,
        phonetic = head.phonetic,
        meanings = head.meanings,
        sentence = sentence,
        material = material,
        added = now.iso(),
        due = now.iso(),
        ease = START_EASE,
    )
}

/** The sentence's audio in some imported pack, when the phone already has it. */
fun sentenceAudio(materials: List<Material>, sentence: String): File? {
    val want = sentence.trim()
    if (want.isEmpty()) return null
    for (m in materials) {
        val i = m.manifest.sentences.indexOfFirst { it.text.trim() == want }
        if (i >= 0) {
            val f = m.audio(i)
            if (f.exists()) return f
        }
    }
    return null
}

/** Words and deletions, in a JSON file so tests do not need Android. */
class WordBook(private val file: File) {
    private val lock = Any()

    fun load(): WordFile {
        synchronized(lock) {
            if (!file.exists()) return WordFile()
            return runCatching { studyJson.decodeFromString(WordFile.serializer(), file.readText()) }.getOrDefault(WordFile())
        }
    }

    fun save(book: WordFile) {
        synchronized(lock) {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(studyJson.encodeToString(WordFile.serializer(), book))
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    /** Saves [w]. A word saved already keeps its schedule; the sentence is replaced. */
    fun add(w: SavedWord): WordFile {
        synchronized(lock) {
            val cur = load()
            val key = wordKey(w.word)
            val words = cur.words.toMutableList()
            val i = words.indexOfFirst { wordKey(it.word) == key }
            if (i >= 0) {
                val old = words[i]
                words[i] = old.copy(
                    form = w.form, phonetic = w.phonetic, meanings = w.meanings,
                    sentence = w.sentence.ifEmpty { old.sentence },
                    material = if (w.material != 0) w.material else old.material,
                )
            } else {
                words.add(w.copy(ease = if (w.ease == 0.0) START_EASE else w.ease))
            }
            val next = cur.copy(words = words, removed = cur.removed - key)
            save(next)
            return next
        }
    }

    fun remove(word: String, now: ZonedDateTime): WordFile {
        synchronized(lock) {
            val cur = load()
            val key = wordKey(word)
            val next = cur.copy(
                words = cur.words.filterNot { wordKey(it.word) == key },
                removed = cur.removed + (key to now.iso()),
            )
            save(next)
            return next
        }
    }

    fun replace(words: List<SavedWord>, removed: Map<String, String>) {
        save(WordFile(words, removed))
    }

    fun grade(word: String, grade: Grade, now: ZonedDateTime): SavedWord? {
        synchronized(lock) {
            val cur = load()
            val i = cur.words.indexOfFirst { wordKey(it.word) == wordKey(word) }
            if (i < 0) return null
            val updated = cur.words[i].next(grade, now)
            val words = cur.words.toMutableList()
            words[i] = updated
            save(cur.copy(words = words))
            return updated
        }
    }
}
