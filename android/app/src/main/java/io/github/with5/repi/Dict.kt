package io.github.with5.repi

import java.io.BufferedReader
import java.io.File
import java.io.Reader
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets.UTF_8

/**
 * An offline English–Chinese dictionary in the desktop's RPDICT1 format, so a
 * file built here and one downloaded from the computer open the same way.
 * A lookup is a binary search over the memory-mapped-style byte array.
 */
class Dict private constructor(private val data: ByteArray, private val count: Int, private val base: Int) {
    fun len(): Int = count

    fun lookup(written: String): LookResult? {
        val key = normalize(written)
        if (key.isEmpty()) return null
        val entry = get(key) ?: return null
        val ex = parseExchange(entry.exchange)
        val lemmaKey = ex["0"]
        if (!lemmaKey.isNullOrEmpty() && !lemmaKey.equals(key, ignoreCase = true)) {
            val lemma = get(lemmaKey.lowercase())
            if (lemma != null) {
                return LookResult(entry.toEntry(), lemma.toEntry(), relation(ex["1"].orEmpty()), written)
            }
        }
        return LookResult(entry.toEntry().copy(forms = forms(ex)), null, "", written)
    }

    private fun get(key: String): Raw? {
        val want = key.toByteArray(UTF_8)
        var lo = 0
        var hi = count
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            val cmp = compareBytes(keyAt(mid), want)
            if (cmp < 0) lo = mid + 1 else hi = mid
        }
        if (lo >= count) return null
        val raw = record(lo)
        return if (raw.key.contentEquals(want)) raw else null
    }

    private fun keyAt(i: Int): ByteArray {
        val off = base + offset(i)
        val (n, w) = uvarint(data, off)
        return data.copyOfRange(off + w, off + w + n)
    }

    private fun record(i: Int): Raw {
        var pos = base + offset(i)
        val fields = Array(6) { "" }
        for (k in 0 until 6) {
            val (n, w) = uvarint(data, pos)
            fields[k] = String(data, pos + w, n, UTF_8)
            pos += w + n
        }
        return Raw(fields[0].toByteArray(UTF_8), fields[1], fields[2], fields[3], fields[4], fields[5])
    }

    private fun offset(i: Int): Int =
        ByteBuffer.wrap(data, 8 + 4 + 4 * i, 4).order(ByteOrder.LITTLE_ENDIAN).int

    private class Raw(
        val key: ByteArray,
        val word: String,
        val phonetic: String,
        val trans: String,
        val tag: String,
        val exchange: String,
    ) {
        fun toEntry() = Entry(
            word,
            phonetic.replace("ә", "ə"),
            splitLines(trans),
            tagLabels(tag),
            emptyList(),
            exchange,
        )
    }

    companion object {
        const val CSV_URL = "https://raw.githubusercontent.com/skywind3000/ECDICT/master/ecdict.csv"
        private const val MAGIC = "RPDICT1\n"

        fun open(file: File): Dict = open(file.readBytes())

        fun open(data: ByteArray): Dict {
            if (data.size < MAGIC.length + 4 || String(data, 0, MAGIC.length, UTF_8) != MAGIC) {
                throw DictException("词典文件格式不对，请重新下载")
            }
            val n = ByteBuffer.wrap(data, MAGIC.length, 4).order(ByteOrder.LITTLE_ENDIAN).int
            if (n < 0 || MAGIC.length + 4 + 4 * n > data.size) throw DictException("词典文件不完整，请重新下载")
            return Dict(data, n, MAGIC.length + 4 + 4 * n)
        }

        /** Builds [out] from an ECDICT CSV. Entries without a Chinese meaning, and phrases, are left out. */
        fun build(reader: Reader, out: File): Int {
            val rows = csvRows(reader)
            val head = rows.firstOrNull() ?: throw DictException("CSV 是空的")
            val col = head.withIndex().associate { it.value to it.index }
            for (need in listOf("word", "phonetic", "translation", "tag", "exchange")) {
                if (need !in col) throw DictException("CSV 缺少 $need 列")
            }
            fun field(row: List<String>, name: String) = col[name]?.let { row.getOrNull(it) }.orEmpty()
            val best = HashMap<String, Rec>()
            for (row in rows.drop(1)) {
                val word = field(row, "word").trim()
                val trans = field(row, "translation").trim()
                val key = word.lowercase()
                if (word.isEmpty() || trans.isEmpty() || key.length > 40 || key.any { it == ' ' || it == '\t' }) continue
                val rec = Rec(key, word, field(row, "phonetic"), trans, field(row, "tag"), field(row, "exchange"))
                val old = best[key]
                // "Apple" and "apple" share a key: keep the lowercase headword.
                if (old != null && (old.word == key || rec.word != key)) continue
                best[key] = rec
            }
            if (best.isEmpty()) throw DictException("CSV 里没有词条")
            val recs = best.values.sortedWith { a, b -> compareBytes(a.key.toByteArray(UTF_8), b.key.toByteArray(UTF_8)) }
            out.parentFile?.mkdirs()
            val tmp = File(out.path + ".tmp")
            tmp.writeBytes(writeFile(recs))
            if (!tmp.renameTo(out)) {
                tmp.copyTo(out, overwrite = true)
                tmp.delete()
            }
            return recs.size
        }
    }
}

class DictException(message: String) : Exception(message)

data class Entry(
    val word: String,
    val phonetic: String,
    val meanings: List<String>,
    val tags: List<String>,
    val forms: List<Form>,
    val exchange: String = "",
)

data class Form(val label: String, val word: String)

data class LookResult(val entry: Entry, val lemma: Entry?, val relation: String, val written: String)

private data class Rec(
    val key: String,
    val word: String,
    val phonetic: String,
    val trans: String,
    val tag: String,
    val exchange: String,
)

private val tagNames = mapOf(
    "zk" to "中考", "gk" to "高考", "cet4" to "四级", "cet6" to "六级",
    "ky" to "考研", "toefl" to "托福", "ielts" to "雅思", "gre" to "GRE",
)

private val formLabels = listOf(
    "p" to "过去式", "d" to "过去分词", "i" to "现在分词", "3" to "第三人称单数",
    "s" to "复数", "r" to "比较级", "t" to "最高级",
)

private val possessiveKept = setOf("it", "he", "she", "that", "what", "there", "let", "who", "here")

/** Turns a token as written ("“Don't,") into a dictionary key. Same rules as the desktop. */
fun normalize(w: String): String {
    var s = w.replace('’', '\'').replace('‘', '\'')
    var start = 0
    var end = s.length
    while (start < end && !s[start].isLetterOrDigit()) start++
    while (end > start && !s[end - 1].isLetterOrDigit()) end--
    s = s.substring(start, end).lowercase()
    val bare = s.removeSuffix("'s")
    if (bare.isNotEmpty() && bare != s && bare !in possessiveKept) s = bare
    return s
}

private fun tagLabels(tag: String) = tag.split(' ', '\t').mapNotNull { tagNames[it] }

private fun splitLines(s: String) =
    s.replace("\\n", "\n").split('\n').map { it.trim() }.filter { it.isNotEmpty() }

private fun parseExchange(s: String): Map<String, String> {
    val out = HashMap<String, String>()
    for (p in s.split('/')) {
        val i = p.indexOf(':')
        if (i > 0) out[p.substring(0, i)] = p.substring(i + 1)
    }
    return out
}

private fun relation(codes: String): String {
    val out = ArrayList<String>()
    for (c in codes) {
        formLabels.find { it.first == c.toString() }?.let { out.add(it.second) }
    }
    return out.joinToString("、")
}

private fun forms(ex: Map<String, String>) =
    formLabels.mapNotNull { (code, label) -> ex[code]?.takeIf { it.isNotEmpty() }?.let { Form(label, it) } }

private fun writeFile(recs: List<Rec>): ByteArray {
    val body = ByteBuffer.allocate(recs.sumOf { recSize(it) } + 64)
    val offs = ByteBuffer.allocate(4 * recs.size).order(ByteOrder.LITTLE_ENDIAN)
    for (r in recs) {
        offs.putInt(body.position())
        for (s in listOf(r.key, r.word, r.phonetic, r.trans, r.tag, r.exchange)) {
            val bytes = s.toByteArray(UTF_8)
            body.put(uvarintBytes(bytes.size))
            body.put(bytes)
        }
    }
    val out = ByteBuffer.allocate(8 + 4 + offs.position() + body.position()).order(ByteOrder.LITTLE_ENDIAN)
    out.put("RPDICT1\n".toByteArray(UTF_8))
    out.putInt(recs.size)
    out.put(offs.array(), 0, offs.position())
    out.put(body.array(), 0, body.position())
    return out.array()
}

private fun recSize(r: Rec) =
    listOf(r.key, r.word, r.phonetic, r.trans, r.tag, r.exchange).sumOf { 10 + it.toByteArray(UTF_8).size }

private fun uvarintBytes(v: Int): ByteArray {
    val out = ArrayList<Byte>(4)
    var x = v
    while (x >= 0x80) {
        out.add(((x and 0x7F) or 0x80).toByte())
        x = x ushr 7
    }
    out.add(x.toByte())
    return out.toByteArray()
}

private fun uvarint(data: ByteArray, at: Int): Pair<Int, Int> {
    var x = 0
    var shift = 0
    var i = 0
    while (at + i < data.size && i < 5) {
        val b = data[at + i].toInt() and 0xFF
        x = x or ((b and 0x7F) shl shift)
        i++
        if (b and 0x80 == 0) return x to i
        shift += 7
    }
    return 0 to 0
}

private fun compareBytes(a: ByteArray, b: ByteArray): Int {
    val n = minOf(a.size, b.size)
    for (i in 0 until n) {
        val d = (a[i].toInt() and 0xFF) - (b[i].toInt() and 0xFF)
        if (d != 0) return d
    }
    return a.size - b.size
}

/** RFC-style CSV rows. ECDICT quotes fields that contain commas. */
internal fun csvRows(reader: Reader): List<List<String>> {
    val text = BufferedReader(reader).readText().removePrefix("\uFEFF")
    val rows = ArrayList<List<String>>()
    val row = ArrayList<String>()
    val cell = StringBuilder()
    var quote = false
    var i = 0
    fun endCell() {
        row.add(cell.toString())
        cell.setLength(0)
    }
    fun endRow() {
        endCell()
        if (row.any { it.isNotEmpty() }) rows.add(row.toList())
        row.clear()
    }
    while (i < text.length) {
        val c = text[i]
        when {
            quote && c == '"' && i + 1 < text.length && text[i + 1] == '"' -> {
                cell.append('"')
                i++
            }
            c == '"' -> quote = !quote
            c == ',' && !quote -> endCell()
            (c == '\n' || c == '\r') && !quote -> {
                if (c == '\r' && i + 1 < text.length && text[i + 1] == '\n') i++
                endRow()
            }
            else -> cell.append(c)
        }
        i++
    }
    if (cell.isNotEmpty() || row.isNotEmpty()) endRow()
    return rows
}
