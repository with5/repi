package io.github.with5.repi

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.StringReader

private const val SAMPLE = """
word,phonetic,definition,translation,pos,collins,oxford,tag,bnc,frq,exchange,detail,audio
go,gəu,,"vi. 走, 去\nn. 进行",,,,zk gk cet4,1,1,p:went/d:gone/i:going/3:goes,,
went,went,,go的过去式,,,,,0,0,0:go/1:p,,
gone,gɔn,,"a. 离去的\nv. go的过去分词",,,,,0,0,0:go/1:d,,
Apple,æpl,,n. 苹果（大写）,,,,,0,0,s:Apples,,
apple,'æpәl,,n. 苹果,,,,cet6,0,0,s:apples,,
nothing,nʌθiŋ,,,,,,,0,0,,,
ice cream,,,冰淇淋,,,,,0,0,,,
"""

class DictTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun dict(): Dict {
        val out = File(tmp.newFolder(), "d.bin")
        val n = Dict.build(StringReader(SAMPLE.trimIndent()), out)
        assertEquals(4, n)
        return Dict.open(out)
    }

    @Test fun lookupBase() {
        val r = dict().lookup("“Go,") ?: error("missing")
        assertEquals("go", r.entry.word)
        assertEquals("gəu", r.entry.phonetic)
        assertEquals(listOf("vi. 走, 去", "n. 进行"), r.entry.meanings)
        assertEquals(listOf("中考", "高考", "四级"), r.entry.tags)
        assertEquals(Form("过去式", "went"), r.entry.forms[0])
        assertEquals(4, r.entry.forms.size)
        assertNull(r.lemma)
    }

    @Test fun lookupInflection() {
        val went = dict().lookup("Went") ?: error("missing")
        assertEquals("go", went.lemma?.word)
        assertEquals("过去式", went.relation)
        val gone = dict().lookup("gone.") ?: error("missing")
        assertEquals("过去分词", gone.relation)
    }

    @Test fun lookupMisses() {
        val d = dict()
        for (w in listOf("", "...", "zzzz", "nothing", "ice")) assertNull(d.lookup(w))
        val apple = d.lookup("APPLE's") ?: error("missing")
        assertEquals("apple", apple.entry.word)
        assertEquals("n. 苹果", apple.entry.meanings[0])
        assertEquals("'æpəl", apple.entry.phonetic)
    }

    @Test fun normalizeMatchesDesktop() {
        assertEquals("hello", normalize("“Hello,"))
        assertEquals("don't", normalize("don’t"))
        assertEquals("it's", normalize("it's"))
        assertEquals("tom", normalize("Tom's"))
        assertEquals("well-known", normalize("well-known."))
        assertEquals("42", normalize("(42)"))
        assertEquals("", normalize("—"))
    }
}
