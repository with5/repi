package io.github.with5.repi.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import io.github.with5.repi.Material
import io.github.with5.repi.R
import io.github.with5.repi.StudyModel
import java.time.LocalDate
import java.time.format.DateTimeFormatter

/** Today's listening, a daily goal, the last week and the time per material. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(study: StudyModel, materials: List<Material>, onBack: () -> Unit) {
    val snap = study.stats.snapshot()
    var goal by rememberSaveable { mutableIntStateOf(snap.goal) }
    val today = LocalDate.now()
    val days = study.stats.daily(today, 7)
    val peak = days.maxOf { it.listenedMs }.coerceAtLeast(1L)
    val titles = materials.associate { it.id to it.manifest.title }
    val byMaterial = study.stats.byMaterial { titles[it] ?: "已删除的材料" }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("学习统计") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(painterResource(R.drawable.ic_back), "返回") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(formatListen(days.last().listenedMs), style = MaterialTheme.typography.displaySmall)
            Text("今天听了", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("每日目标", modifier = Modifier.weight(1f))
                IconButton(onClick = {
                    goal = (goal - 5).coerceAtLeast(0)
                    study.stats.setGoal(goal)
                }) { Text("−") }
                Text(if (goal == 0) "不设" else "$goal 分钟", modifier = Modifier.width(72.dp), textAlign = TextAlign.Center)
                IconButton(onClick = {
                    goal = (goal + 5).coerceAtMost(240)
                    study.stats.setGoal(goal)
                }) { Text("+") }
            }
            if (goal > 0) {
                val todayMin = days.last().listenedMs.toFloat() / 60_000f
                Text(
                    if (todayMin >= goal) "今天的目标完成了" else "还差 ${(goal - todayMin).toInt().coerceAtLeast(1)} 分钟",
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Text("最近 7 天", style = MaterialTheme.typography.titleMedium)
            WeekBars(days.map { it.listenedMs }, peak, days.map { it.day.format(DateTimeFormatter.ofPattern("d")) })
            Text("每篇材料", style = MaterialTheme.typography.titleMedium)
            if (byMaterial.isEmpty()) {
                Text("还没有收听记录。播放一篇材料后，这里会开始统计。", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val longest = (byMaterial.firstOrNull()?.listenedMs ?: 1L).coerceAtLeast(1L)
            byMaterial.forEach { m ->
                Column {
                    Row {
                        Text(m.title, modifier = Modifier.weight(1f), maxLines = 1)
                        Text(formatListen(m.listenedMs), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Surface(
                        Modifier
                            .padding(top = 4.dp)
                            .fillMaxWidth(m.listenedMs.toFloat() / longest)
                            .height(6.dp),
                        color = MaterialTheme.colorScheme.primary,
                        shape = MaterialTheme.shapes.small,
                    ) {}
                }
            }
        }
    }
}

@Composable
private fun WeekBars(values: List<Long>, peak: Long, labels: List<String>) {
    Row(Modifier.fillMaxWidth().height(96.dp), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.Bottom) {
        values.forEachIndexed { i, v ->
            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                Surface(
                    Modifier
                        .width(16.dp)
                        .height((72f * v.toFloat() / peak).dp.coerceAtLeast(2.dp)),
                    color = MaterialTheme.colorScheme.primary,
                    shape = MaterialTheme.shapes.small,
                ) {}
                Text(labels[i], style = MaterialTheme.typography.labelSmall, modifier = Modifier.padding(top = 4.dp))
            }
        }
    }
}

private fun formatListen(ms: Long): String {
    val min = ms / 60_000
    return when {
        min < 1 && ms > 0 -> "不到 1 分钟"
        min < 60 -> "$min 分钟"
        else -> "${min / 60} 小时 ${min % 60} 分钟"
    }
}
