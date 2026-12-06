package io.github.with5.repi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZonedDateTime

class StudyTest {
    @get:Rule val tmp = TemporaryFolder()

    private val zone = ZoneId.of("Asia/Shanghai")
    private fun at(day: Int, hour: Int) = ZonedDateTime.of(2026, 11, day, hour, 30, 0, 0, zone)

    @Test fun scheduleMatchesDesktop() {
        val now = at(11, 9)
        var w = SavedWord(word = "go", ease = 2.5)
        w = w.next(Grade.Good, now)
        assertEquals(1, w.interval)
        assertEquals(at(12, 0).toLocalDate().atStartOfDay(zone).toInstant(), parseTime(w.due)!!.toInstant())
        assertFalse(isDue(w, now))
        assertTrue(isDue(w, at(12, 0)))
        w = w.next(Grade.Good, at(12, 9))
        assertEquals(3, w.interval)
        w = w.next(Grade.Good, at(15, 9))
        assertEquals(8, w.interval) // 3 × 2.5, rounded
        w = w.next(Grade.Again, at(23, 9))
        assertEquals(0, w.reps)
        assertEquals(1, w.lapses)
        assertEquals(2.3, w.ease, 0.001)
        assertTrue(isDue(w, at(23, 9)))
    }

    @Test fun addKeepsScheduleAndRemoveStays() {
        val book = WordBook(tmp.newFile("words.json"))
        val now = at(11, 9)
        book.add(SavedWord(word = "go", sentence = "She went home.", added = now.iso(), due = now.iso(), ease = 2.5))
        book.grade("Go", Grade.Again, now)
        book.add(SavedWord(word = "go", form = "goes", sentence = "It goes on.", added = now.iso(), due = now.iso()))
        val kept = book.load().words.single()
        assertEquals(1, kept.lapses)
        assertEquals("It goes on.", kept.sentence)
        book.remove("GO", now)
        assertTrue(book.load().words.isEmpty())
        assertTrue("go" in book.load().removed.keys)
    }

    @Test fun heardDeltaIgnoresSeeks() {
        assertEquals(400, heardDelta(1, 1000, 1, 1400))
        assertEquals(0, heardDelta(1, 1000, 1, 1000))
        assertEquals(0, heardDelta(1, 5000, 1, 1000))
        assertEquals(0, heardDelta(1, 1000, 2, 1200))
        assertEquals(0, heardDelta(1, 0, 1, 5000))
    }

    @Test fun laterOpenWins() {
        assertEquals(4 to 20L, laterIndex(1, 10, 4, 20))
        assertEquals(1 to 30L, laterIndex(1, 30, 4, 20))
    }

    @Test fun filterPinsAndTags() {
        fun mat(id: String, title: String) = Material(
            id, tmp.newFolder(id),
            Manifest(1, title, sentences = listOf(Sentence("Hi.", audio = "a", durationMs = 1))),
            0,
        )
        val items = listOf(mat("a", "Daily news"), mat("b", "News extra"), mat("c", "Story"))
        val pins = setOf("c")
        val tags = mapOf("a" to listOf("ielts"), "b" to listOf("news"))
        val found = filterMaterials(items, "news", "", { it in pins }, { tags[it].orEmpty() })
        assertEquals(listOf("a", "b"), found.map { it.id })
        val tagged = filterMaterials(items, "", "ielts", { false }, { tags[it].orEmpty() })
        assertEquals(listOf("a"), tagged.map { it.id })
        val pinned = filterMaterials(items, "", "", { it in pins }, { emptyList() })
        assertEquals("c", pinned.first().id)
    }

    @Test fun statsAddAndGoal() {
        val file = tmp.newFile("stats.json")
        val stats = ListenStats(file)
        stats.add(LocalDate.of(2026, 12, 6), "pack", 7, 1500)
        stats.flush()
        val re = ListenStats(file)
        assertEquals(1500, re.daily(LocalDate.of(2026, 12, 6), 1).single().listenedMs)
        assertEquals(1500L, re.snapshot().desktop["7"])
        re.setGoal(15)
        assertEquals(15, ListenStats(file).snapshot().goal)
    }
}
