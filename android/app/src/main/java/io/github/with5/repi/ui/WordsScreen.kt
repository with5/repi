package io.github.with5.repi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.with5.repi.Grade
import io.github.with5.repi.R
import io.github.with5.repi.StudyModel
import io.github.with5.repi.dueLabel
import io.github.with5.repi.intervalLabel
import java.time.ZonedDateTime

private val grades = listOf("忘了" to Grade.Again, "模糊" to Grade.Hard, "记得" to Grade.Good, "简单" to Grade.Easy)

/** The word book, or the review that is in progress. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordsScreen(study: StudyModel, onBack: () -> Unit, onPlay: (String) -> Unit) {
    val review by study.review.collectAsStateWithLifecycle()
    if (review != null) {
        ReviewScreen(study, onPlay)
        return
    }
    val file by study.words.collectAsStateWithLifecycle()
    var query by rememberSaveable { mutableStateOf("") }
    val now = ZonedDateTime.now()
    val due = file.words.count { io.github.with5.repi.isDue(it, now) }
    val shown = file.words.filter { w ->
        val q = query.trim().lowercase()
        q.isEmpty() || w.word.lowercase().contains(q) || w.form.lowercase().contains(q) ||
            w.meanings.any { it.lowercase().contains(q) }
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("生词本") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "返回") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "共 ${file.words.size} 个 · 今天要复习 $due 个",
                    modifier = Modifier.weight(1f),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (due > 0) Button(onClick = { study.startReview() }) { Text("复习 $due") }
            }
            if (file.words.isEmpty()) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
                    Text("生词本还是空的", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
                    Text(
                        "听的时候点当前句子里的一个单词，再点「加入生词本」。复习时如果这句话在手机上，会直接播那句的录音。",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                return@Column
            }
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth().padding(vertical = 8.dp), label = { Text("搜索生词") }, singleLine = true)
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                items(shown, key = { it.word }) { w ->
                    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(w.word, fontWeight = FontWeight.SemiBold)
                            val line = buildString {
                                if (w.phonetic.isNotEmpty()) append("/${w.phonetic}/  ")
                                append(w.meanings.firstOrNull().orEmpty())
                            }
                            if (line.isNotBlank()) {
                                Text(line, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            if (w.sentence.isNotEmpty()) {
                                Text(w.sentence, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        Text(dueLabel(w, now), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        if (w.sentence.isNotEmpty()) {
                            TextButton(onClick = { onPlay(w.sentence) }) { Text("听") }
                        }
                        TextButton(onClick = { study.removeWord(w.word) }) { Text("删除") }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReviewScreen(study: StudyModel, onPlay: (String) -> Unit) {
    val review by study.review.collectAsStateWithLifecycle()
    val rev = review ?: return
    val word = study.currentWord()
    val now = ZonedDateTime.now()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("复习生词") },
                actions = { TextButton(onClick = study::endReview) { Text("结束") } },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("已完成 ${rev.done}/${rev.total}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            LinearProgressIndicator(
                progress = { if (rev.total == 0) 0f else rev.done.toFloat() / rev.total },
                modifier = Modifier.fillMaxWidth(),
            )
            if (word == null) {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("今天的生词复习完了", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                    Text("复习了 ${rev.done} 个词。", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Button(onClick = study::endReview, modifier = Modifier.padding(top = 12.dp)) { Text("回到生词本") }
                }
                return@Column
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                Text(word.word, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Bold)
                if (word.sentence.isNotEmpty()) {
                    Text(word.sentence, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 12.dp))
                    TextButton(onClick = { onPlay(word.sentence) }) { Text("再听一遍") }
                }
                if (!rev.revealed) {
                    Button(onClick = study::reveal, modifier = Modifier.padding(top = 16.dp)) { Text("显示释义") }
                } else {
                    if (word.phonetic.isNotEmpty()) Text("/${word.phonetic}/", modifier = Modifier.padding(top = 8.dp))
                    word.meanings.forEach { Text(it, modifier = Modifier.padding(top = 4.dp)) }
                    Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        grades.forEach { (label, g) ->
                            Button(onClick = { study.grade(g) }, modifier = Modifier.weight(1f)) {
                                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(label)
                                    Text(intervalLabel(word, g, now), style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
