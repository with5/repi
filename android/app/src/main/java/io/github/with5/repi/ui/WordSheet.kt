package io.github.with5.repi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.with5.repi.DictUi
import io.github.with5.repi.LookResult

/** The word card: a lookup, or the offer to download the dictionary. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WordSheet(
    token: String,
    result: LookResult?,
    dict: DictUi,
    saved: Boolean,
    onDismiss: () -> Unit,
    onSave: () -> Unit,
    onRemove: () -> Unit,
    onDownloadComputer: () -> Unit,
    onDownloadWeb: () -> Unit,
    onCancelDownload: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 24.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!dict.ready) {
                Text(token, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    "还没有词典。下载一次（约 66MB，建好索引后约 28MB）之后就可以离线查词。连着电脑时，直接用电脑上已经建好的索引。",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (dict.status.isNotEmpty()) Text(dict.status)
                if (dict.error.isNotEmpty()) Text(dict.error, color = MaterialTheme.colorScheme.error)
                if (dict.status.isEmpty()) {
                    Button(onClick = onDownloadComputer, modifier = Modifier.fillMaxWidth()) { Text("从电脑下载") }
                    OutlinedButton(onClick = onDownloadWeb, modifier = Modifier.fillMaxWidth()) { Text("从网络下载") }
                } else {
                    TextButton(onClick = onCancelDownload) { Text("取消") }
                }
                return@Column
            }
            val shown = result
            if (shown == null) {
                Text(token, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text("没有找到这个词", color = MaterialTheme.colorScheme.onSurfaceVariant)
                return@Column
            }
            Head(shown.entry.word, shown.entry.phonetic, shown.entry.tags)
            shown.entry.meanings.forEach { Text(it) }
            if (shown.lemma != null) {
                Text(
                    "${shown.entry.word} 是 ${shown.lemma.word} 的${shown.relation}",
                    color = MaterialTheme.colorScheme.primary,
                )
                Head(shown.lemma.word, shown.lemma.phonetic, shown.lemma.tags)
                shown.lemma.meanings.forEach { Text(it) }
            } else if (shown.entry.forms.isNotEmpty()) {
                Text(
                    shown.entry.forms.joinToString("  ") { "${it.label} ${it.word}" },
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (saved) {
                Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                    Text("已在生词本里", color = MaterialTheme.colorScheme.primary, modifier = Modifier.weight(1f))
                    TextButton(onClick = onRemove) { Text("移出") }
                }
            } else {
                Button(onClick = onSave, modifier = Modifier.fillMaxWidth()) { Text("加入生词本") }
            }
        }
    }
}

@Composable
private fun Head(word: String, phonetic: String, tags: List<String>) {
    Text(word, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
    if (phonetic.isNotEmpty()) {
        Text("/$phonetic/", color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
    if (tags.isNotEmpty()) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            tags.forEach { FilterChip(selected = false, onClick = {}, label = { Text(it) }) }
        }
    }
}

/** The headword a card would save, so the button can say it is already there. */
fun savedHead(result: LookResult): String = (result.lemma ?: result.entry).word
